package io.github.kelemiao.oleland.mixin.gta;

import io.github.kelemiao.oleland.gta.GtaAnimation;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** GTA 动画播放期间鼠标不转镜头、不点击、不换物品栏。 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void oleland$noTurnDuringGta(double timeDelta, CallbackInfo ci) {
        if (GtaAnimation.running()) {
            ci.cancel();
        }
    }

    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void oleland$noButtonDuringGta(long window, MouseButtonInfo input, int action, CallbackInfo ci) {
        if (action != 0 && GtaAnimation.running()) {
            ci.cancel();
        }
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void oleland$noScrollDuringGta(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (GtaAnimation.running()) {
            ci.cancel();
        }
    }
}
