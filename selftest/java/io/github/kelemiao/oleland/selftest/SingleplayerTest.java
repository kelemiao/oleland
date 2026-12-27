package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Scenario "singleplayer": the sandbox works in a singleplayer world, whose server is the game's own
 * integrated server, with no server to connect to at all.
 *
 * <p>The scenario makes a world of its own from the title screen (a fresh, ordinary world the way the
 * "create new world" screen makes one), opens the sandbox, puts a block of stone inside it, and leaves
 * again: the stone is on the screen while the sandbox is in charge and is not in the singleplayer
 * server's world; after leaving, the player is back in that world, its server is still running and its
 * tick count still goes up.
 */
final class SingleplayerTest implements Stage {
    private static final String WORLD_NAME = "oleland-selftest";
    private static final int WAIT_TICKS = 1200;
    private static final int SETTLE_TICKS = 40;
    private static final int GOES_ON_TICKS = 40;
    private static final int STONE_ABOVE = 3;
    private static final long TIMEOUT_MILLIS = 300_000L;

    private enum Part {
        TITLE,
        LOADING,
        SETTLE,
        ENTER,
        CHANGE,
        LEAVING,
        BACK
    }

    private Part part = Part.TITLE;
    private int ticks;
    private MinecraftServer server;
    private BlockPos changeAt;
    private int tickBefore;

    @Override
    public String name() {
        return "singleplayer/" + part;
    }

    @Override
    public long timeoutMillis() {
        return TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case TITLE -> {
                if (mc.level == null && mc.player == null && mc.getOverlay() == null && mc.screen != null) {
                    Path save = mc.gameDirectory.toPath().resolve("saves").resolve(WORLD_NAME);
                    boolean removed = deleteTree(save);
                    run.note("before making the world: " + (removed ? "an old " + save + " was removed"
                            : "nothing at " + save));
                    if (FabricLoader.getInstance().isModLoaded("carpet-tis-addition")) checkTisSampler(run);
                    startFreshWorld(mc);
                    go(Part.LOADING);
                } else if (ticks > WAIT_TICKS) {
                    run.check("title-screen-reached", false, "the title screen did not come: screen=" + mc.screen
                            + ", overlay=" + mc.getOverlay() + ", level=" + mc.level);
                }
            }
            case LOADING -> {
                if (mc.level != null && mc.player != null && mc.hasSingleplayerServer()
                        && mc.getSingleplayerServer() != null) {
                    server = mc.getSingleplayerServer();
                    run.check("singleplayer-world-is-loaded", !server.isStopped(), "the singleplayer server is "
                            + server + " at tick " + server.getTickCount());
                    go(Part.SETTLE);
                } else if (ticks > WAIT_TICKS) {
                    run.check("singleplayer-world-is-loaded", false, "no singleplayer world after " + ticks
                            + " ticks: screen=" + mc.screen + ", level=" + mc.level + ", player=" + mc.player
                            + ", hasSingleplayerServer=" + mc.hasSingleplayerServer());
                }
            }
            case SETTLE -> {
                if (ticks >= SETTLE_TICKS) {
                    changeAt = mc.player.blockPosition().above(STONE_ABOVE);
                    boolean inTheScreen = mc.level.getBlockState(changeAt).is(Blocks.STONE);
                    boolean inTheServer = server.overworld().getBlockState(changeAt).is(Blocks.STONE);
                    run.check("the-spot-is-free-beforehand", !inTheScreen && !inTheServer, "at "
                            + changeAt.toShortString() + " the screen has " + mc.level.getBlockState(changeAt)
                            + " and the singleplayer server " + server.overworld().getBlockState(changeAt));
                    boolean asked = SandboxManager.enter();
                    run.check("sandbox-asked-for", asked, "SandboxManager.enter() returned " + asked);
                    go(Part.ENTER);
                }
            }
            case ENTER -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.inCharge()) {
                    run.check("singleplayer-world-still-behind-the-sandbox",
                            mc.hasSingleplayerServer() && mc.getSingleplayerServer() == server && !server.isStopped(),
                            "while the sandbox is in charge the singleplayer server is " + mc.getSingleplayerServer()
                                    + " at tick " + server.getTickCount());
                    go(Part.CHANGE);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-entered", false, "the sandbox did not take charge: current=" + open
                            + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case CHANGE -> {
                if (ticks == 1) {
                    mc.player.connection.sendCommand("setblock " + changeAt.getX() + " " + changeAt.getY() + " "
                            + changeAt.getZ() + " minecraft:stone");
                } else if (mc.level.getBlockState(changeAt).is(Blocks.STONE)) {
                    run.check("sandbox-change-is-made", true, "stone put at " + changeAt.toShortString()
                            + " through a command to the sandbox");
                    run.check("singleplayer-world-untouched", !server.overworld().getBlockState(changeAt).is(Blocks.STONE),
                            "the singleplayer server's overworld at " + changeAt.toShortString() + " is "
                                    + server.overworld().getBlockState(changeAt));
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-change-is-made", false, "a stone was asked for at " + changeAt.toShortString()
                            + "; after " + ticks + " ticks there is " + mc.level.getBlockState(changeAt));
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    run.check("back-in-the-real-world", !mc.level.getBlockState(changeAt).is(Blocks.STONE),
                            "after leaving the sandbox, at " + changeAt.toShortString() + " the screen has "
                                    + mc.level.getBlockState(changeAt));
                    run.check("singleplayer-server-still-runs",
                            mc.getSingleplayerServer() == server && !server.isStopped(),
                            "after leaving the sandbox the singleplayer server is " + mc.getSingleplayerServer()
                                    + " at tick " + server.getTickCount());
                    tickBefore = server.getTickCount();
                    go(Part.BACK);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-left", false, "the sandbox did not finish leaving: state="
                            + SandboxManager.state() + ", current=" + SandboxSession.current());
                }
            }
            case BACK -> {
                if (ticks >= GOES_ON_TICKS) {
                    run.check("singleplayer-world-goes-on", server.getTickCount() > tickBefore,
                            "the singleplayer server's tick count went from " + tickBefore + " to "
                                    + server.getTickCount() + " in " + ticks + " ticks");
                    return null;
                }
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

    /** Makes a fresh world the way the "create new world" screen does, and goes into it. */
    private static void startFreshWorld(Minecraft mc) {
        WorldOpenFlows flows = mc.createWorldOpenFlows();
        GameRules rules = new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures());
        LevelSettings settings = new LevelSettings(WORLD_NAME, GameType.CREATIVE, false, Difficulty.NORMAL, true,
                rules, WorldDataConfiguration.DEFAULT);
        flows.createFreshLevel(WORLD_NAME, settings, WorldOptions.defaultWithRandomSeed(),
                WorldPresets::createNormalWorldDimensions, null);
    }

    /** Deletes a directory and everything in it; says whether there was one. */
    private static boolean deleteTree(Path dir) {
        if (!Files.exists(dir)) {
            return false;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // Left for the next run's note to show.
                }
            });
        } catch (IOException e) {
            return false;
        }
        return !Files.exists(dir);
    }
}
