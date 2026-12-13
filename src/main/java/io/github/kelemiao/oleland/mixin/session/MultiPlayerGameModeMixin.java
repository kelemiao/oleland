package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The real server may go away while the sandbox is in charge, and the player may stay in the sandbox for
 * as long as they like: the disconnect is shown once they leave.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
    /**
     * Vanilla has the game mode finish a disconnect of the real server on every tick until it is done,
     * and done means the world gone with it. In the sandbox it is not done: the disconnect was seen the
     * first time and its screen kept for when the player is back, and every tick after that vanilla
     * would only say that it was seen twice. A player who was kicked and goes on building would have
     * that said twenty times a second.
     */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;handleDisconnection()V"))
    private void oleland$seenOnce(Connection connection, Operation<Void> original) {
        if (!SandboxSession.keepsTheRealServersDisconnect(connection)) {
            original.call(connection);
        }
    }
}
