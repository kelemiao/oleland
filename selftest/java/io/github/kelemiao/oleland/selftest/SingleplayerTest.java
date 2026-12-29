package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.ticks.TickPriority;
import net.minecraft.world.phys.AABB;

import java.util.OptionalDouble;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Real integrated saves, owned by this run. No existing save is opened or deleted. */
final class SingleplayerTest implements Stage {
    private enum Part { TITLE, LOAD, SETUP, SCHEDULE, READY, CANCEL, ENTER, MUTATE, CHECK, VERIFIED, PAUSE, RESUME,
        LEAVE, BACK, SAVE, REOPEN, RELOADED, DONE }

    private final int rounds;
    private final String prefix = "oleland-check-" + UUID.randomUUID();
    private GameType mode = GameType.CREATIVE;
    private Part part = Part.TITLE;
    private MinecraftServer source;
    private volatile MinecraftServer crash;
    private BlockPos marker, barrel, scheduled, water;
    private UUID stand, owner;
    private int round, ticks, before;
    private boolean cancelled, reloading, failOpen;
    private CompletableFuture<String> pending;
    private record Times(long source, long sandbox) {}
    private CompletableFuture<Times> first, second;

    private CompletableFuture<Times> sampleTimes() {
        var sandbox = SandboxSession.current().server();
        return source.submit(() -> source.overworld().getGameTime())
                .thenCombine(sandbox.submit(() -> sandbox.sandboxLevel().getGameTime()), Times::new);
    }

    SingleplayerTest(int rounds) {
        this.rounds = Math.max(1, rounds);
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (server == crash) {
                crash = null;
                throw new IllegalStateException("Self-test: intentional singleplayer sandbox crash");
            }
        });
    }

    private String world() { return prefix + "-" + mode.getName(); }
    @Override public String name() { return "singleplayer/" + mode + "/" + round + "/" + part; }
    @Override public long timeoutMillis() { return 600_000L; }

    private String sourceState() {
        var level = source.overworld();
        var player = source.getPlayerList().getPlayer(owner);
        if (player == null || player.level() != level || player.gameMode() != mode) return "player/mode/dimension";
        if (!level.getFluidTicks().hasScheduledTick(water, Fluids.WATER)) return "scheduled fluid";
        if (!level.getBlockTicks().hasScheduledTick(scheduled, Blocks.GLASS)) return "scheduled tick";
        if (!level.getBlockState(marker).isAir()) return "unexpected block " + level.getBlockState(marker);
        if (!player.getInventory().getItem(8).is(Items.BRICK) || player.getInventory().getItem(8).getCount() != 7)
            return "inventory";
        if (!(level.getBlockEntity(barrel) instanceof BarrelBlockEntity container)
                || !container.getItem(5).is(Items.EMERALD) || container.getItem(5).getCount() != 19) return "barrel";
        if (!(level.getEntity(stand) instanceof ArmorStand)) return "armor stand";
        var advancement = source.getAdvancements().get(Identifier.withDefaultNamespace("end/kill_dragon"));
        if (advancement == null || player.getAdvancements().getOrStartProgress(advancement).isDone())
            return "advancement";
        return "intact";
    }

    private static String xyz(BlockPos p) { return p.getX()+" "+p.getY()+" "+p.getZ(); }

    @Override public Stage tick(Minecraft mc, SelfTestRun run) {
        if (++ticks > 1600) throw new AssertionError("stalled " + name() + ", screen=" + mc.screen
                + ", failure=" + SandboxSession.lastFailure());
        switch (part) {
            case TITLE -> {
                if (mc.level != null || mc.player != null || mc.getOverlay() != null || mc.screen == null) break;
                if (mode == GameType.CREATIVE && FabricLoader.getInstance().isModLoaded("carpet-tis-addition"))
                    checkTisSampler(run);
                OlelandConfig.setSyncServerCommands(true);
                OlelandConfig.setAnimation(OlelandConfig.Animation.OFF);
                OlelandConfig.setContentSource(OlelandConfig.ContentSource.WORLD);
                mc.options.renderDistance().set(6);
                mc.options.simulationDistance().set(5);
                var settings = new LevelSettings(world(), mode, false, Difficulty.PEACEFUL,
                        mode == GameType.CREATIVE, new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()),
                        WorldDataConfiguration.DEFAULT);
                go(Part.LOAD);
                mc.createWorldOpenFlows().createFreshLevel(world(), settings, new WorldOptions(12111089L, false, false),
                        WorldPresets::createNormalWorldDimensions, null);
            }
            case LOAD -> {
                if (mc.level == null || mc.player == null || mc.getSingleplayerServer() == null
                        || mc.getOverlay() != null || mc.screen != null || ticks < 25) break;
                source = mc.getSingleplayerServer();
                if (reloading) {
                    if (ticks < 55) break;
                    pending = source.submit(this::sourceState);
                    go(Part.RELOADED);
                    break;
                }
                owner = mc.player.getUUID();
                marker = mc.player.blockPosition().above(4);
                barrel = marker.east();
                scheduled = marker.west();
                water = marker.above(4);
                pending = source.submit(() -> {
                    var level = source.overworld();
                    level.setBlockAndUpdate(marker, Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(scheduled, Blocks.GLASS.defaultBlockState());
                    for (var face : net.minecraft.core.Direction.values())
                        level.setBlockAndUpdate(water.relative(face), Blocks.GLASS.defaultBlockState());
                    level.setBlockAndUpdate(water, Blocks.WATER.defaultBlockState());
                    level.setBlockAndUpdate(barrel, Blocks.BARREL.defaultBlockState());
                    var storage = (BarrelBlockEntity) level.getBlockEntity(barrel);
                    storage.setItem(5, new ItemStack(Items.EMERALD, 19));
                    storage.setChanged();
                    var player = source.getPlayerList().getPlayer(owner);
                    player.getInventory().setItem(8, new ItemStack(Items.BRICK, 7));
                    var target = new ArmorStand(level, marker.getX()+2.5, marker.getY(), marker.getZ()+.5);
                    target.setNoGravity(true);
                    stand = target.getUUID();
                    level.addFreshEntity(target);
                    return "prepared";
                });
                go(Part.SETUP);
            }
            case SETUP -> {
                if (!pending.isDone() || ticks < 15 || !mc.level.getBlockState(barrel).is(Blocks.BARREL)) break;
                pending.join();
                pending = source.submit(() -> {
                    var level = source.overworld();
                    level.scheduleTick(scheduled, Blocks.GLASS, 8000, TickPriority.HIGH);
                    level.scheduleTick(water, Fluids.WATER, 8000, TickPriority.LOW);
                    source.saveEverything(false, true, true);
                    return sourceState();
                });
                go(Part.SCHEDULE);
            }
            case SCHEDULE -> {
                if (!pending.isDone()) break;
                run.check("source-prepared", pending.join().equals("intact"), mode+" "+pending.join());
                go(Part.READY);
            }
            case READY -> {
                if (ticks < 10) break;
                run.check("singleplayer-enter", SandboxManager.enter(), name());
                if (!cancelled) {
                    mc.player.connection.sendCommand("setblock "+xyz(marker)+" minecraft:gold_block");
                    SandboxManager.requestReturn();
                    go(Part.CANCEL);
                } else go(Part.ENTER);
            }
            case CANCEL -> {
                if (SandboxSession.current() != null || SandboxManager.isActive() || ticks < 8) break;
                cancelled = true;
                pending = source.submit(this::sourceState);
                go(Part.BACK);
            }
            case ENTER -> {
                var s = SandboxSession.current();
                if (s == null || !s.inCharge() || s.isSimulationFrozenForTakeIn()) break;
                if (s.waitingForChunk(barrel.getX()>>4,barrel.getZ()>>4)) break;
                run.note("barrel ready "+s.blockEvidence(barrel)+" source ticks="+s.integratedTickRange());
                run.check("source-owner", source == mc.getSingleplayerServer() && s.server() != source, name());
                pending = s.server().submit(() -> {
                    var level = s.server().sandboxLevel();
                    var restored = s.restoredTicks();
                    if (restored == null || restored.blocks() < 1 || !level.getBlockTicks().hasScheduledTick(scheduled, Blocks.GLASS))
                        return "missing scheduled tick " + restored;
                    if(restored.loadedSourceChunks()+restored.missingSourceChunks()!=9||restored.loadedSourceChunks()<1
                            ||restored.inactiveSourceChunks()>restored.loadedSourceChunks()||restored.sourcePendingWithoutOrder()<0
                            ||restored.sourceAmbiguousOrders()<0||restored.skipped()!=restored.targetMissing()+restored.targetMismatch()+restored.targetOverlap())
                        return "inconsistent authoritative landing coverage "+restored;
                    if (restored.fluids() < 1 || !level.getFluidTicks().hasScheduledTick(water, Fluids.WATER))
                        return "missing scheduled fluid " + restored;
                    var data = level.getBlockEntity(barrel);
                    if (!(data instanceof BarrelBlockEntity storage)) return "missing barrel";
                    if (level.getEntitiesOfClass(ArmorStand.class, new AABB(marker).inflate(8)).isEmpty())
                        return "missing stand";
                    return storage.getItem(5).is(Items.EMERALD) && storage.getItem(5).getCount()==19
                            ? "copied" : "contents="+storage.getItem(5);
                });
                go(Part.MUTATE);
            }
            case MUTATE -> {
                if (!pending.isDone()) break;
                run.check("singleplayer-native-data", pending.join().equals("copied"), pending.join());
                var connection = mc.player.connection;
                connection.send(new ServerboundChatCommandPacket("setblock "+xyz(marker)+" minecraft:stone"));
                connection.sendCommand("setblock "+xyz(barrel)+" minecraft:air");
                connection.sendCommand("clear @s minecraft:brick");
                connection.sendCommand("advancement grant @s only minecraft:end/kill_dragon");
                connection.sendCommand("kill @e[type=minecraft:armor_stand,distance=..12]");
                go(Part.CHECK);
            }
            case CHECK -> {
                if (ticks < 6 || !mc.level.getBlockState(marker).is(Blocks.STONE)
                        || !mc.level.getBlockState(barrel).isAir() || !mc.player.getInventory().getItem(8).isEmpty()) break;
                var s = SandboxSession.current();
                run.check("commands-local", s.mappedRealCommands()==0 && !s.kernelStatus().servux(), name());
                var local = s.server();
                pending = local.submit(() -> {
                    var player = local.getPlayerList().getPlayers().getFirst();
                    var advancement = local.getAdvancements().get(Identifier.withDefaultNamespace("end/kill_dragon"));
                    if (!player.getAdvancements().getOrStartProgress(advancement).isDone()) return "advancement";
                    if (!local.sandboxLevel().getEntitiesOfClass(ArmorStand.class,
                            new AABB(marker).inflate(8)).isEmpty()) return "stand";
                    return "mutated";
                });
                go(Part.VERIFIED);
            }
            case VERIFIED -> {
                if (!pending.isDone()) break;
                run.check("sandbox-mutated", pending.join().equals("mutated"), pending.join());
                var s = SandboxSession.current();
                run.check("handoff-timing", s.entryTiming() != null && s.entryTiming().total() > 0, name());
                if (round == rounds) {
                    mc.player.connection.sendCommand("execute in minecraft:the_nether run tp @s 0 64 0");
                    go(Part.LEAVE);
                } else if (round > rounds) {
                    run.expectedError("Self-test: intentional singleplayer sandbox crash");
                    run.expectedError("The sandbox server crashed while the player was in it.");
                    crash = s.server();
                    go(Part.LEAVE);
                } else if (round == 0) {
                    mc.setScreen(new PauseScreen(true));
                    go(Part.PAUSE);
                } else {
                    SandboxManager.requestReturn();
                    go(Part.LEAVE);
                }
            }
            case PAUSE -> {
                if (ticks < 5 || !mc.isPaused()) break;
                if (first == null) first = sampleTimes();
                if (ticks < 13 || !first.isDone()) break;
                if (second == null) second = sampleTimes();
                if (!second.isDone()) break;
                run.check("menu-pause", first.join().equals(second.join()), name());
                second = null;
                mc.setScreen(null);
                go(Part.RESUME);
            }
            case RESUME -> {
                if (ticks < 10 || mc.isPaused()) break;
                if (second == null) second = sampleTimes();
                if (!second.isDone()) break;
                run.check("resume", second.join().source() > first.join().source()
                        && second.join().sandbox() > first.join().sandbox(), name());
                SandboxManager.requestReturn();
                go(Part.LEAVE);
            }
            case LEAVE -> {
                if (SandboxSession.current()!=null || SandboxManager.isActive()) break;
                round++;
                before = source.getTickCount();
                pending = source.submit(this::sourceState);
                go(Part.BACK);
            }
            case BACK -> {
                if (!pending.isDone() || ticks < 9) break;
                run.check("source-intact", pending.join().equals("intact"), name()+" "+pending.join());
                run.check("client-restored", mc.getSingleplayerServer()==source && mc.getCameraEntity()==mc.player
                        && mc.level.getBlockState(marker).isAir() && mc.level.getBlockState(barrel).is(Blocks.BARREL)
                        && mc.player.getInventory().getItem(8).getCount()==7 && source.getTickCount()>before, name());
                if (round <= rounds + 1) go(Part.READY);
                else {
                    pending = source.submit(() -> { source.saveEverything(false,true,true); return sourceState(); });
                    go(Part.SAVE);
                }
            }
            case SAVE -> {
                if (!pending.isDone() || SandboxSession.parked() == null) break;
                run.check("save-before-close", pending.join().equals("intact"), name());
                run.note("close with warmup, ready=" + SandboxSession.parked().isReady()
                        + ", configuring=" + SandboxSession.parked().isConfiguring());
                go(Part.REOPEN);
                mc.disconnectFromWorld(Component.literal("Self-test save verification"));
                run.check("warmup-retired-on-save", SandboxSession.parked() == null, name());
            }
            case REOPEN -> {
                if (!source.isStopped() || mc.level!=null || mc.getOverlay()!=null || ticks<12) break;
                reloading=true;
                go(Part.LOAD);
                mc.createWorldOpenFlows().openWorld(world(), () -> failOpen=true);
            }
            case RELOADED -> {
                if (!pending.isDone() || SandboxSession.parked() == null) break;
                run.check("save-reopened", !failOpen && pending.join().equals("intact"), name()+" "+pending.join());
                run.note("reloaded close with warmup, ready=" + SandboxSession.parked().isReady()
                        + ", configuring=" + SandboxSession.parked().isConfiguring());
                go(Part.DONE);
                mc.disconnectFromWorld(Component.literal("Self-test save verification"));
                run.check("warmup-retired-on-reload", SandboxSession.parked() == null, name());
            }
            case DONE -> {
                if (ticks < 8 || !source.isStopped()) break;
                if (mode == GameType.SURVIVAL) return null;
                round=before=0;
                first = second = null;
                cancelled=reloading=false;
                mode=GameType.SURVIVAL;
                go(Part.TITLE);
            }
        }
        return this;
    }
    // Exercise the transformed third-party class without changing the live logger or its rules.
    private static void checkTisSampler(SelfTestRun run) {
        try {
            var type = Class.forName("carpettisaddition.logging.loggers.entityIdCounter.EntityIdCounterSampler");
            var sampler = type.getConstructor().newInstance();
            var record = type.getMethod("recordForOneTick", int.class);
            var rate = type.getMethod("getRatePerGt");
            Runnable writer = () -> {
                try {
                    for (int i = 0; i < 50_000; i++) {
                        record.invoke(sampler, 42);
                        if ((i & 31) == 0) rate.invoke(sampler);
                    }
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            };
            var threads = Thread.ofPlatform().daemon().factory();
            CompletableFuture.allOf(CompletableFuture.runAsync(writer, task -> threads.newThread(task).start()),
                    CompletableFuture.runAsync(writer, task -> threads.newThread(task).start())).get(5, TimeUnit.SECONDS);
            int size = Class.forName("carpettisaddition.CarpetTISAdditionSettings")
                    .getField("entityIdCounterLoggerSamplingDuration").getInt(null);
            for (int i = 1; i <= size; i++) record.invoke(sampler, 42 + i);
            var actual = (OptionalDouble) rate.invoke(sampler);
            run.check("tis-sampler", actual.orElse(-1) == 1, "100000 concurrent writes, then +1/tick: " + actual);
        } catch (Exception e) {
            run.check("tis-sampler", false, e.toString());
        }
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }

}
