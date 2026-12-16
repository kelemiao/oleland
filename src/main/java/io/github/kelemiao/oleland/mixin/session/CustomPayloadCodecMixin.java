package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.kelemiao.oleland.sandbox.Servux;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The game's one codec for custom payloads. It reads the channel's name and hands the rest to the
 * codec registered for that channel; where none is, the rest is thrown away and only the name kept.
 * Fabric API lets mods add codecs, and what another mod lays claim to is theirs.
 *
 * <p>Two things are seen to here for Servux's channel, see {@link Servux}. What the server says on it
 * is kept as it came, before any codec the game or another mod has for the channel is called: a
 * codec of an earlier generation would not know the newer one and would crash the connection (run
 * 1243, MiniHUD with a second-generation server). And a question for the real server is written as
 * the bytes it is, by no codec at all: the channel is Servux's, and a mod that has registered it would
 * be asked to write what it has never seen.
 */
@Mixin(targets = "net.minecraft.network.protocol.common.custom.CustomPacketPayload$1")
public abstract class CustomPayloadCodecMixin {
    @WrapMethod(method = "decode(Lnet/minecraft/network/FriendlyByteBuf;)Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;")
    private CustomPacketPayload oleland$keepWhatServuxSaid(FriendlyByteBuf buf, Operation<CustomPacketPayload> original) {
        int start = buf.readerIndex();
        var channel = buf.readIdentifier();
        if (Servux.CHANNEL.equals(channel)) {
            byte[] bytes = new byte[buf.readableBytes()];
            buf.readBytes(bytes);
            return new Servux.Answered(bytes, new DiscardedPayload(Servux.CHANNEL));
        }
        buf.readerIndex(start);
        return original.call(buf);
    }

    @Inject(method = "writeCap(Lnet/minecraft/network/FriendlyByteBuf;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload$Type;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V",
            at = @At("HEAD"), cancellable = true)
    private void oleland$writeServuxAsItIs(FriendlyByteBuf buf, CustomPacketPayload.Type<?> type, CustomPacketPayload payload,
                                            CallbackInfo ci) {
        if (payload instanceof Servux.Question question) {
            buf.writeIdentifier(Servux.CHANNEL);
            buf.writeBytes(question.bytes());
            Servux.written(question);
            ci.cancel();
        }
    }
}
