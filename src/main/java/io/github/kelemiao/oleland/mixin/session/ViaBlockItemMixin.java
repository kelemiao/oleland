package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
abstract class ViaBlockItemMixin {
    @Inject(method = "placeBlock", at = @At("HEAD"), cancellable = true)
    private void oleland$merge(BlockPlaceContext context, BlockState state, CallbackInfoReturnable<Boolean> result) {
        if (context.getLevel().getServer() instanceof SandboxServer server
                && state.getBlock() instanceof SlabBlock
                && state.getValue(SlabBlock.TYPE) == SlabType.DOUBLE
                && !server.viaBlocks.canCombine(context.getLevel(), context.getClickedPos(), context.getItemInHand()))
            result.setReturnValue(false);
    }

    @Inject(method = "placeBlock", at = @At("RETURN"))
    private void oleland$placed(BlockPlaceContext context, BlockState state, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ() && context.getLevel().getServer() instanceof SandboxServer server)
            server.viaBlocks.placed(context.getLevel(), context.getClickedPos(), state, context.getItemInHand());
    }
}
