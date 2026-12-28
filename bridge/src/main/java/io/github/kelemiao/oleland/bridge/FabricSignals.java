package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.kernel.execution.SignalTrace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** A source-thread-only recorder. An unloaded chunk never receives a ticket to satisfy a probe. */
final class FabricSignals {
    private List<SignalTrace.Point> points = List.of();
    private final ArrayDeque<SignalTrace.Frame> frames = new ArrayDeque<>();
    private long generation, last = -1;

    SignalTrace configure(MinecraftServer server, List<SignalTrace.Point> requested) {
        owned(server);
        points = SignalTrace.validatePoints(requested);
        frames.clear();
        generation++;
        last = -1;
        tick(server);
        return read(server);
    }

    SignalTrace read(MinecraftServer server) {
        owned(server);
        return new SignalTrace(generation, points, List.copyOf(frames));
    }

    private static void owned(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Probe read outside its simulation thread");
    }

    void tick(MinecraftServer server) {
        owned(server);
        if (points.isEmpty()) return;
        ServerLevel level = server.overworld();
        long time = level.getGameTime();
        if (last == time) return; // A frozen clock must not produce duplicate ticks.
        if (last > time) throw new IllegalStateException("World game time ran backwards during signal recording");
        last = time;
        var values = new ArrayList<SignalTrace.Sample>(points.size());
        for (var p : points) values.add(inspect(level, p));
        if (frames.size() == SignalTrace.LIMIT) frames.removeFirst();
        frames.addLast(new SignalTrace.Frame(time, values));
    }

    private static SignalTrace.Sample inspect(ServerLevel level, SignalTrace.Point p) {
        var pos = new BlockPos(p.x(), p.y(), p.z());
        LevelChunk chunk = level.getChunkSource().getChunkNow(p.x() >> 4, p.z() >> 4);
        if (chunk == null || level.isOutsideBuildHeight(pos)) return SignalTrace.Sample.UNLOADED;
        var state = chunk.getBlockState(pos);
        int power = -1;
        if (state.is(Blocks.COMPARATOR)
                && chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) instanceof ComparatorBlockEntity cmp)
            power = cmp.getOutputSignal();
        else if (state.hasProperty(BlockStateProperties.POWER)) power = state.getValue(BlockStateProperties.POWER);
        else if (state.hasProperty(BlockStateProperties.POWERED)) power = state.getValue(BlockStateProperties.POWERED) ? 15 : 0;
        else if (state.hasProperty(BlockStateProperties.EXTENDED)) power = state.getValue(BlockStateProperties.EXTENDED) ? 15 : 0;
        else if (state.hasProperty(BlockStateProperties.LIT)) power = state.getValue(BlockStateProperties.LIT) ? 15 : 0;
        else if (state.hasProperty(BlockStateProperties.ENABLED)) power = state.getValue(BlockStateProperties.ENABLED) ? 0 : 15;
        else if (state.is(Blocks.REDSTONE_BLOCK)) power = 15;
        // Do not call a neighbour query or generate a block entity just to embellish a reading.
        return new SignalTrace.Sample(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), power);
    }
}
