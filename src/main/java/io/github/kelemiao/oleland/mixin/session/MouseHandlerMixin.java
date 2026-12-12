package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.FrameHold;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While a picture is kept on the screen, turning the mouse must not turn the player: the picture would
 * not show it, and the view would jump aside when the picture is let go.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"), cancellable = true)
    private void oleland$noTurningWhileHeld(CallbackInfo ci) {
        if (FrameHold.holding()) {
            ci.cancel();
        }
    }
}
