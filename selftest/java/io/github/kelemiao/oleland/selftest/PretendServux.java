package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.Servux;
import io.netty.buffer.Unpooled;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * The server of the iterations in which the real one tells in full: it answers for the test server,
 * which has no Servux, as Servux does. Its protocol was read off Servux's source, and it reads each
 * question the way Servux's server does, in the generation it speaks: a question not as that
 * generation has it is counted, and the test fails on it.
 *
 * <p>What it says comes to the client as what the real server sends comes: as bytes, read by the
 * game's own reading of a custom payload, and handed to the client's listener where every packet is
 * handed out. Only the socket is left out.
 */
final class PretendServux {
    private static final int SAYS_WHAT_IT_IS = 1;
    private static final int ASKED_WHAT_IT_IS = 2;
    private static final int ASKED_OF_A_BLOCK = 3;
    private static final int ASKED_OF_AN_ENTITY = 4;
    private static final int SAYS_OF_A_BLOCK = 5;
    private static final int SAYS_OF_AN_ENTITY = 6;
    /** An entity that was never on the screen: an answer about it is to be made nothing of. */
    private static final int NEVER_THERE = 1_000_000;

    private final int speaks;
    private final RegistryAccess registries;
    private final ClientPacketListener listener;
    /** What it says of an entity by id, and of a block entity by where it is; each answer in turn. */
    private final Map<Integer, List<CompoundTag>> ofEntities = new HashMap<>();
    private final Map<BlockPos, List<CompoundTag>> ofBlocks = new HashMap<>();
    private final Set<Integer> askedOf = new HashSet<>();
    private final Set<BlockPos> askedAt = new HashSet<>();
    private final Set<BlockPos> dropOnce = new HashSet<>();
    /** How many of the questions the client's connection has written are dealt with. */
    private int dealtWith;
    private int entitiesAsked;
    private int blocksAsked;
    private int malformed;
    private boolean saidWhatIsNotTheirs;
    /** How many questions were written when last looked, and how many ticks since one more was. */
    private int seenWritten;
    private int quietTicks;

    /**
     * @param speaks     the generation of the protocol, 1 or 2
     * @param registries the client's, as the game's reading of a payload is given
     * @param listener   the real server's listener, as every packet is handed to it
     */
    PretendServux(int speaks, RegistryAccess registries, ClientPacketListener listener) {
        this.speaks = speaks;
        this.registries = registries;
        this.listener = listener;
        dealtWith = Servux.written().size();
        seenWritten = Servux.questions();
    }

    void of(int entity, CompoundTag... said) {
        ofEntities.put(entity, List.of(said));
    }

    void of(BlockPos block, CompoundTag... said) {
        ofBlocks.put(block, List.of(said));
    }

    /** Drops the next question of this block entity, as a packet lost on the way would be. */
    void dropNextQuestion(BlockPos block) {
        dropOnce.add(block);
    }

    /** The server's answer to the question the client asks every server: that it tells in full, in its generation. */
    void saysWhatItIs() {
        CompoundTag what = new CompoundTag();
        what.putString("name", "entity_data");
        what.putString("id", "servux:entity_data");
        what.putInt("version", speaks);
        what.putString("servux", "pretend");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(SAYS_WHAT_IT_IS);
            buf.writeNbt(what);
            say(bytes(buf));
        } finally {
            buf.release();
        }
    }

    /**
     * Deals with every question the client's connection has written since the last time, as Servux's
     * server would: the question about the server itself is answered once, above; of an entity or a
     * block entity it is asked of it says what it has been given to say, and of any other nothing.
     */
    void answer() {
        List<byte[]> written = Servux.written();
        if (dealtWith > written.size()) {
            // More was written between two looks than the journal keeps.
            dealtWith = 0;
        }
        for (; dealtWith < written.size(); dealtWith++) {
            read(written.get(dealtWith));
        }
        if (!saidWhatIsNotTheirs && entitiesAsked > 0) {
            // What the sandbox is to make nothing of: said once the questions have begun.
            saidWhatIsNotTheirs = true;
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                // Cut short: it says its data is longer than it is.
                buf.writeVarInt(SAYS_OF_AN_ENTITY);
                buf.writeVarInt(NEVER_THERE);
                buf.writeInt(Integer.MAX_VALUE);
                buf.writeByte(0);
                say(bytes(buf));
            } finally {
                buf.release();
            }
        }
        int nowWritten = Servux.questions();
        if (nowWritten != seenWritten) {
            seenWritten = nowWritten;
            quietTicks = 0;
        } else {
            quietTicks++;
        }
    }

    /** As {@code ServuxEntitiesPacket.fromPacket} reads one, in the generation this speaks. */
    private void read(byte[] question) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(question));
        try {
            switch (buf.readVarInt()) {
                case ASKED_WHAT_IT_IS -> {
                    Tag said = buf.readNbt();
                    // The second generation takes the question only from a client that speaks at least its generation: one that says
                    // so speaks to the first as well.
                    if (!(said instanceof CompoundTag what) || what.getIntOr("version", -1) < 2) {
                        malformed++;
                    }
                }
                case ASKED_OF_A_BLOCK -> {
                    if (speaks == 1) {
                        // A number the first generation writes before what is asked of, and reads and drops.
                        buf.readVarInt();
                    }
                    BlockPos block = buf.readBlockPos();
                    blocksAsked++;
                    askedAt.add(block);
                    if (dropOnce.remove(block)) {
                        return;
                    }
                    List<CompoundTag> said = ofBlocks.get(block);
                    if (said != null) {
                        for (CompoundTag of : said) {
                            say(SAYS_OF_A_BLOCK, block, of);
                        }
                    }
                }
                case ASKED_OF_AN_ENTITY -> {
                    if (speaks == 1) {
                        buf.readVarInt();
                    }
                    int entity = buf.readVarInt();
                    entitiesAsked++;
                    askedOf.add(entity);
                    for (CompoundTag of : ofEntities.getOrDefault(entity, List.of())) {
                        say(SAYS_OF_AN_ENTITY, entity, of);
                    }
                }
                default -> malformed++;
            }
            if (buf.isReadable()) {
                // More in the question than the generation has.
                malformed++;
            }
        } catch (RuntimeException failure) {
            malformed++;
        } finally {
            buf.release();
        }
    }

    private void say(int type, Object about, CompoundTag of) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(type);
            if (about instanceof BlockPos block) {
                buf.writeBlockPos(block);
            } else {
                buf.writeVarInt((Integer) about);
            }
            if (speaks == 1) {
                // Written as the game writes NBT to a packet.
                buf.writeNbt(of);
            } else {
                // Folded first, and said how long the folded is.
                byte[] folded = fold(of);
                buf.writeInt(folded.length);
                buf.writeBytes(folded);
            }
            say(bytes(buf));
        } finally {
            buf.release();
        }
    }

    /** {@code DataByteBufUtils.toByteBuf}: a whole GZIP stream of NBT with an unnamed root. */
    private static byte[] fold(CompoundTag of) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes); DataOutputStream out = new DataOutputStream(gzip)) {
            NbtIo.writeUnnamedTag(of, out);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return bytes.toByteArray();
    }

    private static byte[] bytes(FriendlyByteBuf buf) {
        byte[] bytes = new byte[buf.readableBytes()];
        buf.readBytes(bytes);
        return bytes;
    }

    /** The answer on its channel, read by the game's own reading, and handed to the listener as every packet is. */
    private void say(byte[] answer) {
        FriendlyByteBuf frame = new FriendlyByteBuf(Unpooled.buffer());
        ClientboundCustomPayloadPacket packet;
        try {
            frame.writeIdentifier(Servux.CHANNEL);
            frame.writeBytes(answer);
            packet = ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.decode(new RegistryFriendlyByteBuf(frame, registries));
        } finally {
            frame.release();
        }
        SandboxSession.dispatch(listener, packet, () -> ((Packet) packet).handle(listener));
    }

    boolean askedOf(int entity) {
        return askedOf.contains(entity);
    }

    boolean askedAt(BlockPos block) {
        return askedAt.contains(block);
    }

    int entitiesAsked() {
        return entitiesAsked;
    }

    int blocksAsked() {
        return blocksAsked;
    }

    boolean droppedQuestion() {
        return blocksAsked > askedAt.size();
    }

    int malformed() {
        return malformed;
    }

    /** Ticks since the client's connection last wrote a question that is not dealt with here. */
    int quietTicks() {
        return quietTicks;
    }

}
