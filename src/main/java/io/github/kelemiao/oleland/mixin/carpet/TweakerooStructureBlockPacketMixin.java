package io.github.kelemiao.oleland.mixin.carpet;

import io.github.kelemiao.oleland.sandbox.CarpetCompat;
import io.github.kelemiao.oleland.sandbox.TweakerooCompat;
import net.minecraft.network.protocol.game.ServerboundSetStructureBlockPacket;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Slice;

/**
 * Replacement for Tweakeroo's packet limit mixin, which ConditionalMixin disables whenever it
 * sees Carpet. Oleland's Carpet is embedded, so this keeps Tweakeroo's wider limit working.
 */
@Mixin(ServerboundSetStructureBlockPacket.class)
public abstract class TweakerooStructureBlockPacketMixin {
    @ModifyConstant(
            method = "<init>(Lnet/minecraft/network/FriendlyByteBuf;)V",
            slice = @Slice(
                    from = @At(
                            value = "FIELD",
                            opcode = Opcodes.PUTFIELD,
                            target = "Lnet/minecraft/network/protocol/game/ServerboundSetStructureBlockPacket;name:Ljava/lang/String;"
                    ),
                    to = @At(
                            value = "FIELD",
                            opcode = Opcodes.PUTFIELD,
                            target = "Lnet/minecraft/network/protocol/game/ServerboundSetStructureBlockPacket;mirror:Lnet/minecraft/world/level/block/Mirror;"
                    )
            ),
            constant = {@Constant(intValue = -48), @Constant(intValue = 48)},
            require = 0
    )
    private int oleland$tweakerooStructureBlockLimit(int original) {
        int limit = CarpetCompat.isPreparedCarpet() ? TweakerooCompat.structureBlockLimit() : -1;
        if (limit < 0) {
            return original;
        }
        return original == -48 ? -limit : limit;
    }
}
