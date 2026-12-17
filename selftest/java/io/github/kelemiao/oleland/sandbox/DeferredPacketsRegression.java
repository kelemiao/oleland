package io.github.kelemiao.oleland.sandbox;

import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.LinkedHashMap;
import java.util.Map;

/** Regression checks for replaying several positions carried by one section update. */
public final class DeferredPacketsRegression {
    private DeferredPacketsRegression() {
    }

    /**
     * Returns a failure description, or {@code null} when every change survived and the later update
     * to one of the positions is the state finally replayed there.
     */
    public static String failure(Level level, BlockPos around) {
        SectionPos sectionPos = SectionPos.of(around);
        LevelChunkSection section = level.getChunk(sectionPos.x(), sectionPos.z())
                .getSection(level.getSectionIndex(around.getY()))
                .copy();
        BlockPos first = new BlockPos(sectionPos.minBlockX() + 1, sectionPos.minBlockY() + 2, sectionPos.minBlockZ() + 3);
        BlockPos second = new BlockPos(sectionPos.minBlockX() + 4, sectionPos.minBlockY() + 5, sectionPos.minBlockZ() + 6);
        BlockPos third = new BlockPos(sectionPos.minBlockX() + 9, sectionPos.minBlockY() + 10, sectionPos.minBlockZ() + 11);
        BlockState diamond = Blocks.DIAMOND_BLOCK.defaultBlockState();
        BlockState emerald = Blocks.EMERALD_BLOCK.defaultBlockState();
        BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
        BlockState iron = Blocks.IRON_BLOCK.defaultBlockState();
        put(section, sectionPos, first, diamond);
        put(section, sectionPos, second, emerald);
        put(section, sectionPos, third, gold);

        ShortOpenHashSet positions = new ShortOpenHashSet();
        positions.add(SectionPos.sectionRelativePos(first));
        positions.add(SectionPos.sectionRelativePos(second));
        positions.add(SectionPos.sectionRelativePos(third));

        DeferredPackets queue = new DeferredPackets();
        queue.keep(new ClientboundSectionBlocksUpdatePacket(sectionPos, positions, section));
        queue.keep(new ClientboundBlockUpdatePacket(second, iron));

        Map<BlockPos, BlockState> replayed = new LinkedHashMap<>();
        queue.replay(packet -> {
            if (packet instanceof ClientboundBlockUpdatePacket update) {
                replayed.put(update.getPos(), update.getBlockState());
            }
        });
        if (queue.received() != 2) {
            return "two network packets were counted as " + queue.received();
        }
        if (!diamond.equals(replayed.get(first))) {
            return "the first position replayed as " + replayed.get(first) + " instead of " + diamond;
        }
        if (!iron.equals(replayed.get(second))) {
            return "the updated position replayed as " + replayed.get(second) + " instead of " + iron;
        }
        if (!gold.equals(replayed.get(third))) {
            return "the last position replayed as " + replayed.get(third) + " instead of " + gold;
        }
        return null;
    }

    private static void put(LevelChunkSection section, SectionPos sectionPos, BlockPos pos, BlockState state) {
        section.setBlockState(SectionPos.sectionRelative(pos.getX()), SectionPos.sectionRelative(pos.getY()),
                SectionPos.sectionRelative(pos.getZ()), state);
    }
}
