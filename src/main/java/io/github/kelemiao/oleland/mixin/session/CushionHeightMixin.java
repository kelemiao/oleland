package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.ViaCushions;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class CushionHeightMixin {
    @Inject(method = "getPassengerRidingPosition", at = @At("HEAD"), cancellable = true)
    private void oleland$seatHeight(Entity passenger, CallbackInfoReturnable<Vec3> result) {
        if (!((Object) this instanceof FallingBlockEntity block) || !(passenger instanceof Player)) return;
        if (block.level().isClientSide() ? SandboxSession.isSandboxInCharge() && block.isNoGravity()
                && block.getBlockState().is(BlockTags.WOOL_CARPETS) : ViaCushions.seat(block))
            result.setReturnValue(block.position().add(0, .125, 0));
    }
}
