package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.kernel.execution.ClockBridge;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.gamerules.GameRules;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeWeatherAccess;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.ticks.TickPriority;

/** Opt-in fixture in a disposable installation. Only the source is populated. */
public final class FabricSnapshotFixture implements DedicatedServerModInitializer {
    @Override public void onInitializeServer() {
        if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-named-rng.fixture"))){
            if(System.getenv(ClockBridge.ENV)!=null)NamedRandomFixture.register();
            return;
        }
        if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-phase-observe.fixture"))){
            if(System.getenv(ClockBridge.ENV)==null)PhaseObserveFixture.register();
            return;
        }
        if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-rail-phase.fixture"))){
            if(System.getenv(ClockBridge.ENV)!=null)RailPhaseFixture.register();
            return;
        }
        if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-phase-race.fixture"))){
            if(System.getenv(ClockBridge.ENV)!=null) PhaseRaceFixture.register();
            return;
        }
        if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-paper-active.fixture"))){
            if(System.getenv(ClockBridge.ENV)==null)return;
            FabricPlayerFixture.register(true);paperActive();return;
        }
        if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-static-terrain.fixture"))){
            if(System.getenv(ClockBridge.ENV)==null)return;
            FabricPlayerFixture.register(true);
            staticTerrain();
            return;
        }
        if (java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-context-drift.fixture"))) {
            if(System.getenv(ClockBridge.ENV)==null)return;
            net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler,sender,host)->{
                host.overworld().setDayTime(host.overworld().getDayTime()+11);
                System.out.println("FIXTURE changed native day time during login");
            });
            return;
        }
        if (java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-drift.fixture"))) {
            if (System.getenv(ClockBridge.ENV) == null) return;
            // Simulate a listener changing the machine after startup verification, while the clock is frozen.
            net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, host) -> {
                var box = (ChestBlockEntity) host.overworld().getBlockEntity(new ChunkPos(-33, 42).getBlockAt(4, -58, 3));
                box.setItem(7, new ItemStack(Items.REDSTONE, 36));
                System.out.println("FIXTURE changed container during login");
            });
            return;
        }
        boolean grouped = java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-adjacent.fixture"));
        boolean player = java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-player.fixture"));
        if (player) FabricPlayerFixture.register(grouped);
        if (!player || grouped) register(grouped);
    }

    private static void paperActive(){
        var chunk=new ChunkPos(-33,42);
        ServerLifecycleEvents.SERVER_STARTING.register(server->{
            if(FabricBridge.awaited.isEmpty())FabricBridge.awaited=List.of(chunk);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            if(FabricBridge.rejected)return;
            var level=server.overworld();server.tickRateManager().setFrozen(true);
            level.setChunkForced(chunk.x,chunk.z,true);level.getChunk(chunk.x,chunk.z);
            level.getGameRules().set(GameRules.SPAWN_MOBS,false,server);
            level.getGameRules().set(GameRules.SPAWN_MONSTERS,false,server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER,false,server);
            level.getGameRules().set(GameRules.RANDOM_TICK_SPEED,0,server);
            level.getGameRules().set(GameRules.ADVANCE_TIME,true,server);
            level.setDayTime(6000L);
            var data=server.getWorldData().overworldData();data.setRaining(false);data.setThundering(false);
            data.setClearWeatherTime(12345);data.setRainTime(23456);data.setThunderTime(34567);
            level.setRainLevel(0);level.setThunderLevel(0);
            var weather=(NativeWeatherAccess)(Object)level;weather.oleland$oldRain(0);weather.oleland$oldThunder(0);
            var piston=chunk.getBlockAt(6,64,6);var observer=chunk.getBlockAt(6,64,10);
            level.setBlock(piston.east(),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
            level.setBlock(piston.west(),Blocks.REDSTONE_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS);
            level.setBlock(piston,Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING,Direction.EAST),Block.UPDATE_CLIENTS);
            level.blockEvent(piston,Blocks.PISTON,0,Direction.EAST.get3DDataValue());
            level.setBlock(observer,Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING,Direction.WEST),Block.UPDATE_CLIENTS);
            level.scheduleTick(observer,Blocks.OBSERVER,4,TickPriority.HIGH);
            System.out.println("FIXTURE actual native pending piston event and scheduled high-priority observer tick");
            long base=level.getGameTime();var negative=new ItemEntity[1];boolean[] edge={false};
            ServerTickEvents.END_SERVER_TICK.register(tick->{
                long elapsed=level.getGameTime()-base;
                if(elapsed==11&&negative[0]==null){
                    var at=chunk.getBlockAt(10,70,10);
                    var item=new ItemEntity(level,at.getX()+0.5,at.getY(),at.getZ()+0.5,new ItemStack(Items.IRON_INGOT,1),0,0,0);
                    item.setPickUpDelay(100);if(!level.addFreshEntity(item))throw new AssertionError("Actual unsupported entity did not spawn");
                    negative[0]=item;System.out.println("FIXTURE actual unsupported item entity inserted after verified source timeline");
                }
                if(elapsed==12&&!edge[0]){
                    edge[0]=true;if(negative[0]!=null)negative[0].discard();
                    var at=chunk.getBlockAt(12,64,9);
                    for(int d=1;d<=3;d++)level.setBlock(at.east(d),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
                    level.setBlock(at.west(),Blocks.REDSTONE_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS);
                    level.setBlock(at,Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING,Direction.EAST),Block.UPDATE_CLIENTS);
                    level.blockEvent(at,Blocks.PISTON,0,Direction.EAST.get3DDataValue());
                    System.out.println("FIXTURE actual unsupported piston chain reaches native chunk edge");
                }
            });
        });
    }

    private static void staticTerrain(){
        var first=new ChunkPos(-33,42);var distant=new ChunkPos(31,42);
        ServerLifecycleEvents.SERVER_STARTING.register(server->{
            if(FabricBridge.awaited.isEmpty())FabricBridge.awaited=List.of(first,distant);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            if(FabricBridge.rejected)return;
            var level=server.overworld();
            server.tickRateManager().setFrozen(true);
            level.getGameRules().set(GameRules.SPAWN_MOBS,false,server);
            for(var chunk:List.of(first,distant)){level.setChunkForced(chunk.x,chunk.z,true);level.getChunk(chunk.x,chunk.z);}
            var a=first.getBlockAt(2,64,2);var b=distant.getBlockAt(2,64,2);
            // Real static vanilla blocks and two independently located closed containers.
            for(var pos:List.of(a,b,first.getBlockAt(4,64,4),distant.getBlockAt(4,64,4)))
                level.setBlock(pos.below(),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
            level.setBlock(a,Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.WEST),Block.UPDATE_CLIENTS);
            level.setBlock(b,Blocks.BARREL.defaultBlockState(),Block.UPDATE_CLIENTS);
            var chest=(net.minecraft.world.Container)level.getBlockEntity(a);
            var barrel=(net.minecraft.world.Container)level.getBlockEntity(b);
            chest.setItem(3,new ItemStack(Items.IRON_INGOT,17));chest.setItem(21,new ItemStack(Items.LAPIS_LAZULI,9));
            barrel.setItem(0,new ItemStack(Items.COPPER_INGOT,12));barrel.setItem(26,new ItemStack(Items.QUARTZ,23));
            chest.setChanged();barrel.setChanged();
            level.setBlock(first.getBlockAt(4,64,4),Blocks.GOLD_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS);
            level.setBlock(distant.getBlockAt(4,64,4),Blocks.REDSTONE_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS);
            System.out.println("FIXTURE actual static terrain, chest/barrel, gold/redstone in distant chunks");
        });
    }

    private static void register(boolean grouped) {
        if (System.getenv(ClockBridge.ENV) == null) return;
        var pos = new ChunkPos(grouped ? -33 : -35, 42);
        var adjacent = new ChunkPos(-32, 42);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            if (FabricBridge.awaited.isEmpty())
                FabricBridge.awaited = grouped ? List.of(pos, adjacent) : List.of(pos);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (FabricBridge.rejected) return;
            var level = server.overworld();
            var chest = pos.getBlockAt(4, -58, 3);
            var observer = pos.getBlockAt(grouped ? 15 : 9, -58, 8);
            var lamp = observer.east();
            var water = pos.getBlockAt(6, -57, 11);
            var hopper = pos.getBlockAt(10, -57, 12);
            var piston = pos.getBlockAt(14, -58, 3);
            // Right, left, right deliberately differs from both possible chunk traversal orders.
            var pending = List.of(adjacent.getBlockAt(7, -58, 6), pos.getBlockAt(2, -58, 13),
                    adjacent.getBlockAt(7, -58, 12));
            server.tickRateManager().setFrozen(true);
            for (var required : FabricBridge.awaited) {
                level.setChunkForced(required.x, required.z, true);
                level.getChunk(required.x, required.z);
            }
            if (!FabricBridge.restoring) {
                if(grouped&&java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-player.fixture"))){
                    level.setDayTime(13791);
                    server.setDifficulty(Difficulty.HARD,true);server.setDifficultyLocked(true);
                    var primary=server.getWorldData().overworldData();
                    primary.setRaining(true);primary.setThundering(true);
                    primary.setClearWeatherTime(0);primary.setRainTime(1200);primary.setThunderTime(900);
                    level.setRainLevel(.35F);level.setThunderLevel(.22F);
                    var raw=(NativeWeatherAccess)(Object)level;
                    raw.oleland$oldRain(.30F);raw.oleland$oldThunder(.19F);
                    var rules=level.getGameRules();
                    rules.set(GameRules.ADVANCE_TIME,true,server);rules.set(GameRules.ADVANCE_WEATHER,true,server);
                    rules.set(GameRules.RANDOM_TICK_SPEED,7,server);
                    rules.set(GameRules.SPAWN_MOBS,false,server);rules.set(GameRules.SPAWN_MONSTERS,false,server);
                    rules.set(GameRules.MOB_GRIEFING,false,server);
                    rules.set(GameRules.NATURAL_HEALTH_REGENERATION,false,server);
                    rules.set(GameRules.KEEP_INVENTORY,true,server);
                    rules.set(GameRules.WATER_SOURCE_CONVERSION,false,server);
                    rules.set(GameRules.PLAYERS_SLEEPING_PERCENTAGE,37,server);
                    var border=level.getWorldBorder();
                    border.setCenter(-500,670);border.setSize(4096);border.setSafeZone(3.5);
                    border.setDamagePerBlock(.75);border.setWarningBlocks(9);border.setWarningTime(31);
                    System.out.println("FIXTURE set actual nondefault native world context");
                }
                level.setBlock(chest, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.WEST), Block.UPDATE_CLIENTS);
                ((ChestBlockEntity) level.getBlockEntity(chest)).setItem(7, new ItemStack(Items.REDSTONE, 37));
                if (grouped) {
                    for (var at : pending) {
                        level.setBlock(at.east(), Blocks.DIORITE.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(at, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST),
                                Block.UPDATE_CLIENTS);
                    }
                    level.setBlock(lamp, Blocks.REDSTONE_LAMP.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(hopper.below(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(hopper, Blocks.HOPPER.defaultBlockState(), Block.UPDATE_CLIENTS);
                    ((HopperBlockEntity) level.getBlockEntity(hopper)).setItem(0, new ItemStack(Items.COPPER_INGOT, 6));
                    level.setBlock(piston.east(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(piston, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST),
                            Block.UPDATE_CLIENTS);
                    level.setBlock(piston.west(), Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.WEST),
                            Block.UPDATE_CLIENTS);
                    level.scheduleTick(piston.west(), Blocks.OBSERVER, 3);
                }
                level.setBlock(observer, Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.WEST),
                        Block.UPDATE_CLIENTS);
                level.scheduleTick(observer, Blocks.OBSERVER, 4, TickPriority.HIGH);
                level.setBlock(water, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.scheduleTick(water, Fluids.WATER, 5);
            }
            if (!(level.getBlockEntity(chest) instanceof ChestBlockEntity box)
                    || box.getItem(7).getCount() != 37 || !box.getItem(7).is(Items.REDSTONE)
                    || level.getBlockState(chest).getValue(ChestBlock.FACING) != Direction.WEST
                    || !level.getBlockState(observer).is(Blocks.OBSERVER)
                    || (grouped && !level.getBlockState(lamp).is(Blocks.REDSTONE_LAMP))
                    || !level.getFluidState(water).is(Fluids.WATER))
                throw new AssertionError("lost blocks or inventory");
            System.out.println("FIXTURE verified inventory, facing, water and observer, restored=" + FabricBridge.restoring);
            boolean[] inspected = {false};
            long base = level.getGameTime();
            long[] previous = {base};
            ServerTickEvents.END_SERVER_TICK.register(tick -> {
                long now = level.getGameTime();
                if (FabricBridge.ready && !inspected[0]) {
                    inspected[0] = true;
                    if (!grouped && !FabricBridge.restoring) rejectBadImports(server);
                    // Insert after BOTH chunks start ticking, so chunk activation cannot reorder them.
                    if (grouped && !FabricBridge.restoring) {
                        // Construct first and add last. Vanilla staggers grounded item motion by runtime id.
                        var pad = pos.getBlockAt(6, 12, 5);
                        level.setBlock(pad, Blocks.SMOOTH_STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                        var resting = new ItemEntity(level, pad.getX() + 0.5, pad.getY() + 1, pad.getZ() + 0.5,
                                new ItemStack(Items.EMERALD, 3), 0, 0, 0);
                        resting.setOnGround(true);
                        double boundary = adjacent.getMinBlockX();
                        var charge = new PrimedTnt(level, boundary + 2.25, 36, lamp.getZ() + 0.5, null);
                        charge.setDeltaMovement(-0.55, 0.05, 0);
                        charge.setFuse(73);
                        var item = new ItemEntity(level, boundary - 2.25, 28, lamp.getZ() + 0.5,
                                new ItemStack(Items.AMETHYST_SHARD, 17), 0.55, 0.04, 0);
                        item.setPickUpDelay(38);
                        if (!level.addFreshEntity(charge) || !level.addFreshEntity(item) || !level.addFreshEntity(resting))
                            throw new AssertionError("fixture entities did not spawn");
                        // Use vanilla falling-block creation from a real placed block. Its initial
                        // position is left of the region-file boundary and it will land on the right.
                        var sandSource = pos.getBlockAt(13, -51, 14);
                        level.setBlock(sandSource, Blocks.SAND.defaultBlockState(), Block.UPDATE_CLIENTS);
                        var sand = FallingBlockEntity.fall(level, sandSource, level.getBlockState(sandSource));
                        sand.setDeltaMovement(0.57, -0.42, 0);
                        if (!level.getBlockState(sandSource).isAir() || sand.isRemoved())
                            throw new AssertionError("native falling sand did not start");
                    }
                    if (grouped && FabricBridge.restoring) {
                        System.out.println("RESTORED" + machineTrace(level, hopper, piston, pending));
                        if (level.getBlockEntity(piston.east()) instanceof PistonMovingBlockEntity)
                            rejectBadMotion(server, pos);
                    }
                }
                if (now == previous[0] || now - base > 20) return;
                previous[0] = now;
                if (grouped && !FabricBridge.restoring && now - base == 2) {
                    // The native event pass has already run this tick. Neighbour updates enqueue
                    // three real piston events for the next one, just before the frozen capture.
                    for (var at : pending)
                        level.setBlock(at.below(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
                    checkPending(level, pos, adjacent, pending);
                    checkActive(level, pos, adjacent);
                }
                System.out.println("TRACE " + (now - base)
                        + " powered=" + level.getBlockState(observer).getValue(ObserverBlock.POWERED)
                        + (grouped ? " lamp=" + level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT) : "")
                        + " waterBelow=" + !level.getFluidState(water.below()).isEmpty()
                        + (grouped ? machineTrace(level, hopper, piston, pending) : ""));
            });
        });
    }

    private static CompoundTag entityData(CompoundTag meta) {
        return event(meta, 0).getCompoundOrEmpty("data");
    }

    private static void checkActive(ServerLevel level, ChunkPos left, ChunkPos right) {
        var capture = new FabricActiveEntities();
        var a = new CompoundTag();
        var b = new CompoundTag();
        var plan = new FabricActiveEntities.Import();
        try {
            var player = level.getServer().getPlayerList().getPlayerByName("OlelandProbe");
            capture.attach(level, left, a, player);
            capture.attach(level, right, b, player);
            plan.read(a, left, level);
            plan.read(b, right, level);
        } catch (IOException invalid) {
            throw new AssertionError("active entity frame rejected", invalid);
        }
        var ordered = plan.entities();
        if (ordered.size() != 4 || !"minecraft:tnt".equals(ordered.getFirst().data().getStringOr("id", ""))
                || !"minecraft:falling_block".equals(ordered.getLast().data().getStringOr("id", "")))
            throw new AssertionError("lost original tick order");
        var item = a.getCompoundOrEmpty(FabricActiveEntities.KEY);
        // Missing or mismatched start metadata and a block-entity payload fail closed.
        int testedFalling = 0;
        for (var mutation : List.<Consumer<CompoundTag>>of(
                row -> row.remove("fallingStart"),
                row -> row.putLong("fallingStart", new BlockPos(0,511,0).asLong()),
                row -> row.getCompoundOrEmpty("data").put("TileEntityData",new CompoundTag()),
                row -> row.getCompoundOrEmpty("data").getCompoundOrEmpty("BlockState").putString("Name","minecraft:anvil"))) {
            var bad = a.copy();
            var entries = bad.getCompoundOrEmpty(FabricActiveEntities.KEY).getListOrEmpty("entries");
            var falling = entries.getCompoundOrEmpty(entries.size()-1);
            if (!"minecraft:falling_block".equals(falling.getCompoundOrEmpty("data").getStringOr("id","")))
                throw new AssertionError("falling entity missing from left capture");
            mutation.accept(falling);
            try {
                new FabricActiveEntities.Import().read(bad,left,level);
                throw new AssertionError("invalid falling block accepted");
            } catch (IOException expected) { testedFalling++; }
        }
        System.out.println("PASS " + testedFalling + " rejected falling state mutations");
        List<Consumer<CompoundTag>> mutations = List.of(
                meta -> meta.remove("entries"),
                meta -> meta.putString("epoch", java.util.UUID.randomUUID().toString()),
                meta -> meta.putInt("count", 0),
                meta -> event(meta, 0).put("order", event(item, 0).get("order").copy()),
                meta -> event(meta, 0).putInt("ticks", -1),
                meta -> entityData(meta).put("UUID", entityData(item).get("UUID").copy()),
                meta -> entityData(meta).remove("UUID"),
                meta -> entityData(meta).putString("id", "minecraft:player"),
                meta -> entityData(meta).put("Passengers", new net.minecraft.nbt.ListTag()),
                meta -> entityData(meta).putString("owner", "linked"),
                meta -> entityData(meta).putShort("fuse", (short) 0),
                meta -> entityData(meta).getListOrEmpty("Pos").set(0, net.minecraft.nbt.DoubleTag.valueOf(0.0)),
                meta -> entityData(meta).getListOrEmpty("Motion").set(0, net.minecraft.nbt.DoubleTag.valueOf(Double.NaN)));
        for (var mutation : mutations) {
            var copy = b.copy();
            mutation.accept(copy.getCompoundOrEmpty(FabricActiveEntities.KEY));
            var invalid = new FabricActiveEntities.Import();
            try {
                invalid.read(a, left, level);
                invalid.read(copy, right, level);
                throw new AssertionError("accepted malformed entity frame");
            } catch (IOException expected) { }
        }
        for (int phase : new int[]{-1, 4}) {
            var copy = a.copy();
            var entry = event(copy.getCompoundOrEmpty(FabricActiveEntities.KEY), 0);
            if (phase < 0) entry.remove("itemPhase");
            else entry.putInt("itemPhase", phase);
            try {
                new FabricActiveEntities.Import().read(copy, left, level);
                throw new AssertionError("accepted invalid item phase");
            } catch (IOException expected) { }
        }
        System.out.println("PASS active entity order and " + (mutations.size() + 2) + " rejected entity mutations");
    }

    private static void checkPending(ServerLevel level, ChunkPos left, ChunkPos right, List<BlockPos> order) {
        var capture = new FabricBlockEvents();
        var a = new CompoundTag();
        var b = new CompoundTag();
        if (!capture.attach(level, left, a) || !capture.attach(level, right, b)) throw new AssertionError("missing events");
        var plan = new FabricBlockEvents.Import();
        try {
            plan.read(a, left, level);
            plan.read(b, right, level);
        } catch (IOException failure) {
            throw new AssertionError("valid queue rejected", failure);
        }
        var events = plan.events();
        if (events.size() != order.size()) throw new AssertionError("missing native piston event");
        for (int i = 0; i < events.size(); i++) {
            var event = events.get(i);
            if (!event.pos().equals(order.get(i)) || event.block() != Blocks.PISTON
                    || event.paramA() != 0 || event.paramB() != Direction.EAST.get3DDataValue())
                throw new AssertionError("wrong queue order or payload " + events);
        }
        List<Consumer<CompoundTag>> mutations = List.of(
                data -> data.remove("entries"),
                data -> data.putString("epoch", java.util.UUID.randomUUID().toString()),
                data -> data.putInt("count", 0),
                data -> event(data, 0).putInt("order", 1), // already occupied in left
                data -> event(data, 1).putInt("order", 0),
                data -> event(data, 1).putInt("order", 4096),
                data -> event(data, 0).putInt("x", 0),
                data -> event(data, 0).putInt("y", -65),
                data -> event(data, 0).putString("block", "oleland:missing_block"),
                data -> event(data, 0).putDouble("a", 0.0),
                data -> event(data, 1).remove("b"),
                data -> event(data, 1).putInt("z", event(data, 0).getInt("z").orElseThrow()));
        for (var mutation : mutations) {
            var copy = b.copy();
            mutation.accept(copy.getCompoundOrEmpty(FabricBlockEvents.KEY));
            var invalid = new FabricBlockEvents.Import();
            try {
                invalid.read(a, left, level);
                invalid.read(copy, right, level);
                throw new AssertionError("accepted malformed event queue");
            } catch (IOException expected) { }
        }
        System.out.println("PASS interleaved piston events and " + mutations.size() + " rejected queue mutations");
    }

    private static CompoundTag event(CompoundTag metadata, int index) {
        return metadata.getListOrEmpty("entries").getCompoundOrEmpty(index);
    }

    private static String machineTrace(ServerLevel level, BlockPos hopper, BlockPos piston, List<BlockPos> pending) {
        var from = (HopperBlockEntity) level.getBlockEntity(hopper);
        var to = (ChestBlockEntity) level.getBlockEntity(hopper.below());
        var input = from.getItem(0);
        var output = to.getItem(0);
        if (input.getCount() + output.getCount() != 6 || !input.is(Items.COPPER_INGOT)
                || (!output.isEmpty() && !output.is(Items.COPPER_INGOT))) throw new AssertionError("hopper inventory");
        int cooldown = from.saveWithFullMetadata(level.registryAccess()).getInt("TransferCooldown").orElseThrow();
        return " hopper=" + input.getCount() + "/" + output.getCount() + " cooldown=" + cooldown
                + " base=" + motion(level, piston) + " head=" + motion(level, piston.east())
                + " load=" + motion(level, piston.east(2))
                + " pendingLoads=" + pending.stream().map(at -> motion(level, at.east(2))).toList()
                + entityTrace(level) + sandLanding(level,new ChunkPos(hopper));
    }

    private static String sandLanding(ServerLevel level, ChunkPos left) {
        var hit = new java.util.ArrayList<Integer>();
        for (int x = left.getMinBlockX(); x < left.getMinBlockX()+32; x++)
            if (level.getBlockState(new BlockPos(x,-60,left.getMinBlockZ()+14)).is(Blocks.SAND)) hit.add(x);
        return " landedSand="+hit;
    }

    private static String entityTrace(ServerLevel level) {
        var rows = new java.util.ArrayList<String>();
        for (var entity : level.getAllEntities()) {
            String details;
            if (entity instanceof PrimedTnt charge) details = "tnt/" + charge.getFuse();
            else if (entity instanceof FallingBlockEntity falling)
                details = "sand/" + falling.time + "/" + falling.getStartPos().asLong();
            else if (entity instanceof ItemEntity item && item.getItem().is(Items.AMETHYST_SHARD))
                details = "shard/" + item.getItem().getCount() + "/" + item.getAge();
            else if (entity instanceof ItemEntity item && item.getItem().is(Items.EMERALD))
                details = "resting/" + item.getItem().getCount() + "/" + item.getAge() + "/" + item.onGround();
            else continue;
            // DoubleTag.valueOf serializes both signs of zero as ZERO. Compare exact numeric
            // components without rounding nonzero velocities or changing the live entity.
            rows.add(details + "@" + entity.chunkPosition().x + ":" + entity.getUUID()
                    + "/" + entity.tickCount + "/" + entity.position() + "/" + entity.getDeltaMovement().add(0.0));
        }
        rows.sort(String::compareTo);
        return " active=" + rows;
    }

    private static String motion(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof PistonMovingBlockEntity piston)
            return (piston.isExtending() ? "extend" : "retract") + "/" + piston.getProgress(1.0F)
                    + "/" + piston.getMovedState();
        return level.getBlockState(pos).toString();
    }

    private static void rejectBadMotion(MinecraftServer server, ChunkPos pos) {
        try {
            var data = FabricChunkIO.capture(server, pos.x, pos.z, new FabricChunkIO.Capture());
            FabricChunkIO.validateInput(server, FabricChunkIO.encode(pos.x, pos.z, data));
            for (float invalid : new float[]{-0.5F, 1.5F, Float.NaN}) {
                bad(server, data, tag -> {
                    for (var value : tag.getListOrEmpty("block_entities")) {
                        var entity = (CompoundTag) value;
                        if ("minecraft:piston".equals(entity.getStringOr("id", ""))) {
                            entity.putFloat("progress", invalid);
                            return;
                        }
                    }
                    throw new AssertionError("missing piston in snapshot");
                });
            }
            System.out.println("PASS rejected out-of-range and NaN piston progress");
        } catch (IOException invalidFixture) {
            throw new IllegalStateException(invalidFixture);
        }
    }

    private static void rejectBadImports(MinecraftServer server) {
        try {
            var data = FabricChunkIO.capture(server, -35, 42, new FabricChunkIO.Capture());
            FabricChunkIO.validateInput(server, FabricChunkIO.encode(-35, 42, data));
            bad(server, data, tag -> tag.remove(FabricBlockEvents.KEY));
            bad(server, data, tag -> tag.remove(FabricActiveEntities.KEY));
            var level = server.overworld();
            try {
                new FabricActiveEntities().attach(level, new ChunkPos(500, 500), new CompoundTag());
                throw new AssertionError("accepted unloaded entity storage");
            } catch (IOException expected) { }
            var linked = new ItemEntity(level, -556, 30, 680, new ItemStack(Items.REDSTONE));
            linked.setTarget(java.util.UUID.randomUUID());
            if (!level.addFreshEntity(linked)) throw new AssertionError("linked item not spawned");
            try {
                if (FabricChunkIO.capture(server, -35, 42, new FabricChunkIO.Capture()) != null)
                    throw new AssertionError("silently detached pickup target");
            } finally {
                linked.discard();
            }
            System.out.println("PASS refused linked item, unavailable storage and missing entity metadata");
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
        var frame = FabricChunkIO.encode(source.getInt("xPos").orElseThrow(), source.getInt("zPos").orElseThrow(), tag);
        try {
            FabricChunkIO.validateInput(server, frame);
            throw new AssertionError("accepted invalid import");
        } catch (IOException expected) { }
    }
}
