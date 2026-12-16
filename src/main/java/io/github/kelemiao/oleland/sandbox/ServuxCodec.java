package io.github.kelemiao.oleland.sandbox;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;

/**
 * The codec Fabric and NEB find for {@code servux:entity_data}. NEB encodes and decodes custom
 * payloads by asking Fabric's payload registry directly, so mixing into the vanilla custom-payload
 * codec alone could not protect it from MiniHUD's first-generation codec.
 */
final class ServuxCodec implements StreamCodec<RegistryFriendlyByteBuf, CustomPacketPayload> {
    private final StreamCodec<RegistryFriendlyByteBuf, ? extends CustomPacketPayload> original;
    private final boolean toServer;

    ServuxCodec(StreamCodec<RegistryFriendlyByteBuf, ? extends CustomPacketPayload> original,
                boolean toServer) {
        this.original = original;
        this.toServer = toServer;
    }

    @Override
    public CustomPacketPayload decode(RegistryFriendlyByteBuf from) {
        byte[] bytes = new byte[from.readableBytes()];
        from.readBytes(bytes);
        CustomPacketPayload theirs = decodeOriginal(bytes, from.registryAccess());
        if (toServer) {
            return theirs == null ? new Servux.Question(bytes, false) : theirs;
        }
        return new Servux.Answered(bytes, theirs == null ? new DiscardedPayload(Servux.CHANNEL) : theirs);
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void encode(RegistryFriendlyByteBuf to, CustomPacketPayload value) {
        if (toServer && value instanceof Servux.Question question) {
            to.writeBytes(question.bytes());
            Servux.written(question);
            return;
        }
        if (!toServer && value instanceof Servux.Answered answered) {
            to.writeBytes(answered.bytes());
            return;
        }
        if (original != null) {
            ((StreamCodec) original).encode(to, value);
            return;
        }
        throw new IllegalArgumentException("No Servux codec for " + value.getClass().getName());
    }

    /**
     * Gives the bytes to the codec of the mod that owns the channel only when that codec consumes
     * exactly one payload. A second-generation answer is not handed to MiniHUD's first-generation
     * decoder, which otherwise leaves bytes behind or fails the real connection.
     */
    CustomPacketPayload decodeOriginal(byte[] bytes, RegistryAccess registries) {
        if (original == null) {
            return null;
        }
        RegistryFriendlyByteBuf copy = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(bytes), registries);
        try {
            CustomPacketPayload payload = original.decode(copy);
            return copy.isReadable() ? null : payload;
        } catch (RuntimeException | LinkageError incompatibleGeneration) {
            return null;
        } finally {
            copy.release();
        }
    }
}
