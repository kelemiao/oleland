package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.protocol.configuration.ClientboundResetChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The configuration listener disconnects on its own, without going through the base class. It needs the
 * same treatment for a sandbox connection, and for one that Oleland closed earlier.
 */
@Mixin(ClientConfigurationPacketListenerImpl.class)
public abstract class ClientConfigurationListenerMixin {
    @Inject(method = "onDisconnect", at = @At("HEAD"), cancellable = true)
    private void oleland$sandboxDisconnect(DisconnectionDetails details, CallbackInfo ci) {
        Connection connection = ((SandboxSession.ConnectionOwner) this).oleland$connection();
        SandboxSession session = SandboxSession.current();
        if (session != null && session.ownsLocal(connection)) {
            session.sandboxDisconnected(details);
            ci.cancel();
        } else if (SandboxSession.retired(connection)) {
            ci.cancel();
        }
    }

    /** A reset of the chat by the real server does not clear the sandbox's chat. */
    @Inject(method = "handleResetChat", at = @At("HEAD"), cancellable = true)
    private void oleland$keepChat(ClientboundResetChatPacket packet, CallbackInfo ci) {
        if (SandboxSession.inWorldScope()) {
            ci.cancel();
        }
    }
}
