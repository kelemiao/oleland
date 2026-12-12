package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.RemoteSession;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A disconnect of the real server must not clear the sandbox or replace its screen. It is recorded and
 * shown when the player returns to the real world.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientCommonListenerMixin implements SandboxSession.ConnectionOwner {
    @Shadow
    @Final
    protected Connection connection;

    @Shadow
    protected Screen createDisconnectScreen(DisconnectionDetails details) {
        throw new AssertionError("replaced by the shadow");
    }

    @Override
    public Connection oleland$connection() {
        return connection;
    }

    @Inject(method = "onDisconnect", at = @At("HEAD"), cancellable = true)
    private void oleland$remoteDisconnect(DisconnectionDetails details, CallbackInfo ci) {
        SandboxSession session = SandboxSession.current();
        if (session != null && session.ownsLocal(connection)) {
            // Vanilla would disconnect the client, and with it the real server. The player is taken back
            // to the real world instead, where the reason is told.
            session.sandboxDisconnected(details);
            ci.cancel();
            return;
        }
        if (SandboxSession.retired(connection)) {
            ci.cancel();
            return;
        }
        RemoteSession remote = SandboxSession.remote();
        if (remote != null && remote.owns(connection)) {
            remote.disconnect(connection, details, createDisconnectScreen(details));
            ci.cancel();
        }
    }

    @Inject(method = "handleTransfer", at = @At("HEAD"), cancellable = true)
    private void oleland$refuseTransfer(ClientboundTransferPacket packet, CallbackInfo ci) {
        RemoteSession remote = SandboxSession.remote();
        if (!Minecraft.getInstance().isSameThread() || remote == null || !remote.owns(connection)) {
            return;
        }
        // Following the transfer would replace the connection the real world belongs to. The player can
        // leave the sandbox and join the other server by hand.
        ci.cancel();
        SandboxSession.notifyLocal(Component.translatable("oleland.message.transfer_refused"));
    }
}
