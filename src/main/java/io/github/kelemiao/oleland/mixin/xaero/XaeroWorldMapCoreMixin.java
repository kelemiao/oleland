package io.github.kelemiao.oleland.mixin.xaero;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps XAero's world-map session and map data on the real server while a sandbox is present. */
@Pseudo
@Mixin(targets = "xaero.map.core.XaeroWorldMapCore")
public abstract class XaeroWorldMapCoreMixin {
    @Inject(method = "onPlayNetHandler", at = @At("HEAD"), cancellable = true)
    private static void oleland$keepTheRealMapSession(ClientPacketListener listener, ClientboundLoginPacket packet,
                                                      CallbackInfo ci) {
        if (SandboxSession.isSandboxListener(listener)) {
            ci.cancel();
        }
    }

    @Inject(method = "onPlayNetHandlerCleanup", at = @At("HEAD"), cancellable = true)
    private static void oleland$keepTheRealMapOnClose(ClientPacketListener listener, CallbackInfo ci) {
        if (SandboxSession.isSandboxListener(listener)) {
            ci.cancel();
        }
    }

    @Inject(method = "chunkUpdateCallback", at = @At("HEAD"), cancellable = true)
    private static void oleland$keepTheRealMap(int chunkX, int chunkZ, CallbackInfo ci) {
        if (SandboxSession.isSandboxInCharge() || SandboxSession.isHandlingSandboxPacket()) {
            ci.cancel();
        }
    }
}
