package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.kernel.IntegratedInputs;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.ChunkReadiness;
import io.github.kelemiao.oleland.kernel.InputEvidence;
import io.github.kelemiao.oleland.kernel.InputEvidence.Outcome;
import io.github.kelemiao.oleland.mixin.session.LevelChunkAccessor;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import io.netty.buffer.Unpooled;
import net.minecraft.advancements.criterion.NbtPredicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.TagValueInput;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the real server says in full, through Servux, of the entities and block entities the sandbox
 * was given. It is asked as the sandbox is entered, and what it answers is given to the sandbox's
 * server from then on, as it comes.
 *
 * <p><b>Asking</b> goes in the order of how far a chunk is from the player, nearest first, and as
 * fast as the real server answers: what is near goes out at once, up to {@link #WINDOW} questions
 * on their way at a time and {@link #MOST_IN_A_TICK} per
 * tick. A window of so many keeps a slow server from being sent more than it answers in a moment;
 * its answers coming back slowly is what lets the next questions go. After a command teleport the
 * nearest chunks are the ones round the target, see {@link #retarget}, and room in the window is
 * always kept for them.
 *
 * <p><b>Asking again.</b> A question is asked again when the server has answered anything since it
 * was sent, and not it, for half a second; and when it has had {@link #ANSWER_WAIT_NANOS} of the
 * server's answering, or longer while many are on their way and the server is answering them
 * slowly, see {@link #answerWait}. While the server says nothing it is not asked again: a stall
 * does not get everything asked twice, and does not get any chunk let go on what the screen had.
 * It is given up on after {@link #MOST_TRIES} asks: the server of the second generation answers
 * nothing of a block entity it has not, and a chunk is not to wait for that for ever. A server
 * that answers nothing at all, or that stops answering for {@link #SILENCE_NANOS}, is not asked
 * any more, see {@link #giveUpAsUnheard}.
 *
 * <p><b>Nothing simulates in a chunk before it is told in full.</b> A chunk is told in full once it
 * has been looked through for block entities and every answer of it has been given to the sandbox.
 * Until a chunk and its eight neighbours are, the sandbox's server holds everything it would run
 * there, see {@link #toldAround}: block entities do not tick, scheduled ticks wait in their
 * queues, block events and random ticks wait, as in a chunk out of simulation range. A hopper,
 * dropper or comparator therefore never runs on a container that is empty only because its
 * contents are still on their way. The terrain itself is shown as soon as it comes, and entering is
 * not waited for.
 *
 * <p>A mirror of an entity is made from what the client was told, as before, and is set right when
 * the answer comes: the game's own way of giving an entity what is saved of it is used, the way of
 * {@code /data merge entity}, with what was said laid over what the entity is now. What the sandbox
 * has truer than the answer is left as it is, see {@link #KEPT_APART}; the answer is as of the key,
 * and the sandbox has gone on since.
 *
 * <p>An answer may come before the sandbox's server has made the entity it is said of, or while it has
 * made it and the level does not find it by its id yet, which it does only once the chunk it is in is
 * tracked: it waits for it, see {@link #giveWhatWaits}.
 *
 * <p>Asking is the client's thread's work and goes on while the player plays; reading an answer and
 * giving it is the sandbox server's thread's work, and costs the screen nothing.
 */
final class ToldInFull {
    // Reserve capacity for normal play traffic in large bases.
    private static final int WINDOW = 256;
    private static final int NEAR_RESERVE = 64;
    private static final int MOST_IN_A_TICK = 64;
    private long lastSendNanos;
    /** Every fourth question is one of an entity while any are left: the block entities of the machines round the player are not to wait for a crowd. */
    private static final int BLOCKS_TO_AN_ENTITY = 3;
    /** How long the screen's chunks may be looked through for block entities in a tick, and how long when there is nothing left to send. */
    private static final long LOOKING_NANOS_A_TICK = 2_000_000L;
    private static final long LOOKING_ON_NANOS_A_TICK = 8_000_000L;
    private static final long LOOKING_AT_THE_KEY_NANOS = 6_000_000L;
    /** How many answers the sandbox server's thread handles before it gives the rest of its tick back. */
    private static final int ANSWERS_A_TURN = 1024;
    private static final long ANSWERS_TIME_A_TICK_NANOS = 10_000_000L;
    /** The client stops sending questions when this many answers are already waiting for the server's thread. */
    private static final int MOST_ANSWERS_WAITING = 2048;
    /** How many answers may wait at most for what they were said of: a server that answers and answers of what never comes is not to fill the memory. */
    private static final int MOST_KEPT_WAITING = 4096;
    /**
     * How long an answer is waited for before its question is asked again, and how often a question
     * is asked at most. Shorter is the wait for one that the server has passed over: it answered
     * something since that question went out, and a server that answers in its order does that only
     * for one it means to answer never. So a question the server answers never costs its chunk a
     * second and a half, three asks of half a second.
     */
    private static final long ANSWER_WAIT_NANOS = 1_500_000_000L;
    private static final long PASSED_OVER_NANOS = 500_000_000L;
    private static final int MOST_TRIES = 3;
    /** When nothing has been answered for this long while questions are on their way, the server is taken to have stopped answering. */
    private static final long SILENCE_NANOS = 10_000_000_000L;
    /** Below this many questions on their way the wait is not stretched, whatever the server's pace: little is asked, and nothing is to wait long. */
    private static final int FEW_ON_THE_WAY = 64;
    /** What an answer says it is an answer of, in the first byte: a block entity, or an entity. */
    private static final int SAYS_OF_A_BLOCK = 5;
    private static final int SAYS_OF_AN_ENTITY = 6;
    /**
     * What an answer says that the sandbox has truer. Where an entity is and how it is on its way was
     * taken off the screen as the sandbox took over, and has gone on from there; what it rides and what
     * holds its leash were set then; how whole it is was told in its synced data and may have changed in
     * the sandbox since, and so may how long it has been hurt; what it wears and holds was taken off the
     * screen too; and a lit fuse is counted by the screen along with the server, so to count it from the
     * answer would set it back to the key. Its kind is read and then left out: the entity is of its kind
     * already, and of another's the answer is not its.
     */
    private static final Set<String> KEPT_APART = Set.of("id", "UUID", "Pos", "Motion", "Rotation", "OnGround", "fall_distance",
            "Passengers", "leash", "Health", "HurtTime", "DeathTime", "HurtByTimestamp", "equipment", "fuse",
            "block_state");
    /** The same of a block entity: where it is, and what kind, which is read first. */
    private static final List<String> OF_THE_BLOCK_APART = List.of("id", "x", "y", "z", "keepPacked");

    private final IntegratedInputs integrated;

    /** A question not sent yet: of a block entity, keyed by where it is, or of an entity, keyed by its id. */
    private record Unsent(Object key, byte[] question, int tries, UUID identity) {
        Unsent(Object key, byte[] question, int tries) { this(key, question, tries, null); }
    }

    /**
     * A question on its way to the real server. {@code serial} is its place among all ever sent: an
     * answer to one of a later place says the server has passed this one over.
     */
    private record Sent(Unsent request, long sentNanos, long serial) {
    }

    /** Only an in-flight request can earn a retry if its payload cannot be decoded. */
    private record Delivery(byte[] bytes, Unsent request) {
    }

    /** The questions of one chunk's block entities that are not sent yet, in the order they were found. The client's thread only. */
    private static final class ChunkQuestions {
        private final int chunkX;
        private final int chunkZ;
        private final int order;
        private final Deque<Unsent> unsent = new ArrayDeque<>();
        /** Whether it stands in {@link ToldInFull#byNearness}. */
        private boolean inOrder;

        ChunkQuestions(int chunkX, int chunkZ, int order) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.order = order;
        }
    }

    private final SandboxSession session;
    private final int version;
    private final ClientLevel screen;
    /** The entities as the sandbox's server makes them: where one is found that the level does not find by its id yet. */
    private final EntityMirrors mirrors;
    private final long begunNanos = System.nanoTime();
    /** Where the nearest chunks are: the player's at the key, the target's after a command teleport; and since when. */
    private int centreX;
    private int centreZ;
    private long centreSinceNanos = begunNanos;
    private int chunksSoFar;
    private final Map<Long, ChunkQuestions> chunks = new HashMap<>();
    private final Set<Long> lookedThrough = new HashSet<>();
    /** The chunks that have questions to send, the nearest to the centre first. */
    private final Queue<ChunkQuestions> byNearness = new PriorityQueue<>(
            Comparator.comparingInt((ChunkQuestions questions) -> ring(questions.chunkX, questions.chunkZ))
                    .thenComparingInt(questions -> questions.order));
    private final Deque<Unsent> entitiesUnsent = new ArrayDeque<>();
    private int blocksSinceAnEntity;
    /** The chunks of the screen that are not looked through yet, the nearest first. */
    private final java.util.concurrent.ConcurrentHashMap<Integer,io.github.kelemiao.oleland.kernel.NativeEntityBook.Source<
            Entity,net.minecraft.world.level.Level,EntityType<?>>> askedSource=new java.util.concurrent.ConcurrentHashMap<>();
    private final Deque<ChunkPos> toLookThrough = new ArrayDeque<>();
    /** Reuse the request indexes for evidence. Chunk tick gates remain independent. */
    private final InputEvidence.Replies<Long> blockAnswers;
    private final InputEvidence.Replies<Integer> entityAnswers;
    /** What is on its way to the real server, by the key of what it asks of. */
    private final Map<Long, Sent> sentOfBlocks = new HashMap<>();
    private final Map<Integer, Sent> sentOfEntities = new HashMap<>();
    /** The keys of what was sent, the oldest first: each a {@link Long} of a block or an {@link Integer} of an entity. */
    private final Deque<Object> sentOrder = new ArrayDeque<>();
    private int sentCount;
    private int heardCount;
    /** The place of the last question sent, and of the last an answer came to. */
    private long sentSerial;
    private long answeredSerial;
    /** Answers heard in this second and in the one before: the server's pace. */
    private int heardThisSecond;
    private int heardLastSecond;
    private long secondStartedNanos = begunNanos;
    private long lastHeardNanos;
    /** Silence in one area must not disable questions for the next teleport. */
    private volatile boolean deaf;
    /** Block positions whose question is not given yet and not given up on. */
    private final Set<Long> outstandingBlocks = ConcurrentHashMap.newKeySet();
    private final ChunkReadiness readiness = new ChunkReadiness();
    /** How many times the sandbox's server was kept from simulating in a chunk not told in full. */
    private final AtomicInteger held = new AtomicInteger();
    private final AtomicBoolean nearSaid = new AtomicBoolean();
    private volatile long nearToldNanos;
    /** What came and is not read yet; handed from the client's thread to the sandbox server's. */
    private final ConcurrentLinkedQueue<Delivery> answers = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Unsent> unreadable = new ConcurrentLinkedQueue<>();
    /** How many answers are in {@link #answers}, for the client's back-pressure. */
    private final AtomicInteger queuedAnswers = new AtomicInteger();
    /** Set on leaving: nothing more is asked, and nothing more is given. */
    private volatile boolean over;
    private final AtomicInteger askedOfEntities = new AtomicInteger();
    private final AtomicInteger askedOfBlocks = new AtomicInteger();
    private final AtomicInteger toldOfEntities = new AtomicInteger();
    private final AtomicInteger toldOfBlocks = new AtomicInteger();
    /** Answers that could not be read, that named a kind of entity or block entity other than the sandbox's, or that were of what was not asked. */
    private final AtomicInteger notRead = new AtomicInteger();
    /** Questions the server was asked as often as it is asked and did not answer, and those on their way when it was taken to have stopped answering. */
    private final AtomicInteger unanswered = new AtomicInteger();
    /** Answers waiting for what they were said of. */
    private final AtomicInteger waiting = new AtomicInteger();
    /**
     * What was said in full of block entities while their chunk was not found as loaded, by chunk;
     * and the chunks round in turn until they are. The sandbox server's thread only, see
     * {@link #giveToChunksLoadedSince}.
     */
    private final Map<Long, Map<BlockPos, Said>> saidWhileTheChunkWasNotThere = new HashMap<>();
    private final Deque<Long> chunksToGiveTo = new ArrayDeque<>();
    /** Answers for an entity the sandbox's server has not made yet, or could not, by id. The sandbox server's thread only. */
    private final Map<Integer, List<Servux.Answer>> waitingForAnEntity = new HashMap<>();

    private ToldInFull(ClientLevel screen, EntityMirrors mirrors, BlockPos centre, int radius, SandboxSession session, int version) {
        this.screen = screen;
        this.mirrors = mirrors;
        this.session = session;
        integrated = session.integratedInputs();
        InputEvidence evidence = session.inputEvidence();
        blockAnswers = evidence.blocks();
        entityAnswers = evidence.entities();
        this.version = version;
        centreX = centre.getX() >> 4;
        centreZ = centre.getZ() >> 4;
        for (int ring = 0; ring <= radius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == ring) {
                        ChunkPos where = new ChunkPos(centreX + dx, centreZ + dz);
                        toLookThrough.add(where);
                        // Not told in full until it has been looked through.
                        readiness.beginScan(where.toLong());
                    }
                }
            }
        }
    }

    /**
     * On the client's thread, at the key. The entities are put in order of their nearness to the
     * player, the chunks round the player are looked through at once, and the first questions go
     * out with the key.
     *
     * @return {@code null} when the server does not tell in full
     */
    static ToldInFull ask(EntityMirrors mirrors, ClientLevel screen, Entity player, int radius,
                          SandboxSession session) {
        return session.integratedInputs() != null || Servux.tells() ? make(mirrors, screen, player, radius, session) : null;
    }

    /** Starts asking now if the server only said it tells in full after the sandbox began. Client thread. */
    static ToldInFull startNow(EntityMirrors mirrors, ClientLevel screen, Entity player, int radius,
                               SandboxSession session) {
        return Servux.tells() ? make(mirrors, screen, player, radius, session) : null;
    }

    private static ToldInFull make(EntityMirrors mirrors, ClientLevel screen, Entity player, int radius,
                                   SandboxSession session) {
        ToldInFull asking = new ToldInFull(screen, mirrors, player.blockPosition(), radius, session, Servux.version());
        asking.askOfTheEntities(player, true);
        asking.lookThrough(LOOKING_AT_THE_KEY_NANOS);
        asking.askOn();
        return asking;
    }

    /**
     * Adds the entities that came to the screen between the key and the takeover, or that were already
     * there when a late Servux handshake started asking. Client thread.
     */
    void includeNewEntities(Entity player) {
        if (!over) {
            askOfTheEntities(player, false);
        }
    }

    private void askOfTheEntities(Entity player, boolean nearestFirst) {
        List<Entity> entityList = new ArrayList<>();
        for (Entity entity : screen.entitiesForRendering()) {
            if (mirrors.has(entity.getId())) {
                entityList.add(entity);
            }
        }
        if (nearestFirst) {
            entityList.sort(Comparator.comparingDouble(player::distanceToSqr));
        }
        for (Entity entity : entityList) {
            int id=entity.getId();var captured=mirrors.capturedSource(entity);
            if(captured==null||!entityAnswers.request(id))continue;
            askedSource.put(id,captured);
            entitiesUnsent.add(new Unsent(id, integrated == null ? Servux.ofAnEntity(id, version) : null, 1,captured.uuid()));
            askedOfEntities.incrementAndGet();
        }
    }

    private Set<Long> machineDependencies = Set.of();

    void prioritizeMachines(MachineRegions machines) {
        machineDependencies = machines.dependenciesNear(centreX, centreZ);
        if (!machineDependencies.isEmpty()) reorderPending();
    }

    private int ring(int chunkX, int chunkZ) {
        int distance = Math.max(Math.abs(chunkX - centreX), Math.abs(chunkZ - centreZ));
        if (distance <= 1) return distance;
        return machineDependencies.contains(ChunkPos.asLong(chunkX, chunkZ)) ? 2 : distance + 1;
    }

    private void reorderPending() {
        var pending = new ArrayList<>(byNearness);
        byNearness.clear();
        byNearness.addAll(pending);
        var unseen = new ArrayList<>(toLookThrough);
        unseen.sort(Comparator.comparingInt(where -> ring(where.x, where.z)));
        toLookThrough.clear();
        toLookThrough.addAll(unseen);
    }

    /** Puts a chunk among those to send from, the nearest first, when it has questions and is not among them. */
    private void inOrder(ChunkQuestions questions) {
        if (!questions.inOrder && !questions.unsent.isEmpty()) {
            questions.inOrder = true;
            byNearness.add(questions);
        }
    }

    /**
     * The real server has teleported the player far off: from now on the nearest chunks are the ones
     * round {@code (chunkX, chunkZ)}. What is not sent yet is put in that order; what is on its way
     * stays there. Client thread.
     */
    void retarget(int chunkX, int chunkZ) {
        if (over) {
            return;
        }
        if (deaf) {
            // giveUpAsUnheard emptied the queues. A server may have stopped answering
            // only because the last requests referred to unloaded blocks or dead entities.
            deaf = false;
            OlelandClient.LOGGER.info("Sandbox: resuming Servux requests at the teleport destination");
        }
        // Outstanding requests from the previous area must not trip the silence
        // timeout immediately after arrival, before the first new reply can arrive.
        machineDependencies = Set.of();
        centreX = chunkX;
        centreZ = chunkZ;
        reorderPending();
        // Said again of the new centre.
        nearSaid.set(false);
        nearToldNanos = 0L;
        centreSinceNanos = System.nanoTime();
    }

    /**
     * Terrain the real server sent after a command teleport, the moment it is in the snapshot: its
     * block entities are asked of, before all that is farther from the target, and the chunk is not
     * told in full before they are given. Client thread.
     */
    void coverNewTerrain(WorldSnapshot.Chunk chunk, int chunkX, int chunkZ) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        if (over || chunk == null || lookedThrough.contains(key)) {
            return;
        }
        readiness.beginScan(key);
        readiness.scanned(key, lookThrough(chunkX, chunkZ, chunk));
    }

    /**
     * Once per client tick while the sandbox is on: asks again what was not answered in time, looks
     * through the screen's chunks for block entities as there is room to ask, and sends.
     */
    void askOn() {
        if (over || deaf) {
            return;
        }
        if (integrated == null) askAgainWhatWasNotAnswered();
        if (deaf) {
            return;
        }
        // The server thread only decodes. Keep retry scheduling and the send window on the client.
        for (int i = 0; i < MOST_IN_A_TICK; i++) {
            Unsent failed = unreadable.poll();
            if (failed == null) break;
            if (failed.key() instanceof Long block) {
                if (!outstandingBlocks.contains(block)) continue;
            } else if (entityAnswers.status((Integer) failed.key()) != Outcome.REJECTED) continue;
            retryOrRelease(failed);
        }
        int onTheirWay = integrated == null ? sentOfBlocks.size() + sentOfEntities.size() : integrated.pending();
        if (onTheirWay < WINDOW) {
            lookThrough(byNearness.isEmpty() && entitiesUnsent.isEmpty()
                    ? LOOKING_ON_NANOS_A_TICK : LOOKING_NANOS_A_TICK);
        }
        if (queuedAnswers.get() >= MOST_ANSWERS_WAITING) {
            // Let the sandbox server's thread catch up instead of piling answers into memory.
            return;
        }
        // make() and the ordinary tick callback can both run on the entry tick.
        long now = System.nanoTime();
        if (lastSendNanos != 0 && now - lastSendNanos < 40_000_000L) {
            return;
        }
        int room = WINDOW - onTheirWay;
        ChunkQuestions nearest = byNearness.peek();
        if (nearest != null && ring(nearest.chunkX, nearest.chunkZ) > 1) {
            // While what is left to ask of lies farther off than the chunks round the player, room is
            // kept for those: after a teleport they are not to wait behind a window full of the far.
            room -= NEAR_RESERVE;
        }
        int maySend = Math.min(MOST_IN_A_TICK, Math.max(0, room));
        for (int i = 0; i < maySend; i++) {
            if (!sendOne()) {
                break;
            }
            lastSendNanos = now;
        }
    }

    /** Looks through the chunks of the screen not looked through yet, the nearest first, for as long as given. */
    private void lookThrough(long budgetNanos) {
        long until = System.nanoTime() + budgetNanos;
        while (!toLookThrough.isEmpty() && System.nanoTime() < until) {
            ChunkPos where = toLookThrough.poll();
            WorldSnapshot source=session.snapshot();
            WorldSnapshot.Chunk captured=source==null?null:source.chunk(where.x,where.z);
            // The display is already borrowable by the experiment. Never rediscover source
            // block entities in that mutable view. Missing capture terrain stays explicitly
            // missing; a later authorized full source column has its own coverNewTerrain path.
            readiness.scanned(where.toLong(),captured==null?0:lookThrough(where.x,where.z,captured));
        }
    }

    /**
     * Asks of every block entity in these sections: how many were found that were not asked of before,
     * or {@code -1} when the chunk was looked through already.
     */
    private int lookThrough(int chunkX,int chunkZ,WorldSnapshot.Chunk captured) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        if (!lookedThrough.add(key)) {
            return -1;
        }
        ChunkQuestions questions = new ChunkQuestions(chunkX, chunkZ, chunksSoFar++);
        chunks.put(key, questions);
        int found = 0;
        for (int i = 0; i < captured.sectionCount(); i++) {
            var section=captured.section(i);
            if (section.hasOnlyAir() || !section.maybeHas(BlockState::hasBlockEntity)) {
                continue;
            }
            int baseY = screen.getMinY() + (i << 4);
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState state = section.getBlockState(x,y,z);
                        // The screen's moving block already holds the captured stroke. A
                        // three-tick piston usually no longer exists when Servux looks it up.
                        if (!state.hasBlockEntity() || state.is(Blocks.MOVING_PISTON)) {
                            continue;
                        }
                        BlockPos pos = new BlockPos((chunkX << 4) + x, baseY + y, (chunkZ << 4) + z);
                        long block = pos.asLong();
                        if (!blockAnswers.request(block)) {
                            continue;
                        }
                        questions.unsent.add(new Unsent(block, integrated == null ? Servux.ofABlock(pos, version) : null, 1));
                        outstandingBlocks.add(block);
                        askedOfBlocks.incrementAndGet();
                        found++;
                    }
                }
            }
        }
        inOrder(questions);
        return found;
    }

    /** Sends the next question: of an entity every fourth time while any are left, else of the nearest chunk's next block entity. */
    private boolean sendOne() {
        ChunkQuestions questions = byNearness.peek();
        Unsent next;
        boolean ofAnEntity;
        if (questions == null || !entitiesUnsent.isEmpty() && blocksSinceAnEntity >= BLOCKS_TO_AN_ENTITY) {
            next = entitiesUnsent.pollFirst();
            if (next == null) {
                return false;
            }
            ofAnEntity = true;
        } else {
            next = questions.unsent.pollFirst();
            if (questions.unsent.isEmpty()) {
                byNearness.poll();
                questions.inOrder = false;
            }
            ofAnEntity = false;
        }
        blocksSinceAnEntity = ofAnEntity ? 0 : blocksSinceAnEntity + 1;
        if (integrated != null) {
            if (ofAnEntity) {
                int id = (Integer) next.key();
                integrated.entity(id, next.identity());
            } else integrated.block(BlockPos.of((Long) next.key()));
            return true;
        }
        Sent sent = new Sent(next, System.nanoTime(), ++sentSerial);
        if (ofAnEntity) {
            sentOfEntities.put((Integer) next.key(), sent);
        } else {
            sentOfBlocks.put((Long) next.key(), sent);
        }
        sentOrder.addLast(next.key());
        sentCount++;
        session.askTheRealServer(new ServerboundCustomPayloadPacket(new Servux.Question(next.question(), false)));
        return true;
    }

    /**
     * Asks again what the real server has not answered in time, and gives up on what it has not
     * answered often enough. What is on their way is gone through from the oldest, once a tick.
     */
    private void askAgainWhatWasNotAnswered() {
        long now = System.nanoTime();
        rollTheSecond(now);
        int onTheirWay = sentOfBlocks.size() + sentOfEntities.size();
        if (onTheirWay == 0) {
            sentOrder.clear();
            return;
        }
        boolean oldest = true;
        for (Iterator<Object> it = sentOrder.iterator(); it.hasNext(); ) {
            Object key = it.next();
            Sent sent = sentOf(key);
            if (sent == null) {
                // Answered: only its place in the order is left.
                it.remove();
                continue;
            }
            long age = now - sent.sentNanos();
            if (oldest) {
                oldest = false;
                if (age >= SILENCE_NANOS && now - Math.max(lastHeardNanos, centreSinceNanos) >= SILENCE_NANOS) {
                    deaf = true;
                    giveUpAsUnheard(true);
                    return;
                }
            }
            if (heardCount == 0 && sentCount >= 64 && age >= ANSWER_WAIT_NANOS
                    && now - centreSinceNanos >= ANSWER_WAIT_NANOS) {
                // Sixty-four questions and more went out, and the oldest still on its way has not
                // come back in time: this server tells in full in name only, see giveUpAsUnheard.
                // Nothing more is sent it.
                deaf = true;
                giveUpAsUnheard(false);
                return;
            }
            // The server has answered something since this was sent, and not this: it is not slow, it
            // has passed this over, and half a second is long enough to ask again.
            boolean passedOver = (sent.serial() < answeredSerial || lastHeardNanos > sent.sentNanos())
                    && age >= PASSED_OVER_NANOS;
            // While the server says nothing it is not asked again, whatever is on its way: a stall of
            // some seconds on a slow server would ask everything twice over and give up on it, and
            // let every chunk go on what the screen had. What a question has waited counts from when
            // answers were last heard; a server that says nothing for good is given up on as a whole.
            long silentFor = heardCount == 0 ? 0L : now - lastHeardNanos - PASSED_OVER_NANOS;
            long waited = silentFor > 0 ? age - silentFor : age;
            // The last missing chest has no later reply to trigger passedOver.
            // Retry a small tail even during silence, but never release a chunk
            // early merely because a stalled server has not answered a retry.
            boolean retryTail = key instanceof Long && onTheirWay <= FEW_ON_THE_WAY
                    && sent.request().tries() < MOST_TRIES && age >= ANSWER_WAIT_NANOS;
            if (!retryTail && !passedOver && waited < answerWait(onTheirWay)) {
                continue;
            }
            it.remove();
            forget(key);
            retryOrRelease(sent.request());
        }
    }

    private void retryOrRelease(Unsent previous) {
        Object key = previous.key();
        if (previous.tries() >= MOST_TRIES) {
            unanswered.incrementAndGet();
            if (key instanceof Long block) givenUp(block);
            else entityAnswers.missing((Integer) key);
            return;
        }
        Unsent again = new Unsent(key, previous.question(), previous.tries() + 1);
        if (key instanceof Long block) {
            ChunkQuestions questions = chunks.get(chunkOf(block));
            if (questions == null) {
                givenUp(block);
                return;
            }
            questions.unsent.addFirst(again);
            inOrder(questions);
        } else {
            entitiesUnsent.addFirst(again);
        }
    }

    private Sent sentOf(Object key) {
        return key instanceof Long block ? sentOfBlocks.get(block) : sentOfEntities.get((Integer) key);
    }

    /**
     * How long a question on its way is waited for before it is asked again: the usual wait, or for
     * as long as the server should take to reach it at the pace it answers at, four times over,
     * while many are on their way. A server that is merely slow is not to be asked everything twice.
     */
    private long answerWait(int onTheirWay) {
        int aSecond = Math.max(heardThisSecond, heardLastSecond);
        if (aSecond <= 0 || onTheirWay <= FEW_ON_THE_WAY) {
            return ANSWER_WAIT_NANOS;
        }
        return Math.max(ANSWER_WAIT_NANOS, 4_000_000_000L * onTheirWay / aSecond);
    }

    /** Counts the answers of the second gone by. */
    private void rollTheSecond(long now) {
        long since = now - secondStartedNanos;
        if (since >= 2_000_000_000L) {
            heardLastSecond = 0;
            heardThisSecond = 0;
            secondStartedNanos = now;
        } else if (since >= 1_000_000_000L) {
            heardLastSecond = heardThisSecond;
            heardThisSecond = 0;
            secondStartedNanos += 1_000_000_000L;
        }
    }

    private static long chunkOf(long block) {
        BlockPos pos = BlockPos.of(block);
        return ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** Forgets that the question was on its way; whether it was. */
    private boolean forget(Object key) {
        return key instanceof Long block ? sentOfBlocks.remove(block) != null : sentOfEntities.remove((Integer) key) != null;
    }

    /** A block entity the real server never told of: its chunk is not to wait for it any longer. */
    private void givenUp(long block) {
        blockAnswers.missing(block);
        if (outstandingBlocks.remove(block)) {
            given(chunkOf(block), 1);
        }
    }

    /**
     * The server said it tells in full and has answered nothing of all it was asked, or answered for
     * a time and has stopped: nothing is to wait for its answers. The block entities are as the
     * screen has them, as on a server without Servux.
     */
    private void giveUpAsUnheard(boolean stopped) {
        if (stopped) {
            OlelandClient.LOGGER.warn("Sandbox: the server told in full through Servux and has answered nothing for {} s, "
                            + "with {} of {} questions not answered; the rest of the block entities are taken as the screen has them",
                    SILENCE_NANOS / 1_000_000_000L, sentOfBlocks.size() + sentOfEntities.size(), sentCount);
            unanswered.addAndGet(sentOfBlocks.size() + sentOfEntities.size());
        } else {
            OlelandClient.LOGGER.warn("Sandbox: the server said it tells in full through Servux and has answered nothing of {} questions; "
                    + "its block entities are taken as the screen has them", sentCount);
            unanswered.addAndGet(sentCount);
        }
        blockAnswers.abandonPending();
        entityAnswers.abandonPending();
        outstandingBlocks.clear();
        toLookThrough.clear();
        for (ChunkQuestions questions : chunks.values()) {
            questions.unsent.clear();
        }
        byNearness.clear();
        entitiesUnsent.clear();
        sentOfBlocks.clear();
        sentOfEntities.clear();
        sentOrder.clear();
        unreadable.clear();
        readiness.clear();
    }

    /**
     * Notes that {@code count} questions of the chunk are given, or that it needs none: the chunk is
     * told in full once nothing of it is left to wait for. Either thread.
     */
    private void given(long chunkKey, int count) {
        readiness.completed(chunkKey, count);
        if (nearToldNanos == 0L && toldRound(centreX, centreZ) && nearSaid.compareAndSet(false, true)) {
            nearToldNanos = System.nanoTime();
            OlelandClient.LOGGER.info("Sandbox: the nine chunks round the player are told in full {} ms after {}; "
                    + "of {} block entities asked of, {} still to come",
                    (nearToldNanos - centreSinceNanos) / 1_000_000L, centreSinceNanos == begunNanos ? "the key" : "the teleport",
                    askedOfBlocks.get(), outstandingBlocks.size());
        }
    }

    /** Whether the chunk alone is told in full. Either thread. */
    boolean told(long chunkKey) {
        return over || deaf || readiness.ready(chunkKey);
    }

    /** Whether the chunk and its eight neighbours are told in full: what a block entity, a scheduled tick or a block event there may run. */
    boolean toldRound(int chunkX, int chunkZ) {
        return over || deaf || readiness.readyAround(ChunkPos.asLong(chunkX, chunkZ));
    }

    /** On the sandbox server's thread. Count each rejected simulation check. */
    boolean toldAround(ServerLevel level, long chunkKey) {
        if (over || deaf || readiness.readyAround(chunkKey)) return true;
        held.incrementAndGet();
        return false;
    }

    /**
     * The client's thread: an answer has come. It is not read here, where a frame may be waiting to
     * be drawn, but on the sandbox server's thread, which is the one to do anything with it. Only
     * what it is an answer to is taken here, so that the question is known to be answered.
     */
    void hear(byte[] bytes) {
        if (over || bytes.length > Servux.MOST_AN_ANSWER_IS) {
            return;
        }
        Unsent request = null;
        Object key = keyOf(bytes);
        if (key != null) {
            Sent sent = sentOf(key);
            if (sent != null && forget(key)) {
                request = sent.request();
                heardCount++;
                if (sent.serial() > answeredSerial) {
                    answeredSerial = sent.serial();
                }
                long now = System.nanoTime();
                lastHeardNanos = now;
                rollTheSecond(now);
                heardThisSecond++;
            }
        }
        queuedAnswers.incrementAndGet();
        answers.add(new Delivery(bytes, request));
        if (over) {
            answers.clear();
            queuedAnswers.set(0);
        }
    }

    /** The key of what an answer is said of, read as the game reads the packet: a {@link Long} for a block entity, an {@link Integer} for an entity. */
    private static Object keyOf(byte[] bytes) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            int type = buf.readVarInt();
            if (type == SAYS_OF_A_BLOCK && buf.readableBytes() >= 8) {
                return buf.readLong();
            }
            return type == SAYS_OF_AN_ENTITY ? buf.readVarInt() : null;
        } catch (RuntimeException notAnAnswer) {
            return null;
        }
    }

    /**
     * The sandbox server's thread, once per tick: reads a bounded part of the answers that came and
     * gives them, then what waits for an entity is given if the sandbox's server has made it since.
     * How much is bounded by both a count and a time budget, so a server with thousands of block
     * entities cannot stop one tick for all of them.
     */
    void giveWhatWaits(ServerLevel level) {
        if (over) {
            return;
        }
        long until = System.nanoTime() + ANSWERS_TIME_A_TICK_NANOS;
        int handled = 0;
        if (integrated != null) {
            while (!over && handled < ANSWERS_A_TURN && System.nanoTime() < until) {
                var copy = integrated.poll();
                if (copy == null) break;
                give(new Servux.Answer(copy.id(), copy.block(), copy.data()), level);
                handled++;
            }
        }
        Delivery delivery;
        while (!over && handled < ANSWERS_A_TURN && System.nanoTime() < until
                && (delivery = answers.poll()) != null) {
            queuedAnswers.updateAndGet(waiting -> Math.max(0, waiting - 1));
            handled++;
            Servux.Answer answer;
            try {
                answer = Servux.read(delivery.bytes());
            } catch (IOException | RuntimeException failure) {
                notRead.incrementAndGet();
                // A readable key already freed its network slot in hear(). Without a retry the
                // chunk could wait forever. Never schedule requests for unsolicited payloads.
                Unsent request = delivery.request();
                if (request != null && !over && !deaf) {
                    if (request.key() instanceof Long block) blockAnswers.reject(block);
                    else entityAnswers.reject((Integer) request.key());
                    unreadable.add(request);
                }
                continue;
            }
            if (answer != null) {
                SandboxServer started = session.server();
                if (started != null && !over) {
                    give(answer, level);
                }
            }
        }
        if (waitingForAnEntity.isEmpty() || System.nanoTime() >= until) {
            return;
        }
        int waited = 0;
        for (Iterator<Map.Entry<Integer, List<Servux.Answer>>> it = waitingForAnEntity.entrySet().iterator();
             it.hasNext() && waited < ANSWERS_A_TURN && System.nanoTime() < until;) {
            Map.Entry<Integer, List<Servux.Answer>> waiting = it.next();
            if (theMirror(level, waiting.getKey()) == null) {
                continue;
            }
            // Taken out before it is given, for it is put back if it is to wait still.
            it.remove();
            waited += waiting.getValue().size();
            giveWhatWaited(waiting.getValue(), level);
        }
    }

    private void giveWhatWaited(List<Servux.Answer> answers, ServerLevel level) {
        for (Servux.Answer answer : answers) {
            waiting.decrementAndGet();
            give(answer, level);
        }
    }

    /** Keeps an answer until what it was said of is there, if there is room among those that wait; else it is made nothing of. */
    private boolean keepWaiting(int id, Servux.Answer answer) {
        if (waiting.incrementAndGet() > MOST_KEPT_WAITING) {
            waiting.decrementAndGet();
            notRead.incrementAndGet();
            return false;
        }
        waitingForAnEntity.computeIfAbsent(id, key -> new ArrayList<>()).add(answer);
        return true;
    }

    private void give(Servux.Answer answer, ServerLevel level) {
        try {
            if (answer.isOfAnEntity()) {
                tellOfEntity(level, answer.entityId(), answer.tag());
            } else if (answer.isOfABlock()) {
                long key = answer.block().asLong();
                if (blockAnswers.mayAccept(key)) {
                    // Count the response once. Replaying it into a just-loaded chunk
                    // is part of the same answer. A mismatched type can precede the
                    // correct reply, even after the chunk has stopped waiting.
                    Outcome result = tellOfBlock(level, answer.block(), answer.tag());
                    if (result == Outcome.NO_DATA) blockAnswers.noData(key);
                    else if (result == Outcome.REJECTED) blockAnswers.reject(key);
                    else {
                        blockAnswers.accept(key, result);
                        toldOfBlocks.incrementAndGet();
                    }
                    blockQuestionDone(answer.block());
                }
            }
        } catch (RuntimeException | Error failure) {
            // The sandbox's server is to go on whatever one answer does.
            notRead.incrementAndGet();
            if (answer.isOfABlock()) {
                blockAnswers.reject(answer.block().asLong());
                blockQuestionDone(answer.block());
            } else if (answer.isOfAnEntity()) entityAnswers.reject(answer.entityId());
            OlelandClient.LOGGER.warn("Sandbox: what the real server said in full of {} could not be given to the sandbox",
                    answer.isOfAnEntity() ? "entity " + answer.entityId() : "the block entity at " + answer.block(), failure);
        }
    }

    /**
     * The sandbox server's thread: the answer of a block entity is given, or made nothing of. The
     * chunk it is in is one answer nearer being told in full; an answer that was not waited for, a
     * duplicate or one of a question given up on counts for nothing.
     */
    private void blockQuestionDone(BlockPos pos) {
        long block = pos.asLong();
        if (outstandingBlocks.remove(block)) {
            given(chunkOf(block), 1);
        }
    }

    private void tellOfEntity(ServerLevel level, int id, CompoundTag told) {
        if (over) return;
        if (!entityAnswers.mayAccept(id)) {
            // A repeated response must not roll back a change to the sandbox entity.
            if (entityAnswers.status(id) == null) notRead.incrementAndGet();
            return;
        }
        if (told == null) {
            entityAnswers.noData(id);
            return;
        }
        var wanted=askedSource.get(id);
        if(!mirrors.sourceStillOwned(wanted)){
            // Servux's numeric reply has no stream generation token. Never apply an
            // outstanding response to a replacement source incarnation of the same ID.
            entityAnswers.removed(id);return;
        }
        if(told.contains("UUID")){
            var answeredUuid=net.minecraft.core.UUIDUtil.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE,told.get("UUID")).result();
            if(answeredUuid.isEmpty()||!wanted.uuid().equals(answeredUuid.get())){
                entityAnswers.reject(id);notRead.incrementAndGet();return;
            }
        }else if(mirrors.sourceIdWasRetired(id)){
            // Numeric-only partial responses cannot establish a reused source generation.
            entityAnswers.reject(id);notRead.incrementAndGet();return;
        }
        Entity entity=theMirror(level,id);
        if (entity == null) {
            // Not made yet, see giveWhatWaits; or the sandbox's server could not make it.
            if (keepWaiting(id, new Servux.Answer(id, null, told))) entityAnswers.buffer(id);
            else entityAnswers.reject(id);
            return;
        }
        if (entity.isRemoved()) {
            // No longer the sandbox's: done away with since the key.
            entityAnswers.removed(id);
            return;
        }
        if (!String.valueOf(EntityType.getKey(entity.getType())).equals(told.getStringOr("id", ""))) {
            entityAnswers.reject(id);
            notRead.incrementAndGet();
            return;
        }
        CompoundTag asItIs = NbtPredicate.getEntityTagToCompare(entity);
        CompoundTag overlay = told.copy();
        for (String key : KEPT_APART) {
            overlay.remove(key);
        }
        asItIs.merge(overlay);
        BlockEntityDataCompat.normalize(asItIs, level.registryAccess());
        UUID uuid = entity.getUUID();
        try (ProblemReporter.ScopedCollector collector = new ProblemReporter.ScopedCollector(entity.problemPath(), OlelandClient.LOGGER)) {
            entity.load(TagValueInput.create(collector, entity.registryAccess(), asItIs));
            entity.setUUID(uuid);
        }
        entityAnswers.accept(id, Outcome.APPLIED);
        toldOfEntities.incrementAndGet();
    }

    /**
     * The sandbox's mirror of the entity of the real world with this id, or {@code null} if there is
     * none to be found. Where the level keeps what it finds by id first, and then among what was made:
     * a level finds an entity by its id only once the chunk it is in is tracked, and the sandbox's
     * server makes its entities before it has the chunks they are in.
     */
    private Entity theMirror(ServerLevel level, int id) {
        return mirrors.madeFor(askedSource.get(id),level);
    }

    private Outcome tellOfBlock(ServerLevel level, BlockPos pos, CompoundTag told) {
        if (over) return Outcome.REJECTED;
        if (told == null) return Outcome.NO_DATA;
        CompoundTag full = told.copy();
        BlockEntityDataCompat.normalize(full, level.registryAccess());
        LevelChunk chunk = terrainChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
        return tellOfBlock(level, pos, chunk, full, null);
    }

    // A previously generated void chunk is a placeholder. Testing its air against a
    // chest reply loses the reply before patchLoadedChunk can install the terrain.
    private LevelChunk terrainChunk(ServerLevel level, int x, int z) {
        LevelChunk chunk = SandboxSession.loadedChunk(level, x, z);
        SandboxServer server = session.server();
        return chunk == null || server == null || server.generator().wasGeneratedWhileVoid(ChunkPos.asLong(x, z))
                ? null : chunk;
    }

    /**
     * What was said in full of a block entity while its chunk was not there to be found as loaded,
     * and what the snapshot had of it from the screen before that: by which is known, when it is
     * given to the block entity itself, what the sandbox has changed of it since.
     */
    private record Said(CompoundTag full, CompoundTag fromTheScreen) {
    }

    /**
     * Gives an answer to the block entity at {@code pos}, to the block entity itself if the sandbox's
     * server has its chunk, and to the snapshot for when it loads it. {@code fromTheScreen} is what
     * the snapshot had of the block entity before any answer was stored in it, or {@code null} to
     * take the snapshot's now. Report snapshot storage separately from live application.
     */
    private Outcome tellOfBlock(ServerLevel level, BlockPos pos, LevelChunk chunk, CompoundTag full,
                                CompoundTag fromTheScreen) {
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        WorldSnapshot taken = session.snapshot();
        CompoundTag baseline = fromTheScreen;
        if (baseline == null) {
            baseline = taken == null ? null : taken.blockEntityTag(chunkX, chunkZ, pos);
            if (baseline != null) {
                BlockEntityDataCompat.normalize(baseline, level.registryAccess());
            }
        }
        String toldId = full.getStringOr("id", "");
        // The moving piston belongs to the captured stroke. A reply for the same
        // position can describe a different half-stroke by the time it arrives.
        if ("minecraft:piston".equals(toldId)) {
            return Outcome.REJECTED;
        }
        if (baseline != null) {
            String baselineId = baseline.getStringOr("id", "");
            if (!baselineId.isEmpty() && !baselineId.equals(toldId)) {
                // An answer of another kind of block entity for this position must not replace what the
                // snapshot knows; doing so would also poison the baseline used below to keep sandbox edits.
                notRead.incrementAndGet();
                return Outcome.REJECTED;
            }
        }
        if (chunk != null) {
            BlockState stateNow = chunk.getBlockState(pos);
            if (!stateNow.hasBlockEntity()) {
                notRead.incrementAndGet();
                return Outcome.REJECTED;
            }
            BlockEntity current = chunk.getBlockEntity(pos);
            if (current != null
                    && !String.valueOf(BlockEntityType.getKey(current.getType())).equals(toldId)) {
                notRead.incrementAndGet();
                return Outcome.REJECTED;
            }
        }
        boolean stored = taken != null && taken.putBlockEntity(chunkX, chunkZ, pos, full);
        if (chunk == null) {
            if (!stored) {
                notRead.incrementAndGet();
            } else {
                // The snapshot has it for when the chunk is generated. The chunk may be being generated
                // as this is stored, though, its block entities made on another thread from what the
                // snapshot had a moment before: so it is kept to be given to the block entity itself
                // as soon as the chunk is there, see giveToChunksLoadedSince.
                long chunkKey = ChunkPos.asLong(chunkX, chunkZ);
                // A queued chunk drains every reply for it in one pass. Keep exactly one
                // queue entry even when thousands of containers arrive before generation.
                saidWhileTheChunkWasNotThere.computeIfAbsent(chunkKey, key -> {
                    chunksToGiveTo.add(key);
                    return new HashMap<>();
                }).put(pos, new Said(full, baseline == null ? null : baseline.copy()));
            }
            return stored ? Outcome.STORED : Outcome.REJECTED;
        }
        BlockEntity blockEntity = chunk.getBlockEntity(pos);
        if (blockEntity == null) {
            BlockState state = chunk.getBlockState(pos);
            if (!state.hasBlockEntity()) {
                notRead.incrementAndGet();
                return Outcome.REJECTED;
            }
            // A loaded chunk can be waiting for its real terrain to be patched. The snapshot now has
            // this answer, so either the patch uses it or a block entity made from it is put in now.
            WorldSnapshot.Chunk data = taken == null ? null : taken.chunk(chunkX, chunkZ);
            blockEntity = data == null ? null
                    : taken.loadBlockEntity(new WorldSnapshot.BlockEntityData(pos, full), state, level.registryAccess());
            if (blockEntity == null) {
                notRead.incrementAndGet();
                return Outcome.REJECTED;
            }
            chunk.setBlockEntity(blockEntity);
            ((LevelChunkAccessor) (Object) chunk).oleland$updateBlockEntityTicker(blockEntity);
        }
        if (!String.valueOf(BlockEntityType.getKey(blockEntity.getType())).equals(full.getStringOr("id", ""))) {
            notRead.incrementAndGet();
            return Outcome.REJECTED;
        }
        CompoundTag asItIs = blockEntity.saveWithFullMetadata(level.registryAccess());
        CompoundTag initial = initiallyLoaded(level, pos, chunk.getBlockState(pos), baseline,
                full.getStringOr("id", ""));
        CompoundTag overlay = full.copy();
        for (String key : OF_THE_BLOCK_APART) {
            overlay.remove(key);
        }
        boolean changed = false;
        for (String key : overlay.keySet()) {
            // A block entity the sandbox has already changed since the key keeps that change. An
            // answer can arrive many seconds after entry when there are thousands of containers,
            // and rolling back what the player did in that time would be worse than missing an
            // initial item.
            if (initial != null && !Objects.equals(asItIs.get(key), initial.get(key))) {
                continue;
            }
            Tag replacement = overlay.get(key);
            if (!Objects.equals(asItIs.get(key), replacement)) {
                asItIs.put(key, replacement);
                changed = true;
            }
        }
        if (!changed) {
            return Outcome.UNCHANGED;
        }
        BlockEntityDataCompat.normalize(asItIs, level.registryAccess());
        // As the game gives a block entity what is saved of it, without the word to its neighbours: what
        // is in a chest was in it as far as the screen could tell, and nothing around is to be woken.
        try (ProblemReporter.ScopedCollector collector = new ProblemReporter.ScopedCollector(blockEntity.problemPath(), OlelandClient.LOGGER)) {
            blockEntity.loadWithComponents(TagValueInput.create(collector, level.registryAccess(), asItIs));
        }
        blockEntity.setChanged();
        // A comparator reading this container was told the snapshot's empty copy before. Tell it the
        // real contents have come, so it updates once instead of firing on the empty copy at entry.
        level.updateNeighbourForOutputSignal(pos, blockEntity.getBlockState().getBlock());
        return Outcome.APPLIED;
    }

    /**
     * The sandbox server's thread, at the start of a tick: to the block entities of the chunks that
     * are there since, what was said of them while their chunk was not found as loaded. A chunk is
     * generated on another thread, and its block entities are made there from what the snapshot has
     * at that moment: an answer stored while that is under way is not in them. It is given here,
     * at the start of the first tick in which the chunk is whole, and so before anything in the
     * chunk simulates. Chunks still not there wait their turn again.
     */
    void giveToChunksLoadedSince(ServerLevel level) {
        int waiting = chunksToGiveTo.size();
        for (int i = 0; i < waiting; i++) {
            Long chunkKey = chunksToGiveTo.poll();
            Map<BlockPos, Said> said = saidWhileTheChunkWasNotThere.get(chunkKey);
            if (said == null) {
                continue;
            }
            LevelChunk chunk = terrainChunk(level, ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey));
            if (chunk == null) {
                chunksToGiveTo.add(chunkKey);
                continue;
            }
            saidWhileTheChunkWasNotThere.remove(chunkKey);
            for (Map.Entry<BlockPos, Said> of : said.entrySet()) {
                BlockPos pos = of.getKey();
                Said answer = of.getValue();
                try {
                    blockAnswers.replay(pos.asLong(), tellOfBlock(level, pos, chunk, answer.full().copy(), answer.fromTheScreen()));
                } catch (RuntimeException | Error failure) {
                    // The sandbox's server is to go on whatever one answer does.
                    blockAnswers.replay(pos.asLong(), Outcome.REJECTED);
                    notRead.incrementAndGet();
                    OlelandClient.LOGGER.warn("Sandbox: what the real server said in full of the block entity at " + pos
                            + " could not be given to the sandbox as its chunk " + ChunkPos.getX(chunkKey) + ", "
                            + ChunkPos.getZ(chunkKey) + " came", failure);
                }
            }
        }
    }

    /**
     * The block entity as the sandbox loaded it from the client's partial snapshot, saved the same
     * way {@link #tellOfBlock} saves the live one. A chest the client knew nothing about has no
     * "Items" in the snapshot but saves an empty "Items" list here; comparing the raw tags would
     * mistake that equivalent empty inventory for a player edit and refuse the real contents.
     */
    private static CompoundTag initiallyLoaded(ServerLevel level, BlockPos pos, BlockState state,
                                                CompoundTag baseline, String typeId) {
        CompoundTag initialTag = baseline == null ? new CompoundTag() : baseline.copy();
        if (initialTag.getStringOr("id", "").isEmpty()) {
            initialTag.putString("id", typeId);
        }
        try {
            BlockEntity initial = BlockEntity.loadStatic(pos, state, initialTag, level.registryAccess());
            if (initial == null) {
                return baseline;
            }
            CompoundTag saved = initial.saveWithFullMetadata(level.registryAccess());
            BlockEntityDataCompat.normalize(saved, level.registryAccess());
            return saved;
        } catch (RuntimeException ignored) {
            // The live entity is still updated from what both tags have in common.
            return baseline;
        }
    }

    /** No further replies can arrive. Apply the queued data before releasing the chunk gates. */
    void releaseAfterDisconnect() {
        if (!deaf && queuedAnswers.get() == 0) {
            unanswered.addAndGet(outstandingBlocks.size());
            blockAnswers.abandonPending();
            entityAnswers.abandonPending();
            deaf = true;
        }
    }

    /** On leaving: nothing more is asked or given. */
    void end() {
        over = true;
        unreadable.clear();
        answers.clear();
        queuedAnswers.set(0);
        sentOfBlocks.clear();
        sentOfEntities.clear();
        sentOrder.clear();
        toLookThrough.clear();
        outstandingBlocks.clear();
        byNearness.clear();
        entitiesUnsent.clear();
        saidWhileTheChunkWasNotThere.clear();
        chunksToGiveTo.clear();
    }

    /** How much was asked and how much was heard; for the log and the self-test. */
    SandboxSession.InFull count() {
        return new SandboxSession.InFull(askedOfEntities.get(), askedOfBlocks.get(), toldOfEntities.get(), toldOfBlocks.get(),
                notRead.get(), unanswered.get(), waiting.get());
    }

    /** How many times the sandbox's server was kept from simulating in a chunk not told in full. */
    int held() {
        return held.get();
    }

    /** When the nine chunks round the centre were told in full, in nanoseconds since the key or the teleport; {@code 0} while they are not. */
    long toldRoundAfterNanos() {
        return nearToldNanos == 0L ? 0L : nearToldNanos - centreSinceNanos;
    }
}
