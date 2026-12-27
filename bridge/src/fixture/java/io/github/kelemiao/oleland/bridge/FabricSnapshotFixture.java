package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.kernel.execution.ClockBridge;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.ticks.TickPriority;

/** Opt-in fixture in a disposable installation. Only the source is populated. */
public final class FabricSnapshotFixture implements DedicatedServerModInitializer {
    @Override public void onInitializeServer() {
        register(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-adjacent.fixture")));
    }

    private static void register(boolean grouped) {
        if (System.getenv(ClockBridge.ENV) == null) return;
        var pos = new ChunkPos(grouped ? -33 : -35, 42);
        var adjacent = new ChunkPos(-32, 42);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            if (FabricBridge.awaited.isEmpty())
                FabricBridge.awaited = grouped ? java.util.List.of(pos, adjacent) : java.util.List.of(pos);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (FabricBridge.rejected) return;
            var level = server.overworld();
            var chest = pos.getBlockAt(4, -58, 3);
            var observer = pos.getBlockAt(grouped ? 15 : 9, -58, 8);
            var lamp = observer.east();
            var water = pos.getBlockAt(6, -57, 11);
            server.tickRateManager().setFrozen(true);
            for (var required : FabricBridge.awaited) {
                level.setChunkForced(required.x, required.z, true);
                level.getChunk(required.x, required.z);
            }
            if (!FabricBridge.restoring) {
                level.setBlock(chest, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.WEST), Block.UPDATE_CLIENTS);
                ((ChestBlockEntity) level.getBlockEntity(chest)).setItem(7, new ItemStack(Items.REDSTONE, 37));
                if (grouped) level.setBlock(lamp, Blocks.REDSTONE_LAMP.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(observer, Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.WEST),
                        Block.UPDATE_CLIENTS);
                level.scheduleTick(observer, Blocks.OBSERVER, 4, TickPriority.HIGH);
                level.setBlock(water, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.scheduleTick(water, Fluids.WATER, 5);
                if (!grouped) rejectBadImports(server);
            }
            if (!(level.getBlockEntity(chest) instanceof ChestBlockEntity box)
                    || box.getItem(7).getCount() != 37 || !box.getItem(7).is(Items.REDSTONE)
                    || level.getBlockState(chest).getValue(ChestBlock.FACING) != Direction.WEST
                    || !level.getBlockState(observer).is(Blocks.OBSERVER)
                    || (grouped && !level.getBlockState(lamp).is(Blocks.REDSTONE_LAMP))
                    || !level.getFluidState(water).is(Fluids.WATER))
                throw new AssertionError("lost blocks or inventory");
            System.out.println("FIXTURE verified inventory, facing, water and observer, restored=" + FabricBridge.restoring);
            long base = level.getGameTime();
            long[] previous = {base};
            ServerTickEvents.END_SERVER_TICK.register(tick -> {
                long now = level.getGameTime();
                if (now == previous[0] || now - base > 20) return;
                previous[0] = now;
                System.out.println("TRACE " + (now - base)
                        + " powered=" + level.getBlockState(observer).getValue(ObserverBlock.POWERED)
                        + (grouped ? " lamp=" + level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT) : "")
                        + " waterBelow=" + !level.getFluidState(water.below()).isEmpty());
            });
        });
    }

    private static void rejectBadImports(MinecraftServer server) {
        try {
            var data = FabricChunkIO.capture(server, -35, 42);
            FabricChunkIO.validateInput(server, FabricChunkIO.encode(-35, 42, data));
            bad(server, data, tag -> tag.putInt("DataVersion", -1));
            bad(server, data, tag -> tag.putInt("xPos", 42));
            bad(server, data, tag -> {
                for (var part : tag.getListOrEmpty("sections")) {
                    var section = (CompoundTag) part;
                    if (!section.contains("block_states")) continue;
                    section.getCompoundOrEmpty("block_states").getListOrEmpty("palette").getCompoundOrEmpty(0)
                            .putString("Name", "oleland:missing_registry_entry");
                    return;
                }
            });
            bad(server, data, tag -> tag.getListOrEmpty("block_entities").clear());
            bad(server, data, tag -> tag.getListOrEmpty("block_ticks").getCompoundOrEmpty(0).putInt("x", 0));
            bad(server, data, tag -> tag.getListOrEmpty("fluid_ticks").getCompoundOrEmpty(0).putInt("p", 9));
            System.out.println("PASS rejected wrong version, coordinate, registry, entity, tick position and priority");
        } catch (IOException invalidFixture) {
            throw new IllegalStateException(invalidFixture);
        }
    }

    private static void bad(MinecraftServer server, CompoundTag source, Consumer<CompoundTag> mutation) throws IOException {
        var tag = source.copy();
        mutation.accept(tag);
        var frame = FabricChunkIO.encode(-35, 42, tag);
        try {
            FabricChunkIO.validateInput(server, frame);
            throw new AssertionError("accepted invalid import");
        } catch (IOException expected) { }
    }
}
