package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot.BlockEntityData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.List;

public final class SnapshotRegression {
    private SnapshotRegression() {}

    public static boolean verify() {
        var rows = new ArrayList<BlockEntityData>();
        for (int i = 0; i < 1025; ++i) {
            rows.add(new BlockEntityData(new BlockPos(i & 15, i >> 8, (i >> 4) & 15), new CompoundTag()));
        }
        var original = new WorldSnapshot.Chunk(new LevelChunkSection[0], List.copyOf(rows));
        var current = original;
        var tag = new CompoundTag();
        for (int i = rows.size() - 1; i >= 0; --i) {
            tag.putInt("probe", i);
            current = WorldSnapshot.withBlockEntity(current, rows.get(i).pos(), tag);
        }
        var updated = WorldSnapshot.withBlockEntity(current, rows.get(32).pos(), new CompoundTag());
        if (!updated.blockEntities().get(32).tag().isEmpty()) return false;
        for (int i = 0; i < rows.size(); ++i) {
            var row = current.blockEntities().get(i);
            if (!row.pos().equals(rows.get(i).pos()) || row.tag().getIntOr("probe", -1) != i
                    || !original.blockEntities().get(i).tag().isEmpty()) return false;
        }
        var queue = new DeferredPackets();
        var keep = new BlockPos(-1, 1, 0);
        queue.keep(new ClientboundBlockUpdatePacket(keep, Blocks.STONE.defaultBlockState()));
        for (var row : rows) queue.keep(new ClientboundBlockUpdatePacket(row.pos(), Blocks.DIRT.defaultBlockState()));
        DeferredPackets.forgetChunk(queue, new ClientboundForgetLevelChunkPacket(new ChunkPos(0, 0)));
        queue.keep(new ClientboundBlockUpdatePacket(BlockPos.ZERO, Blocks.GOLD_BLOCK.defaultBlockState()));
        queue.keep(new ClientboundBlockUpdatePacket(keep, Blocks.IRON_BLOCK.defaultBlockState()));
        var replayed = new ArrayList<ClientboundBlockUpdatePacket>();
        if (queue.size() != 2) return false;
        queue.replay(packet -> replayed.add((ClientboundBlockUpdatePacket) packet));
        // A replacement occupies its actual later arrival position, and drain consumes
        // the ledger. Test both surviving values, not just the old map's insertion order.
        return queue.size() == 0 && replayed.size() == 2
                && replayed.get(0).getPos().equals(BlockPos.ZERO)
                && replayed.get(0).getBlockState().is(Blocks.GOLD_BLOCK)
                && replayed.get(1).getPos().equals(keep)
                && replayed.get(1).getBlockState().is(Blocks.IRON_BLOCK);
    }
}
