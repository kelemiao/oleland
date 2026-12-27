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
    private final AtomicBoolean closing = new AtomicBoolean();
    private final CompletableFuture<H> launched;
    private final CompletableFuture<Void> retired = new CompletableFuture<>();
    private volatile ServerLane.Lease lease;
    private volatile long launchNanos;

    public static <H extends ExecutionBackend.Host> BackendRun<H> start(
            ExecutionBackend<H> backend, Executor loader, ExecutionBackend.Capability... required) {
        for (var capability : required) backend.profile().require(capability);
        return new BackendRun<>(backend, loader);
    }

    private BackendRun(ExecutionBackend<H> backend, Executor loader) {
        profile = backend.profile();
        launched = CompletableFuture.supplyAsync(() -> {
            if (closing.get()) return CompletableFuture.completedFuture(false);
            try {
                backend.prepare();
            } catch (Exception failure) {
                throw new CompletionException(failure);
            }
            var slot = LANE.request();
            lease = slot;
            if (closing.get()) slot.cancelWait();
            return slot.permission();
        }, loader).thenCompose(permission -> permission).thenCompose(granted -> {
            if (!granted) return CompletableFuture.completedFuture(null);
            try {
                return CompletableFuture.supplyAsync(() -> spin(backend), loader);
            } catch (RejectedExecutionException rejected) {
                lease.abandon();
                throw rejected;
            }
        });
        launched.whenComplete((host, failure) -> {
            if (host == null) dispose(backend, null);
        });
    }

    private H spin(ExecutionBackend<H> backend) {
        if (closing.get()) {
            lease.abandon();
            return null;
        }
        long start = System.nanoTime();
        H host;
        try {
            host = Objects.requireNonNull(backend.launch(), "Backend returned no host");
        } catch (Throwable failure) {
            lease.abandon();
            throw new CompletionException(failure);
        }
        launchNanos = System.nanoTime() - start;
        lease.bind(host.termination()).whenComplete((unused, failure) -> dispose(backend, failure));
        return host;
    }

    private void dispose(ExecutionBackend<H> backend, Throwable failure) {
        Thread.ofVirtual().name("Oleland backend cleanup").inheritInheritableThreadLocals(false).start(() -> {
            try {
                backend.dispose();
            } catch (Throwable cleanup) {
                if (failure != null) cleanup.addSuppressed(failure);
                retired.completeExceptionally(cleanup);
                return;
            }
            if (failure == null) retired.complete(null);
            else retired.completeExceptionally(failure);
        });
    }

    public ExecutionBackend.Profile profile() { return profile; }
    public boolean isDone() { return launched.isDone(); }
    public boolean isRetired() { return retired.isDone(); }
    public long launchNanos() { return launchNanos; }

    /** Poll isDone first on a frame-sensitive thread. */
    public H host() {
        var host = launched.join();
        if (host == null || closing.get()) throw new CancellationException("Backend closed");
        return host;
    }

    @Override public void close() {
        if (!closing.compareAndSet(false, true)) return;
        var waiting = lease;
        if (waiting != null) waiting.cancelWait();
        // Even when launch is already inside spin and has not published its host.
        launched.thenAccept(host -> {
            if (host != null) host.requestStop();
        });
    }

    /** Only for client shutdown or checking the result of a completed cleanup. */
    public boolean awaitRetired(long millis) {
        try {
            retired.get(millis, TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (TimeoutException timeout) {
            return false;
        } catch (ExecutionException failure) {
            throw new CompletionException(failure.getCause());
        }
    }
}
