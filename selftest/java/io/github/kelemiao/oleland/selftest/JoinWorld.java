package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Joins the local test server and waits for the markers the launcher places: the part every scenario
 * starts with.
 *
 * <p>The launcher places the markers once it sees the {@code IN_WORLD} state and has made the player an
 * operator; the client waits until they have arrived and then hands over to the scenario itself.
 */
final class JoinWorld implements Stage {
    /** A block the launcher places once the client is in the world, and where. */
    record Marker(String name, Block block, BlockPos pos) {
    }

    /** Chooses the markers once the chunks around the player are loaded. */
    interface MarkerSpots {
        List<Marker> markers(Minecraft mc, SelfTestRun run);
    }

    /** Blocks placed around the player that must be loaded before the session is inspected. */
    private static final int SPAWN_CHUNK_RADIUS = 1;
    /** Candidate spots for the gold marker, on one line east of the player. The launcher clears them first. */
    private static final int GOLD_SPOTS = 8;
    private static final MarkerSpots GOLD_ONLY = (mc, run) -> List.of(goldMarker(mc, run));
    private static final int SETTLE_TICKS = 40;
    /** Ticks in a row without a chunk more in the client's world before what is in the world is taken to have arrived. */
    private static final int ARRIVED_TICKS = 20;
    /** Ticks in a row with nothing in the world but the player before the scenario starts. */
    private static final int ALONE_TICKS = 10;
    /** Ticks between two clearings while there is something in the world. */
    private static final int CLEAR_EVERY_TICKS = 10;
    /** Ticks the clearing may take; after that the scenario is a failure. */
    private static final int CLEAR_LIMIT_TICKS = 400;
    private static final long JOIN_TIMEOUT_MILLIS = 60_000L;
    private static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;

    private enum Part {
        WAIT_FOR_CLIENT,
        SETTLE,
        CONNECT,
        WAIT_FOR_WORLD,
        WAIT_FOR_CHUNKS,
        WAIT_FOR_MARKERS,
        CLEARING
    }

    private final String host;
    private final int port;
    private final MarkerSpots markers;
    private final Stage next;
    /** Whether the test server is made out to lack tags the vanilla world is read against, and whether an item tag is lacked too, see {@link ServerWithoutTags}. */
    private final boolean serverLacksTags;
    private final boolean anItemTagToo;

    private Part part = Part.WAIT_FOR_CLIENT;
    private int partTicks;
    private List<Marker> placed = List.of();
    /** Where the player stood when the marker spots were reported; the spots are kept as offsets from it, see WAIT_FOR_MARKERS. */
    private BlockPos reportedFrom = BlockPos.ZERO;
    /** How many chunks the client had when last looked, and how many ticks ago that number changed. */
    private int loadedChunks = -1;
    private int arrivedTicks;
    /** Ticks in a row with nothing in the world but the player, and ticks since the world was cleared. */
    private int aloneTicks;
    private int clearTicks;

    JoinWorld(SelfTestProperties properties, MarkerSpots markers, Stage next) {
        this(properties, markers, next, false, false);
    }

    /**
     * @param serverLacksTags whether the test server is made out to lack tags the vanilla world is read
     *                        against as soon as the client is in the world, see {@link ServerWithoutTags};
     *                        for every scenario that opens a sandbox
     * @param anItemTagToo     whether an item tag is lacked as well, see {@link ServerWithoutTags#make}
     */
    JoinWorld(SelfTestProperties properties, MarkerSpots markers, Stage next, boolean serverLacksTags, boolean anItemTagToo) {
        this.host = properties.host();
        this.port = properties.port();
        this.markers = markers;
        this.next = next;
        this.serverLacksTags = serverLacksTags;
        this.anItemTagToo = anItemTagToo;
    }

    /** Joins the world and waits for the gold marker; the given scenario follows. */
    static JoinWorld forGold(SelfTestProperties properties, Stage next) {
        return new JoinWorld(properties, GOLD_ONLY, next);
    }

    /**
     * The gold marker: at foot level, on the line that starts two blocks east of the player, at the first
     * spot that is not gold yet.
     *
     * <p>The test world is reused between runs, so a marker left behind by an earlier run can still be
     * there. Waiting for "gold" at a spot that is already gold would pass without the server doing
     * anything. Only a spot that is not gold when it is reported qualifies.
     */
    static Marker goldMarker(Minecraft mc, SelfTestRun run) {
        BlockPos pos = mc.player.blockPosition();
        for (int dx = 2; dx < 2 + GOLD_SPOTS; dx++) {
            BlockPos candidate = pos.east(dx);
            if (!mc.level.getBlockState(candidate).is(Blocks.GOLD_BLOCK)) {
                return new Marker("gold", Blocks.GOLD_BLOCK, candidate);
            }
        }
        run.check("marker-spot-free", false, GOLD_SPOTS + " spots east of the player are all gold");
        throw new IllegalStateException("unreachable: a failed check ends the scenario");
    }

    @Override
    public String name() {
        return "join/" + part.name();
    }

    @Override
    public long timeoutMillis() {
        return switch (part) {
            case WAIT_FOR_WORLD, WAIT_FOR_CHUNKS, WAIT_FOR_MARKERS, CLEARING -> JOIN_TIMEOUT_MILLIS;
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
                    // The server's tags arrived before the player did, and no sandbox is made for another three seconds.
                    if (serverLacksTags) {
                        ServerWithoutTags.make(run, anItemTagToo);
                    }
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
                    return advance(Part.WAIT_FOR_MARKERS);
                }
            }
            case WAIT_FOR_MARKERS -> {
                requireInWorld(mc, run);
                // Round where the player stands now, not where they stood when the spots were reported: the
                // launcher has them stand on the test spot, and moves everything that was reported by the
                // difference. After a run that was stopped short the two are not the same (run 207).
                BlockPos from = mc.player.blockPosition();
                List<Marker> expected = new ArrayList<>(placed.size());
                boolean allArrived = true;
                for (Marker marker : placed) {
                    Marker where = new Marker(marker.name(), marker.block(), from.offset(marker.pos().subtract(reportedFrom)));
                    expected.add(where);
                    if (mc.level.getBlockState(where.pos()).is(where.block())) {
                        continue;
                    }
                    allArrived = false;
                }
                if (allArrived) {
                    for (Marker marker : expected) {
                        run.check("server-to-client-block-" + marker.name(), true,
                                marker.block() + " arrived at " + marker.pos());
                    }
                    return advance(Part.CLEARING);
                }
            }
            case CLEARING -> {
                requireInWorld(mc, run);
                clearTicks++;
                // The server is still sending what lies farther off for a moment after the player is in the
                // world, the farther it lets them see the longer; what is in those chunks can only go once
                // it is there (run 186: pigs and sheep a hundred blocks off, shown by a view distance of 16).
                int loaded = mc.level.getChunkSource().getLoadedChunksCount();
                arrivedTicks = loaded == loadedChunks ? arrivedTicks + 1 : 0;
                loadedChunks = loaded;
                List<String> others = othersInWorld(mc);
                if (others.isEmpty()) {
                    aloneTicks++;
                } else {
                    aloneTicks = 0;
                    if (clearTicks >= CLEAR_EVERY_TICKS) {
                        // The player is an operator by now: the launcher made them one before placing the
                        // markers. Twice over: what is killed drops something, and the drops are entities as well.
                        String clear = "kill @e[type=!minecraft:player]";
                        mc.getConnection().sendCommand(clear);
                        mc.getConnection().sendCommand(clear);
                        clearTicks = 0;
                    }
                }
                if (arrivedTicks >= ARRIVED_TICKS && aloneTicks >= ALONE_TICKS) {
                    return next;
                }
                if (partTicks > CLEAR_LIMIT_TICKS) {
                    run.check("world-cleared", false, "after " + partTicks + " ticks the world still holds " + others
                            + ", and the client has " + loaded + " chunks");
                }
            }
        }
        return this;
    }

    private Stage advance(Part nextPart) {
        part = nextPart;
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

        placed = List.copyOf(markers.markers(mc, run));
        BlockPos pos = mc.player.blockPosition();
        reportedFrom = pos.immutable();
        run.note("game mode " + mc.gameMode.getPlayerMode() + ", position " + pos + ", markers " + placed);

        // The launcher makes the player an operator here, because the scenario sends commands later.
        // It also clears the candidate spots before placing the gold marker.
        List<String> state = new ArrayList<>(List.of(
                "markerX", Integer.toString(placed.get(0).pos().getX()),
                "markerY", Integer.toString(placed.get(0).pos().getY()),
                "markerZ", Integer.toString(placed.get(0).pos().getZ()),
                // The block the markers were reported from, so the launcher moves them to the test
                // spot by the same delta the client will see, even when the client is still settling
                // onto the server's position (run 469).
                "playerX", Integer.toString(pos.getX()),
                "playerY", Integer.toString(pos.getY()),
                "playerZ", Integer.toString(pos.getZ()),
                "clearMinX", Integer.toString(pos.getX() + 2),
                "clearMaxX", Integer.toString(pos.getX() + 1 + GOLD_SPOTS),
                "gameMode", String.valueOf(mc.gameMode.getPlayerMode())));
        for (Marker marker : placed.subList(1, placed.size())) {
            state.addAll(List.of(
                    marker.name() + "X", Integer.toString(marker.pos().getX()),
                    marker.name() + "Y", Integer.toString(marker.pos().getY()),
                    marker.name() + "Z", Integer.toString(marker.pos().getZ())));
        }
        run.state("IN_WORLD", state.toArray(String[]::new));
    }

    /**
     * The markers a scenario took down, as they stand once the player is where the launcher has them
     * stand, the test spot. They were taken down round wherever the player stood when they came into the
     * world, which after a run that was stopped short is not that spot; the launcher moves every marker
     * by the difference, and so does this. The same list if the player has not been moved.
     */
    static List<Marker> movedTo(List<Marker> taken, BlockPos takenFrom, Minecraft mc) {
        BlockPos by = mc.player.blockPosition();
        if (by.equals(takenFrom)) {
            return taken;
        }
        Vec3i by_ = by.subtract(takenFrom);
        List<Marker> moved = new ArrayList<>(taken.size());
        for (Marker marker : taken) {
            moved.add(new Marker(marker.name(), marker.block(), marker.pos().offset(by_)));
        }
        return List.copyOf(moved);
    }

    /** Ends the scenario if the client has left the world. */
    static void requireInWorld(Minecraft mc, SelfTestRun run) {
        if (mc.player == null || mc.level == null) {
            String screen = mc.screen instanceof DisconnectedScreen disconnected
                    ? "disconnected: " + disconnectReason(disconnected)
                    : "screen=" + mc.screen;
            run.check("stays-in-world", false, "left the world: " + screen);
        }
    }

    /**
     * Nothing is to be in the world but the player. The test world is used again between runs, and what
     * wanders in it stays: a wandering trader and their llamas have pushed the test player aside by a
     * few hundredths of a block in the middle of a run, which no check of the player's position can
     * tell from a fault. Whatever else is around is removed when the world has joined, see {@link #tick};
     * this sees to it that it is gone.
     */
    static void requireAlone(Minecraft mc, SelfTestRun run, String name) {
        List<String> others = othersInWorld(mc);
        run.check(name, others.isEmpty(), String.join("; ", others));
        List<String> far = farInWorld(mc);
        if (!far.isEmpty()) {
            run.note("shown, " + simulationDistance(mc) + " chunks or farther off, where nothing moves: " + String.join("; ", far));
        }
    }

    /** What is in the client's world besides the player and within {@link #simulationDistance} of them, as text. */
    private static List<String> othersInWorld(Minecraft mc) {
        List<String> others = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity != mc.player && chunksBetween(mc, entity) <= simulationDistance(mc)) {
                others.add(describe(entity));
            }
        }
        return others;
    }

    /** What is in the client's world besides the player and farther off than that, as text. */
    private static List<String> farInWorld(Minecraft mc) {
        List<String> far = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity != mc.player && chunksBetween(mc, entity) > simulationDistance(mc)) {
                far.add(describe(entity));
            }
        }
        return far;
    }

    private static String describe(Entity entity) {
        return entity.getType().toShortString() + " " + entity.getId() + " at " + entity.position();
    }

    /** How many chunks, on the longer axis, lie between the player's chunk and the one the entity is in. */
    private static int chunksBetween(Minecraft mc, Entity entity) {
        return Math.max(Math.abs((entity.getBlockX() >> 4) - (mc.player.getBlockX() >> 4)),
                Math.abs((entity.getBlockZ() >> 4) - (mc.player.getBlockZ() >> 4)));
    }

    /**
     * How far around the player, in chunks, the server makes things move. Only there can anything budge
     * the player, and only there does the server's {@code kill @e} find anything: a server that lets the
     * player see farther than it simulates (run 187: 16 and 6) shows what stands in those chunks, and
     * answers "No entity was found" 80 times in a row. What is farther off is left alone and noted.
     */
    private static int simulationDistance(Minecraft mc) {
        int distance = mc.getConnection() instanceof ClientPacketListenerAccessor listener
                ? listener.oleland$serverSimulationDistance() : 0;
        return Math.max(2, distance);
    }

    /**
     * Where the test player may be put two blocks off, the first of four ways where their box does not end
     * inside a block. A server takes a move the way it takes any other: it walks its own copy of the player
     * and sends back anyone whose way ends in a block, so the place has to have room. East is the cell of the
     * {@code sandbox} scenario's gold marker, which is how this was found.
     */
    static Vec3 roomToStand(Minecraft mc, LocalPlayer player) {
        return roomToStand(mc, player, player.position());
    }

    /** As {@link #roomToStand(Minecraft, LocalPlayer)}, two blocks off from a place of one's choosing: where the player stands is not always it. */
    static Vec3 roomToStand(Minecraft mc, LocalPlayer player, Vec3 from) {
        for (int[] direction : new int[][] {{2, 0}, {0, 2}, {-2, 0}, {0, -2}}) {
            Vec3 to = from.add(direction[0], 0.0, direction[1]);
            if (mc.level.noCollision(player, player.getBoundingBox().move(to.x - player.getX(), 0.0, to.z - player.getZ()))) {
                return to;
            }
        }
        return from.add(2.0, 0.0, 0.0);
    }

    static String disconnectReason(DisconnectedScreen screen) {
        try {
            Field details = DisconnectedScreen.class.getDeclaredField("details");
            details.setAccessible(true);
            return String.valueOf(details.get(screen));
        } catch (ReflectiveOperationException e) {
            return "reason unavailable (" + e + "), title=" + screen.getTitle();
        }
    }
}
