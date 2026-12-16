package io.github.kelemiao.oleland.mixin.gta;

import io.github.kelemiao.oleland.gta.GtaAnimation;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** GTA 动画播放期间不接受键盘移动：镜头在天上时人站在原地不动。 */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends ClientInput {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void oleland$noMovementDuringGta(CallbackInfo ci) {
        if (GtaAnimation.running()) {
            this.keyPresses = Input.EMPTY;
            this.moveVector = Vec2.ZERO;
            ci.cancel();
        }
    }
}
