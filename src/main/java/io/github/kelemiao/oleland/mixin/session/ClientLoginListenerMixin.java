package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handles a connection that fails while logging in. Vanilla would put a disconnect screen over whatever
 * is on show, so a failing connection to the sandbox is dealt with by the session: the player goes on
 * in the real world and is told why the sandbox did not open.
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
            session.sandboxDisconnected(details);
            ci.cancel();
        } else if (SandboxSession.retired(connection)) {
            ci.cancel();
        }
    }
}
