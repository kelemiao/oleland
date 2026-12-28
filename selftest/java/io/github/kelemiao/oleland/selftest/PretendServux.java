package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.Servux;
import io.netty.buffer.Unpooled;
import net.minecraft.client.multiplayer.ClientLevel;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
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

    private BlockPos directFixtureBlock;
    private int directReplies;
    private int directMatchedPending;
    int directMatchedPending() { return directMatchedPending; }
    void directFixtureReply(BlockPos block) { directFixtureBlock=block; }
    int directReplies() { return directReplies; }

    private final int speaks;
    private final RegistryAccess registries;
    private final ClientPacketListener listener;
    /** What it says of an entity by id, and of a block entity by where it is; each answer in turn. */
    private final Map<Integer, List<CompoundTag>> ofEntities = new HashMap<>();
    private final Map<BlockPos, List<CompoundTag>> ofBlocks = new HashMap<>();
    private final Set<Integer> askedOf = new HashSet<>();
    private final Set<BlockPos> askedAt = new HashSet<>();
    private final Set<BlockPos> dropOnce = new HashSet<>();
    /** Block entities asked of, in the order the questions came; each the first time only. */
    private final List<BlockPos> blocksAskedInOrder = new ArrayList<>();
    /** Block entities whose answer is kept back from their first question, and for how many ticks; and until which tick that is once asked. */
    private final Map<BlockPos, Integer> heldFor = new HashMap<>();
    private final Map<BlockPos, Integer> heldUntil = new HashMap<>();
    /** The questions kept back, each answered when its time is up whether it is asked again or not, see {@link #answer}. */
    private final Map<BlockPos, byte[]> heldBack = new HashMap<>();
    private final Map<BlockPos, Integer> firstAskedAtTick = new HashMap<>();
    private final Map<BlockPos, Integer> asksOfBlock = new HashMap<>();
    /** The screen, of which is asked what stands at a place nothing was given for, see {@link #answerWhatItFinds}. */
    private ClientLevel known;
    private final Map<BlockPos, Integer> answeredAtTick = new HashMap<>();
    /** How many questions in all the client's connection has written are dealt with. */
    private long dealtWith;
    /** Ticks since this was made: one a call of {@link #answer}. */
    private int ticks;
    private int entitiesAsked;
    private int blocksAsked;
    /** Questions dropped on purpose, see {@link #dropNextQuestion}. */
    private int dropped;
    private int malformed;
    private final Map<BlockPos, Integer> truncatedReplies = new HashMap<>();

    void truncateReplies(BlockPos block, int count) {
        truncatedReplies.put(block, count);
    }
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
        dealtWith = Servux.questions();
        seenWritten = Servux.questions();
    }

    void of(int entity, CompoundTag... said) {
        ofEntities.put(entity, List.of(said));
    }

    void of(BlockPos block, CompoundTag... said) {
        ofBlocks.put(block, List.of(said));
    }

    void sendLateReply(BlockPos block) {
        truncatedReplies.remove(block);
        answerOf(block);
    }

    /** Drops the next question of this block entity, as a packet lost on the way would be. */
    void dropNextQuestion(BlockPos block) {
        dropOnce.add(block);
    }

    /**
     * Keeps its answer to the questions of this block entity back for {@code ticks} ticks from the
     * first of them, as a server that takes its time would: asked again in the meantime, it answers
     * none the sooner, and when the time is up it answers without being asked again.
     */
    void hold(BlockPos block, int ticks) {
        heldFor.put(block, ticks);
    }

    void keepHeldThroughNextTick(BlockPos block) {
        heldUntil.computeIfPresent(block, (key, until) -> Math.max(until, ticks + 2));
    }

    /**
     * Of a block entity nothing was given for, says the least a server says of one that is there:
     * its kind, as the screen has it. A server with Servux answers of every block entity that is on
     * its side, and a world used by many scenarios has others standing about than this one's own.
     */
    void answerWhatItFinds(ClientLevel level) {
        known = level;
    }

    /** The smallest complete answer, of a block entity of this kind and nothing else in it. */
    private static CompoundTag blockTold(String id) {
        CompoundTag told = new CompoundTag();
        told.putString("id", id);
        return told;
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
        ticks++;
        // What was kept back is answered when its time is up, as a server that takes its time answers
        // by itself. It is not left to a new question: while the server says nothing the sandbox asks
        // nothing again, and an answer that waited for a third question never came.
        Iterator<Map.Entry<BlockPos, byte[]>> kept = heldBack.entrySet().iterator();
        while (kept.hasNext()) {
            Map.Entry<BlockPos, byte[]> entry = kept.next();
            if (ticks >= heldUntil.get(entry.getKey())) {
                kept.remove();
                heldUntil.remove(entry.getKey());
                answerOf(entry.getKey());
            }
        }
        // The journal keeps only the last so many questions: where each written one stands in all
        // that were written is counted from that, so that none is dealt with twice or skipped when
        // more than it keeps are written between two looks.
        Servux.Journal journal = Servux.journal();
        long firstKept = journal.firstKept();
        long lastKept = firstKept + journal.questions().size();
        for (long at = Math.max(dealtWith, firstKept); at < lastKept; at++) {
            read(journal.questions().get((int) (at - firstKept)));
        }
        dealtWith = Math.max(dealtWith, lastKept);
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

    /**
     * Says what it was given to say of the block entity, if anything, as a server does of one it has;
     * a question that is to be dropped on the way is not answered.
     */
    private void answerOf(BlockPos block) {
        if (truncatedReplies.getOrDefault(block, 0) > 0) {
            truncatedReplies.merge(block, -1, Integer::sum);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buf.writeVarInt(SAYS_OF_A_BLOCK);
                buf.writeBlockPos(block);
                buf.writeInt(16);
                say(bytes(buf));
            } finally {
                buf.release();
            }
            return;
        }
        if (dropOnce.remove(block)) {
            dropped++;
            return;
        }
        List<CompoundTag> said = ofBlocks.get(block);
        if (said == null && known != null) {
            // Of a block entity nothing was given for: what the screen has there is taken for
            // what the server has, its kind only, as a server answers of every block entity.
            BlockEntity there = known.getBlockEntity(block);
            if (there != null) {
                said = List.of(blockTold(String.valueOf(BlockEntityType.getKey(there.getType()))));
                ofBlocks.put(block, said);
            }
        }
        if (said != null) {
            answeredAtTick.put(block, ticks);
            for (CompoundTag of : said) {
                if (block.equals(directFixtureBlock)) {
                    if (IngressNativeChecks.sourceReply(listener, block, decode(answerBytes(SAYS_OF_A_BLOCK,block,of)).payload()))
                        directMatchedPending++;
                    directReplies++;
                } else say(SAYS_OF_A_BLOCK, block, of);
            }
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
                    asksOfBlock.merge(block, 1, Integer::sum);
                    if (askedAt.add(block)) {
                        blocksAskedInOrder.add(block);
                        firstAskedAtTick.put(block, ticks);
                    }
                    Integer until = heldUntil.get(block);
                    Integer forTicks = heldFor.remove(block);
                    if (until == null && forTicks != null) {
                        // The first question of it: from now the answer is kept back.
                        until = ticks + forTicks;
                        heldUntil.put(block, until);
                    }
                    if (until != null && ticks < until) {
                        // Kept back: answered when the time is up, see answer.
                        heldBack.put(block, question);
                        return;
                    }
                    answerOf(block);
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

    /** The exact normal fixture answer bytes, without delivering it or marking the real request answered. */
    Servux.Answered testAnswerOf(BlockPos block) {
        var tags = ofBlocks.get(block);
        if (tags == null || tags.isEmpty()) throw new IllegalStateException("Missing controlled fixture answer");
        return (Servux.Answered) decode(answerBytes(SAYS_OF_A_BLOCK, block, tags.getFirst())).payload();
    }

    private void say(int type, Object about, CompoundTag of) {
        say(answerBytes(type,about,of));
    }

    private byte[] answerBytes(int type, Object about, CompoundTag of) {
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
            return bytes(buf);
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
        var packet = decode(answer);
        SandboxSession.dispatch(listener, packet, () -> ((Packet) packet).handle(listener));
    }

    private ClientboundCustomPayloadPacket decode(byte[] answer) {
        FriendlyByteBuf frame = new FriendlyByteBuf(Unpooled.buffer());
        ClientboundCustomPayloadPacket packet;
        try {
            frame.writeIdentifier(Servux.CHANNEL);
            frame.writeBytes(answer);
            packet = ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.decode(new RegistryFriendlyByteBuf(frame, registries));
        } finally {
            frame.release();
        }
        return packet;
    }

    /** Block entities asked of, the first time each, in the order the questions came. */
    List<BlockPos> blocksAskedInOrder() {
        return List.copyOf(blocksAskedInOrder);
    }

    /** The block entities asked of that this has not answered: nothing was given for them to say. */
    List<BlockPos> neverAnswered() {
        List<BlockPos> never = new ArrayList<>();
        for (BlockPos block : blocksAskedInOrder) {
            if (!answeredAtTick.containsKey(block)) {
                never.add(block);
            }
        }
        return never;
    }

    /** The tick this answered of the block entity, in its own ticks, or {@code -1} if it has not. */
    int answeredAtTick(BlockPos block) {
        Integer at = answeredAtTick.get(block);
        return at == null ? -1 : at;
    }

    /** Ticks since this was made. */
    int ticks() {
        return ticks;
    }

    /** Whether the block entity's answer is still kept back. */
    boolean holding(BlockPos block) {
        Integer until = heldUntil.get(block);
        return until != null && ticks < until;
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

    /** Of how many different entities, and block entities, questions were read: asked again is not asked of another. */
    int entitiesAskedOnce() {
        return askedOf.size();
    }

    int blocksAskedOnce() {
        return askedAt.size();
    }

    /** The tick the first question of the block entity was read, in its own ticks, or {@code -1} if none was. */
    int firstAskedTick(BlockPos block) {
        Integer at = firstAskedAtTick.get(block);
        return at == null ? -1 : at;
    }

    /** How many questions of the block entity were read, asked again included. */
    int asksOf(BlockPos block) {
        return asksOfBlock.getOrDefault(block, 0);
    }

    /** Whether a question of a block entity was dropped on purpose, see {@link #dropNextQuestion}. */
    boolean droppedQuestion() {
        return dropped > 0;
    }

    int malformed() {
        return malformed;
    }

    /** Ticks since the client's connection last wrote a question that is not dealt with here. */
    int quietTicks() {
        return quietTicks;
    }

}
