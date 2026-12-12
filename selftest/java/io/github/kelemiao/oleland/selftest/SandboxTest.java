package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.JoinWorld.Marker;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Scenario "sandbox": open and close the sandbox a number of times while connected to the test
 * server, and show each time that the sandbox holds a copy of the world and that the real world is as it
 * was afterwards.
 *
 * <p>{@link JoinWorld} joins and waits for three markers the launcher places around the player: gold to
 * the east, diamond to the west, emerald to the north. Each iteration opens the sandbox, compares its
 * blocks with the snapshot, and closes it again. In the first iteration a command is run in the sandbox
 * that removes the gold marker there; the real world must still have it afterwards. At the end a command
 * shows that the real server still answers.
 */
final class SandboxTest implements Stage {
    /** At least the chunks next to and around the player's must have arrived for a comparison. */
    private static final int MIN_CHUNKS = 9;
    private static final long MIN_COMPARED = 2_000L;
    /** How many blocks apart the compared positions are, along x and z. Every height is compared. */
    private static final int STRIDE = 2;
    private static final int SETTLE_TICKS = 20;
    /** Ticks to wait for the last snapshot chunks; after that the chunks that arrived are compared. */
    private static final int CHUNK_WAIT_TICKS = 200;
    private static final int DELETE_WAIT_TICKS = 40;
    /** Threads that may come and go between two iterations without meaning a leak. */
    private static final int THREAD_SLACK = 2;
    /**
     * Threads of pools that vanilla shares, so that their number follows the work of the last minute or
     * how many worlds were loaded so far, not how many sandboxes are open. {@code Netty Local IO} is the
     * event loop group of the memory channel: each world loaded starts up to three more of its threads,
     * and they stay. The group has twice as many as the processor has cores at most.
     */
    private static final List<String> POOL_THREAD_PREFIXES = List.of(
            "Worker-Main-", "ForkJoinPool.commonPool-worker-", "IO-Worker-", "Netty Local IO #");
    private static final String LOCAL_IO_PREFIX = "Netty Local IO #";
    /** Where the player wakes up in the sandbox, as far from where they stood as a block allows. */
    private static final double SPAWN_TOLERANCE = 2.0;
    private static final double POSITION_TOLERANCE = 1.0e-4;
    private static final long OPEN_TIMEOUT_MILLIS = 120_000L;
    private static final long CHUNK_TIMEOUT_MILLIS = 60_000L;
    private static final long COMMAND_TIMEOUT_MILLIS = 30_000L;
    private static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    /** How far the reported day time may have advanced since the server applied the command. */
    private static final long TIME_TOLERANCE_TICKS = 100L;
    private static final long DAY_LENGTH_TICKS = 24000L;

    private enum Part {
        BASELINE,
        ENTERING,
        WAIT_FOR_SANDBOX,
        WAIT_SANDBOX_CHUNKS,
        SANDBOX_COMMAND,
        RETURNING,
        VERIFY_REAL
    }

    private Part part = Part.BASELINE;
    private final Path ackFile;
    private final int iterations;
    private int partTicks;
    /** Counts from 1. */
    private int iteration = 1;
    private List<Marker> markers = List.of();
    /** Whether the launcher has read the player's position from the server after the last sandbox. */
    private boolean launcherDone;

    private ClientLevel realLevel;
    private LocalPlayer realPlayer;
    private MultiPlayerGameMode realMode;
    private ClientPacketListener realListener;
    private BlockPos realPos;
    private Vec3 realVector;
    private Map<String, Integer> threadsBefore;
    /** Taken after the first return: the first sandbox starts threads that are shared from then on. */
    private Map<String, Integer> threadsSettled;
    private SandboxServer server;
    private Path serverDirectory;
    private boolean returnRequested;
    private long openStartedNanos;
    private long returnStartedNanos;
    private long openMillisTotal;
    private long closeMillisTotal;
    private boolean timeRequested;
    private long timeTarget;

    /**
     * Creates the scenario.
     *
     * @param ackFile    the file the launcher creates when the game may close
     * @param iterations how often the sandbox is opened and closed
     */
    SandboxTest(Path ackFile, int iterations) {
        this.ackFile = ackFile;
        this.iterations = iterations;
    }

    @Override
    public String name() {
        return "sandbox/" + part.name();
    }

    @Override
    public long timeoutMillis() {
        return switch (part) {
            case ENTERING, WAIT_FOR_SANDBOX, RETURNING -> OPEN_TIMEOUT_MILLIS;
            case WAIT_SANDBOX_CHUNKS -> CHUNK_TIMEOUT_MILLIS;
            case SANDBOX_COMMAND, VERIFY_REAL -> COMMAND_TIMEOUT_MILLIS;
            default -> DEFAULT_TIMEOUT_MILLIS;
        };
    }

    /** The markers of this scenario, placed once the client is in the world. */
    List<Marker> markers(Minecraft mc, SelfTestRun run) {
        BlockPos pos = mc.player.blockPosition();
        markers = List.of(
                JoinWorld.goldMarker(mc, run),
                new Marker("diamond", Blocks.DIAMOND_BLOCK, pos.west(2)),
                new Marker("emerald", Blocks.EMERALD_BLOCK, pos.north(2)));
        return markers;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case BASELINE -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks >= SETTLE_TICKS) {
                    takeBaseline(mc, run);
                    return advance(Part.ENTERING);
                }
            }
            case ENTERING -> {
                JoinWorld.requireInWorld(mc, run);
                // Blocks until the sandbox's server is up, or has failed to start. Logging into it over
                // the memory channel takes a few more ticks, which is what the next part waits for.
                openStartedNanos = System.nanoTime();
                boolean opened = SandboxManager.enter(SandboxManager.DEFAULT_RADIUS_CHUNKS);
                run.check("sandbox-opens#" + iteration, opened,
                        SandboxSession.lastFailure() == null ? "after " + elapsedMillis(openStartedNanos) + " ms"
                                : SandboxSession.lastFailure().toString());
                return advance(Part.WAIT_FOR_SANDBOX);
            }
            case WAIT_FOR_SANDBOX -> {
                requireInSandbox(mc, run);
                if (mc.level != null && mc.player != null && mc.getConnection() != null) {
                    long millis = elapsedMillis(openStartedNanos);
                    openMillisTotal += millis;
                    run.state("SANDBOX", "iteration", Integer.toString(iteration), "millis", Long.toString(millis));
                    inspectSandbox(mc, run, millis);
                    return advance(Part.WAIT_SANDBOX_CHUNKS);
                }
            }
            case WAIT_SANDBOX_CHUNKS -> {
                requireInSandbox(mc, run);
                if (!snapshotChunksLoaded(mc) && partTicks < CHUNK_WAIT_TICKS) {
                    return this;
                }
                compareWorld(mc, run);
                if (iteration == 1) {
                    // A command for the sandbox's server only. The real world is checked afterwards.
                    BlockPos gold = markers.get(0).pos();
                    mc.player.connection.sendCommand(
                            "setblock " + gold.getX() + " " + gold.getY() + " " + gold.getZ() + " minecraft:air");
                    return advance(Part.SANDBOX_COMMAND);
                }
                return advance(Part.RETURNING);
            }
            case SANDBOX_COMMAND -> {
                requireInSandbox(mc, run);
                if (mc.level.getBlockState(markers.get(0).pos()).isAir()) {
                    run.check("sandbox-command#1", true, "the gold marker was removed in the sandbox");
                    return advance(Part.RETURNING);
                }
                if (partTicks > CHUNK_WAIT_TICKS) {
                    run.check("sandbox-command#1", false,
                            "the gold marker is still " + mc.level.getBlockState(markers.get(0).pos()) + " after " + partTicks + " ticks");
                }
            }
            case RETURNING -> {
                if (!returnRequested) {
                    requireInSandbox(mc, run);
                    returnRequested = true;
                    returnStartedNanos = System.nanoTime();
                    SandboxManager.requestReturn();
                    return this;
                }
                if (SandboxSession.isActive()) {
                    return this;
                }
                closeMillisTotal += elapsedMillis(returnStartedNanos);
                returnRequested = false;
                // Deleting the directory happens before the sandbox counts as closed; the file system
                // may need a moment on Windows.
                if (!Files.notExists(serverDirectory) && partTicks < DELETE_WAIT_TICKS) {
                    return this;
                }
                inspectReturned(mc, run);
                if (iteration < iterations) {
                    iteration++;
                    return advance(Part.ENTERING);
                }
                run.note("opened " + iterations + " sandboxes in " + openMillisTotal + " ms in total, closed them in "
                        + closeMillisTotal + " ms");
                run.state("SANDBOX_DONE", "iterations", Integer.toString(iterations));
                return advance(Part.VERIFY_REAL);
            }
            case VERIFY_REAL -> {
                JoinWorld.requireInWorld(mc, run);
                if (!launcherDone) {
                    // The launcher asks the server where the player's body is, see SANDBOX_DONE. The game
                    // stays open until that is answered: the server only has the player while they are in it.
                    launcherDone = ackFile == null || Files.exists(ackFile);
                    return this;
                }
                if (!timeRequested) {
                    timeRequested = true;
                    requestTime(mc, run);
                } else {
                    long sinceTarget = Math.floorMod(mc.level.getDayTime() - timeTarget, DAY_LENGTH_TICKS);
                    if (sinceTarget <= TIME_TOLERANCE_TICKS) {
                        run.check("real-server-answers", true, "day time is " + timeTarget + " as requested");
                        // The shared group starts threads as worlds are loaded and keeps them, but only
                        // up to its size: this tells a lazily started pool from a thread that leaks.
                        int limit = 2 * Runtime.getRuntime().availableProcessors();
                        int localIo = countNamed(threadNames(), List.of(LOCAL_IO_PREFIX));
                        run.check("local-io-threads-bounded", localIo <= limit,
                                localIo + " of at most " + limit + " threads of the memory channel's group are running after "
                                        + iterations + " sandboxes");
                        return null;
                    }
                }
            }
        }
        return this;
    }

    private static long elapsedMillis(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
    }

    private Stage advance(Part next) {
        part = next;
        partTicks = 0;
        return this;
    }

    private String tag() {
        return "#" + iteration;
    }

    private void takeBaseline(Minecraft mc, SelfTestRun run) {
        realLevel = mc.level;
        realPlayer = mc.player;
        realMode = mc.gameMode;
        realListener = mc.getConnection();
        realPos = realPlayer.blockPosition();
        realVector = realPlayer.position();
        threadsBefore = threadNames();
        run.note("baseline: position " + realVector + " in " + realPos + ", " + count(threadsBefore) + " threads, game mode "
                + realMode.getPlayerMode());
    }

    private void inspectSandbox(Minecraft mc, SelfTestRun run, long openMillis) {
        SandboxSession session = SandboxSession.current();
        if (session == null || session.server() == null) {
            // The failed "sandbox-opens" check has already ended the scenario.
            throw new IllegalStateException("unreachable: a failed check ends the scenario");
        }
        server = session.server();
        serverDirectory = server.directory();
        run.note("iteration " + iteration + ": opened in " + openMillis + " ms, sandbox world in " + serverDirectory
                + ", " + session.snapshot().chunkCount() + " chunks in the snapshot, " + session.snapshot().missingChunkCount() + " not received");
        run.check("state-active" + tag(), SandboxManager.state() == SandboxManager.State.ACTIVE,
                "state=" + SandboxManager.state());
        run.check("new-world" + tag(), mc.level != null && mc.level != realLevel, "level=" + mc.level);
        run.check("new-player" + tag(), mc.player != null && mc.player != realPlayer, "player=" + mc.player);
        boolean memory = mc.getConnection() != null && mc.getConnection().getConnection().isMemoryConnection();
        run.check("memory-connection" + tag(), memory, "memory=" + memory + ", listener=" + mc.getConnection());
        boolean creative = mc.gameMode != null && mc.gameMode.getPlayerMode() == GameType.CREATIVE;
        run.check("creative-mode" + tag(), creative, "game mode=" + (mc.gameMode == null ? "none" : mc.gameMode.getPlayerMode()));
        run.check("local-server" + tag(), mc.getSingleplayerServer() == server, "singleplayerServer=" + mc.getSingleplayerServer());
        run.check("same-dimension" + tag(), mc.level.dimension() == realLevel.dimension(),
                "sandbox=" + mc.level.dimension() + ", real=" + realLevel.dimension());
        // The sandbox starts its player in the middle of the block they stood in.
        double distance = mc.player.position().distanceTo(realVector);
        boolean spawned = mc.player.blockPosition().equals(realPos) && distance <= SPAWN_TOLERANCE;
        run.check("spawn-position" + tag(), spawned,
                "real=" + realVector + ", sandbox=" + mc.player.position());
        run.check("real-connection-kept" + tag(), realListener.getConnection().isConnected(), "connection=" + realListener.getConnection());
    }

    private boolean snapshotChunksLoaded(Minecraft mc) {
        WorldSnapshot snapshot = SandboxSession.current().snapshot();
        for (int chunkX = snapshot.minChunkX(); chunkX <= snapshot.maxChunkX(); chunkX++) {
            for (int chunkZ = snapshot.minChunkZ(); chunkZ <= snapshot.maxChunkZ(); chunkZ++) {
                if (snapshot.chunk(chunkX, chunkZ) == null) {
                    continue;
                }
                LevelChunk chunk = mc.level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
                if (chunk == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private void compareWorld(Minecraft mc, SelfTestRun run) {
        WorldSnapshot snapshot = SandboxSession.current().snapshot();
        int snapshotChunks = 0;
        int loaded = 0;
        long compared = 0;
        long mismatched = 0;
        String firstMismatch = null;
        int minY = mc.level.getMinY();
        int maxY = mc.level.getMaxY();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int chunkX = snapshot.minChunkX(); chunkX <= snapshot.maxChunkX(); chunkX++) {
            for (int chunkZ = snapshot.minChunkZ(); chunkZ <= snapshot.maxChunkZ(); chunkZ++) {
                if (snapshot.chunk(chunkX, chunkZ) == null) {
                    continue;
                }
                snapshotChunks++;
                if (mc.level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) == null) {
                    continue;
                }
                loaded++;
                int baseX = chunkX << 4;
                int baseZ = chunkZ << 4;
                for (int x = 0; x < 16; x += STRIDE) {
                    for (int z = 0; z < 16; z += STRIDE) {
                        for (int y = minY; y < maxY; y++) {
                            pos.set(baseX + x, y, baseZ + z);
                            BlockState expected = snapshot.getBlockState(pos);
                            BlockState actual = mc.level.getBlockState(pos);
                            compared++;
                            if (expected != actual) {
                                mismatched++;
                                if (firstMismatch == null) {
                                    firstMismatch = pos + ": snapshot has " + expected + ", sandbox has " + actual;
                                }
                            }
                        }
                    }
                }
            }
        }
        run.check("chunks-received" + tag(), loaded >= MIN_CHUNKS,
                loaded + " of " + snapshotChunks + " snapshot chunks arrived after " + partTicks + " ticks");
        run.check("blocks-match" + tag(), mismatched == 0 && compared >= MIN_COMPARED,
                compared + " positions compared, " + mismatched + " differ" + (firstMismatch == null ? "" : "; first at " + firstMismatch));

        for (Marker marker : markers) {
            boolean inSnapshot = snapshot.getBlockState(marker.pos()).is(marker.block());
            boolean inSandbox = mc.level.getBlockState(marker.pos()).is(marker.block());
            run.check("marker-in-sandbox-" + marker.name() + tag(), inSnapshot && inSandbox,
                    marker.block() + " at " + marker.pos() + ": in the snapshot=" + inSnapshot + ", in the sandbox=" + inSandbox);
        }

        // Height and light are not in the snapshot; the sandbox has to work them out itself.
        for (int i = -1; i < markers.size(); i++) {
            BlockPos column = i < 0 ? realPos : markers.get(i).pos();
            int expected = realLevel.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ());
            int actual = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ());
            run.check("height-matches-" + (i < 0 ? "player" : markers.get(i).name()) + tag(), expected == actual,
                    "column " + column.getX() + "," + column.getZ() + ": real=" + expected + ", sandbox=" + actual);
        }
        int sky = realLevel.getBrightness(LightLayer.SKY, realPos);
        int sandboxSky = mc.level.getBrightness(LightLayer.SKY, realPos);
        run.check("sky-light-matches" + tag(), sky == sandboxSky, "at " + realPos + ": real=" + sky + ", sandbox=" + sandboxSky);
        int blockLight = realLevel.getBrightness(LightLayer.BLOCK, realPos);
        int sandboxBlockLight = mc.level.getBrightness(LightLayer.BLOCK, realPos);
        run.check("block-light-matches" + tag(), blockLight == sandboxBlockLight,
                "at " + realPos + ": real=" + blockLight + ", sandbox=" + sandboxBlockLight);
    }

    private void inspectReturned(Minecraft mc, SelfTestRun run) {
        run.check("back-in-world" + tag(), mc.level != null && mc.player != null,
                "level=" + mc.level + ", player=" + mc.player + ", screen=" + mc.screen);
        run.check("original-level" + tag(), mc.level == realLevel, "level=" + mc.level);
        run.check("original-player" + tag(), mc.player == realPlayer, "player=" + mc.player);
        run.check("original-game-mode" + tag(), mc.gameMode == realMode, "game mode=" + mc.gameMode);
        boolean originalConnection = mc.getConnection() == realListener && realListener.getConnection().isConnected();
        run.check("original-connection" + tag(), originalConnection,
                "listener=" + mc.getConnection() + ", connected=" + (realListener.getConnection().isConnected()));
        run.check("no-local-server" + tag(), mc.getSingleplayerServer() == null,
                "singleplayerServer=" + mc.getSingleplayerServer());
        boolean unmoved = realPos.equals(realPlayer.blockPosition()) && realPlayer.position().distanceTo(realVector) < POSITION_TOLERANCE;
        run.check("position-unchanged" + tag(), unmoved, "was " + realVector + ", is " + realPlayer.position());
        run.check("sandbox-server-stopped" + tag(), server.isShutdown(), "thread alive=" + !server.isShutdown());
        run.check("sandbox-world-deleted" + tag(), Files.notExists(serverDirectory), "directory " + serverDirectory + " still exists");
        if (iteration == 1) {
            boolean kept = realLevel.getBlockState(markers.get(0).pos()).is(markers.get(0).block());
            run.check("real-world-unchanged", kept, "the real world has " + realLevel.getBlockState(markers.get(0).pos()) + " at " + markers.get(0).pos());
        }
        Map<String, Integer> threads = threadNames();
        if (threadsSettled == null) {
            threadsSettled = threads;
            run.note("threads: " + count(threadsBefore) + " before the first sandbox, " + count(threadsSettled)
                    + " after leaving it. New since the baseline: " + difference(threadsSettled, threadsBefore));
        } else {
            run.note("threads after sandbox " + iteration + ": " + difference(threads, threadsSettled));
        }
        // Threads of the shared pools are left out: the bounded check at the end covers them.
        int own = count(threads) - countNamed(threads, POOL_THREAD_PREFIXES);
        int settled = count(threadsSettled) - countNamed(threadsSettled, POOL_THREAD_PREFIXES);
        run.check("threads-settled" + tag(), own <= settled + THREAD_SLACK,
                own + " threads, " + settled + " after the first sandbox (threads of shared pools not counted)");
    }

    /** How many threads there are per name. */
    private static Map<String, Integer> threadNames() {
        Map<String, Integer> names = new TreeMap<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            names.merge(thread.getName(), 1, Integer::sum);
        }
        return names;
    }

    private static int count(Map<String, Integer> threads) {
        int count = 0;
        for (int number : threads.values()) {
            count += number;
        }
        return count;
    }

    /** How many of the threads have a name that starts with one of {@code prefixes}. */
    private static int countNamed(Map<String, Integer> threads, List<String> prefixes) {
        int count = 0;
        for (Map.Entry<String, Integer> entry : threads.entrySet()) {
            if (prefixes.stream().anyMatch(entry.getKey()::startsWith)) {
                count += entry.getValue();
            }
        }
        return count;
    }

    /** The threads {@code names} has on top of {@code base}, and those {@code base} has on top of it. */
    private static String difference(Map<String, Integer> names, Map<String, Integer> base) {
        Map<String, Integer> difference = new TreeMap<>(names);
        base.forEach((name, number) -> difference.merge(name, -number, Integer::sum));
        List<String> parts = new ArrayList<>();
        difference.forEach((name, number) -> {
            if (number != 0) {
                parts.add(name + (number > 0 ? " +" : " ") + number);
            }
        });
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    /** Ends the scenario if the sandbox was left early, for example because its server crashed. */
    private void requireInSandbox(Minecraft mc, SelfTestRun run) {
        if (!SandboxSession.isActive()) {
            run.check("stays-in-sandbox" + tag(), false, "left the sandbox on its own: level=" + mc.level + ", screen=" + mc.screen);
        }
    }

    private void requestTime(Minecraft mc, SelfTestRun run) {
        // At least 5000 ticks away from the current time, so the check cannot pass on the old value.
        long current = mc.level.getDayTime();
        timeTarget = ((current / TIME_TOLERANCE_TICKS + 60L) * TIME_TOLERANCE_TICKS) % DAY_LENGTH_TICKS;
        run.note("requesting day time " + timeTarget + " from the real server (currently " + current + ")");
        mc.player.connection.sendCommand("time set " + timeTarget);
    }
}
