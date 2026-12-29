package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.TagsApart;
import net.minecraft.core.HolderSet;
import net.minecraft.tags.TagKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;

/**
 * How a tag's set is written into a packet, see {@code ByteBufCodecs.holderSet}: by the tag's name
 * whenever the set is a tag's. For a set that came out of a sandbox's loading that name may be one the
 * client has not got, see {@link TagsApart#asTheClientCanRead}.
 */
@Mixin(targets = "net.minecraft.network.codec.ByteBufCodecs$31")
public abstract class HolderSetPacketCodecMixin {
    @WrapOperation(method = "encode(Lnet/minecraft/network/RegistryFriendlyByteBuf;Lnet/minecraft/core/HolderSet;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/HolderSet;unwrapKey()Ljava/util/Optional;"))
    private Optional<TagKey<?>> oleland$noTagNameTheClientHasNotGot(HolderSet<?> set, Operation<Optional<TagKey<?>>> original,
            net.minecraft.network.RegistryFriendlyByteBuf buffer, HolderSet<?> nativeSet) {
        return TagsApart.asTheClientCanRead(buffer.registryAccess(), set, original.call(set));
    }
}
