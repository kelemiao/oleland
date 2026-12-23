package io.github.kelemiao.oleland.snapshot;

import io.github.kelemiao.oleland.sandbox.RecentBlockChanges;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.mixin.session.DiodeBlockInvoker;
import io.github.kelemiao.oleland.mixin.session.ComparatorBlockInvoker;
import io.github.kelemiao.oleland.mixin.session.LevelChunkAccessor;
import io.github.kelemiao.oleland.mixin.session.RedstoneTorchBlockInvoker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.ticks.TickPriority;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;

/**
 * A flat generator that yields the snapshot's chunks instead of flat layers.
 *
 * <p>Placing the blocks here, while the chunk is still being generated, leaves heightmaps, lighting and
 * the later generation steps to the vanilla pipeline; the flat generator's own surface, carving and
 * decoration steps do nothing. Chunks the snapshot does not have stay what the flat settings describe,
 * which is void.
 *
 * <p>It encodes as the {@link FlatLevelSource} it extends, so the sandbox world needs no registry entry
 * of its own. Decoding gives a plain flat generator; the sandbox world is never loaded a second time.
 *
 * <p>The world is made before the snapshot exists, and no chunk of it is generated until a player is to
 * be placed in it: the snapshot is given to the generator after the world's data is loaded, before the
 * player logs in, see {@link #retarget}.
 */
public final class SnapshotChunkGenerator extends FlatLevelSource {
    private static final Predicate<BlockState> HAS_POINT_OF_INTEREST = PoiTypes::hasPoi;
    private static final int BIOME_CELLS = 4;

    private volatile WorldSnapshot snapshot;
    // All three are set once the world's registries exist and before any chunk is generated.
    private volatile HolderLookup.Provider registries;
    private volatile Registry<Biome> biomes;
    private volatile PalettedContainerFactory containers;
    /**
     * Blocks whose state was caught in the middle of a scheduled action (repeaters/comparators, lit
     * redstone torches, powered observers/buttons/pressure plates/tripwires). The copy has their block
     * states but not the server's pending tick list, so they are scheduled to tick again when the
     * sandbox's server has their chunk: otherwise a powered repeater would never turn off, a pressed
     * button would never release, and a machine would run oddly or stop.
     */
    private final ConcurrentLinkedQueue<BlockPos> toWake = new ConcurrentLinkedQueue<>();
    private final Set<Long> wakeQueued = ConcurrentHashMap.newKeySet();
    /**
     * Chunks generated before their new real terrain reached the snapshot. Only these need to be
     * patched after the player is moved; chunks generated after publication already contain the
     * complete terrain and must not be copied and resent a second time.
     */
    private final Set<Long> generatedWhileVoid = ConcurrentHashMap.newKeySet();

    public SnapshotChunkGenerator(FlatLevelGeneratorSettings settings) {
        super(settings);
    }

    /**
     * Gives the generator the snapshot to place. Must be called before any chunk is generated, which is
     * to say before a player is placed; a generation worker may read it from then on.
     */
    public void retarget(WorldSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    /** Gives the generator the registries the sandbox world was created with. */
    public void bind(RegistryAccess registries) {
        this.registries = registries;
        this.biomes = registries.lookupOrThrow(Registries.BIOME);
        this.containers = PalettedContainerFactory.create(registries);
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState randomState,
                                                        StructureManager structureManager, ChunkAccess chunk) {
        ChunkPos pos = chunk.getPos();
        WorldSnapshot taken = snapshot;
        WorldSnapshot.Chunk data = taken == null ? null : taken.chunk(pos.x, pos.z);
        if (data == null) {
            generatedWhileVoid.add(pos.toLong());
            return super.fillFromNoise(blender, randomState, structureManager, chunk);
        }

        // Called on a generation worker: the snapshot is immutable, and the chunk is not shared yet.
        copySections(chunk, data);
        putBlockEntities(chunk, data, taken, registries);
        collectWakeups(chunk, data);
        return CompletableFuture.completedFuture(chunk);
    }

    /** Copies the snapshot's blocks and biomes into a chunk. Nothing is written to the snapshot. */
    private void copySections(ChunkAccess chunk, WorldSnapshot.Chunk data) {
        LevelChunkSection[] target = chunk.getSections();
        LevelChunkSection[] source = data.sections();
        if (target.length != source.length) {
            throw new IllegalStateException("The sandbox has " + target.length + " sections per column, the snapshot "
                    + source.length);
        }
        for (int i = 0; i < target.length; i++) {
            // Copy only the block states. A whole section's biomes are numbered by the registry of the
            // world they came from, which may have more or other entries than the sandbox's local
            // data-pack registry (the real server can have custom biomes); copying them by value fails
            // with "No value with id". The biomes are replaced by key below. Block states use the
            // game's global registry, which is the same in both worlds, so they can be copied directly.
            target[i] = new LevelChunkSection(source[i].getStates().copy(), withLocalBiomes(source[i]));
        }
    }

    private void putBlockEntities(ChunkAccess chunk, WorldSnapshot.Chunk data, WorldSnapshot taken,
                                  HolderLookup.Provider registries) {
        for (WorldSnapshot.BlockEntityData saved : data.blockEntities()) {
            BlockState state = chunk.getBlockState(saved.pos());
            if (!state.hasBlockEntity()) {
                continue;
            }
            BlockEntity blockEntity = taken.loadBlockEntity(saved, state, registries);
            if (blockEntity != null) {
                chunk.setBlockEntity(blockEntity);
            }
        }
    }

    /**
     * Replaces a chunk the sandbox's server already loaded (as void, before the real server sent its
     * terrain after a command teleport) with the snapshot's copy of the real chunk. On the sandbox
     * server's thread.
     */
    public void patchLoadedChunk(ServerLevel level, LevelChunk chunk, WorldSnapshot.Chunk data, WorldSnapshot taken) {
        copySections(chunk, data);
        chunk.clearAllBlockEntities();
        putBlockEntities(chunk, data, taken, registries);
        // clearAllBlockEntities removes every ticker from this already-loaded chunk. setBlockEntity
        // only stores the new object; without registering it again hoppers, comparators and every
        // other ticking block entity would keep their saved data but never tick in the sandbox.
        // Rebind only the ticker: registerAllBlockEntitiesAfterLevelLoad would also add game-event
        // listeners a second time for sculk sensors and similar block entities.
        LevelChunkAccessor patched = (LevelChunkAccessor) (Object) chunk;
        for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
            patched.oleland$updateBlockEntityTicker(blockEntity);
        }
        updateHeightmaps(chunk);
        relightPatchedChunk(level, chunk);
        chunk.markUnsaved();
        collectWakeups(chunk, data);
        generatedWhileVoid.remove(chunk.getPos().toLong());
    }

    /**
     * Snapshot terrain is copied straight into a section and does not pass through vanilla's normal
     * structure placement and world-generation POI scan. Bring the sandbox's POI storage in line with
     * the copied blocks so villagers can still find beds and job sites, and removing one of those
     * blocks does not report "POI data mismatch: never registered".
     */
    public static void registerPointsOfInterest(ServerLevel level, LevelChunk chunk) {
        PoiManager points = level.getPoiManager();
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            if (!sections[i].maybeHas(HAS_POINT_OF_INTEREST)) {
                continue;
            }
            SectionPos sectionPos = SectionPos.of(chunk.getPos(), chunk.getSectionYFromSectionIndex(i));
            points.checkConsistencyWithBlocks(sectionPos, sections[i]);
        }
    }

    /** Whether this chunk was first generated from void and now has to be patched with real terrain. */
    public boolean wasGeneratedWhileVoid(long chunkKey) {
        return generatedWhileVoid.contains(chunkKey);
    }

    /** Recomputes the chunk's heightmaps after its sections were replaced in place. */
    private static void updateHeightmaps(LevelChunk chunk) {
        Set<Heightmap.Types> types = new HashSet<>();
        for (Map.Entry<Heightmap.Types, Heightmap> entry : chunk.getHeightmaps()) {
            types.add(entry.getKey());
        }
        if (!types.isEmpty()) {
            Heightmap.primeHeightmaps(chunk, types);
        }
    }

    /**
     * Tells the light engine that the patched chunk's sections changed. Sky light is checked at the
     * top block of every column (which is what casts the shadow of the new terrain); block light
     * sources are propagated through the chunk. The engine runs the actual updates on its own thread
     * and sends light packets once it is done.
     */
    private void relightPatchedChunk(ServerLevel level, LevelChunk chunk) {
        LevelLightEngine light = level.getChunkSource().getLightEngine();
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            int sectionY = chunk.getSectionYFromSectionIndex(i);
            light.updateSectionStatus(SectionPos.of(chunk.getPos(), sectionY), sections[i].hasOnlyAir());
        }
        light.propagateLightSources(chunk.getPos());
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int height = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                if (height > chunk.getMinY()) {
                    light.checkBlock(new BlockPos(minX + x, height - 1, minZ + z));
                }
            }
        }
    }

    /**
     * Collects the positions of blocks caught mid-schedule in a snapshot chunk. Only sections whose
     * palette may hold such a block are walked.
     */
    private void collectWakeups(ChunkAccess chunk, WorldSnapshot.Chunk data) {
        LevelChunkSection[] sections = data.sections();
        int minY = chunk.getMinY();
        ChunkPos pos = chunk.getPos();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section.hasOnlyAir() || !section.maybeHas(state -> needsWake(state) || hasFlowingFluid(state))) {
                continue;
            }
            int baseY = minY + (i << 4);
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (needsWake(state) || hasFlowingFluid(state)) {
                            BlockPos at = new BlockPos(pos.getMinBlockX() + x, baseY + y, pos.getMinBlockZ() + z);
                            if (wakeQueued.add(at.asLong())) {
                                toWake.add(at);
                            }
                        }
                    }
                }
            }
        }
    }

    /** Whether a block in this state carries fluid that was flowing and still has fluid ticks to run. */
    private static boolean hasFlowingFluid(BlockState state) {
        FluidState fluid = state.getFluidState();
        return !fluid.isEmpty() && !fluid.isSource();
    }

    /** Whether a block in this state normally has a block tick scheduled that the client's copy does not carry. */
    private static boolean needsWake(BlockState state) {
        Block block = state.getBlock();
        if (state.is(Blocks.REDSTONE_LAMP)) return state.getValue(BlockStateProperties.LIT);
        if (block instanceof DiodeBlock || block instanceof RedstoneTorchBlock) {
            return true;
        }
        if (block instanceof DispenserBlock) {
            return state.hasProperty(DispenserBlock.TRIGGERED) && state.getValue(DispenserBlock.TRIGGERED);
        }
        if (block instanceof ObserverBlock) {
            // A face-to-face clock can be captured between the falling edge
            // of one observer and the scheduled rising edge of the other.
            return true;
        }
        if (block instanceof ButtonBlock) {
            return state.hasProperty(ButtonBlock.POWERED) && state.getValue(ButtonBlock.POWERED);
        }
        if (block instanceof BasePressurePlateBlock) {
            return state.hasProperty(BlockStateProperties.POWERED) && state.getValue(BlockStateProperties.POWERED);
        }
        if (block instanceof TripWireBlock) {
            return state.hasProperty(TripWireBlock.POWERED) && state.getValue(TripWireBlock.POWERED);
        }
        if (block instanceof TripWireHookBlock) {
            return true;
        }
        return false;
    }

    private static int wakeDelay(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof RepeaterBlock) {
            return state.hasProperty(RepeaterBlock.DELAY) ? state.getValue(RepeaterBlock.DELAY) * 2 : 2;
        }
        if (block instanceof DiodeBlock) {
            return 2;
        }
        if (block instanceof DispenserBlock || state.is(Blocks.REDSTONE_LAMP)) {
            return 4;
        }
        if (block instanceof ButtonBlock) {
            return 30;
        }
        if (block instanceof BasePressurePlateBlock) {
            return 20;
        }
        if (block instanceof TripWireBlock || block instanceof TripWireHookBlock) {
            return 10;
        }
        return 2;
    }

    /**
     * A block that was caught up while the player was on the way in may not have been present when
     * its chunk was generated from the key-time snapshot. Register it so a pending redstone action
     * still gets its scheduled tick.
     */
    public void noteBlockState(BlockPos pos, BlockState state) {
        if (needsWake(state) || hasFlowingFluid(state)) {
            BlockPos immutable = pos.immutable();
            if (wakeQueued.add(immutable.asLong())) {
                toWake.add(immutable);
            }
        }
    }

    /**
     * A block the takeover catch-up has just written is read by what is next to it: a repeater or a
     * comparator takes its input and its lock from the blocks beside it, and a torch goes by the blocks
     * beside it or by one of them being strongly powered. Each of them is looked at once when its turn
     * comes, and the catch-up writes without telling the neighbours, as vanilla does when it sends a
     * block to a client. So a wire that arrives after the repeater reading it was looked at would leave
     * that repeater off for good, with its input on and no tick to come (a clock in the sandbox stood
     * still that way). They are queued again, to be looked at once more after this write.
     *
     * <p>Only chunks that are loaded whole are read, from the chunk itself and not through the level:
     * under C2ME asking the level for a chunk that is still on its way waits for it, see
     * {@link SandboxSession#loadedChunk}.
     */
    public void noteNeighbours(BlockPos pos, ServerLevel level) {
        for (Direction direction : Direction.values()) {
            BlockPos beside = pos.relative(direction);
            LevelChunk besideChunk = SandboxSession.loadedChunk(level, beside.getX() >> 4, beside.getZ() >> 4);
            if (besideChunk == null) {
                continue;
            }
            BlockState besideState = besideChunk.getBlockState(beside);
            queueIfWakes(beside, besideState);
            if (!besideState.isRedstoneConductor(level, beside)) {
                continue;
            }
            // The block beside conducts: what powers it strongly reaches everything next to it, the torch
            // or repeater taking it as input included, which is two blocks away from the one that was written.
            for (Direction side : Direction.values()) {
                if (side != direction.getOpposite()) {
                    BlockPos next = beside.relative(side);
                    LevelChunk nextChunk = SandboxSession.loadedChunk(level, next.getX() >> 4, next.getZ() >> 4);
                    if (nextChunk != null) {
                        queueIfWakes(next, nextChunk.getBlockState(next));
                    }
                }
            }
        }
    }

    private void queueIfWakes(BlockPos pos, BlockState state) {
        if (needsWake(state) && wakeQueued.add(pos.asLong())) {
            toWake.add(pos.immutable());
        }
    }

    /**
     * Schedules the collected blocks whose chunks the sandbox server has loaded. Called once per tick
     * on the sandbox server's thread. A block's state is read now: one the sandbox changed since is
     * left to the sandbox's own logic.
     */
    public void wakeOnServerTick(ServerLevel level) {
        wakeOnServerTick(level, 256, 1_000_000L);
    }

    /**
     * The bounded form used by the final takeover step: it may schedule a larger batch of already
     * loaded components before simulation resumes, but still gives up its turn after a short budget
     * so entering a very large redstone world cannot stall a server tick. A tick it schedules for a
     * chunk whose block entities are not told in full waits in the queue until they are, see
     * {@link SandboxSession#chunkMayTick}.
     */
    public void wakeOnServerTick(ServerLevel level, int maxWakeups, long budgetNanos) {
        wake(level, toWake, maxWakeups, budgetNanos, level.getGameTime(), (pos, state) -> 0);
    }

    /** Restore queued delays relative to the captured frame, before the first simulation step. */
    public void wakeMachines(ServerLevel level, Set<Long> released, long frameTime,
                             java.util.function.ToIntBiFunction<BlockPos, BlockState> timing,
                             Predicate<BlockPos> edited, java.util.function.Consumer<java.util.List<BlockPos>> order) {
        var ready = new java.util.ArrayList<BlockPos>();
        int count = toWake.size();
        for (int i = 0; i < count; i++) {
            BlockPos pos = toWake.poll();
            if (pos == null) {
                break;
            }
            if (released.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) {
                ready.add(pos);
            } else {
                toWake.add(pos);
            }
        }
        // Servux may have sampled the comparator a few ticks later than the
        // POWERED bit. Restore its latch before any downstream diode reads it.
        for (BlockPos pos : ready) {
            LevelChunk chunk = SandboxSession.loadedChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) continue;
            BlockState state = chunk.getBlockState(pos);
            if (state.is(Blocks.COMPARATOR) && !edited.test(pos)
                    && chunk.getBlockEntity(pos) instanceof ComparatorBlockEntity comparator) {
                alignComparator(level, pos, state, comparator, edited);
            }
        }
        // The batch is bounded by the captured queue. Splitting it on a wall-clock
        // deadline loses the remaining edge delays and starts half a circuit a tick late.
        order.accept(ready);
        wake(level, new java.util.ArrayDeque<>(ready), ready.size(), 0, frameTime, timing);
    }

    private static void alignComparator(ServerLevel level, BlockPos pos, BlockState state,
                                        ComparatorBlockEntity comparator, Predicate<BlockPos> edited) {
        boolean powered = state.getValue(BlockStateProperties.POWERED);
        if (powered == (comparator.getOutputSignal() > 0)) return;
        if (!powered) {
            comparator.setOutputSignal(0);
            return;
        }
        // A direct output wire can preserve the old signal even when the
        // input has already changed. Avoid guessing on shared wire networks.
        Direction output = state.getValue(ComparatorBlock.FACING).getOpposite();
        BlockPos wire = pos.relative(output);
        LevelChunk chunk = SandboxSession.loadedChunk(level, wire.getX() >> 4, wire.getZ() >> 4);
        if (chunk == null || edited.test(wire)) return;
        BlockState dust = chunk.getBlockState(wire);
        if (!dust.is(Blocks.REDSTONE_WIRE)) return;
        int signal = dust.getValue(BlockStateProperties.POWER);
        if (signal == 0) return;
        for (Direction side : Direction.values()) {
            if (side == output.getOpposite()) continue;
            BlockPos neighbour = wire.relative(side);
            LevelChunk other = SandboxSession.loadedChunk(level, neighbour.getX() >> 4, neighbour.getZ() >> 4);
            if (other == null) return;
            BlockState adjacent = other.getBlockState(neighbour);
            if (adjacent.is(Blocks.REDSTONE_WIRE) || adjacent.isSignalSource()) return;
            if (side.getAxis().isHorizontal()
                    && (other.getBlockState(neighbour.above()).is(Blocks.REDSTONE_WIRE)
                    || other.getBlockState(neighbour.below()).is(Blocks.REDSTONE_WIRE))) return;
            if (adjacent.isRedstoneConductor(level, neighbour)) {
                for (Direction incoming : Direction.values()) {
                    if (incoming == side.getOpposite()) continue;
                    BlockPos source = neighbour.relative(incoming);
                    LevelChunk next = SandboxSession.loadedChunk(level, source.getX() >> 4, source.getZ() >> 4);
                    if (next == null || next.getBlockState(source).getDirectSignal(level, source, incoming) > 0) return;
                }
            }
        }
        comparator.setOutputSignal(signal);
    }

    private void wake(ServerLevel level, java.util.Queue<BlockPos> queue, int maxWakeups, long budgetNanos, long frameTime, java.util.function.ToIntBiFunction<BlockPos, BlockState> timing) {
        if (queue.isEmpty()) {
            return;
        }
        int checked = 0;
        int wokeCount = 0;
        int waiting = queue.size();
        long until = System.nanoTime() + budgetNanos;
        while (checked < waiting && wokeCount < maxWakeups && (budgetNanos == 0 || System.nanoTime() < until)) {
            BlockPos pos = queue.poll();
            if (pos == null) {
                break;
            }
            checked++;
            int chunkX = pos.getX() >> 4;
            int chunkZ = pos.getZ() >> 4;
            LevelChunk chunk = SandboxSession.loadedChunk(level, chunkX, chunkZ);
            if (chunk == null || !SandboxSession.chunkMayTick(level, ChunkPos.asLong(chunkX, chunkZ))) {
                toWake.add(pos);
                continue;
            }
            BlockState state = chunk.getBlockState(pos);
            Block block = state.getBlock();
            if ((block instanceof DiodeBlock || block instanceof RedstoneTorchBlock || state.is(Blocks.REDSTONE_LAMP))
                    && !SandboxSession.chunksBesideLoaded(level, chunkX, chunkZ)) {
                // A diode or torch decides from the signals around it. With a neighbour chunk not
                // loaded yet the signals read as zero, which would look like a state that needs
                // changing and could pulse a quiet machine. Wait until the neighbours are there.
                toWake.add(pos);
                continue;
            }
            wakeQueued.remove(pos.asLong());
            boolean woke = false;
            int edgeDelay = block instanceof ObserverBlock || block instanceof DiodeBlock
                    || block instanceof RedstoneTorchBlock || state.is(Blocks.REDSTONE_LAMP)
                    ? timing.applyAsInt(pos, state) : 0;
            if (edgeDelay < 0 && (!(block instanceof ObserverBlock) || !state.getValue(ObserverBlock.POWERED))) {
                continue;
            }
            if (edgeDelay > 0 || needsWakeNow(level, pos, state, frameTime)) {
                if (!level.getBlockTicks().hasScheduledTick(pos, block)) {
                    int delay = wakeDelay(state);
                    int remaining = edgeDelay > 0 ? edgeDelay : remainingDelay(frameTime, pos, state, delay);
                    if (block instanceof DiodeBlock diode) {
                        TickPriority priority = diode.shouldPrioritize(level, pos, state) ? TickPriority.EXTREMELY_HIGH
                                : block instanceof RepeaterBlock && state.getValue(RepeaterBlock.POWERED)
                                ? TickPriority.VERY_HIGH : TickPriority.HIGH;
                        level.scheduleTick(pos, block, remaining, priority);
                    } else {
                        level.scheduleTick(pos, block, remaining);
                    }
                    woke = true;
                }
            }
            FluidState fluid = state.getFluidState();
            if (!fluid.isEmpty() && !fluid.isSource()) {
                Fluid type = fluid.getType();
                if (!level.getFluidTicks().hasScheduledTick(pos, type)) {
                    level.scheduleTick(pos, type, remainingFluidDelay(frameTime, pos, 5));
                    woke = true;
                }
            }
            if (woke) {
                wokeCount++;
            }
        }
    }

    /**
     * How much of a component's scheduled delay is left, estimated from when the client last saw its
     * state (or a neighbour that feeds it) change. Without history the whole delay is used, which is
     * the previous behaviour; with history a repeater caught mid-delay resumes on the real tick
     * instead of starting its delay again from the takeover moment.
     */
    private static int remainingDelay(long frameTime, BlockPos pos, BlockState state, int delay) {
        Block block = state.getBlock();
        long changedAt;
        if (block instanceof DiodeBlock || block instanceof RedstoneTorchBlock || state.is(Blocks.REDSTONE_LAMP)) {
            changedAt = RecentBlockChanges.latestAround(pos);
        } else if (block instanceof ObserverBlock && !state.getValue(ObserverBlock.POWERED)) {
            changedAt = RecentBlockChanges.at(pos.relative(state.getValue(ObserverBlock.FACING)));
        } else {
            changedAt = RecentBlockChanges.at(pos);
        }
        if (changedAt == Long.MIN_VALUE) {
            return delay;
        }
        long elapsed = frameTime - changedAt;
        if (elapsed < 0 || elapsed > delay + 2L) {
            return delay;
        }
        return (int) Math.max(1L, delay - elapsed);
    }

    /** The same estimate for a flowing fluid, whose next spread is normally five ticks after a change. */
    private static int remainingFluidDelay(long frameTime, BlockPos pos, int delay) {
        long changedAt = RecentBlockChanges.at(pos);
        if (changedAt == Long.MIN_VALUE) {
            return delay;
        }
        long elapsed = frameTime - changedAt;
        if (elapsed < 0 || elapsed > delay + 2L) {
            return delay;
        }
        return (int) Math.max(1L, delay - elapsed);
    }

    /**
     * Whether this block right now is caught in the middle of a scheduled action. Scheduling a tick on
     * a DiodeBlock whose POWERED state already agrees with its input, or on a stable redstone torch,
     * would make vanilla's tick handler treat it as a pending transition and fire it once. That would
     * pulse every quiet repeater/comparator when the sandbox is entered. Only components whose state
     * disagrees with what their inputs say are scheduled.
     */
    private static boolean needsWakeNow(ServerLevel level, BlockPos pos, BlockState state, long frameTime) {
        Block block = state.getBlock();
        if (state.is(Blocks.REDSTONE_LAMP)) {
            return state.getValue(BlockStateProperties.LIT) && !level.hasNeighborSignal(pos);
        }
        if (block instanceof DiodeBlock diode) {
            if (diode.isLocked(level, pos, state)) {
                return false;
            }
            if (diode instanceof ComparatorBlock comparator
                    && level.getBlockEntity(pos) instanceof ComparatorBlockEntity stored
                    && ((ComparatorBlockInvoker) comparator).oleland$calculateOutputSignal(level, pos, state)
                    != stored.getOutputSignal()) {
                return true;
            }
            boolean powered = state.getValue(BlockStateProperties.POWERED);
            return powered != ((DiodeBlockInvoker) (Object) diode).oleland$shouldTurnOn(level, pos, state);
        }
        if (block instanceof RedstoneTorchBlock torch) {
            boolean lit = state.getValue(BlockStateProperties.LIT);
            boolean signal = ((RedstoneTorchBlockInvoker) (Object) torch).oleland$hasNeighborSignal(level, pos, state);
            return lit == signal;
        }
        if (block instanceof ObserverBlock) {
            if (state.getValue(ObserverBlock.POWERED)) {
                return true;
            }
            Direction facing = state.getValue(ObserverBlock.FACING);
            BlockPos front = pos.relative(facing);
            long edge = RecentBlockChanges.at(front);
            if (edge == Long.MIN_VALUE || edge <= RecentBlockChanges.at(pos)) {
                return false;
            }
            LevelChunk other = SandboxSession.loadedChunk(level, front.getX() >> 4, front.getZ() >> 4);
            if (other == null) {
                return false;
            }
            // A change on the watched face schedules an observer two ticks later, even
            // when the observer was still dark at the snapshot (e.g. a note block chain).
            if (edge <= frameTime && frameTime - edge < 2) {
                return true;
            }
            BlockState watched = other.getBlockState(front);
            return watched.getBlock() instanceof ObserverBlock
                    && watched.getValue(ObserverBlock.FACING) == facing.getOpposite();
        }
        if (block instanceof ButtonBlock
                || block instanceof BasePressurePlateBlock || block instanceof TripWireBlock) {
            return state.hasProperty(BlockStateProperties.POWERED) && state.getValue(BlockStateProperties.POWERED);
        }
        if (block instanceof DispenserBlock) {
            return state.hasProperty(DispenserBlock.TRIGGERED) && state.getValue(DispenserBlock.TRIGGERED);
        }
        return block instanceof TripWireHookBlock;
    }

    /**
     * The section's biomes, each swapped for the biome of the same id in the sandbox world. The numbers
     * a biome is sent by are only meaningful within one registry, so they cannot be copied by value.
     */
    private PalettedContainer<Holder<Biome>> withLocalBiomes(LevelChunkSection section) {
        PalettedContainer<Holder<Biome>> local = containers.createForBiomes();
        Map<Holder<Biome>, Holder<Biome>> swapped = new HashMap<>();
        for (int x = 0; x < BIOME_CELLS; x++) {
            for (int y = 0; y < BIOME_CELLS; y++) {
                for (int z = 0; z < BIOME_CELLS; z++) {
                    Holder<Biome> biome = section.getNoiseBiome(x, y, z);
                    Holder<Biome> replacement = swapped.computeIfAbsent(biome, this::localBiome);
                    local.set(x, y, z, replacement);
                }
            }
        }
        return local;
    }

    /** The biome as the sandbox world knows it; local plains when the sandbox does not have it. */
    private Holder<Biome> localBiome(Holder<Biome> biome) {
        return biome.unwrapKey().flatMap(biomes::get).<Holder<Biome>>map(local -> local)
                .orElseGet(containers::defaultBiome);
    }

    /** The snapshot did not include any mobs, so nothing is placed when a chunk is generated. */
    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
    }
}
