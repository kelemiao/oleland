package io.github.kelemiao.oleland.kernel;

import com.google.common.collect.MapMaker;

import java.lang.ref.WeakReference;
import java.util.concurrent.ConcurrentMap;

/**
 * Client connection identity across login, configuration, play and retirement.
 * Listeners may implement value equality or hold a strong reference to their connection.
 * Keep neither object alive. A queued listener still remembers its origin after disconnection.
 */
public final class ConnectionScope<C, L, S> {
    public static final class Binding<C> extends WeakReference<C> {
        private final boolean local;

        private Binding(C connection, boolean local) {
            super(connection);
            this.local = local;
        }

        public boolean local() { return local; }
    }

    private final ConcurrentMap<C, Boolean> locals = new MapMaker().weakKeys().makeMap();
    private final ConcurrentMap<L, Binding<C>> listeners = new MapMaker().weakKeys().makeMap();

    /** Mark before installing the first inbound protocol. Never unmark a retired wire. */
    public void markLocal(C connection) { locals.put(connection, Boolean.TRUE); }
    public boolean isLocal(C connection) { return connection != null && locals.containsKey(connection); }

    public void bind(L listener, C connection) {
        listeners.put(listener, new Binding<>(connection, isLocal(connection)));
    }

    public Binding<C> binding(L listener) { return listener == null ? null : listeners.get(listener); }

    public C owner(L listener) {
        var binding = binding(listener);
        return binding == null ? null : binding.get();
    }

    // One context per dispatch thread. Nested handlers unwind even if a mod throws.
    // Never store a session outside the synchronous callback that can reply on its behalf.
    private static final class Context<S> {
        int handling;
        int quiet;
        S reply;
    }

    private final ThreadLocal<Context<S>> context = ThreadLocal.withInitial(Context::new);

    public boolean handling() { return context.get().handling > 0; }
    public boolean quiet() { return context.get().quiet > 0; }
    public S replyingFor() { return context.get().reply; }

    public void handle(boolean configuring, Runnable action) {
        var frame = context.get();
        frame.handling++;
        if (configuring) frame.quiet++;
        try {
            action.run();
        } finally {
            if (configuring) frame.quiet--;
            frame.handling--;
        }
    }

    public void replyFor(S session, Runnable action) {
        var frame = context.get();
        S previous = frame.reply;
        frame.reply = session;
        try {
            action.run();
        } finally {
            frame.reply = previous;
        }
    }

    public enum Cleanup {
        KEEP, CLEAR_CONFIG, RESTORE_PLAY, CLEAR_AND_RESTORE
    }

    /** Null means an empty addon slot. A different configuration owns the entire handshake. */
    public static Cleanup cleanup(Object retiring, Object configuring, Object playing) {
        if (configuring != null && configuring != retiring) return Cleanup.KEEP;
        if (playing != null && playing != retiring) return configuring == null ? Cleanup.KEEP : Cleanup.CLEAR_CONFIG;
        return configuring == null ? Cleanup.RESTORE_PLAY : Cleanup.CLEAR_AND_RESTORE;
    }
}
