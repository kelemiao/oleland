package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.ViaCushions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
abstract class CushionPlayerMixin {
    @Inject(method = "interactOn", at = @At("HEAD"), cancellable = true)
    private void oleland$sit(Entity target, InteractionHand hand, CallbackInfoReturnable<InteractionResult> result) {
        if (!ViaCushions.seat(target)) return;
        Player player = (Player) (Object) this;
        if (player.isSpectator() || player.isSecondaryUseActive() || target.isVehicle()) return;
        result.setReturnValue(player.startRiding(target, true, true) ? InteractionResult.SUCCESS : InteractionResult.FAIL);
    }

    @Inject(method = "attack", at = @At("HEAD"), cancellable = true)
    private void oleland$remove(Entity target, CallbackInfo ci) {
        if (!ViaCushions.seat(target)) return;
        Player player = (Player) (Object) this;
        ci.cancel();
        if (!player.mayBuild() || player.isSpectator() || target.isRemoved()) return;
        if (!player.isCreative()) target.spawnAtLocation((ServerLevel) target.level(), ((ViaCushions.Seat) target).oleland$item().copy());
        target.discard();
    }
}
