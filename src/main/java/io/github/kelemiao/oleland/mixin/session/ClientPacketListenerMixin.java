package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the sandbox that its server has said where the player is. Until then the player of the sandbox
 * is nowhere in particular, and the picture of the real world must stay on the screen.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @Inject(method = "handleMovePlayer", at = @At("RETURN"))
    private void oleland$placed(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        SandboxSession session = SandboxSession.current();
        if (session != null && session.ownsLocal(((SandboxSession.ConnectionOwner) this).oleland$connection())) {
            session.placed();
        }
    }
}
