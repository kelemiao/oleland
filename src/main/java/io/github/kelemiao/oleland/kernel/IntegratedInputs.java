package io.github.kelemiao.oleland.kernel;

import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.advancements.criterion.NbtPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A one-session, bounded channel from the original integrated server to the sandbox.
 * Client requests contain only coordinates or a local id + stable UUID. Only the owner
 * reads its world, at END_SERVER_TICK. An unloaded chunk must never acquire a ticket.
 */
public final class IntegratedInputs implements AutoCloseable {
    private static final int CAPACITY = 256;
    private static final int MAX_PER_TICK = 64;
    private static final long BUDGET = 1_000_000L;
    private final MinecraftServer source;
    private final ResourceKey<Level> dimension;
    private final UUID player;
    private record Request(int id, UUID identity, BlockPos block) {}
    public record Copy(int id, BlockPos block, CompoundTag data, long gameTime) {}
    private final ArrayBlockingQueue<Request> requests = new ArrayBlockingQueue<>(CAPACITY);
    private final ArrayBlockingQueue<Copy> copies = new ArrayBlockingQueue<>(CAPACITY);
    private final AtomicInteger outstanding = new AtomicInteger();
    private volatile boolean closed;
    private volatile ChunkPos landing;
    private volatile LandingTicks frame;
    private volatile RuntimeException failure;
    /** Evidence from landing queues, not a claim about the entire client-sampled world. */
    public record Restored(long tick,int blocks,int fluids,int events,int loadedSourceChunks,int inactiveSourceChunks,
                           int sourcePendingWithoutOrder,int sourceAmbiguousOrders,int targetMissing,int targetMismatch,int targetOverlap) {
        public int skipped(){return targetMissing+targetMismatch+targetOverlap;}
        public int missingSourceChunks(){return 9-loadedSourceChunks;}
    }
    private volatile Restored restored;
    private volatile long firstTick = -1, lastTick = -1;

    public IntegratedInputs(MinecraftServer source, ResourceKey<Level> dimension, UUID player) {
        this.source = source;
        this.dimension = dimension;
        this.player = player;
    }

    public long firstTick() { return firstTick; }
    public long lastTick() { return lastTick; }
    public int pending() { return closed ? 0 : outstanding.get(); }

    public void requestFrame(ChunkPos centre) { landing = centre; }

    public boolean ready() {
        if (failure != null) throw new IllegalStateException("Integrated capture failed", failure);
        return frame != null;
    }

    public Restored restored() { return restored; }

    public void restore(ServerLevel target) {
        if (closed || target.getServer() == source || !target.getServer().isSameThread()
                || restored != null || frame == null) throw new IllegalStateException("Invalid landing target");
        restored = frame.apply(target);
    }

    // Only the client produces requests. Reserve a response slot before publishing.
    public void block(BlockPos pos) { enqueue(new Request(-1, null, pos.immutable())); }
    public void entity(int id, UUID identity) { enqueue(new Request(id, identity, null)); }
    private void enqueue(Request request) {
        if (closed) return;
        if (outstanding.incrementAndGet() > CAPACITY || !requests.offer(request)) {
            outstanding.decrementAndGet();
            throw new IllegalStateException("Integrated capture budget exceeded");
        }
        if (closed) requests.clear();
    }

    public void atTickEnd(MinecraftServer owner) {
        if (source != owner || closed || failure != null || !owner.isSameThread()) return;
        ChunkPos centre = landing;
        if (centre == null || (frame != null && requests.isEmpty())) return;
        var host = owner.getPlayerList().getPlayer(player);
        ServerLevel level = host != null && host.level().dimension() == dimension ? host.level() : null;
        if (frame == null) {
            if (level == null) {
                failure = new IllegalStateException("Integrated player or dimension changed before handoff");
                return;
            }
            try {
                frame = LandingTicks.capture(level, centre);
            } catch (RuntimeException ex) {
                failure = ex;
                return;
            }
        }
        long now = level == null ? -1 : level.getGameTime();
        long start = System.nanoTime();
        int count = Math.min(MAX_PER_TICK, requests.size());
        for (int i = 0; i < count && !closed; i++) {
            Request request = requests.poll();
            if (request == null) return;
            CompoundTag tag = null;
            if (level != null) {
                try {
                    tag = read(level, request);
                } catch (RuntimeException ex) {
                    OlelandClient.LOGGER.warn("Could not copy one integrated input at tick {}", now, ex);
                }
                if (firstTick < 0) firstTick = now;
                lastTick = now;
            }
            // Outstanding counts requests, in-flight copies and unread responses together.
            copies.add(new Copy(request.id(), request.block(), tag, now));
            if (closed) copies.clear();
            if (System.nanoTime() - start >= BUDGET) return;
        }
    }

    private static CompoundTag read(ServerLevel level, Request request) {
        BlockPos pos = request.block();
        if (pos != null) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return null;
            var block = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
            return block == null || block.isRemoved() ? null
                    : block.saveWithFullMetadata(level.registryAccess()).copy();
        }
        Entity entity = level.getEntity(request.id());
        if (entity == null || entity.isRemoved() || entity instanceof Player
                || !entity.getUUID().equals(request.identity())) return null;
        CompoundTag result = NbtPredicate.getEntityTagToCompare(entity).copy();
        result.putString("id", EntityType.getKey(entity.getType()).toString());
        return result;
    }

    public Copy poll() {
        Copy copy = copies.poll();
        if (copy != null) outstanding.decrementAndGet();
        return closed ? null : copy;
    }

    @Override public void close() {
        closed = true;
        requests.clear();
        copies.clear();
    }
}
