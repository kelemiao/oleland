package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.lang.reflect.Field;

/**
 * Scenario "smoke": join the local test server and show that the connection works in both directions.
 *
 * <p>The launcher places a gold block on the line east of the player once it sees the {@code IN_WORLD} state,
 * at the first spot there that was not gold yet; the client then waits for that block to arrive. Afterwards
 * the client runs a command on the server and waits for the resulting change of time to come back. Finally it
 * stays in the world for a while.
 */
final class SmokeTest implements SelfTestRun.Stage {
    /** Blocks placed around the player that must be loaded before the session is inspected. */
    private static final int SPAWN_CHUNK_RADIUS = 1;
    /** Candidate spots for the marker, on one line east of the player. The launcher clears them before placing the marker. */
    private static final int MARKER_SPOTS = 8;
    private static final int SETTLE_TICKS = 40;
    private static final long JOIN_TIMEOUT_MILLIS = 60_000L;
    private static final long COMMAND_TIMEOUT_MILLIS = 30_000L;
    private static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    /** How far the reported day time may have advanced since the server applied the command. */
    private static final long TIME_TOLERANCE_TICKS = 100L;
    private static final long DAY_LENGTH_TICKS = 24000L;

    private enum Part {
        WAIT_FOR_CLIENT,
        SETTLE,
        CONNECT,
        WAIT_FOR_WORLD,
        WAIT_FOR_CHUNKS,
        WAIT_FOR_MARKER,
        WAIT_FOR_TIME,
        STAY
    }

    private final int stayTicks;
    private final String host;
    private final int port;

    private Part part = Part.WAIT_FOR_CLIENT;
    private int partTicks;
    private BlockPos markerPos;
    private long timeTarget;

    SmokeTest(SelfTestProperties properties) {
        this.stayTicks = properties.stayTicks();
        this.host = properties.host();
        this.port = properties.port();
    }

    @Override
    public String name() {
        return "smoke/" + part.name();
    }

    @Override
    public long timeoutMillis() {
        return switch (part) {
            case WAIT_FOR_WORLD, WAIT_FOR_CHUNKS, WAIT_FOR_MARKER -> JOIN_TIMEOUT_MILLIS;
            case WAIT_FOR_TIME -> COMMAND_TIMEOUT_MILLIS;
            default -> DEFAULT_TIMEOUT_MILLIS;
        };
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case WAIT_FOR_CLIENT -> {
                if (mc.getOverlay() == null && mc.screen != null) {
                    return advance(Part.SETTLE);
                }
            }
            case SETTLE -> {
                if (partTicks >= SETTLE_TICKS) {
                    return advance(Part.CONNECT);
                }
            }
            case CONNECT -> {
                connect(mc, run);
                return advance(Part.WAIT_FOR_WORLD);
            }
            case WAIT_FOR_WORLD -> {
                if (mc.player != null && mc.level != null) {
                    return advance(Part.WAIT_FOR_CHUNKS);
                }
                if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("connect", false, "disconnected: " + disconnectReason(screen));
                }
            }
            case WAIT_FOR_CHUNKS -> {
                requireInWorld(mc, run);
                if (chunksLoaded(mc)) {
                    inspectSession(mc, run);
                    return advance(Part.WAIT_FOR_MARKER);
                }
            }
            case WAIT_FOR_MARKER -> {
                requireInWorld(mc, run);
                if (mc.level.getBlockState(markerPos).is(Blocks.GOLD_BLOCK)) {
                    run.check("server-to-client-block", true, "gold block arrived at " + markerPos);
                    requestTime(mc, run);
                    return advance(Part.WAIT_FOR_TIME);
                }
            }
            case WAIT_FOR_TIME -> {
                requireInWorld(mc, run);
                long sinceTarget = Math.floorMod(mc.level.getDayTime() - timeTarget, DAY_LENGTH_TICKS);
                if (sinceTarget <= TIME_TOLERANCE_TICKS) {
                    run.check("client-to-server-command", true, "day time is " + timeTarget + " as requested");
                    return advance(Part.STAY);
                }
            }
            case STAY -> {
                requireInWorld(mc, run);
                if (partTicks >= stayTicks) {
                    run.check("stays-connected", true, "in the world for " + partTicks + " ticks");
                    return null;
                }
            }
        }
        return this;
    }

    private Stage advance(Part next) {
        part = next;
        partTicks = 0;
        return this;
    }

    private void connect(Minecraft mc, SelfTestRun run) {
        String address = host + ":" + port;
        run.note("connecting to " + address);
        ServerData server = new ServerData("Oleland self-test", address, ServerData.Type.OTHER);
        ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(address), server, false, null);
    }

    private boolean chunksLoaded(Minecraft mc) {
        BlockPos pos = mc.player.blockPosition();
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        for (int dx = -SPAWN_CHUNK_RADIUS; dx <= SPAWN_CHUNK_RADIUS; dx++) {
            for (int dz = -SPAWN_CHUNK_RADIUS; dz <= SPAWN_CHUNK_RADIUS; dz++) {
                LevelChunk chunk = mc.level.getChunkSource().getChunk(chunkX + dx, chunkZ + dz, ChunkStatus.FULL, false);
                if (chunk == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private void inspectSession(Minecraft mc, SelfTestRun run) {
        run.check("has-session", mc.getConnection() != null, "listener=" + mc.getConnection());
        boolean connected = mc.getConnection() != null && mc.getConnection().getConnection().isConnected();
        run.check("connection-open", connected, "connected=" + connected);
        boolean remote = mc.getSingleplayerServer() == null && !mc.getConnection().getConnection().isMemoryConnection();
        run.check("session-is-remote", remote,
                "singleplayerServer=" + mc.getSingleplayerServer() + ", memoryConnection="
                        + mc.getConnection().getConnection().isMemoryConnection());
        run.check("dimension-is-overworld", mc.level.dimension() == Level.OVERWORLD, "dimension=" + mc.level.dimension());
        run.check("spawn-chunks-loaded", true, "radius " + SPAWN_CHUNK_RADIUS);

        BlockPos pos = mc.player.blockPosition();
        // The launcher places a gold block at a spot that is chosen here, see findMarkerSpot.
        markerPos = findMarkerSpot(mc, run);
        run.note("game mode " + mc.gameMode.getPlayerMode() + ", position " + pos + ", marker spot " + markerPos);
        run.state("IN_WORLD",
                "markerX", Integer.toString(markerPos.getX()),
                "markerY", Integer.toString(markerPos.getY()),
                "markerZ", Integer.toString(markerPos.getZ()),
                // The range of candidate spots, which the launcher clears before it places the marker.
                "clearMinX", Integer.toString(pos.getX() + 2),
                "clearMaxX", Integer.toString(pos.getX() + 1 + MARKER_SPOTS),
                "gameMode", String.valueOf(mc.gameMode.getPlayerMode()));
    }

    /**
     * Chooses where the launcher should place the marker: at foot level, on the line that starts two blocks
     * east of the player, at the first of {@value #MARKER_SPOTS} spots that is not gold yet.
     *
     * <p>The test world is reused between runs, so a marker left behind by an earlier run can still be
     * there. Waiting for "gold" at a spot that is already gold would pass without the server doing
     * anything. Only a spot that is not gold when it is reported qualifies.
     */
    private static BlockPos findMarkerSpot(Minecraft mc, SelfTestRun run) {
        BlockPos pos = mc.player.blockPosition();
        for (int dx = 2; dx < 2 + MARKER_SPOTS; dx++) {
            BlockPos candidate = pos.east(dx);
            if (!mc.level.getBlockState(candidate).is(Blocks.GOLD_BLOCK)) {
                return candidate;
            }
        }
        run.check("marker-spot-free", false, MARKER_SPOTS + " spots east of the player are all gold");
        throw new IllegalStateException("unreachable: a failed check ends the scenario");
    }

    private void requestTime(Minecraft mc, SelfTestRun run) {
        // At least 5000 ticks away from the current time, so the check cannot pass on the old value.
        long current = mc.level.getDayTime();
        timeTarget = ((current / TIME_TOLERANCE_TICKS + 60L) * TIME_TOLERANCE_TICKS) % DAY_LENGTH_TICKS;
        run.note("requesting day time " + timeTarget + " (currently " + current + ")");
        mc.player.connection.sendCommand("time set " + timeTarget);
    }

    /** Ends the scenario if the client has left the world. */
    private void requireInWorld(Minecraft mc, SelfTestRun run) {
        if (mc.player == null || mc.level == null) {
            String screen = mc.screen instanceof DisconnectedScreen disconnected
                    ? "disconnected: " + disconnectReason(disconnected)
                    : "screen=" + mc.screen;
            run.check("stays-in-world", false, "left the world: " + screen);
        }
    }

    private static String disconnectReason(DisconnectedScreen screen) {
        try {
            Field details = DisconnectedScreen.class.getDeclaredField("details");
            details.setAccessible(true);
            return String.valueOf(details.get(screen));
        } catch (ReflectiveOperationException e) {
            return "reason unavailable (" + e + "), title=" + screen.getTitle();
        }
    }
}
