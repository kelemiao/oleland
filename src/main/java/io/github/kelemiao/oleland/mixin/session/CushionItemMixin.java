package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.ViaCushions;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
abstract class CushionItemMixin {
    @Inject(method = "useOn", at = @At("HEAD"), cancellable = true)
    private void oleland$place(UseOnContext context, CallbackInfoReturnable<InteractionResult> result) {
        var level = context.getLevel();
        if (level.isClientSide() ? !SandboxSession.isSandboxInCharge() : !(level.getServer() instanceof SandboxServer)) return;
        var color = ViaCushions.color(context.getItemInHand());
        if (color != null) result.setReturnValue(level.isClientSide() ? InteractionResult.SUCCESS : ViaCushions.place(context, color));
    }
}
