package io.github.kelemiao.oleland.sandbox;

import net.minecraft.client.Minecraft;
import java.util.concurrent.CompletableFuture;

/** Uses the actual production submit gate and actual running MinecraftServer, not a test executor. */
public final class NativeWorkProof {
    private final SandboxSession session;
    private final SandboxServer nativeHost;
    public final CompletableFuture<Boolean> result=new CompletableFuture<>();
    public NativeWorkProof(SandboxSession session) {
        this.session=session;this.nativeHost=session.server();
        if(!session.enqueueNative(nativeHost,()->{
            try {result.complete(nativeHost.isSameThread()&&!Minecraft.getInstance().isSameThread()
                    && nativeHost.sandboxLevel().getChunkSource().getGenerator()==nativeHost.generator());}
            catch(Throwable e){result.completeExceptionally(e);}
        }))throw new IllegalStateException("active work gate refused actual host");
    }
    public boolean rejectsAfterRetire() {
        var state=session.nativeWorkState();
        return state.retired() && state.pending()==0 && state.started()>0
                && !session.enqueueNative(nativeHost,()->{throw new AssertionError("retired host accepted stale work");});
    }
}