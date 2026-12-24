package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.ViaCushions;
import io.github.kelemiao.oleland.sandbox.ViaEntities;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FallingBlockEntity.class)
abstract class CushionEntityMixin implements ViaCushions.Seat {
    @Shadow private BlockState blockState;
    @Unique private ItemStack oleland$cushion = ItemStack.EMPTY;

    public void oleland$setup(ItemStack item, BlockState carpet) {
        oleland$cushion = item;
        blockState = carpet;
    }

    public ItemStack oleland$item() {
        return oleland$cushion;
    }

    @Inject(method = "getBlockState", at = @At("RETURN"), cancellable = true)
    private void oleland$display(CallbackInfoReturnable<BlockState> result) {
        var block = (FallingBlockEntity) (Object) this;
        if (!block.isNoGravity() || !(block.level() instanceof ClientLevel level)
                || !SandboxSession.isSandboxInCharge()) return;
        var color = ViaEntities.color(level, block.getId());
        if (color != null) result.setReturnValue(ViaCushions.carpet(color));
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void oleland$stay(CallbackInfo ci) {
        if (oleland$cushion.isEmpty()) return;
        var block = (FallingBlockEntity) (Object) this;
        if (!ViaCushions.seat(block)) return;
        ViaCushions.tick(block);
        ci.cancel();
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void oleland$save(ValueOutput out, CallbackInfo ci) {
        if (!oleland$cushion.isEmpty()) out.store("oleland:seat", ItemStack.CODEC, oleland$cushion);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void oleland$load(ValueInput in, CallbackInfo ci) {
        if (((FallingBlockEntity) (Object) this).level().getServer() instanceof SandboxServer)
            oleland$cushion = in.read("oleland:seat", ItemStack.CODEC).orElse(ItemStack.EMPTY);
    }
}
