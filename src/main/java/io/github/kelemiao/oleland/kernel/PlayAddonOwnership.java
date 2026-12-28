package io.github.kelemiao.oleland.kernel;

import java.util.function.Function;

/** Play payloads must have an explicit connection owner. The choice
 * does not execute Fabric or Minecraft code. A known owner with an
 * unavailable addon must never fall back into somebody else's slot. */
public final class PlayAddonOwnership {
    public record Endpoint<L>(L listener,boolean current) {}
    public record Choice<A>(boolean authoritative,A addon) {}
    private PlayAddonOwnership(){}

    public static <L,A> Choice<A> choose(
            boolean scopedReply,Endpoint<L> reply,
            boolean activeSandbox,Endpoint<L> sandbox,
            Endpoint<L> nativeSource,boolean nativeDefaultIsDisposable,
            Function<L,A> nativeAddon){
        if(scopedReply)return owned(reply,nativeAddon);
        if(activeSandbox)return owned(sandbox,nativeAddon);
        if(nativeSource!=null&&nativeSource.current())return owned(nativeSource,nativeAddon);
        // During ordinary native login, Fabric may own the default slot.
        // A marked disposable warm/retired play connection is never that owner.
        return new Choice<>(nativeDefaultIsDisposable,null);
    }
    private static <L,A> Choice<A> owned(Endpoint<L> endpoint,Function<L,A> addon){
        return new Choice<>(true,endpoint==null||!endpoint.current()||endpoint.listener()==null
                ?null:addon.apply(endpoint.listener()));
    }
}
