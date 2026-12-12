package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.WrapWithCondition;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * When the last player leaves an integrated server, vanilla stops it. The sandbox server must only stop
 * when Oleland closes the sandbox: if its connection drops by accident, the world and its edits are kept.
 */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class ServerDisconnectMixin {
    @WrapWithCondition(method = "onDisconnect", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;halt(Z)V"))
    private boolean oleland$keepSandbox(MinecraftServer server, boolean wait) {
        SandboxSession session = SandboxSession.current();
        return !(server instanceof SandboxServer) || session == null || session.server() != server || session.isReturning();
    }
}
