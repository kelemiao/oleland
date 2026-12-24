package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class ViaBlockStateMixin {
    @Inject(method = "getDrops", at = @At("RETURN"), cancellable = true)
    private void oleland$drops(LootParams.Builder params, CallbackInfoReturnable<List<ItemStack>> result) {
        if (!(params.getLevel().getServer() instanceof SandboxServer server)) return;
        var origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return;
        var drops = server.viaBlocks.drops(params.getLevel(), BlockPos.containing(origin),
                (BlockState) (Object) this, result.getReturnValue());
        if (drops != result.getReturnValue()) result.setReturnValue(drops);
    }

    @Inject(method = "getCloneItemStack", at = @At("RETURN"), cancellable = true)
    private void oleland$pick(LevelReader reader, BlockPos pos, boolean includeData, CallbackInfoReturnable<ItemStack> result) {
        if (reader instanceof Level level && level.getServer() instanceof SandboxServer server) {
            var item = server.viaBlocks.pick(level, pos, result.getReturnValue());
            if (item != result.getReturnValue()) result.setReturnValue(item);
        }
    }
}
