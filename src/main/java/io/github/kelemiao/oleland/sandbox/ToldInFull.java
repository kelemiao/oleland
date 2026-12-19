package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.LevelChunkAccessor;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.advancements.criterion.NbtPredicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the real server says in full, through Servux, of the entities and block entities the sandbox
 * was given. It is asked as the sandbox is entered, and what it answers is given to the sandbox's
 * server from then on, as it comes: the nearest entities first, then the block entities round the
 * player, ring by ring.
 *
 * <p>Entering is not waited for, and already loaded terrain is shown while its answers are on their
 * way. A mirror of an entity is made from what the client was told, as before, and is set right when
 * the answer comes: the game's own way of giving an entity what is saved of it is used, the way of
 * {@code /data merge entity}, with what was said laid over what the entity is now. What the sandbox
 * has truer than the answer is left as it is, see {@link #KEPT_APART}; the answer is as of the key,
 * and the sandbox has gone on since.
 *
 * <p>Terrain the real server sends after a command teleport is different: its blocks are held back
 * until the block states of the new chunk have been scanned and every block entity in it has been
 * answered in full. A chest, furnace or machine in the new area is therefore complete before the
 * sandbox loads and ticks it for the first time, exactly as an entry made in that place. An answer
 * for a block whose chunk the sandbox's server has not loaded yet waits for the chunk, for the
 * sandbox loads its chunks from the snapshot in its own time, and the far ones only when the player
 * goes there.
 *
 * <p>An answer may come before the sandbox's server has made the entity it is said of, or while it has
 * made it and the level does not find it by its id yet, which it does only once the chunk it is in is
 * tracked: it waits for it, see {@link #giveWhatWaits}. Given as they came in run 247, a tick after
 * the key, none of them found what it was said of.
 *
 * <p>Asking is the client's thread's work and goes on while the player plays; reading an answer and
 * giving it is the sandbox server's thread's work, and costs the screen nothing.
 */
final class ToldInFull {
    /** How many questions go to the real server in a tick: as many as a player with a key macro would send. */
    private static final int QUESTIONS_A_TICK = 40;
    /** New terrain is being waited for before its blocks are shown, so its questions go first and faster. */
    private static final int URGENT_QUESTIONS_A_TICK = 160;
    /** How long the screen's chunks may be looked through for block entities in a tick. */
    private static final long LOOKING_NANOS_A_TICK = 1_000_000L;
    /** New terrain of a teleport is looked through before the ordinary chunks, for a little longer. */
    private static final long NEW_TERRAIN_LOOKING_NANOS_A_TICK = 2_000_000L;
    /** How many answers the sandbox server's thread handles before it gives the rest of its tick back. */
    private static final int ANSWERS_A_TURN = 128;
    private static final long ANSWERS_TIME_A_TICK_NANOS = 4_000_000L;
    /** The client stops sending questions when this many answers are already waiting for the server's thread. */
    private static final int MOST_ANSWERS_WAITING = 2048;
    /** How many answers may wait at most for what they were said of: a server that answers and answers of what never comes is not to fill the memory. */
    private static final int MOST_KEPT_WAITING = 4096;
    /** How long comparators are held for block entity answers after a key or a teleport. */
    private static final long BLOCKS_WAIT_NANOS = 8_000_000_000L;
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

    private final SandboxSession session;
    private final int version;
    private final ClientLevel screen;
    /** The entities as the sandbox's server makes them: where one is found that the level does not find by its id yet. */
    private final EntityMirrors mirrors;
    /** The chunks of the screen that are not looked through yet, the nearest first. The client's thread only. */
    private final Deque<ChunkPos> toLookThrough = new ArrayDeque<>();
    /** Terrain received after a teleport whose block entities are to be asked of as well. */
    private final Deque<NewTerrain> newTerrainToLookThrough = new ArrayDeque<>();
    /** How many of the questions waiting in {@link #toAsk} are urgent new-terrain questions at its head. */
    private final AtomicInteger urgentQuestions = new AtomicInteger();
    /** New-terrain chunks waiting for all of their block-entity answers. */
    private final Map<Long, TerrainWait> terrainWaits = new ConcurrentHashMap<>();
    /** Which wait each urgent block question belongs to, so an unrelated answer is never counted. */
    private final Map<Long, TerrainWait> terrainWaitByBlock = new ConcurrentHashMap<>();
    /** Block positions that were asked as part of a staged new-terrain chunk. */
    private final Set<Long> terrainBlocks = ConcurrentHashMap.newKeySet();
    /** Block positions already asked of. Client thread only. */
    private final Set<Long> blocksAsked = new HashSet<>();
    /** What is to go to the real server yet. The client's thread only. */
    private final Deque<byte[]> toAsk = new ArrayDeque<>();
    /** Of which entities it has asked: what is answered of another was not asked for here. */
    private final Set<Integer> asked = ConcurrentHashMap.newKeySet();
    /** What came and is not read yet; handed from the client's thread to the sandbox server's. */
    private final ConcurrentLinkedQueue<byte[]> answers = new ConcurrentLinkedQueue<>();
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
    /** Answers waiting for what they were said of, see the two maps below. */
    private final AtomicInteger waiting = new AtomicInteger();
    /** Block entity questions asked whose answer has not been given yet; bounds how long comparators wait. */
    private final AtomicInteger blocksPending = new AtomicInteger();
    private volatile long blocksDeadlineNanos = System.nanoTime() + BLOCKS_WAIT_NANOS;
    /** Whether the screen's chunks still have block entities not yet asked of. Written on the client thread. */
    private volatile boolean lookingForBlocks = true;
    /** Answers for an entity the sandbox's server has not made yet, or could not, by id. The sandbox server's thread only. */
    private final Map<Integer, List<Servux.Answer>> waitingForAnEntity = new HashMap<>();

    private record NewTerrain(WorldSnapshot.Chunk chunk, int chunkX, int chunkZ, Runnable ready) {
    }

    /** The questions of one newly arrived chunk, all of which must be answered before the chunk is shown. */
    private final class TerrainWait {
        private final long chunkKey;
        private final Runnable ready;
        private final Set<Long> pending = new HashSet<>();
        private int remaining;
        private boolean scanning = true;
        private boolean finished;

        TerrainWait(long chunkKey, Runnable ready) {
            this.chunkKey = chunkKey;
            this.ready = ready;
        }

        synchronized void asked(long blockKey) {
            remaining++;
            pending.add(blockKey);
            terrainWaitByBlock.put(blockKey, this);
        }

        boolean answered(long blockKey) {
            Runnable complete = null;
            synchronized (this) {
                if (finished) {
                    return false;
                }
                if (!pending.remove(blockKey)) {
                    return false;
                }
                remaining--;
                if (!scanning && remaining <= 0) {
                    finished = true;
                    complete = ready;
                }
            }
            if (complete != null) {
                terrainWaits.remove(chunkKey, this);
                complete.run();
            }
            return true;
        }

        synchronized List<Long> pendingBlocksFor(int chunkX, int chunkZ) {
            if (finished || chunkX != ChunkPos.getX(chunkKey) || chunkZ != ChunkPos.getZ(chunkKey)) {
                return List.of();
            }
            return new ArrayList<>(pending);
        }

        void scanFinished() {
            Runnable complete = null;
            synchronized (this) {
                scanning = false;
                if (!finished && remaining <= 0) {
                    finished = true;
                    complete = ready;
                }
            }
            if (complete != null) {
                terrainWaits.remove(chunkKey, this);
                complete.run();
            }
        }
    }

    private ToldInFull(ClientLevel screen, EntityMirrors mirrors, BlockPos centre, int radius, SandboxSession session, int version) {
        this.screen = screen;
        this.mirrors = mirrors;
        this.session = session;
        this.version = version;
        int centreX = centre.getX() >> 4;
        int centreZ = centre.getZ() >> 4;
        for (int ring = 0; ring <= radius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == ring) {
                        toLookThrough.add(new ChunkPos(centreX + dx, centreZ + dz));
                    }
                }
            }
        }
    }

    /**
     * On the client's thread, at the key. The entities are put in order of their nearness to the
     * player; nothing is asked before the next tick, see {@link #askOn}.
     *
     * @return {@code null} when the server does not tell in full
     */
    static ToldInFull ask(EntityMirrors mirrors, ClientLevel screen, Entity player, int radius,
                          SandboxSession session) {
        return Servux.tells() ? make(mirrors, screen, player, radius, session) : null;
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
            int id = entity.getId();
            if (!asked.add(id)) {
                continue;
            }
            toAsk.add(Servux.ofAnEntity(id, version));
            askedOfEntities.incrementAndGet();
        }
    }

    /**
     * Once per client tick while the sandbox is on: asks what is to be asked, a few questions at a
     * time, and looks through the screen's chunks for block entities as what is to be asked runs short.
     */
    void askOn() {
        if (over) {
            return;
        }
        long now = System.nanoTime();
        if (!newTerrainToLookThrough.isEmpty()) {
            long urgentUntil = now + NEW_TERRAIN_LOOKING_NANOS_A_TICK;
            while (!newTerrainToLookThrough.isEmpty() && System.nanoTime() < urgentUntil) {
                lookThroughNewTerrain();
            }
        }
        long lookingUntil = now + LOOKING_NANOS_A_TICK;
        while (!toLookThrough.isEmpty() && System.nanoTime() < lookingUntil) {
            lookThroughAChunk();
        }
        if (toLookThrough.isEmpty() && newTerrainToLookThrough.isEmpty()) {
            lookingForBlocks = false;
        }
        if (queuedAnswers.get() >= MOST_ANSWERS_WAITING) {
            // Let the sandbox server's thread catch up instead of piling answers into memory.
            return;
        }
        for (int sent = 0; sent < URGENT_QUESTIONS_A_TICK; sent++) {
            if (sent >= QUESTIONS_A_TICK && urgentQuestions.get() == 0) {
                return;
            }
            if (queuedAnswers.get() >= MOST_ANSWERS_WAITING) {
                return;
            }
            byte[] question = toAsk.poll();
            if (question == null) {
                long until = System.nanoTime() + LOOKING_NANOS_A_TICK;
                while (toAsk.isEmpty() && System.nanoTime() < until) {
                    if (!toLookThrough.isEmpty()) {
                        lookThroughAChunk();
                    } else if (!newTerrainToLookThrough.isEmpty()) {
                        lookThroughNewTerrain();
                    } else {
                        lookingForBlocks = false;
                        break;
                    }
                }
                question = toAsk.poll();
                if (question == null) {
                    // The screen has been looked through, or looked at for long enough this tick.
                    return;
                }
            }
            if (urgentQuestions.get() > 0) {
                urgentQuestions.updateAndGet(left -> Math.max(0, left - 1));
            }
            session.askTheRealServer(new ServerboundCustomPayloadPacket(new Servux.Question(question, false)));
        }
    }

    private void lookThroughAChunk() {
        ChunkPos where = toLookThrough.poll();
        LevelChunk chunk = screen.getChunkSource().getChunk(where.x, where.z, ChunkStatus.FULL, false);
        if (chunk == null || chunk.isEmpty()) {
            return;
        }
        askAboutBlockEntities(where.x, where.z, chunk.getSections(), screen.getMinY(), false, null);
    }

    void coverNewTerrain(WorldSnapshot.Chunk chunk, int chunkX, int chunkZ, Runnable ready) {
        if (over || chunk == null) {
            return;
        }
        lookingForBlocks = true;
        blocksDeadlineNanos = Math.max(blocksDeadlineNanos, System.nanoTime() + BLOCKS_WAIT_NANOS);
        long key = ChunkPos.asLong(chunkX, chunkZ);
        terrainWaits.computeIfAbsent(key, ignored -> new TerrainWait(key, ready));
        newTerrainToLookThrough.add(new NewTerrain(chunk, chunkX, chunkZ, ready));
    }

    private void lookThroughNewTerrain() {
        NewTerrain next = newTerrainToLookThrough.poll();
        if (next != null) {
            long key = ChunkPos.asLong(next.chunkX, next.chunkZ);
            TerrainWait wait = terrainWaits.get(key);
            if (wait == null) {
                wait = new TerrainWait(key, next.ready);
                TerrainWait raced = terrainWaits.putIfAbsent(key, wait);
                if (raced != null) {
                    wait = raced;
                }
            }
            askAboutBlockEntities(next.chunkX, next.chunkZ, next.chunk.sections(), screen.getMinY(), true, wait);
            wait.scanFinished();
        }
    }

    private void askAboutBlockEntities(int chunkX, int chunkZ, LevelChunkSection[] sections, int least,
                                       boolean urgent, TerrainWait wait) {
        boolean askedAny = false;
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            // Asked of the palette first: of most sections no block has a block entity.
            if (section.hasOnlyAir() || !section.maybeHas(BlockState::hasBlockEntity)) {
                continue;
            }
            int baseY = least + (i << 4);
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (section.getBlockState(x, y, z).hasBlockEntity()) {
                            BlockPos pos = new BlockPos((chunkX << 4) + x, baseY + y, (chunkZ << 4) + z);
                            boolean firstAsk = blocksAsked.add(pos.asLong());
                            if (!firstAsk && !urgent) {
                                continue;
                            }
                            byte[] question = Servux.ofABlock(pos, version);
                            if (urgent) {
                                toAsk.addFirst(question);
                                urgentQuestions.incrementAndGet();
                                if (wait != null) {
                                    terrainBlocks.add(pos.asLong());
                                    wait.asked(pos.asLong());
                                }
                            } else {
                                toAsk.addLast(question);
                            }
                            askedOfBlocks.incrementAndGet();
                            blocksPending.incrementAndGet();
                            askedAny = true;
                        }
                    }
                }
            }
        }
        if (askedAny) {
            // Comparators must not be freed because a large world took longer than eight seconds
            // just to ask all of its block entities. The grace period starts after the last question
            // has been queued, so a busy server still has time to answer the tail.
            blocksDeadlineNanos = Math.max(blocksDeadlineNanos, System.nanoTime() + BLOCKS_WAIT_NANOS);
        }
    }

    /**
     * The client's thread: an answer has come. It is not read here, where a frame may be waiting to
     * be drawn, but on the sandbox server's thread, which is the one to do anything with it.
     */
    void hear(byte[] bytes) {
        if (over || bytes.length > Servux.MOST_AN_ANSWER_IS) {
            return;
        }
        queuedAnswers.incrementAndGet();
        answers.add(bytes);
        if (over) {
            answers.clear();
            queuedAnswers.set(0);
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
        byte[] bytes;
        while (!over && handled < ANSWERS_A_TURN && System.nanoTime() < until
                && (bytes = answers.poll()) != null) {
            queuedAnswers.updateAndGet(waiting -> Math.max(0, waiting - 1));
            handled++;
            Servux.Answer answer;
            try {
                answer = Servux.read(bytes);
            } catch (IOException | RuntimeException failure) {
                notRead.incrementAndGet();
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
    private <K> void keepWaiting(Map<K, List<Servux.Answer>> waitingFor, K saidOf, Servux.Answer answer) {
        if (waiting.incrementAndGet() > MOST_KEPT_WAITING) {
            waiting.decrementAndGet();
            notRead.incrementAndGet();
            return;
        }
        waitingFor.computeIfAbsent(saidOf, key -> new ArrayList<>()).add(answer);
    }

    private void give(Servux.Answer answer, ServerLevel level) {
        try {
            if (answer.isOfAnEntity()) {
                tellOfEntity(level, answer.entityId(), answer.tag());
            } else if (answer.isOfABlock()) {
                if (tellOfBlock(level, answer.block(), answer.tag())) {
                    blockQuestionDone(answer.block());
                }
            }
        } catch (RuntimeException | Error failure) {
            // The sandbox's server is to go on whatever one answer does.
            notRead.incrementAndGet();
            if (answer.isOfABlock()) {
                blockQuestionDone(answer.block());
            }
            OlelandClient.LOGGER.warn("Sandbox: what the real server said in full of {} could not be given to the sandbox",
                    answer.isOfAnEntity() ? "entity " + answer.entityId() : "the block entity at " + answer.block(), failure);
        }
    }

    private void blockQuestionDone(BlockPos pos) {
        TerrainWait waiter = terrainWaitByBlock.remove(pos.asLong());
        if (terrainBlocks.contains(pos.asLong())) {
            if (waiter != null && waiter.answered(pos.asLong())) {
                blocksPending.updateAndGet(pending -> Math.max(0, pending - 1));
            }
            return;
        }
        blocksPending.updateAndGet(pending -> Math.max(0, pending - 1));
    }

    /**
     * On the client's thread: puts the still-unanswered questions of a staged chunk back at the
     * front of the Servux queue. An unanswered packet is retried rather than releasing a chunk
     * whose block entities the sandbox has not received in full.
     */
    boolean retryPendingTerrain(int chunkX, int chunkZ) {
        if (over) {
            return false;
        }
        boolean queued = false;
        for (TerrainWait wait : terrainWaits.values()) {
            for (long block : wait.pendingBlocksFor(chunkX, chunkZ)) {
                toAsk.addFirst(Servux.ofABlock(BlockPos.of(block), version));
                urgentQuestions.incrementAndGet();
                queued = true;
            }
        }
        return queued;
    }

    private void tellOfEntity(ServerLevel level, int id, CompoundTag told) {
        if (!asked.contains(id)) {
            // Said of what was not asked for here.
            notRead.incrementAndGet();
            return;
        }
        if (over || told == null) {
            return;
        }
        Entity entity = theMirror(level, id);
        if (entity == null) {
            // Not made yet, see giveWhatWaits; or the sandbox's server could not make it.
            keepWaiting(waitingForAnEntity, id, new Servux.Answer(id, null, told));
            return;
        }
        if (entity.isRemoved()) {
            // No longer the sandbox's: done away with since the key.
            return;
        }
        if (!String.valueOf(EntityType.getKey(entity.getType())).equals(told.getStringOr("id", ""))) {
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
        toldOfEntities.incrementAndGet();
    }

    /**
     * The sandbox's mirror of the entity of the real world with this id, or {@code null} if there is
     * none to be found. Where the level keeps what it finds by id first, and then among what was made:
     * a level finds an entity by its id only once the chunk it is in is tracked, and the sandbox's
     * server makes its entities before it has the chunks they are in.
     */
    private Entity theMirror(ServerLevel level, int id) {
        Entity entity = level.getEntity(id);
        return entity != null ? entity : mirrors.made(id);
    }

    private boolean tellOfBlock(ServerLevel level, BlockPos pos, CompoundTag told) {
        if (over || told == null) {
            return true;
        }
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        CompoundTag full = told.copy();
        BlockEntityDataCompat.normalize(full, level.registryAccess());
        WorldSnapshot taken = session.snapshot();
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        CompoundTag baseline = session.blockEntityTagInSnapshotOrStage(taken, chunkX, chunkZ, pos);
        if (baseline != null) {
            BlockEntityDataCompat.normalize(baseline, level.registryAccess());
        }
        String toldId = full.getStringOr("id", "");
        if (baseline != null) {
            String baselineId = baseline.getStringOr("id", "");
            if (!baselineId.isEmpty() && !baselineId.equals(toldId)) {
                // An answer of another kind of block entity for this position must not replace what the
                // snapshot knows; doing so would also poison the baseline used below to keep sandbox edits.
                notRead.incrementAndGet();
                return true;
            }
        }
        if (chunk != null) {
            BlockState stateNow = chunk.getBlockState(pos);
            if (!stateNow.hasBlockEntity()) {
                notRead.incrementAndGet();
                return true;
            }
            BlockEntity current = chunk.getBlockEntity(pos);
            if (current != null
                    && !String.valueOf(BlockEntityType.getKey(current.getType())).equals(toldId)) {
                notRead.incrementAndGet();
                return true;
            }
        }
        boolean stored = session.putBlockEntityInSnapshotOrStage(taken, chunkX, chunkZ, pos, full);
        if (chunk == null) {
            // The generator will use the complete data when this far chunk is finally loaded.
            if (!stored) {
                notRead.incrementAndGet();
            } else {
                toldOfBlocks.incrementAndGet();
            }
            return true;
        }
        BlockEntity blockEntity = chunk.getBlockEntity(pos);
        if (blockEntity == null) {
            BlockState state = chunk.getBlockState(pos);
            if (!state.hasBlockEntity()) {
                notRead.incrementAndGet();
                return true;
            }
            // A loaded chunk can be waiting for its real terrain to be patched. The snapshot now has
            // this answer, so either the patch uses it or a block entity made from it is put in now.
            WorldSnapshot.Chunk data = taken == null ? null : taken.chunk(chunkX, chunkZ);
            blockEntity = data == null ? null
                    : taken.loadBlockEntity(new WorldSnapshot.BlockEntityData(pos, full), state, level.registryAccess());
            if (blockEntity == null) {
                notRead.incrementAndGet();
                return true;
            }
            chunk.setBlockEntity(blockEntity);
            ((LevelChunkAccessor) (Object) chunk).oleland$updateBlockEntityTicker(blockEntity);
        }
        if (!String.valueOf(BlockEntityType.getKey(blockEntity.getType())).equals(full.getStringOr("id", ""))) {
            notRead.incrementAndGet();
            return true;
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
            toldOfBlocks.incrementAndGet();
            return true;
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
        toldOfBlocks.incrementAndGet();
        return true;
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

    /** Whether block entity answers are still on their way, so comparators should keep their snapshot state. */
    boolean holdsComparators() {
        return !over && (lookingForBlocks || blocksPending.get() > 0) && System.nanoTime() < blocksDeadlineNanos;
    }

    /** On leaving: nothing more is asked or given. */
    void end() {
        over = true;
        lookingForBlocks = false;
        answers.clear();
        queuedAnswers.set(0);
        blocksPending.set(0);
        urgentQuestions.set(0);
        toAsk.clear();
        newTerrainToLookThrough.clear();
        terrainWaitByBlock.clear();
        terrainBlocks.clear();
        terrainWaits.clear();
    }

    /** How much was asked and how much was heard; for the log and the self-test. */
    SandboxSession.InFull count() {
        return new SandboxSession.InFull(askedOfEntities.get(), askedOfBlocks.get(), toldOfEntities.get(), toldOfBlocks.get(), notRead.get(), waiting.get());
    }
}
