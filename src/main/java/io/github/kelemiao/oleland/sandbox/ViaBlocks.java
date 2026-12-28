package io.github.kelemiao.oleland.sandbox;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Preserve Via identity when the local engine turns a mapped block item into a plain block and back. */
public final class ViaBlocks {
    private record Key(Level level, long pos) {}
    private record Placed(Block block, ItemStack item) {}
    private final Map<Key, Placed> placed = new HashMap<>();
    // Vanilla can ask for loot after it removed the block. Keep the origin only through that tick.
    private final Map<Key, Placed> removed = new HashMap<>();

    public boolean hasIdentities(){return !placed.isEmpty()||!removed.isEmpty();}

    public static boolean translated(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        var tag = data.copyTag();
        for (String key : tag.keySet())
            if (key.startsWith("VB|Protocol") && key.endsWith("|id") && tag.getIntOr(key, -1) >= 0) return true;
        return false;
    }

    // Two distinct wool colours, or wool and real wood, can share the same legacy slab.
    public boolean canCombine(Level level, BlockPos pos, ItemStack stack) {
        var first = placed.get(new Key(level, pos.asLong()));
        if (first == null) return !translated(stack);
        return ItemStack.isSameItemSameComponents(first.item(), stack);
    }

    public void placed(Level level, BlockPos pos, BlockState state, ItemStack stack) {
        if (state.hasBlockEntity() || !stack.is(state.getBlock().asItem()) || !translated(stack)) return;
        var key = new Key(level, pos.asLong());
        removed.remove(key);
        placed.put(key, new Placed(state.getBlock(), stack.copyWithCount(1)));
    }

    void changing(Level level, BlockPos pos, BlockState state) {
        if (placed.isEmpty() && removed.isEmpty()) return;
        var key = new Key(level, pos.asLong());
        removed.remove(key);
        var old = placed.get(key);
        if (old != null && !state.is(old.block())) removed.put(key, placed.remove(key));
    }

    void tick() {
        if (!removed.isEmpty()) removed.clear();
    }

    public ItemStack pick(Level level, BlockPos pos, ItemStack vanilla) {
        if (placed.isEmpty()) return vanilla;
        var origin = placed.get(new Key(level, pos.asLong()));
        return origin != null && vanilla.is(origin.item().getItem()) ? origin.item().copy() : vanilla;
    }

    public List<ItemStack> drops(Level level, BlockPos pos, BlockState state, List<ItemStack> vanilla) {
        if (vanilla.isEmpty() || (placed.isEmpty() && removed.isEmpty())) return vanilla;
        var key = new Key(level, pos.asLong());
        var origin = placed.getOrDefault(key, removed.get(key));
        if (origin == null || !state.is(origin.block())) return vanilla;
        var drops = new ArrayList<>(vanilla);
        for (int i = 0; i < drops.size(); i++) {
            var drop = drops.get(i);
            if (drop.is(origin.item().getItem()) && drop.getComponentsPatch().isEmpty())
                drops.set(i, origin.item().copyWithCount(drop.getCount()));
        }
        return drops;
    }
}
