package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.PayloadTypeRegistryImplAccessor;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.impl.networking.PayloadTypeRegistryImpl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;

/**
 * Servux's channel: the server tells in full of an entity or a block entity when it is asked, all of
 * what the game saves of one, and not the little of it the client is told as a matter of course.
 * Servux is a mod servers may have; one that has it answers a first question about itself, and one
 * that has it not says nothing, which a server without mods does without taking offence.
 *
 * <p>The protocol has two generations, and a server with either may be met. What they have in common
 * is the first question and the answer to it, which says which one it is: the first writes an answer's
 * NBT as the game writes NBT to a packet, the second folds it first and says how long the folded is.
 * An answer is told by what it looks like, and not by what the server said of itself.
 *
 * <p>Nothing of this is left to a codec of the game's or of Fabric API's. A payload no codec knows is
 * thrown away as it arrives, with its bytes, so the bytes are kept where the game would have thrown
 * them, see {@code CustomPayloadCodecMixin}; and a question is written as the bytes it is, for the
 * channel is Servux's and another mod may have laid claim to it.
 *
 * <p>Derived from no code of Servux's: its protocol was read off its source (LGPL-3.0) and is spoken
 * to here.
 */
public final class Servux {
    /** Where Servux is spoken of. */
    public static final Identifier CHANNEL = Identifier.fromNamespaceAndPath("servux", "entity_data");
    /** Whether the packet is a question of the sandbox's for the real server, on Servux's channel. */
    static boolean isAQuestion(Packet<?> packet) {
        return packet instanceof ServerboundCustomPayloadPacket custom && custom.payload() instanceof Question;
    }

    /** The server says what it is: its name, its channel and the version of the protocol it speaks. */
    private static final int SAYS_WHAT_IT_IS = 1;
    /** The client says what protocol it speaks, which is asked of it once a server: the server tells nothing, or tells what it is. */
    private static final int IS_ASKED_WHAT_IT_IS = 2;
    private static final int IS_ASKED_OF_A_BLOCK = 3;
    private static final int IS_ASKED_OF_AN_ENTITY = 4;
    private static final int SAYS_OF_A_BLOCK = 5;
    private static final int SAYS_OF_AN_ENTITY = 6;
    /** The latest generation of the protocol this speaks. A server is asked in it, and one of an earlier one takes the question all the same. */
    private static final int SPEAKS = 2;
    /** The first generation, which has a number before what is asked of that is read and dropped. */
    private static final int FIRST_GENERATION = 1;
    /** The most an answer may be as it comes, and the most it may come to once unfolded: a chest is some kilobytes, and a server that says more is not telling of a block. */
    static final int MOST_AN_ANSWER_IS = 1 << 20;
    private static final int MOST_IT_COMES_TO = 8 << 20;
    private static final int MOST_QUESTIONS_KEPT = 2048;
    /** How long after the client came to a server before it is asked whether it tells in full, then how long before it is asked again, and how long after the first time without an answer it is left for one that does not. */
    private static final long ASK_AFTER_NANOS = 1_000_000_000L;
    private static final long ASK_AGAIN_AFTER_NANOS = 2_000_000_000L;
    private static final long GIVE_UP_AFTER_NANOS = 6_000_000_000L;

    /** Whether the server the client is on tells in full. */
    public enum Telling {
        /** Not asked yet: the client has only just come, or is on no server. */
        NOT_ASKED,
        /** Asked, and nothing has come back. */
        WAITING,
        /** Asked twice, and nothing came: the server has no Servux, or does not let this player ask. */
        SAYS_NOTHING,
        /** It answered: its entities and block entities can be asked for in full. */
        TELLS
    }

    private static final AtomicReference<ClientPacketListener> askedOn = new AtomicReference<>();
    private static volatile ServuxCodec toServerCodec;
    private static volatile ServuxCodec toClientCodec;
    private static volatile Telling telling = Telling.NOT_ASKED;
    private static volatile int version;
    private static volatile long cameToNanos;
    private static volatile long askedAtNanos;
    private static volatile int asks;
    /** What the client's connection has written to the real server on this channel, the oldest first; what came closest to leaving the game. */
    private static final List<byte[]> written = new ArrayList<>();
    private static final AtomicInteger registrations = new AtomicInteger();
    private static final AtomicInteger questions = new AtomicInteger();

    private Servux() {
    }

    /** Whether the server tells in full, so that its entities and block entities can be asked for. */
    public static boolean tells() {
        return telling == Telling.TELLS;
    }

    /** The generation of the protocol the server speaks, as it said; {@code 0} while it has said nothing. */
    public static int version() {
        return version;
    }

    public static Telling telling() {
        return telling;
    }

    /**
     * Once per client tick: sees that the server is asked whether it tells in full, once for each
     * server the client comes to. A server that says nothing is asked again, and then left alone.
     */
    static void tick() {
        installCodecs();
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener listener = mc.getConnection();
        long now = System.nanoTime();
        if (listener != askedOn.get()) {
            // Another server, or the first: it is asked anew, once the world has had the first claim on the machine.
            askedOn.set(listener);
            telling = Telling.NOT_ASKED;
            version = 0;
            cameToNanos = now;
            asks = 0;
        }
        if (telling == Telling.NOT_ASKED) {
            if (listener != null && mc.player != null && now - cameToNanos >= ASK_AFTER_NANOS) {
                sayWhatItSpeaks(listener, now);
            }
        } else if (telling == Telling.WAITING) {
            if (asks == 1 && now - askedAtNanos >= ASK_AGAIN_AFTER_NANOS) {
                sayWhatItSpeaks(listener, now);
            } else if (now - askedAtNanos >= GIVE_UP_AFTER_NANOS) {
                telling = Telling.SAYS_NOTHING;
                OlelandClient.LOGGER.debug("The server says nothing on Servux's channel: its entities are taken as the screen has them");
            }
        }
    }

    /**
     * Installs Oleland's codec into Fabric's play registries after every mod has had its say. NEB
     * takes custom payload codecs straight from these maps, so the vanilla codec mixin alone leaves
     * NEB with MiniHUD's first-generation codec.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static synchronized void installCodecs() {
        if (toServerCodec != null && toClientCodec != null) {
            return;
        }
        if (toServerCodec == null) {
            toServerCodec = installCodec(PayloadTypeRegistryImpl.PLAY_C2S, true);
        }
        if (toClientCodec == null) {
            toClientCodec = installCodec(PayloadTypeRegistryImpl.PLAY_S2C, false);
            // Servux sends metadata directly but checks ServerPlayNetworking.canSend
            // before sending NBT. A codec by itself does not advertise a receiver.
            // Leave any handler already installed by MiniHUD or another mod intact.
            if (!ClientPlayNetworking.getGlobalReceivers().contains(CHANNEL)) {
                ClientPlayNetworking.registerGlobalReceiver(new CustomPacketPayload.Type<CustomPacketPayload>(CHANNEL),
                        (payload, context) -> {
                            if (payload instanceof Answered answer) {
                                hearFromFabric(answer);
                            }
                        });
            }
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ServuxCodec installCodec(PayloadTypeRegistryImpl<?> registry, boolean toServer) {
        Map<Identifier, CustomPacketPayload.TypeAndCodec<?, ?>> entries =
                ((PayloadTypeRegistryImplAccessor) registry).oleland$packetTypes();
        CustomPacketPayload.TypeAndCodec<?, ?> existing = entries.get(CHANNEL);
        if (existing != null && existing.codec() instanceof ServuxCodec current) {
            return current;
        }
        StreamCodec<RegistryFriendlyByteBuf, ? extends CustomPacketPayload> original =
                existing == null ? null : (StreamCodec) existing.codec();
        ServuxCodec replacement = new ServuxCodec(original, toServer);
        CustomPacketPayload.Type type = existing == null
                ? new CustomPacketPayload.Type<>(CHANNEL)
                : existing.type();
        entries.put(CHANNEL, new CustomPacketPayload.TypeAndCodec(type, replacement));
        OlelandClient.LOGGER.debug("Servux: installed the compatible codec in Fabric's {} registry",
                toServer ? "serverbound-payload" : "clientbound-payload");
        return replacement;
    }

    private static void sayWhatItSpeaks(ClientPacketListener listener, long now) {
        asks++;
        askedAtNanos = now;
        telling = Telling.WAITING;
        listener.send(new ServerboundCustomPayloadPacket(new Question(registration(), true)));
    }

    /**
     * Has the server asked again whether it tells in full, whatever it said before: the answer is
     * forgotten and the question put anew on the next tick. For the self-test, which answers for the
     * server, so that a server that tells and one that does not are both seen.
     */
    public static void askAgain() {
        telling = Telling.NOT_ASKED;
        asks = 0;
        cameToNanos = System.nanoTime() - ASK_AFTER_NANOS;
        version = 0;
    }

    /** The question about the server itself, as its protocol has it in every generation. */
    static byte[] registration() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(IS_ASKED_WHAT_IT_IS);
            CompoundTag said = new CompoundTag();
            said.putInt("version", SPEAKS);
            buf.writeNbt(said);
            return bytesOf(buf);
        } finally {
            buf.release();
        }
    }

    /** The question for all there is of the entity with this id, in the words of the protocol's {@code version}. */
    public static byte[] ofAnEntity(int id, int version) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(IS_ASKED_OF_AN_ENTITY);
            if (version <= FIRST_GENERATION) {
                buf.writeVarInt(-1);
            }
            buf.writeVarInt(id);
            return bytesOf(buf);
        } finally {
            buf.release();
        }
    }

    /** The same for all there is of the block entity at {@code pos}. */
    public static byte[] ofABlock(BlockPos pos, int version) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(IS_ASKED_OF_A_BLOCK);
            if (version <= FIRST_GENERATION) {
                buf.writeVarInt(-1);
            }
            buf.writeBlockPos(pos);
            return bytesOf(buf);
        } finally {
            buf.release();
        }
    }

    /** The bytes a buffer holds, read out of it. */
    private static byte[] bytesOf(FriendlyByteBuf buf) {
        byte[] bytes = new byte[buf.readableBytes()];
        buf.readBytes(bytes);
        return bytes;
    }

    /**
     * One answer as it came, read. Of a generation the bytes themselves say which.
     *
     * @return {@code null} for a type of packet that is no answer, here at least
     * @throws IOException when it is not an answer as this reads them: cut short, too large, or not NBT where NBT should be
     */
    public static Answer read(byte[] bytes) throws IOException {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            int type = buf.readVarInt();
            switch (type) {
                case SAYS_WHAT_IT_IS:
                    return new Answer(-1, null, nbtOf(buf.readNbt(NbtAccounter.create(MOST_IT_COMES_TO))));
                case SAYS_OF_A_BLOCK:
                    return new Answer(-1, buf.readBlockPos(), data(buf));
                case SAYS_OF_AN_ENTITY:
                    return new Answer(buf.readVarInt(), null, data(buf));
                default:
                    return null;
            }
        } finally {
            buf.release();
        }
    }

    /** The data of an answer, in whichever generation it is: NBT as a compound, or {@code null} where the server had nothing to say. */
    private static CompoundTag data(FriendlyByteBuf buf) throws IOException {
        if (buf.isReadable() && buf.getByte(buf.readerIndex()) == Tag.TAG_COMPOUND) {
            // As the game writes NBT to a packet: the first generation. The second begins with how long the folded is, which is
            // a small number and begins with zeroes.
            return nbtOf(buf.readNbt(NbtAccounter.create(MOST_IT_COMES_TO)));
        }
        int foldedIs = buf.readInt();
        if (foldedIs < 0 || foldedIs > buf.readableBytes()) {
            throw new IOException("an answer says its data is " + foldedIs + " bytes long and has " + buf.readableBytes());
        }
        byte[] folded = new byte[foldedIs];
        buf.readBytes(folded);
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(folded)))) {
            byte[] plain = unfold(in);
            // An unnamed root, as the game writes a level: a type, a name, and what is of the type. Nothing at all is of the
            // type at the end of a list, and is what Servux writes for a block that has no block entity.
            Tag tag = plain.length == 0 ? null
                    : NbtIo.readUnnamedTag(new DataInputStream(new ByteArrayInputStream(plain)), NbtAccounter.create(MOST_IT_COMES_TO));
            return nbtOf(tag);
        }
    }

    private static CompoundTag nbtOf(Tag tag) throws IOException {
        if (tag == null) {
            return null;
        }
        if (!(tag instanceof CompoundTag compound)) {
            throw new IOException("a " + tag.getType().getName() + " where a compound was to be");
        }
        return compound;
    }

    /** All an unfolded answer comes to, and no more than it may. */
    private static byte[] unfold(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] part = new byte[8192];
        int all = 0;
        for (int read = in.read(part); read != -1; read = in.read(part)) {
            all += read;
            if (all > MOST_IT_COMES_TO) {
                throw new IOException("an answer comes to more than " + MOST_IT_COMES_TO + " bytes");
            }
            out.write(part, 0, read);
        }
        return out.toByteArray();
    }

    /** What one answer is of, and all it says of it as the game saves one. */
    public record Answer(int entityId, BlockPos block, CompoundTag tag) {
        /** The server says what it is. */
        public boolean saysWhatItIs() {
            return entityId < 0 && block == null;
        }

        public boolean isOfAnEntity() {
            return entityId >= 0;
        }

        public boolean isOfABlock() {
            return block != null;
        }
    }

    /**
     * Whether an answer that came to {@code listener} is dealt with here, and is not to be handed to
     * the client. So it is when a sandbox is being entered or is on, for then it is the answer to a
     * question of the sandbox's, and whatever it says is as of the key; so it is when the server says
     * what it is, which was asked of it here; and so it is when nobody else has a use for it.
     */
    static boolean hear(PacketListener listener, Answered answered) {
        SandboxSession session = SandboxSession.current();
        if (session != null && listener == session.realListener()) {
            return session.hearServux(answered);
        }
        boolean dealtWith = false;
        try {
            Answer answer = read(answered.bytes());
            dealtWith = answer != null && answer.saysWhatItIs() && learn(answer.tag());
        } catch (IOException | RuntimeException failure) {
            OlelandClient.LOGGER.warn("What came on Servux's channel is not an answer as this reads them", failure);
        }
        // When another mod owns the channel and decoded this payload, it must still receive it.
        // Only a payload nobody claimed is ours alone to consume.
        return answered.theirs() instanceof DiscardedPayload;
    }

    /**
     * The same for an answer that Fabric API hands straight to the channel's handlers: NEB takes its
     * inner packets apart beside Oleland's packet route, so the answer never comes through
     * {@link SandboxSession#dispatch}. Without this, a second-generation answer wrapped for MiniHUD's
     * first-generation handler would be cast to the handler's payload type on the client thread.
     */
    public static boolean hearFromFabric(Answered answered) {
        SandboxSession session = SandboxSession.current();
        if (session != null) {
            return session.hearServux(answered);
        }
        try {
            Answer answer = read(answered.bytes());
            if (answer != null && answer.saysWhatItIs()) {
                learn(answer.tag());
            }
        } catch (IOException | RuntimeException failure) {
            OlelandClient.LOGGER.warn("What came on Servux's channel is not an answer as this reads them", failure);
        }
        return answered.theirs() instanceof DiscardedPayload;
    }

    /** What the mod that already owned the channel can decode from these bytes, if anything. */
    public static CustomPacketPayload theirsFor(byte[] bytes, FriendlyByteBuf source) {
        if (!(source instanceof RegistryFriendlyByteBuf registry) || toClientCodec == null) {
            return new DiscardedPayload(CHANNEL);
        }
        CustomPacketPayload theirs = toClientCodec.decodeOriginal(bytes, registry.registryAccess());
        return theirs == null ? new DiscardedPayload(CHANNEL) : theirs;
    }

    /** The server has said what it is: from now its entities and block entities are asked for in full. */
    static boolean learn(CompoundTag whatItIs) {
        if (telling != Telling.TELLS) {
            telling = Telling.TELLS;
            version = whatItIs == null ? SPEAKS : whatItIs.getIntOr("version", FIRST_GENERATION);
            OlelandClient.LOGGER.info("The server tells in full through Servux, in the words of protocol {}", version);
        }
        return true;
    }

    /**
     * A question on its way to the real server: Servux's words, written as they are.
     *
     * @param ofTheServer whether it is the question about the server itself, and so not of any one entity
     */
    public record Question(byte[] bytes, boolean ofTheServer) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<Question> TYPE = new CustomPacketPayload.Type<>(CHANNEL);

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * An answer as it came, in bytes, with what the game, or a mod that laid claim to the channel,
     * made of it on the way in: that is for whoever else has a use for it, see {@link #hear}.
     */
    public record Answered(byte[] bytes, CustomPacketPayload theirs) implements CustomPacketPayload {
        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return theirs.type();
        }
    }

    /** The game's connection has written a question out, as a frame on its way to the server. */
    public static void written(Question question) {
        synchronized (written) {
            // Counted as it is put in the journal, under one lock: the count and the journal agree
            // with each other for whoever reads both, see {@link #journal}.
            if (question.ofTheServer()) {
                registrations.incrementAndGet();
            } else {
                questions.incrementAndGet();
            }
            written.add(question.bytes());
            while (written.size() > MOST_QUESTIONS_KEPT) {
                written.remove(0);
            }
        }
    }

    /** How many times the server has been asked whether it tells in full. */
    public static int registrations() {
        return registrations.get();
    }

    /** How many entities and block entities have been asked of in full. */
    public static int questions() {
        return questions.get();
    }

    /**
     * The journal as it stands: the questions the connection has written that it still keeps, the
     * oldest first, and by which number the first of them was written, questions being numbered from
     * zero as they are written.
     */
    public record Journal(long firstKept, List<byte[]> questions) {
    }

    public static Journal journal() {
        synchronized (written) {
            return new Journal(questions.get() - written.size(), new ArrayList<>(written));
        }
    }

    /** What the client's connection has written on the channel, the oldest first; a copy. */
    public static List<byte[]> written() {
        return journal().questions();
    }
}
