package io.github.kelemiao.oleland.mixin.carpet;

import carpet.CarpetSettings;
import io.github.kelemiao.oleland.sandbox.CarpetCompat;
import io.github.kelemiao.oleland.sandbox.TweakerooCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.stream.Stream;

@Mixin(StructureBlockEntity.class)
public abstract class CarpetStructureBlockCompatMixin {
    @Redirect(
            method = "loadAdditional(Lnet/minecraft/world/level/storage/ValueInput;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;clamp(III)I")
    )
    private int oleland$structureBlockLimit(int value, int minimum, int maximum) {
        int tweakerooLimit = TweakerooCompat.structureBlockLimit();
        if (tweakerooLimit >= 0) {
            return Mth.clamp(value, minimum < 0 ? -tweakerooLimit : minimum, tweakerooLimit);
        }
        if (CarpetCompat.isPreparedCarpet() && CarpetCompat.isSandboxOperation()) {
            int limit = CarpetSettings.structureBlockLimit;
            return Mth.clamp(value, minimum < 0 ? -limit : minimum, limit);
        }
        return Mth.clamp(value, minimum, maximum);
    }

    @Inject(
            method = "getRelatedCorners(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)Ljava/util/stream/Stream;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void oleland$tweakerooRelatedCorners(
            BlockPos start, BlockPos end, CallbackInfoReturnable<Stream<BlockPos>> callback) {
        int limit = TweakerooCompat.structureBlockLimit();
        if (limit >= 0 && CarpetCompat.isPreparedCarpet()) {
            StructureBlockEntity self = (StructureBlockEntity) (Object) this;
            if (self.getLevel() != null) {
                callback.setReturnValue(TweakerooCompat.relatedCorners(self, limit));
            }
        }
    }

    @ModifyArg(
            method = "saveStructure(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/resources/Identifier;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Vec3i;ZLjava/lang/String;ZLjava/util/List;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;fillFromWorld(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Vec3i;ZLjava/util/List;)V"
            ),
            index = 4
    )
    private static List<Block> oleland$structureBlockIgnoredBlock(List<Block> blocks) {
        if (!CarpetCompat.isPreparedCarpet() || !CarpetCompat.isSandboxOperation()) {
            return blocks;
        }
        Block ignored = CarpetSettings.structureBlockIgnoredBlock;
        if (blocks.contains(ignored)) {
            return blocks;
        }
        return Stream.concat(blocks.stream(), Stream.of(ignored)).toList();
    }
}
