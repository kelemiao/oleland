package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.kelemiao.oleland.sandbox.Servux;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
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
 * is kept as it came, whatever codec the game or another mod would have made of it, and that is left
 * as it was for whoever else wants it. And a question for the real server is written as the bytes it
 * is, by no codec at all: the channel is Servux's, and a mod that has registered it would be asked to
 * write what it has never seen.
 */
@Mixin(targets = "net.minecraft.network.protocol.common.custom.CustomPacketPayload$1")
public abstract class CustomPayloadCodecMixin {
    @WrapMethod(method = "decode(Lnet/minecraft/network/FriendlyByteBuf;)Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;")
    private CustomPacketPayload oleland$keepWhatServuxSaid(FriendlyByteBuf buf, Operation<CustomPacketPayload> original) {
        int start = buf.readerIndex();
        CustomPacketPayload payload = original.call(buf);
        if (payload == null || !Servux.CHANNEL.equals(payload.type().id())) {
            return payload;
        }
        // The name of the channel is read once more, to find where what was said begins: it is over by
        // now, and the reading place is back where the game left it before anything more is done.
        int end = buf.readerIndex();
        buf.readerIndex(start);
        buf.readIdentifier();
        byte[] bytes = new byte[end - buf.readerIndex()];
        buf.readBytes(bytes);
        buf.readerIndex(end);
        return new Servux.Answered(bytes, payload);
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
