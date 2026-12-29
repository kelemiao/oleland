package io.github.kelemiao.oleland.kernel;

import java.util.function.Function;
import java.util.function.Predicate;

/**
 * One ingress decision from an immutable published ownership frame and exact native wire/listener
 * identities. Neither the screen's player nor whichever addon Fabric last published owns ingress.
 * Unknown ordinary native protocol traffic still follows vanilla; a known disposable wire never does.
 */
public final class InboundAuthority {
    private InboundAuthority() {}

    public enum Route { DROP, LOCAL_CONFIG, LOCAL_PLAY, REAL_SOURCE, NATIVE }

    public record Decision<S>(Route route, S owner) {
        public boolean local() { return route == Route.LOCAL_CONFIG || route == Route.LOCAL_PLAY; }
        public S source() { return route == Route.REAL_SOURCE ? owner : null; }
    }

    public static <S,L,C> Decision<S> choose(
            SessionPool.Snapshot<S> frame, L listener, C bound, boolean markedDisposable, boolean play,
            Function<S,C> localWire, Function<S,L> localPlay,
            Function<S,C> sourceWire, Function<S,L> sourcePlay, Predicate<S> eligible) {
        if (listener == null) return new Decision<>(Route.DROP, null);
        S active = frame.active(), warm = frame.warm();
        S a = active != null && bound != null && localWire.apply(active) == bound ? active : null;
        S w = warm != null && bound != null && localWire.apply(warm) == bound ? warm : null;
        if (a != null && w != null) return new Decision<>(Route.DROP, null);
        S local = a != null ? a : w;
        if (local != null) {
            if (!eligible.test(local)) return new Decision<>(Route.DROP, null);
            if (localPlay.apply(local) == listener) return new Decision<>(Route.LOCAL_PLAY, local);
            return play ? new Decision<>(Route.DROP, null) : new Decision<>(Route.LOCAL_CONFIG, local);
        }
        if (markedDisposable) return new Decision<>(Route.DROP, null);
        if (active != null && sourcePlay.apply(active) == listener)
            return bound != null && bound == sourceWire.apply(active)
                    ? new Decision<>(Route.REAL_SOURCE, active) : new Decision<>(Route.DROP, null);
        return new Decision<>(Route.NATIVE, null);
    }

    /** A verified outer native source may expose one exact thread-local decoding proxy. */
    public record Unwrap<L,C>(L source,C wire,L proxy) {
        public Unwrap {
            if (source==null || wire==null || proxy==null || source==proxy)
                throw new IllegalArgumentException("Exact outer source, wire and distinct decoder proxy required");
        }
    }

    /** Native decoders obtain this view only on the owning synchronous scope/thread.
     * Actual installation stays intact so a concurrent network read is still delivered
     * to the true listener. A native protocol replacement must never be hidden. */
    public static <L,C> L decoderView(L physical,C wire,Unwrap<L,C> unwrap) {
        return unwrap!=null&&unwrap.wire()==wire&&unwrap.source()==physical?unwrap.proxy():physical;
    }

    /** Never infer a source from the screen. Only the exact scoped decoder proxy on its own wire is equivalent. */
    public static <L,C> L installed(L current,C wire,Unwrap<L,C> unwrap) {
        return unwrap!=null && unwrap.wire()==wire && unwrap.proxy()==current ? unwrap.source() : current;
    }

    /** Actual addon, current protocol listener, installed binding and live transport must all agree. */
    public static <L,C,A> boolean addon(L listener, L current, C binding, C wire,
                                         A actual, A installed, boolean live) {
        return live && listener != null && listener == current && wire != null && wire == binding
                && actual != null && actual == installed;
    }

    /** Synchronous callback ownership; nested native callbacks restore the exact earlier authority. */
    public static final class Scope<E> {
        private final ThreadLocal<E> endpoint = new ThreadLocal<>();
        public E current() { return endpoint.get(); }
        public void run(E value, Runnable action) {
            if (value == null) throw new IllegalArgumentException("Missing ingress endpoint");
            E prior = endpoint.get();
            endpoint.set(value);
            try {
                action.run();
            } finally {
                if (prior == null) endpoint.remove();
                else endpoint.set(prior);
            }
        }
    }
}