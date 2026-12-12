package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A disconnect must not take the rest down with it. The client's world is the real one and the
 * sandbox's at the same time: whichever connection goes, the player is taken out of the sandbox first,
 * and a disconnect of the real server is shown when they are back.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientCommonListenerMixin implements SandboxSession.ConnectionOwner {
    @Shadow
    @Final
    protected Connection connection;

    @Shadow
    protected abstract Screen createDisconnectScreen(DisconnectionDetails details);

    @Override
    public Connection oleland$connection() {
        return connection;
    }

    @Inject(method = "onDisconnect", at = @At("HEAD"), cancellable = true)
    private void oleland$disconnectOnOurTerms(DisconnectionDetails details, CallbackInfo ci) {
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
        if (session != null && session.realListener().getConnection() == connection) {
            // The real server is gone while the sandbox is open. The sandbox stays usable; its screen
            // is kept for when the player leaves it, and the player is told now, where they are.
            session.remoteDisconnected(details, createDisconnectScreen(details));
            SandboxSession.notifyRemoteDisconnected(details);
            ci.cancel();
        }
    }
}
