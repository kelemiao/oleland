package io.github.kelemiao.oleland.kernel.execution;

import java.util.Objects;
import java.util.concurrent.*;

/** Cancel and native start claim are one ordered decision. One non-daemon
 * platform owner waits for exact Process registration, then owns its actual
 * native exit and bounded stop escalation independently of console/host setup. */
public final class ProcessLaunchGate {
    private static final long GRACE_MILLIS=15000,TERM_MILLIS=5000,FORCE_REAP_MILLIS=5000;
    public static final long SHUTDOWN_WAIT_MILLIS=GRACE_MILLIS+TERM_MILLIS+FORCE_REAP_MILLIS+2000;
    private final long grace,term,reap;
    private final CompletableFuture<Process> registration=new CompletableFuture<>();
    private final CompletableFuture<Process> retired=new CompletableFuture<>();
    private boolean cancelled,claimed,gracefulDispatched;
    private Runnable graceful;
    private volatile Throwable stopFailure;
    private volatile boolean escalationAttempted;
    private boolean pendingReported;
    private long lastPendingReport;

    public ProcessLaunchGate(){this(GRACE_MILLIS,TERM_MILLIS,FORCE_REAP_MILLIS);}
    // Package-private scaled native lifetime controls; production always uses the fixed default.
    ProcessLaunchGate(long grace,long term,long reap){
        if(grace<=0||term<=0||reap<=0)throw new IllegalArgumentException("Native stop budget");
        this.grace=grace;this.term=term;this.reap=reap;
    }
    public synchronized boolean cancelled(){return cancelled;}
    public synchronized boolean claimed(){return claimed;}
    public Throwable stopFailure(){return stopFailure;}
    public boolean hasRegisteredProcess(){return registration.isDone()&&registration.getNow(null)!=null;}
    public CompletionStage<Process> termination(){return retired.minimalCompletionStage();}
    public boolean successfulExit(){
        if(escalationAttempted||stopFailure!=null||!retired.isDone()||retired.isCompletedExceptionally())return false;
        Process process=retired.getNow(null);
        return process!=null&&process.exitValue()==0;
    }
    public synchronized void check(){if(cancelled)throw new CancellationException("Native launch cancelled");}
    public synchronized void claim(){
        check();
        if(claimed)throw new IllegalStateException("Native launch already claimed");
        claimed=true; // linearization point immediately before native start
        try{
            Thread.ofPlatform().daemon(false).inheritInheritableThreadLocals(false)
                    .name("Oleland native process ownership").start(this::own);
        }catch(RuntimeException|Error failure){registration.complete(null);retired.completeExceptionally(failure);throw failure;}
    }
    public synchronized void register(Process process){
        if(!claimed||!registration.complete(Objects.requireNonNull(process)))
            throw new IllegalStateException("Unexpected native process registration");
        // The already running owner sees both this registration and any pending
        // cancel; it does not depend on a later ConsoleHost/bridge attachment.
    }
    /** Called only by the launch owner after native start failed without a live Process. */
    public synchronized void noProcess(){
        if(!claimed)throw new IllegalStateException("Native launch not claimed");
        registration.complete(null);
    }
    private synchronized void recordFailure(Throwable failure){
        if(stopFailure==null)stopFailure=failure;
        else if(stopFailure!=failure&&stopFailure.getSuppressed().length<4)stopFailure.addSuppressed(failure);
    }
    private boolean waitNative(Process process,long millis){
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis);
        for(;;){
            long left=deadline-System.nanoTime();
            if(left<=0)return false;
            try{
                if(!process.waitFor(left,TimeUnit.NANOSECONDS))return false;
                // An actual native exit, not a stop acknowledgement or timeout.
                process.exitValue();
                if(!process.isAlive())return true;
                recordFailure(new IllegalStateException("Native wait reported exit while process still alive"));
                return false;
            }catch(InterruptedException ignored){/* Interrupt cannot end process ownership. */}
            catch(RuntimeException|Error failure){recordFailure(failure);return false;}
        }
    }
    private void own(){
        Process process;
        for(;;)try{process=registration.get(30,TimeUnit.SECONDS);break;}
        catch(TimeoutException pending){if(cancelled())System.err.println("Oleland native launch claimed; registration pending");}
        catch(InterruptedException ignored){/* An unresolved native start still owns the gate. */}
        catch(ExecutionException impossible){retired.completeExceptionally(impossible.getCause());return;}
        if(process==null){retired.complete(null);return;}
        boolean exited=false;
        while(!cancelled()&&!(exited=waitNative(process,100))){
            if(stopFailure!=null){reportPending(process);pause();}
        }
        if(!exited&&!(exited=waitNative(process,grace))){
            escalationAttempted=true; // even a zero-exit race after escalation is diagnostic, not clean discard
            try{process.destroy();}catch(RuntimeException|Error failure){recordFailure(failure);}
            if(!(exited=waitNative(process,term))){
                escalationAttempted=true;
                try{process.destroyForcibly();}catch(RuntimeException|Error failure){recordFailure(failure);}
                exited=waitNative(process,reap);
            }
        }
        // Force failure or OS delay is not permission to release an active child.
        // A natural JVM exit waits for this owner; explicit external VM/process
        // termination cannot be made an absolute guarantee by Java code.
        while(!exited){
            reportPending(process);
            exited=waitNative(process,30000);
            if(!exited&&stopFailure!=null)pause();
        }
        Throwable failed=stopFailure;
        if(failed==null)retired.complete(process);else retired.completeExceptionally(failed);
    }
    private void reportPending(Process process){
        long now=System.nanoTime();
        if(!pendingReported||now-lastPendingReport>=TimeUnit.SECONDS.toNanos(30)){
            pendingReported=true;lastPendingReport=now;
            System.err.println("Oleland owned child "+process.pid()+" exit unconfirmed; retirement pending");
        }
    }
    private static void pause(){
        try{Thread.sleep(100);}catch(InterruptedException ignored){/* retain owner */}
    }
    private Runnable gracefulAction(){
        if(!cancelled||graceful==null||gracefulDispatched)return null;
        gracefulDispatched=true;return graceful;
    }
    private void dispatch(Runnable action){
        if(action!=null)try{action.run();}
        catch(RuntimeException|Error failure){recordFailure(failure);}
        // The independently registered owner still enforces grace+force.
    }
    public void attachStop(Runnable action){
        Runnable pending;
        synchronized(this){
            if(graceful!=null||!hasRegisteredProcess())throw new IllegalStateException("No registered native process");
            graceful=Objects.requireNonNull(action);pending=gracefulAction();
        }
        dispatch(pending);
    }
    public boolean cancel(){
        Runnable pending;
        synchronized(this){
            if(cancelled)return false;
            cancelled=true;pending=gracefulAction();
        }
        dispatch(pending);
        return true;
    }
}
