package io.github.kelemiao.oleland.snapshot;

import io.github.kelemiao.oleland.snapshot.WorldSnapshot.BlockEntityData;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;

import java.util.AbstractList;
import java.util.List;
import java.util.RandomAccess;

/**
 * A dense chunk gets many successive Servux replies. Share the position index and unchanged
 * pages between immutable versions so workers already generating terrain keep a stable view.
 */
final class BlockEntityPages extends AbstractList<BlockEntityData> implements RandomAccess {
    private static final int SHIFT = 5;
    private static final int WIDTH = 1 << SHIFT;
    private final Long2IntOpenHashMap positions;
    private final BlockEntityData[][] pages;
    private final int size;

    BlockEntityPages(List<BlockEntityData> source) {
        size = source.size();
        positions = new Long2IntOpenHashMap(size);
        positions.defaultReturnValue(-1);
        pages = new BlockEntityData[(size + WIDTH - 1) >>> SHIFT][];
        for (int i = 0; i < size; ++i) {
            if ((i & (WIDTH - 1)) == 0) pages[i >>> SHIFT] = new BlockEntityData[Math.min(WIDTH, size - i)];
            BlockEntityData value = source.get(i);
            positions.put(value.pos().asLong(), i);
            pages[i >>> SHIFT][i & (WIDTH - 1)] = value;
        }
    }

    private BlockEntityPages(BlockEntityPages previous, int at, BlockEntityData value) {
        size = previous.size;
        positions = previous.positions;
        pages = previous.pages.clone();
        int page = at >>> SHIFT;
        pages[page] = pages[page].clone();
        pages[page][at & (WIDTH - 1)] = value;
    }

    int index(BlockPos pos) { return positions.get(pos.asLong()); }
    boolean unique() { return positions.size() == size; }

    BlockEntityPages replace(int index, BlockEntityData value) {
        return new BlockEntityPages(this, index, value);
    }

    @Override public BlockEntityData get(int index) {
        java.util.Objects.checkIndex(index, size);
        return pages[index >>> SHIFT][index & (WIDTH - 1)];
    }

    @Override public int size() { return size; }
}
