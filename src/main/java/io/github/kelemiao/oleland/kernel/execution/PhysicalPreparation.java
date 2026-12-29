package io.github.kelemiao.oleland.kernel.execution;

import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Cancellation is a request, never a substitute for actual producer completion.
 * The prepared value is either transferred once or discarded once, by its owner. */
public final class PhysicalPreparation<T> {
    @FunctionalInterface public interface Work<T> { T prepare(Stop stop) throws Exception; }
    @FunctionalInterface public interface Cleanup<T> { void discard(T value) throws Exception; }
    @FunctionalInterface public interface Receiver<T,R> { R receive(T value) throws Exception; }
    public static final class Stop {
        private final AtomicBoolean requested=new AtomicBoolean();
        public boolean requested(){return requested.get();}
        public void check(){if(requested())throw new CancellationException("Preparation cancelled");}
    }
    private final Stop stop=new Stop();
    private final Executor worker;
    private final Cleanup<T> cleanup;
    private final CompletableFuture<T> physical;
    private CompletableFuture<Void> retired;
    private boolean transferred;

    public PhysicalPreparation(Executor worker,Work<T> work,Cleanup<T> cleanup){
        this.worker=Objects.requireNonNull(worker);
        this.cleanup=Objects.requireNonNull(cleanup);
        this.physical=CompletableFuture.supplyAsync(()->{
            try{return Objects.requireNonNull(work.prepare(stop));}
            catch(Exception failure){throw new CompletionException(failure);}
        },worker);
    }
    public boolean isDone(){return physical.isDone();}
    public synchronized boolean transferred(){return transferred;}
    public synchronized <R> R transfer(Receiver<T,R> receiver)throws Exception{
        if(transferred||retired!=null||!physical.isDone())throw new IllegalStateException("Preparation not transferable");
        T value=physical.join();
        transferred=true; // ownership changes before any receiver side effect, even on failure
        return Objects.requireNonNull(receiver.receive(value));
    }
    public synchronized CompletionStage<Void> retireUnused(){
        if(transferred)throw new IllegalStateException("Preparation already transferred");
        if(retired==null){
            stop.requested.set(true);
            retired=physical.handleAsync((value,error)->{
                if(value!=null)try{cleanup.discard(value);}
                catch(Exception failure){throw new CompletionException(failure);}
                if(error!=null){
                    Throwable reason=error instanceof CompletionException&&error.getCause()!=null?error.getCause():error;
                    if(!(reason instanceof CancellationException)||reason.getSuppressed().length!=0)
                        throw new CompletionException(reason);
                }
                return null;
            },worker);
        }
        return retired.minimalCompletionStage();
    }
}
