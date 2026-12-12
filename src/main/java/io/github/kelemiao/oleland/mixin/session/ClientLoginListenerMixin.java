package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.RemoteSession;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handles a connection that fails while logging in. Vanilla would put a disconnect screen over whatever
 * is on show, so a failing connection to the sandbox or to the real server is dealt with by the session.
 */
@Mixin(ClientHandshakePacketListenerImpl.class)
public abstract class ClientLoginListenerMixin {
    @Shadow
    @Final
    private Connection connection;

    @Inject(method = "onDisconnect", at = @At("HEAD"), cancellable = true)
    private void oleland$loginFailed(DisconnectionDetails details, CallbackInfo ci) {
        SandboxSession session = SandboxSession.current();
        if (session != null && session.ownsLocal(connection)) {
            // The sandbox could not be entered. Vanilla would put a disconnect screen over a world that
            // does not exist; the player is taken back to the real world and told why.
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
            remote.disconnect(connection, details,
                    new DisconnectedScreen(new TitleScreen(), Component.translatable("connect.failed"), details));
            ci.cancel();
        }
    }
}
