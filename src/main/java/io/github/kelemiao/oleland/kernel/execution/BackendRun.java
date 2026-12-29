package io.github.kelemiao.oleland.kernel.execution;

import io.github.kelemiao.oleland.kernel.ServerLane;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns preparation through disposal, including the gap between launch and publication.
 * Never block the world loader behind an older host or run cleanup in a cancellation callback.
 */
public final class BackendRun<H extends ExecutionBackend.Host> implements AutoCloseable {
    private static final ServerLane LANE = new ServerLane();
    private final ExecutionBackend.Profile profile;
    private final ProcessLaunchGate launchGate = new ProcessLaunchGate();
    private final AtomicBoolean closeRequested=new AtomicBoolean();
    private volatile boolean disposalOwnedByLease,retirementUnconfirmed;
    private final CompletableFuture<Void> kickoff = new CompletableFuture<>();
    private final CompletableFuture<H> launched;
    private final CompletableFuture<Void> retired = new CompletableFuture<>();
    private volatile ServerLane.Lease lease;
    private volatile long launchNanos;

    public static <H extends ExecutionBackend.Host> BackendRun<H> start(
            ExecutionBackend<H> backend, Executor loader, ExecutionBackend.Capability... required) {
        var run=allocate(backend,loader,required);
        run.begin();
        return run;
    }

    /** Publish ownership before work can start; the caller may close even before begin. */
    public static <H extends ExecutionBackend.Host> BackendRun<H> allocate(
            ExecutionBackend<H> backend, Executor loader, ExecutionBackend.Capability... required) {
        for (var capability : required) backend.profile().require(capability);
        return new BackendRun<>(backend,loader);
    }
    public void begin() { kickoff.complete(null); }

    private BackendRun(ExecutionBackend<H> backend, Executor loader) {
        profile = backend.profile();
        launched = kickoff.thenCompose(unused -> CompletableFuture.supplyAsync(() -> {
            if (launchGate.cancelled()) return CompletableFuture.completedFuture(false);
            try {
                backend.prepare();
            } catch (Exception failure) {
                throw new CompletionException(failure);
            }
            var slot = LANE.request();
            lease = slot;
            if (launchGate.cancelled()) slot.cancelWait();
            return slot.permission();
        }, loader)).thenCompose(permission -> permission).thenCompose(granted -> {
            if (!granted) return CompletableFuture.completedFuture(null);
            try {
                return CompletableFuture.supplyAsync(() -> spin(backend), loader);
            } catch (RejectedExecutionException rejected) {
                lease.abandon();
                throw rejected;
            }
        });
        launched.whenComplete((host, failure) -> {
            if (host == null&&!disposalOwnedByLease&&!retirementUnconfirmed) dispose(backend, failure);
        });
    }

    private H spin(ExecutionBackend<H> backend) {
        if (launchGate.cancelled()) {
            lease.abandon();
            return null;
        }
        long start = System.nanoTime();
        H host=null;
        // Only our own completion barrier can release this lane. For a
        // registered native child it follows the exact native owner's exit,
        // never a wrapper acknowledgement or failed wrapper publication.
        var barrier=new CompletableFuture<Void>();
        try {
            host = Objects.requireNonNull(backend.launchOwned(launchGate), "Backend returned no host");
            launchNanos = System.nanoTime() - start;
            var reported=Objects.requireNonNull(host.termination(),"Missing host termination");
            CompletionStage<?> actual=launchGate.claimed()
                    ?CompletableFuture.allOf(launchGate.termination().toCompletableFuture(),reported.toCompletableFuture())
                    :reported;
            var watched=lease.bind(barrier);
            disposalOwnedByLease=true;
            watched.whenComplete((unused,failure)->dispose(backend,failure));
            actual.whenComplete((unused,failure)->{
                if(failure==null)barrier.complete(null);else barrier.completeExceptionally(failure);
            });
            return host;
        }catch(Throwable failure){
            boolean wasCancelled=closeRequested.get()&&launchGate.cancelled();
            try{launchGate.cancel();}catch(Throwable stop){if(stop!=failure)failure.addSuppressed(stop);}
            if(host!=null)try{host.requestStop();}catch(Throwable stop){if(stop!=failure)failure.addSuppressed(stop);}
            // Native termination is exceptional only AFTER actual wait/exit,
            // or after a failed start with no Process. Never abandon a live child.
            boolean confirmed=false;
            if(launchGate.claimed()){
                try{launchGate.termination().toCompletableFuture().join();confirmed=true;}
                catch(CompletionException retiredFailure){if(retiredFailure!=failure)failure.addSuppressed(retiredFailure);confirmed=true;}
                catch(Throwable unconfirmed){if(unconfirmed!=failure)failure.addSuppressed(unconfirmed);}
            }else if(host==null)confirmed=true;
            else try{host.termination().toCompletableFuture().join();confirmed=true;}
                 catch(Throwable unconfirmed){if(unconfirmed!=failure)failure.addSuppressed(unconfirmed);}
            if(confirmed){
                if(disposalOwnedByLease)barrier.completeExceptionally(failure);
                else try{lease.abandon();}
                catch(Throwable unconfirmed){
                    if(unconfirmed!=failure)failure.addSuppressed(unconfirmed);
                    retirementUnconfirmed=true;
                    barrier.completeExceptionally(failure);
                }
            }else{
                retirementUnconfirmed=true;
                System.err.println("Oleland backend retirement remains unconfirmed; retaining its owner lease");
            }
            if(confirmed&&!retirementUnconfirmed&&host==null&&failure instanceof CancellationException
                    &&wasCancelled&&!launchGate.claimed())return null;
            throw new CompletionException(failure);
        }
    }

    private void dispose(ExecutionBackend<H> backend, Throwable failure) {
        Thread.ofVirtual().name("Oleland backend cleanup").inheritInheritableThreadLocals(false).start(() -> {
            Throwable retirementFailure=failure!=null?failure:launchGate.stopFailure();
            try {
                backend.dispose();
            } catch (Throwable cleanup) {
                if (retirementFailure != null&&retirementFailure!=cleanup) cleanup.addSuppressed(retirementFailure);
                retired.completeExceptionally(cleanup);
                return;
            }
            if (retirementFailure == null) retired.complete(null);
            else retired.completeExceptionally(retirementFailure);
        });
    }

    public ExecutionBackend.Profile profile() { return profile; }
    public boolean isDone() { return launched.isDone(); }
    public boolean isRetired() { return retired.isDone()&&launched.isDone(); }
    /** Only a published real process host can authorize the existing saved-fork world cleanup. */
    public boolean hadNativeHost() {
        return launchGate.hasRegisteredProcess()&&launched.isDone()&&!launched.isCompletedExceptionally()&&launched.getNow(null)!=null;
    }
    public boolean canDiscardRetiredNativeData() {
        return hadNativeHost()&&retired.isDone()&&!retired.isCompletedExceptionally()
                &&launchGate.stopFailure()==null&&launchGate.successfulExit();
    }
    public long launchNanos() { return launchNanos; }

    /** Poll isDone first on a frame-sensitive thread. */
    public H host() {
        var host = launched.join();
        if (host == null || launchGate.cancelled()) throw new CancellationException("Backend closed");
        return host;
    }

    @Override public void close() {
        if(!closeRequested.compareAndSet(false,true))return;
        launchGate.cancel(); // internal process cancellation never consumes outer close ownership
        var waiting = lease;
        if (waiting != null) waiting.cancelWait();
        kickoff.complete(null); // an allocated-but-unstarted run must also physically retire
        // Even when launch is already inside spin and has not published its host.
        launched.thenAccept(host -> {
            if (host != null) host.requestStop();
        });
    }

    /** Only for client shutdown or checking the result of a completed cleanup. */
    public boolean awaitRetired(long millis) {
        long budget=TimeUnit.MILLISECONDS.toNanos(Math.max(0,millis)),start=System.nanoTime();
        Throwable launchFailure=null;
        try {
            try{launched.get(remaining(start,budget),TimeUnit.NANOSECONDS);}
            catch(ExecutionException failure){launchFailure=failure.getCause();}
            catch(CancellationException failure){launchFailure=failure;}
            // Actual child/worker disposal and the physical launch publisher
            // must both finish, under the same caller-supplied deadline.
            try{retired.get(remaining(start,budget),TimeUnit.NANOSECONDS);}
            catch(ExecutionException failure){
                Throwable cleanup=failure.getCause();
                if(launchFailure!=null&&launchFailure!=cleanup)cleanup.addSuppressed(launchFailure);
                throw new CompletionException(cleanup);
            }
            if(launchFailure!=null)throw new CompletionException(launchFailure);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (TimeoutException timeout) {
            return false;
        }
    }
    private static long remaining(long start,long budget){return Math.max(0,budget-(System.nanoTime()-start));}
}
