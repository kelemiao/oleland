package io.github.kelemiao.oleland.kernel;

import java.util.Objects;

/**
 * Who may borrow an existing native screen. Identity, not entity id, dimension name or current
 * addon, defines the source generation. A replaced world is never a rollback destination.
 * A replacement player/controller within the same world is a partial match, not a new grant.
 */
public final class NativeDisplayDriver<L,W,P,M> {
    public enum Stage { WAITING, CAPTURING, ON_SCREEN, RESTORING, CLOSED }
    public enum Target { ORIGINAL, ORIGINAL_WORLD_ONLY, DIFFERENT_WORLD }
    private final L source; private final W world; private final P body; private final M controls;
    private volatile Stage stage=Stage.WAITING;
    public NativeDisplayDriver(L source,W world,P body,M controls) {
        this.source=Objects.requireNonNull(source);this.world=Objects.requireNonNull(world);
        this.body=Objects.requireNonNull(body);this.controls=Objects.requireNonNull(controls);
    }
    public Target target(L l,W w,P p,M m) {
        if(l!=source || w!=world) return Target.DIFFERENT_WORLD;
        return p==body && m==controls?Target.ORIGINAL:Target.ORIGINAL_WORLD_ONLY;
    }
    public Stage stage(){return stage;}
    public boolean visible(){var s=stage;return s==Stage.ON_SCREEN||s==Stage.RESTORING;}
    public void capture(L l,W w,P p,M m) {
        move(Stage.WAITING,Stage.CAPTURING,l,w,p,m);
    }
    public void publish(L l,W w,P p,M m) {
        move(Stage.CAPTURING,Stage.ON_SCREEN,l,w,p,m);
    }
    private synchronized void move(Stage from,Stage to,L l,W w,P p,M m) {
        if(stage!=from || target(l,w,p,m)!=Target.ORIGINAL)throw new IllegalStateException("Native display generation changed before "+to);
        stage=to;
    }
    public synchronized Target returning(L l,W w,P p,M m) {
        var t=target(l,w,p,m);
        if(stage!=Stage.ON_SCREEN)throw new IllegalStateException("No published native display");
        stage=t==Target.ORIGINAL?Stage.RESTORING:Stage.CLOSED;
        return t;
    }
    private boolean returnIssued;
    /** Per-return, client-thread-only authority. Closing the local transport is expected before
     * replay, so this lease lives across close(). Once observed, even a temporary ownership loss
     * is final. No mod callback runs under a state lock. */
    public static final class Restoration implements java.util.function.BooleanSupplier {
        private final java.util.function.Supplier<Target> lookup;
        private boolean revoked;
        private Restoration(java.util.function.Supplier<Target> lookup){this.lookup=Objects.requireNonNull(lookup);}
        public boolean getAsBoolean(){
            if(!revoked && lookup.get()!=Target.ORIGINAL)revoked=true;
            return !revoked;
        }
    }
    public synchronized Restoration restoration(java.util.function.Supplier<Target> lookup){
        if(stage!=Stage.RESTORING || returnIssued)throw new IllegalStateException("No unclaimed return");
        var result=new Restoration(lookup);returnIssued=true;return result;
    }
    public synchronized void close(){stage=Stage.CLOSED;}
}
