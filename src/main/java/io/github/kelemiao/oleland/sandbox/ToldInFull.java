package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.advancements.criterion.NbtPredicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerChunkCache;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the real server says in full, through Servux, of the entities and block entities the sandbox
 * was given. It is asked as the sandbox is entered, and what it answers is given to the sandbox's
 * server from then on, as it comes: the nearest entities first, then the block entities round the
 * player, ring by ring.
 *
 * <p>Entering is not waited for. The mirror of an entity is made from what the client was told, as
 * before, and is set right when the answer comes: the game's own way of giving an entity what is
 * saved of it is used, the way of {@code /data merge entity}, with what was said laid over what the
 * entity is now. What the sandbox has truer than the answer is left as it is, see {@link #KEPT_APART};
 * the answer is as of the key, and the sandbox has gone on since.
 *
 * <p>Of a block entity the client is told nearly nothing, and the answer is all there is: a chest's
 * contents, a furnace's fire, a spawner's. An answer for a block whose chunk the sandbox's server
 * has not loaded yet waits for the chunk, for the sandbox loads its chunks from the snapshot in its
 * own time, and the far ones only when the player goes there.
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
    /** How long the screen's chunks may be looked through for block entities in a tick. */
    private static final long LOOKING_NANOS_A_TICK = 1_000_000L;
    /** How often, in ticks of the sandbox's server, what waits for a chunk of the sandbox is tried again. */
    private static final int TRIED_EVERY_TICKS = 20;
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
            "Passengers", "leash", "Health", "HurtTime", "DeathTime", "HurtByTimestamp", "equipment", "fuse");
    /** The same of a block entity: where it is, and what kind, which is read first. */
    private static final List<String> OF_THE_BLOCK_APART = List.of("id", "x", "y", "z", "keepPacked");

    private final SandboxSession session;
    private final int version;
    private final ClientLevel screen;
    /** The entities as the sandbox's server makes them: where one is found that the level does not find by its id yet. */
    private final EntityMirrors mirrors;
    /** The chunks of the screen that are not looked through yet, the nearest first. The client's thread only. */
    private final Deque<ChunkPos> toLookThrough = new ArrayDeque<>();
    /** Chunks of the screen that were not there when looked through; tried again next tick. */
    private final Deque<ChunkPos> screenChunksNotThereYet = new ArrayDeque<>();
    /** Terrain received after a teleport whose block entities are to be asked of as well. */
    private final Deque<NewTerrain> newTerrainToLookThrough = new ArrayDeque<>();
    /** Block positions already asked of. Client thread only. */
    private final Set<Long> blocksAsked = new HashSet<>();
    /** What is to go to the real server yet. The client's thread only. */
    private final Deque<byte[]> toAsk = new ArrayDeque<>();
    /** Of which entities it has asked: what is answered of another was not asked for here. */
    private final Set<Integer> asked = ConcurrentHashMap.newKeySet();
    /** What came and is not read yet; handed from the client's thread to the sandbox server's. */
    private final ConcurrentLinkedQueue<byte[]> answers = new ConcurrentLinkedQueue<>();
    /** Whether the sandbox server's thread is to read what came, or is reading it. */
    private final AtomicBoolean reading = new AtomicBoolean();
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
    /** Answers for a block whose chunk the sandbox's server has not loaded, by chunk. The sandbox server's thread only. */
    private final Map<Long, List<Servux.Answer>> waitingForAChunk = new HashMap<>();
    /** Answers for an entity the sandbox's server has not made yet, or could not, by id. The sandbox server's thread only. */
    private final Map<Integer, List<Servux.Answer>> waitingForAnEntity = new HashMap<>();

    private record NewTerrain(WorldSnapshot.Chunk chunk, int chunkX, int chunkZ) {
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
    static ToldInFull ask(EntityMirrors mirrors, ClientLevel screen, Entity player, int radius, SandboxSession session) {
        if (!Servux.tells()) {
            return null;
        }
        ToldInFull asking = new ToldInFull(screen, mirrors, player.blockPosition(), radius, session, Servux.version());
        List<Entity> near = new ArrayList<>();
        for (Entity entity : screen.entitiesForRendering()) {
            if (mirrors.has(entity.getId())) {
                near.add(entity);
            }
        }
        near.sort(Comparator.comparingDouble(player::distanceToSqr));
        for (Entity entity : near) {
            asking.asked.add(entity.getId());
            asking.toAsk.add(Servux.ofAnEntity(entity.getId(), asking.version));
        }
        asking.askedOfEntities.set(near.size());
        return asking;
    }

    /**
     * Once per client tick while the sandbox is on: asks what is to be asked, a few questions at a
     * time, and looks through the screen's chunks for block entities as what is to be asked runs short.
     */
    void askOn() {
        if (over) {
            return;
        }
        if (!screenChunksNotThereYet.isEmpty()) {
            toLookThrough.addAll(screenChunksNotThereYet);
            screenChunksNotThereYet.clear();
        }
        if (!newTerrainToLookThrough.isEmpty()) {
            long urgentUntil = System.nanoTime() + 200_000L;
            while (!newTerrainToLookThrough.isEmpty() && System.nanoTime() < urgentUntil) {
                lookThroughNewTerrain();
            }
        }
        for (int sent = 0; sent < QUESTIONS_A_TICK; sent++) {
            byte[] question = toAsk.poll();
            if (question == null) {
                long until = System.nanoTime() + LOOKING_NANOS_A_TICK;
                while (toAsk.isEmpty() && System.nanoTime() < until) {
                    if (!toLookThrough.isEmpty()) {
                        lookThroughAChunk();
                    } else if (!newTerrainToLookThrough.isEmpty()) {
                        lookThroughNewTerrain();
                    } else {
                        break;
                    }
                }
                question = toAsk.poll();
                if (question == null) {
                    // The screen has been looked through, or looked at for long enough this tick.
                    return;
                }
            }
            session.askTheRealServer(new ServerboundCustomPayloadPacket(new Servux.Question(question, false)));
        }
    }

    private void lookThroughAChunk() {
        ChunkPos where = toLookThrough.poll();
        LevelChunk chunk = screen.getChunkSource().getChunk(where.x, where.z, ChunkStatus.FULL, false);
        if (chunk == null || chunk.isEmpty()) {
            screenChunksNotThereYet.add(where);
            return;
        }
        askAboutBlockEntities(where.x, where.z, chunk.getSections(), screen.getMinY(), false);
    }

    void coverNewTerrain(WorldSnapshot.Chunk chunk, int chunkX, int chunkZ) {
        if (over || chunk == null) {
            return;
        }
        blocksDeadlineNanos = Math.max(blocksDeadlineNanos, System.nanoTime() + BLOCKS_WAIT_NANOS);
        newTerrainToLookThrough.add(new NewTerrain(chunk, chunkX, chunkZ));
    }

    private void lookThroughNewTerrain() {
        NewTerrain next = newTerrainToLookThrough.poll();
        if (next != null) {
            askAboutBlockEntities(next.chunkX, next.chunkZ, next.chunk.sections(), screen.getMinY(), true);
        }
    }

    private void askAboutBlockEntities(int chunkX, int chunkZ, LevelChunkSection[] sections, int least, boolean urgent) {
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
                            if (!blocksAsked.add(pos.asLong())) {
                                continue;
                            }
                            byte[] question = Servux.ofABlock(pos, version);
                            if (urgent) {
                                toAsk.addFirst(question);
                            } else {
                                toAsk.addLast(question);
                            }
                            askedOfBlocks.incrementAndGet();
                            blocksPending.incrementAndGet();
                        }
                    }
                }
            }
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
        answers.add(bytes);
        readWhatCame();
    }

    private void readWhatCame() {
        SandboxServer started = session.server();
        if (started == null) {
            // Left already: what came is for nobody.
            answers.clear();
            return;
        }
        if (reading.compareAndSet(false, true)) {
            started.execute(() -> {
                reading.set(false);
                takeWhatCame();
                if (!answers.isEmpty()) {
                    readWhatCame();
                }
            });
        }
    }

    /** The sandbox server's thread: reads all that came and gives it. */
    private void takeWhatCame() {
        byte[] bytes;
        while (!over && (bytes = answers.poll()) != null) {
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
                    give(answer, started.sandboxLevel());
                }
            }
        }
    }

    /**
     * The sandbox server's thread, once per tick: what waits for an entity is given if the sandbox's
     * server has made it since, and what waits for a chunk now and then, if the chunk has come.
     */
    void giveWhatWaits(ServerLevel level) {
        if (over) {
            return;
        }
        if (!waitingForAnEntity.isEmpty()) {
            for (Iterator<Map.Entry<Integer, List<Servux.Answer>>> it = waitingForAnEntity.entrySet().iterator(); it.hasNext();) {
                Map.Entry<Integer, List<Servux.Answer>> waiting = it.next();
                if (theMirror(level, waiting.getKey()) == null) {
                    continue;
                }
                // Taken out before it is given, for it is put back if it is to wait still.
                it.remove();
                giveWhatWaited(waiting.getValue(), level);
            }
        }
        if (waitingForAChunk.isEmpty() || level.getServer().getTickCount() % TRIED_EVERY_TICKS != 0) {
            return;
        }
        ServerChunkCache chunks = level.getChunkSource();
        for (Iterator<Map.Entry<Long, List<Servux.Answer>>> it = waitingForAChunk.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Long, List<Servux.Answer>> waiting = it.next();
            LevelChunk chunk = chunks.getChunkNow(ChunkPos.getX(waiting.getKey()), ChunkPos.getZ(waiting.getKey()));
            if (chunk == null) {
                continue;
            }
            boolean ready = true;
            for (Servux.Answer answer : waiting.getValue()) {
                if (answer.isOfABlock() && chunk.getBlockEntity(answer.block()) == null) {
                    // The chunk may have been generated before its terrain was patched, without the block entity.
                    ready = false;
                    break;
                }
            }
            if (!ready) {
                continue;
            }
            it.remove();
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
                    blocksPending.decrementAndGet();
                }
            }
        } catch (RuntimeException | Error failure) {
            // The sandbox's server is to go on whatever one answer does.
            notRead.incrementAndGet();
            if (answer.isOfABlock()) {
                blocksPending.decrementAndGet();
            }
            OlelandClient.LOGGER.warn("Sandbox: what the real server said in full of {} could not be given to the sandbox",
                    answer.isOfAnEntity() ? "entity " + answer.entityId() : "the block entity at " + answer.block(), failure);
        }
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
        for (String key : KEPT_APART) {
            told.remove(key);
        }
        asItIs.merge(told);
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
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            // The sandbox's server has not loaded it yet; it is given when it has, see giveWhatWaits.
            keepWaiting(waitingForAChunk, ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4), new Servux.Answer(-1, pos, told));
            return false;
        }
        BlockEntity blockEntity = chunk.getBlockEntity(pos);
        if (blockEntity == null) {
            // The chunk may be loaded without its patched terrain yet. Keep the answer until the block entity is there.
            keepWaiting(waitingForAChunk, ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4), new Servux.Answer(-1, pos, told));
            return false;
        }
        if (!String.valueOf(BlockEntityType.getKey(blockEntity.getType())).equals(told.getStringOr("id", ""))) {
            notRead.incrementAndGet();
            return true;
        }
        CompoundTag asItIs = blockEntity.saveWithFullMetadata(level.registryAccess());
        for (String key : OF_THE_BLOCK_APART) {
            told.remove(key);
        }
        asItIs.merge(told);
        BlockEntityDataCompat.normalize(asItIs);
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

    /** Whether block entity answers are still on their way, so comparators should keep their snapshot state. */
    boolean holdsComparators() {
        return !over && blocksPending.get() > 0 && System.nanoTime() < blocksDeadlineNanos;
    }

    /** On leaving: nothing more is asked or given. */
    void end() {
        over = true;
        answers.clear();
    }

    /** How much was asked and how much was heard; for the log and the self-test. */
    SandboxSession.InFull count() {
        return new SandboxSession.InFull(askedOfEntities.get(), askedOfBlocks.get(), toldOfEntities.get(), toldOfBlocks.get(), notRead.get(), waiting.get());
    }
}
