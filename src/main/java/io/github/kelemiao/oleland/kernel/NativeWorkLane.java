package io.github.kelemiao.oleland.kernel;

import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Authority to schedule native mutations for exactly one real server instance. This is not
 * a scheduler: Minecraft retains ownership of scheduling, ordering, ticks and game logic.
 * Upstream callbacks hold only an opaque token. Retirement drops queued payloads immediately;
 * a callback already started on the native thread is allowed to finish on its original host.
 */
public final class NativeWorkLane<H> {
    public record Stats(boolean attached,boolean retired,int pending,long started,long cancelled) {}
    private final BiConsumer<H,Runnable> schedule;
    private final Predicate<H> nativeThread;
    private final IdentityHashMap<Object,Runnable> pending=new IdentityHashMap<>();
    private H host;
    private boolean retired;
    private long started,cancelled;
    public NativeWorkLane(BiConsumer<H,Runnable> schedule,Predicate<H> nativeThread) {
        this.schedule=Objects.requireNonNull(schedule);this.nativeThread=Objects.requireNonNull(nativeThread);
    }
    public synchronized void bind(H actual) {
        if(host!=null || retired)throw new IllegalStateException("Native work host already bound or retired");
        host=Objects.requireNonNull(actual);
    }
    public boolean submit(H actual,Runnable body) {
        Objects.requireNonNull(body);
        Object token=new Object();
        synchronized(this){
            if(actual==null || retired || actual!=host)return false;
            pending.put(token,body);
        }
        try {schedule.accept(actual,()->run(token));}
        catch(RuntimeException|Error failure){
            synchronized(this){if(pending.remove(token)!=null)cancelled++;}
            throw failure;
        }
        return true;
    }
    private void run(Object token) {
        H expected;
        synchronized(this){if(!pending.containsKey(token))return;expected=host;}
        boolean nativeOwner;
        try {nativeOwner=nativeThread.test(expected);}
        catch(RuntimeException|Error failure){
            synchronized(this){if(pending.remove(token)!=null)cancelled++;}
            throw failure;
        }
        Runnable task;
        synchronized(this) {
            task=pending.remove(token);
            if(task==null)return; // revoked while checking, rejected, or already consumed
            if(host!=expected || !nativeOwner) {
                cancelled++;
                throw new IllegalStateException("Native work invoked outside its original server thread");
            }
            started++;
        }
        task.run();
    }
    public synchronized void retire() {
        if(retired)return;
        retired=true;host=null;cancelled+=pending.size();pending.clear();
    }
    public synchronized Stats stats(){return new Stats(host!=null,retired,pending.size(),started,cancelled);}
}