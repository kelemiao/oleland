package io.github.kelemiao.oleland.kernel;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * One source generation and its single-use native transport. Enqueueing login and enqueueing HELLO
 * are separately authorized; no external transport callback runs under the state lock. Retirement
 * revokes routing immediately. A write that already started may finish, but physical close runs only
 * after its enqueue call returns, and no second message can start. Never wait for a Netty callback.
 */
public final class NativeConnectionDriver<C,L,W> {
    public enum Stage { NEW, OPENING, NEGOTIATING, INSTALLING, PLAY, READY, DRAINING, RETIRED }
    public record Link<C,L>(Stage stage, C wire, L play) {}
    private final C sourceWire;
    private final L sourcePlay;
    private final W world;
    private volatile Link<C,L> link = new Link<>(Stage.NEW,null,null);
    private boolean writing;
    private Consumer<C> finishClose;
    private C draining;

    public NativeConnectionDriver(C wire,L play,W world) {
        sourceWire=Objects.requireNonNull(wire); sourcePlay=Objects.requireNonNull(play);
        this.world=Objects.requireNonNull(world);
    }
    public boolean source(C wire,L listener,W world) {
        return sourceWire==wire && sourcePlay==listener && this.world==world;
    }
    public Link<C,L> snapshot() { return link; }
    public C wire() { return link.wire(); }
    public L play() { return link.play(); }
    public boolean ready() { return link.stage()==Stage.READY; }
    public boolean owns(C wire) { return wire!=null && wire==link.wire(); }

    /** Publication emits no native messages. A cancelled allocation is never reused. */
    public C prepare(Supplier<C> allocate,Consumer<C> mark,Consumer<C> abort) {
        synchronized(this) {
            if(link.stage()!=Stage.NEW) throw new IllegalStateException("Native link already used");
            link=new Link<>(Stage.OPENING,null,null);
        }
        C candidate=null;
        try {
            candidate=Objects.requireNonNull(allocate.get());
            if(candidate==sourceWire) throw new IllegalStateException("Source cannot be a disposable link");
            mark.accept(candidate);
            synchronized(this) {
                if(link.stage()!=Stage.OPENING) throw new IllegalStateException("Native link retired before login");
                link=new Link<>(Stage.NEGOTIATING,candidate,null);
            }
            return candidate;
        } catch(RuntimeException|Error failure) {
            retire(abort);
            if(candidate!=null && candidate!=sourceWire) {
                try { abort.accept(candidate); } catch(RuntimeException|Error closing) { failure.addSuppressed(closing); }
            }
            throw failure;
        }
    }
    public void open(Supplier<C> allocate,Consumer<C> mark,Consumer<C> handshake,Consumer<C> hello,Consumer<C> abort) {
        C nativeWire=prepare(allocate,mark,abort);
        try {
            if (write(nativeWire,handshake)) write(nativeWire,hello);
        } catch(RuntimeException|Error failure) {
            try { retire(abort); } catch(RuntimeException|Error closing) { failure.addSuppressed(closing); }
            throw failure;
        }
    }
    /**
     * Preserve the exact server-created endpoint across the dial and the authorized native
     * handshake. A vanilla Connection need not have populated its remote-address field yet.
     * Endpoint creation remains inside prepare(), so a retired link never allocates a listener.
     */
    public <A> void openAt(Supplier<A> listen, java.util.function.Function<A,C> connect,
                           Consumer<C> mark, java.util.function.BiConsumer<C,A> handshake,
                           Consumer<C> hello, Consumer<C> abort) {
        final class Dial implements Supplier<C> {
            A address;
            public C get() {
                address=Objects.requireNonNull(listen.get(), "native listen endpoint");
                return connect.apply(address);
            }
        }
        var dial=new Dial();
        open(dial,mark,wire -> handshake.accept(wire,dial.address),hello,abort);
    }
    /** Acquire the right to enqueue precisely one write. Even a synchronous reentrant retirement
     * cannot deadlock or close this channel under that write. */
    public boolean write(C wire, Consumer<C> enqueue) {
        synchronized(this) {
            if(wire==null || link.wire()!=wire || writing) return false;
            writing=true;
        }
        try { enqueue.accept(wire); }
        finally {
            Consumer<C> close=null;
            C disposable=null;
            synchronized(this) {
                writing=false;
                if(link.stage()==Stage.DRAINING) {
                    disposable=draining; close=finishClose; draining=null; finishClose=null;
                    link=new Link<>(Stage.RETIRED,null,null);
                }
            }
            if(close!=null) close.accept(disposable);
        }
        return true;
    }
    public boolean install(C wire,L next,Object actuallyInstalled,Consumer<W> bind) {
        Link<C,L> reservation;
        synchronized(this) {
            var old=link;
            if(wire==null || wire!=old.wire() || next==null || next!=actuallyInstalled) return false;
            if(old.stage()!=Stage.NEGOTIATING) return old.play()==next;
            link=reservation=new Link<>(Stage.INSTALLING,wire,null);
        }
        try { bind.accept(world); }
        catch(RuntimeException|Error failure) {
            synchronized(this){if(link==reservation)link=new Link<>(Stage.NEGOTIATING,wire,null);}
            throw failure;
        }
        synchronized(this) {
            if(link!=reservation)return false;
            link=new Link<>(Stage.PLAY,wire,next); return true;
        }
    }
    public synchronized boolean acceptLogin(C wire,L listener,Object installed) {
        Link<C,L> old=link;
        if(old.stage()!=Stage.PLAY || wire!=old.wire() || listener!=old.play() || installed!=listener) return false;
        link=new Link<>(Stage.READY,wire,listener);
        return true;
    }
    /** Returns the displaced identity for bookkeeping, not permission for the caller to close it.
     * This method, not the caller, performs the supplied close exactly once on the safe side
     * of any write in flight. Late callers neither replace nor repeat that action. */
    public C retire(Consumer<C> close) {
        Objects.requireNonNull(close);
        C old;
        synchronized(this) {
            if(link.stage()==Stage.DRAINING || link.stage()==Stage.RETIRED) return null;
            old=link.wire();
            if(writing && old!=null) {
                draining=old;finishClose=close;link=new Link<>(Stage.DRAINING,null,null);return old;
            }
            link=new Link<>(Stage.RETIRED,null,null);
        }
        if(old!=null) close.accept(old);
        return old;
    }
}
