package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.mixin.session.ClientLevelAccessor;
import io.github.kelemiao.oleland.mixin.session.LevelRendererAccessor;
import io.github.kelemiao.oleland.mixin.session.MinecraftAccessor;
import io.github.kelemiao.oleland.sandbox.FrameHold;
import io.github.kelemiao.oleland.sandbox.LevelHandover;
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
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Scenario "sandbox": open and close the sandbox a number of times while connected to the test
 * server, and show each time that the sandbox holds a copy of the world and that the real world is as it
 * was afterwards.
 *
 * <p>{@link JoinWorld} joins and waits for three markers the launcher places around the player: gold to
 * the east, diamond to the west, emerald to the north. Each iteration opens the sandbox, compares its
 * blocks with the snapshot, and closes it again. In the first iteration a command is run in the sandbox
 * that removes the gold marker there; the real world must still have it afterwards. The player looks
 * somewhere else each time, at angles that go past ±180° after a few turns; in the second iteration the
 * sandbox is asked for while the player is up in the air from a jump. At the end a command shows that the
 * real server still answers.
 * <p>
 * Both of those were found by hand, after every automated run had passed: the test player used to look
 * straight ahead and never leave the ground.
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
    /** The iteration in which the sandbox is asked for while the body is up in the air. */
    private static final int JUMP_ITERATION = 2;
    /** Ticks after the jump at which the sandbox is asked for: the body is well off the ground by then. */
    private static final int AIRBORNE_TICKS = 3;
    /** Ticks the sandbox may take to open once asked for in the air: a jump lasts about twelve. */
    private static final int LANDING_WAIT_TICKS = 100;
    /**
     * Ticks to stay in the sandbox after entering from the air. The server kicks a body that hovers after
     * 80, and a body that sends nothing keeps hovering as far as the server can tell.
     */
    private static final int HOVER_TICKS = 100;
    private static final float LOOK_TOLERANCE = 1.0e-3f;
    private static final double POSITION_TOLERANCE = 1.0e-4;
/** Ticks the test waits for the picture on the screen to show where the player turned, see Part.ENTERING. */
private static final int LOOK_WAIT_TICKS = 100;
/**
 * Ticks for which the sections on the screen have to stay the same before the key is pressed. The
 * renderer brings sections into view a frame or two after it has drawn the ones they are seen through.
 */
private static final int PICTURE_SETTLE_TICKS = 5;
    /** How far apart, squared, the camera of two pictures may be that are to look the same. */
    private static final double VIEW_TOLERANCE_SQUARED = 1.0e-6;
    /** Ticks the picture of the sandbox may stay after leaving it, until the real world is drawn in full. */
    private static final int EXIT_HOLD_WAIT_TICKS = 200;
    /** How long leaving the sandbox may keep the picture, in milliseconds. */
    private static final long EXIT_HOLD_LIMIT_MILLIS = 300L;
    /**
     * How long entering the sandbox may keep the picture once the game has done it before, in
     * milliseconds. A guard against waiting that comes back, not the goal: the first time, the classes
     * of a world and a server still have to be loaded, and every time a server is started and logged
     * into, which is where nearly all of it goes.
     */
    private static final long ENTRY_HOLD_LIMIT_MILLIS = 1400L;
    /**
     * How long the picture may be kept after the sandbox is complete, in milliseconds: one frame has to
     * be drawn in full first.
     */
    private static final long LET_GO_LIMIT_MILLIS = 100L;
    /** How long after the sandbox is complete it may be put on the screen's way: in the same tick. */
    private static final long SAME_TICK_MILLIS = 10L;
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
    /** Where the player looks when the sandbox is asked for. */
    private float lookYaw;
    private float lookPitch;
    /** Ticks gone by since the player was made to jump, in the iteration that asks for the sandbox in the air. */
    private int jumpTicks;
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
    /**
     * The camera of the last picture of the real world that was shown, which the sandbox has to go on
     * from. It is read at the start of every tick in the real world: the picture on the screen is the one
     * drawn before, and nothing has moved the camera since. Read at the end of a tick, it can be that of
     * a frame that was drawn behind a kept picture and never shown.
     */
    private Vec3 shownEye = Vec3.ZERO;
    private float shownYaw;
    private float shownPitch;
    /** Where the player stood when the key was pressed. */
    private Vec3 pressedAt = Vec3.ZERO;
    /**
     * What is written over the window in the real world. It says how the game is connected, and must not
     * change because a sandbox is opened behind the picture: the window shows its title at once, whether
     * or not the game hands it a new frame.
     */
    private String title = "";
    private boolean titleAskedWhileOpening;
    /**
     * What the renderer had drawn for each chunk section when the key was pressed: the meshes themselves,
     * by section. A section that is drawn again gets another mesh, so this tells a section that was kept
     * from one that was drawn all over.
     */
    private Map<Long, SectionMesh> meshesBefore = Map.of();
    private boolean carryChecked;
    /**
     * The sections that were on the screen when the key was pressed, by section: those in the renderer's
     * list of what to draw whose mesh has something to draw. A mesh that is kept is not on the screen
     * unless the renderer also goes on listing its section, so this is looked at apart from the meshes.
     */
    private Set<Long> drawnBefore = Set.of();
    /** Whether the block the real server placed was seen to be held for the way back, in the first iteration. */
    private boolean changeChecked;
    /**
     * Asked for in the air: the sandbox opens some ticks later, and goes on from the picture of that later
     * moment. Until then the meshes and the sections on the screen are noted afresh at every tick, so
     * that they are the ones of the tick in which the sandbox opens.
     */
    private boolean followsTheScreen;
    /** The sections on the screen at the end of the last tick in which they had stopped changing, and for how many ticks. */
    private Set<Long> settledScreen = Set.of();
    private int settledTicks;
    /** Where a block the real server places lands while the sandbox is on the screen, in the first iteration. */
    private BlockPos serverChange;
    /**
     * How many sections may be drawn again although nothing changed in them. The real world goes on
     * drawing a section again here and there while it is not on the screen, light that arrives late or a
     * block that a random tick changed; that is not the sandbox's doing.
     */
    private static final int FEW_REDRAWN = 4;
    /** Beyond this share of the sections, "a few" is no longer few. */
    private static final int TWENTIETH = 20;
    /**
     * Sections around one whose light changed: light passes section borders, so vanilla has a section and
     * its 26 neighbours drawn again.
     */
    private static final int LIGHT_NEIGHBOURHOOD = 27;
    /** Blocks east of the player where the real server's block lands, and how far above the ground it starts. */
    private static final int SERVER_CHANGE_AWAY = 7;
    private static final int SERVER_CHANGE_ABOVE = 24;
    /** The picture was kept on every tick between the sandbox being asked for and being on the screen. */
    private boolean pictureKept = true;
    private boolean exitSeen;
    private long exitHoldMillis = -1;
    /** How long the picture was kept, entries and exits together. */
    private long heldTotal;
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

    /** Takes down the camera of the picture that is on the screen, see {@link #shownEye}. */
    @Override
    public void tickStart(Minecraft mc) {
        if (mc.player != null && SandboxSession.current() == null && !FrameHold.holding()) {
            shownEye = mc.gameRenderer.getMainCamera().position();
            shownYaw = mc.gameRenderer.getMainCamera().yRot();
            shownPitch = mc.gameRenderer.getMainCamera().xRot();
            if (followsTheScreen) {
                meshesBefore = meshesOf(mc);
                drawnBefore = drawnSections(mc);
            }
        }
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
                if (partTicks == 1) {
                    settledScreen = Set.of();
                    settledTicks = 0;
                    // The player looks somewhere else every time. The angle is not wrapped: it goes on past
                    // ±180° after enough turns, and the sandbox has to cope with that.
                    lookYaw = yawFor(iteration);
                    lookPitch = pitchFor(iteration);
                    mc.player.setYRot(lookYaw);
                    mc.player.setXRot(lookPitch);
                    return this;
                }
                // A person turns, sees where they look, and presses afterwards. What the sandbox has to go
                // on from is the picture that was last on the screen: the test presses only once that
                // picture shows the new look. Ticks can pass without a frame in between, so ticks are not
                // what to count.
                boolean drawn = Math.abs(Mth.wrapDegrees(mc.gameRenderer.getMainCamera().yRot() - lookYaw)) < LOOK_TOLERANCE
                        && Math.abs(mc.gameRenderer.getMainCamera().xRot() - lookPitch) < LOOK_TOLERANCE;
                if (!drawn) {
                    if (partTicks > LOOK_WAIT_TICKS) {
                        run.check("picture-shows-the-look#" + iteration, false, "the player looks " + lookYaw + "° / " + lookPitch
                                + "°; the last picture drawn shows " + mc.gameRenderer.getMainCamera().yRot() + "° / "
                                + mc.gameRenderer.getMainCamera().xRot() + "° after " + partTicks + " ticks");
                    }
                    return this;
                }
                if (!worldIsStill(mc)) {
                    // The real world is still drawing something again, or still applying light it received.
                    // What is on the screen once it has stopped is what the sandbox goes on from; only a
                    // change that comes after that counts as one.
                    if (partTicks > LOOK_WAIT_TICKS) {
                        run.check("world-becomes-still#" + iteration, false, "after " + partTicks + " ticks: left to compile="
                                + mc.levelRenderer.getSectionRenderDispatcher().getCompileQueueSize() + ", light updates waiting="
                                + ((ClientLevelAccessor) mc.level).oleland$lightUpdates().size() + ", light work="
                                + mc.level.getChunkSource().getLightEngine().hasLightWork());
                    }
                    return this;
                }
                // What is on the screen has to have stopped changing as well. The renderer works out what
                // can be seen a little at a time: a section it has just drawn can bring others into view,
                // and they are put into the list of what is drawn a frame or two later, with nothing left
                // in any queue meanwhile. A key pressed in between opens the sandbox on a picture that was
                // about to change, and the sandbox then shows sections that were not on the screen when
                // the key was pressed.
                Set<Long> onScreen = drawnSections(mc);
                if (onScreen.equals(settledScreen)) {
                    settledTicks++;
                } else {
                    settledScreen = onScreen;
                    settledTicks = 1;
                }
                if (settledTicks < PICTURE_SETTLE_TICKS) {
                    if (partTicks > LOOK_WAIT_TICKS) {
                        run.check("picture-settles#" + iteration, false, "after " + partTicks + " ticks the sections on the screen are"
                                + " still changing: " + onScreen.size() + " now");
                    }
                    return this;
                }
                if (iteration == JUMP_ITERATION) {
                    if (jumpTicks < AIRBORNE_TICKS) {
                        if (jumpTicks == 0) {
                            mc.player.jumpFromGround();
                        }
                        jumpTicks++;
                        return this;
                    }
                }
                // Blocks until the sandbox's server is up, or has failed to start. Logging into it over
                // the memory channel takes a few more ticks, which is what the next part waits for.
                // Read before: once the sandbox is on its way there is no player to ask. The camera of
                // the picture was taken down at the start of this tick, see tickStart.
                boolean onGroundBefore = mc.player.onGround();
                String whereBefore = String.valueOf(mc.player.position());
                pressedAt = mc.player.position();
                title = ((MinecraftAccessor) mc).oleland$title();
                meshesBefore = meshesOf(mc);
                drawnBefore = drawnSections(mc);
                followsTheScreen = iteration == JUMP_ITERATION;
                carryChecked = false;
                changeChecked = false;
                if (iteration == 1) {
                    // Something changes in the real world while the sandbox is on the screen. A block falls from
                    // the sky and lands a second or so later, next to the player, and it is the real server
                    // that places it.
                    BlockPos column = mc.player.blockPosition().east(SERVER_CHANGE_AWAY);
                    serverChange = column.atY(mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ()));
                    realListener.sendCommand("summon minecraft:falling_block " + serverChange.getX() + " " + (serverChange.getY() + SERVER_CHANGE_ABOVE)
                            + " " + serverChange.getZ() + " {BlockState:{Name:\"minecraft:diamond_block\"}}");
                }
                openStartedNanos = System.nanoTime();
                boolean opened = SandboxManager.enter(SandboxManager.DEFAULT_RADIUS_CHUNKS);
                if (SandboxSession.isActive()) {
                    pictureKept = FrameHold.holding();
                }
                if (iteration == JUMP_ITERATION) {
                    // The body is in the air. A body that then sends nothing hovers, as far as the real
                    // server can tell, and it is kicked for flying after four seconds.
                    run.check("asked-for-in-the-air#" + iteration, !onGroundBefore, "on the ground=" + onGroundBefore + " at " + whereBefore);
                    run.check("waits-for-the-ground#" + iteration, !opened && !SandboxSession.isActive(),
                            "open=" + opened + ", active=" + SandboxSession.isActive());
                } else {
                    run.check("sandbox-opens#" + iteration, opened,
                            SandboxSession.lastFailure() == null ? "after " + elapsedMillis(openStartedNanos) + " ms"
                                    : SandboxSession.lastFailure().toString());
                }
                return advance(Part.WAIT_FOR_SANDBOX);
            }
            case WAIT_FOR_SANDBOX -> {
                if (!carryChecked && mc.level != null && mc.level != realLevel) {
                    // The sandbox's world has taken the place of the real one in the client. What was drawn
                    // of the real world is what the sandbox starts as, so every mesh is still the right one.
                    carryChecked = true;
                    Map<Long, SectionMesh> after = meshesOf(mc);
                    boolean kept = after.size() == meshesBefore.size() && meshesBefore.entrySet().stream()
                            .allMatch(entry -> after.get(entry.getKey()) == entry.getValue());
                    run.check("meshes-carried" + tag(), kept, meshesBefore.size() + " sections were drawn before, " + after.size()
                            + " are drawn now, " + redrawnSince(meshesBefore, mc) + " of them all over again");
                }
                if (!SandboxSession.isActive() && iteration == JUMP_ITERATION && partTicks < LANDING_WAIT_TICKS) {
                    // Asked for in the air: the sandbox opens once the body has something to stand on.
                    return this;
                }
                requireInSandbox(mc, run);
                followsTheScreen = false;
                if (!SandboxSession.current().isShown() || FrameHold.holding()) {
                    // Not on the screen yet, or on its way with the picture still kept: it is let go once
                    // a frame of the sandbox has been drawn in full. Until then the picture of the real
                    // world is the one to be seen.
                    pictureKept &= FrameHold.holding() || FrameHold.gaveUp();
                    if (!titleAskedWhileOpening) {
                        titleAskedWhileOpening = true;
                        checkTitle(mc, run, "title-while-opening");
                    }
                    return this;
                }
                long millis = elapsedMillis(openStartedNanos);
                openMillisTotal += millis;
                heldTotal += FrameHold.heldMillis();
                if (iteration > 1) {
                    run.check("entry-hold-bounded#" + iteration, FrameHold.heldMillis() <= ENTRY_HOLD_LIMIT_MILLIS,
                            "the picture was kept for " + FrameHold.heldMillis() + " ms; the sandbox was on the screen " + millis
                                    + " ms after the key was pressed");
                }
                // Nothing is waited for once the sandbox is complete: it is put on the screen's way in the
                // very tick in which it became so, and not a number of ticks later.
                SandboxSession session = SandboxSession.current();
                long completeAfter = session.completeAfterMillis();
                long afterComplete = session.revealedAfterCompleteMillis();
                run.check("revealed-when-complete" + tag(), afterComplete >= 0 && afterComplete <= SAME_TICK_MILLIS,
                        "the sandbox was complete " + completeAfter + " ms after the key was pressed, and put on the screen's way "
                                + afterComplete + " ms after that");
                long letGo = FrameHold.heldMillis() - completeAfter;
                run.check("let-go-promptly" + tag(), letGo <= LET_GO_LIMIT_MILLIS, "the sandbox was complete " + completeAfter
                        + " ms after the key was pressed, and the picture was let go " + letGo + " ms after that");
                run.state("SANDBOX", "iteration", Integer.toString(iteration), "millis", Long.toString(millis));
                run.note("entry " + iteration + ": sandbox on the screen " + millis + " ms after the key; the picture was kept for "
                        + FrameHold.heldMillis() + " ms of that, " + FrameHold.withheldFrames() + " frames drawn in that time were not shown");
                checkEntry(mc, run);
                if (iteration == JUMP_ITERATION) {
                    // The body the real server has is kept by the remote session; it must be standing.
                    boolean standing = SandboxSession.remote().player().onGround();
                    run.check("opens-on-the-ground#" + iteration, standing,
                            "the body " + (standing ? "is" : "is not") + " on the ground at " + SandboxSession.remote().player().position()
                                    + ", after " + millis + " ms");
                }
                inspectSandbox(mc, run, millis);
                return advance(Part.WAIT_SANDBOX_CHUNKS);
            }
            case WAIT_SANDBOX_CHUNKS -> {
                requireInSandbox(mc, run);
                if (partTicks == 1) {
                    // The first frame that was shown of the sandbox, and the camera it was drawn with: the
                    // camera of the frame that let the picture go. The camera as it is now would do as well
                    // for a player who stands still, but one who was in the air on the picture comes down
                    // once the picture is let go, and two ticks later is lower.
                    Vec3 camera = FrameHold.revealedEye();
                    run.check("first-frame-view" + tag(), camera != null && camera.distanceToSqr(shownEye) < VIEW_TOLERANCE_SQUARED,
                            "the camera was at " + shownEye + ", the first frame of the sandbox was drawn from " + camera);
                }
                if (iteration == JUMP_ITERATION) {
                    // Long enough for the real server to have kicked a hovering body.
                    if (partTicks < HOVER_TICKS) {
                        return this;
                    }
                    boolean connected = realListener.getConnection().isConnected();
                    run.check("not-kicked-for-hovering#" + iteration, connected,
                            "the real server's connection after " + partTicks + " ticks in the sandbox: connected=" + connected);
                }
                if (!snapshotChunksLoaded(mc) && partTicks < CHUNK_WAIT_TICKS) {
                    return this;
                }
                if (iteration == 1 && !realLevel.getBlockState(serverChange).is(Blocks.DIAMOND_BLOCK)) {
                    // The real server's block has not landed. It has to land while the sandbox is on the screen.
                    if (partTicks > CHUNK_WAIT_TICKS) {
                        run.check("server-change-in-background#1", false, "the block the real server was to place at " + serverChange
                                + " is not there after " + partTicks + " ticks; the real world has " + realLevel.getBlockState(serverChange));
                    }
                    return this;
                }
                if (iteration == 1 && !changeChecked) {
                    // The real server's block has landed in the real world, which is not on the screen. Its
                    // section shows the real world from before, so the renderer has to know to draw it again
                    // on the way back, and to leave it alone until then.
                    changeChecked = true;
                    long section = sectionOf(serverChange);
                    run.check("server-change-held-apart#1", LevelHandover.heldApart(section), "the real server placed "
                            + realLevel.getBlockState(serverChange) + " at " + serverChange + " while the sandbox is on the screen; "
                            + (LevelHandover.heldApart(section) ? "its section is held for the way back"
                                    : "nothing holds its section for the way back: the picture would go on without the block after the return"));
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
                    checkFarPicture(mc, run);
                    SandboxManager.requestReturn();
                    return this;
                }
                if (SandboxSession.isActive()) {
                    return this;
                }
                if (!exitSeen) {
                    exitSeen = true;
                    run.check("exit-keeps-picture" + tag(), FrameHold.holding() && !FrameHold.gaveUp(),
                            "picture kept=" + FrameHold.holding() + ", gave up=" + FrameHold.gaveUp());
                }
                if (FrameHold.holding() && partTicks < EXIT_HOLD_WAIT_TICKS) {
                    // The picture of the sandbox stays until the real world is drawn in full again.
                    return this;
                }
                if (exitHoldMillis < 0) {
                    exitHoldMillis = FrameHold.heldMillis();
                    heldTotal += exitHoldMillis;
                    run.check("exit-picture-let-go" + tag(), !FrameHold.holding() && !FrameHold.gaveUp(),
                            "still kept=" + FrameHold.holding() + ", gave up=" + FrameHold.gaveUp() + ", after " + exitHoldMillis + " ms");
                    run.note("exit " + iteration + ": the picture of the sandbox was kept for " + exitHoldMillis + " ms, "
                            + FrameHold.withheldFrames() + " frames drawn in that time were not shown");
                    run.check("leaving-is-quick" + tag(), exitHoldMillis <= EXIT_HOLD_LIMIT_MILLIS,
                            "the picture of the sandbox was kept for " + exitHoldMillis + " ms when leaving");
                }
                // Back in the real world: only what changed may have been drawn again. In the first iteration
                // that is the section where the real server placed its block, and the one where the sandbox
                // command removed the gold marker.
                int redrawnAfter = redrawnSince(meshesBefore, mc);
                int allowed = fewRedrawn() + (iteration == 1 ? 2 * LIGHT_NEIGHBOURHOOD : 0);
                run.check("few-sections-redrawn-after-return" + tag(), redrawnAfter <= allowed,
                        "nothing changed in most of the world, yet " + redrawnAfter + " of " + meshesBefore.size()
                                + " sections were drawn all over again to show the real world: " + redrawnWhich(meshesBefore, mc));
                checkDrawn(mc, run, "after-return");
                if (iteration == 1) {
                    boolean placed = realLevel.getBlockState(serverChange).is(Blocks.DIAMOND_BLOCK);
                    run.check("server-change-in-background#1", placed, "the real world has " + realLevel.getBlockState(serverChange) + " at " + serverChange);
                    long section = sectionOf(serverChange);
                    run.check("server-change-drawn-after-return#1", placed && meshesOf(mc).get(section) != meshesBefore.get(section),
                            "the section with the block the real server placed at " + serverChange + " is still drawn from the mesh from before the sandbox");
                }
                // Looked at once, now: from the next tick on the real player is ticked again.
                checkTitle(mc, run, "title-after-return");
                run.check("look-unchanged" + tag(), realPlayer.getYRot() == lookYaw && realPlayer.getXRot() == lookPitch,
                        "was looking " + lookYaw + "° / " + lookPitch + "°, is " + realPlayer.getYRot() + "° / " + realPlayer.getXRot() + "°");
                if (iteration == iterations) {
                    // Loading a world is where vanilla takes the mouse; it must not have kept it.
                    checkInputOut(mc, run, "after-the-sandboxes");
                }
                closeMillisTotal += elapsedMillis(returnStartedNanos);
                // The sandbox's server stops in the background; its world is removed once it has. The file
                // system may need a moment on Windows on top of that.
                if (!Files.notExists(serverDirectory) && partTicks < DELETE_WAIT_TICKS) {
                    return this;
                }
                run.note("after exit " + iteration + ": the sandbox's server had stopped and its world was gone " + elapsedMillis(returnStartedNanos)
                        + " ms after leaving was asked for");
                inspectReturned(mc, run);
                // Only now: until the stage is left, the return is what was asked for last.
                returnRequested = false;
                if (iteration < iterations) {
                    iteration++;
                    return advance(Part.ENTERING);
                }
                run.note("opened " + iterations + " sandboxes in " + openMillisTotal + " ms in total, closed them in "
                        + closeMillisTotal + " ms; the picture was kept for " + heldTotal + " ms of that, "
                        + FrameHold.longestGapMillis() + " ms at the most in one go");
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

    /** The window must still say what it said in the real world, see {@link #title}. */
    private void checkTitle(Minecraft mc, SelfTestRun run, String when) {
        String now = ((MinecraftAccessor) mc).oleland$title();
        run.check(when + tag(), title.equals(now), "the window said \"" + title + "\", it says \"" + now + "\"");
    }

    /** What the renderer has drawn, by chunk section: the mesh objects themselves. */
    private static Map<Long, SectionMesh> meshesOf(Minecraft mc) {
        Map<Long, SectionMesh> meshes = new HashMap<>();
        for (RenderSection section : ((LevelRendererAccessor) mc.levelRenderer).oleland$viewArea().sections) {
            if (section != null && section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
                meshes.put(section.getSectionNode(), section.getSectionMesh());
            }
        }
        return meshes;
    }

    /**
     * The first of the sections that were drawn in {@code before} and are drawn from another mesh now,
     * as text, by section coordinates.
     */
    private static String redrawnWhich(Map<Long, SectionMesh> before, Minecraft mc) {
        List<String> which = new ArrayList<>();
        for (RenderSection section : ((LevelRendererAccessor) mc.levelRenderer).oleland$viewArea().sections) {
            if (section != null && which.size() < 12 && section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED
                    && before.get(section.getSectionNode()) != section.getSectionMesh()) {
                long node = section.getSectionNode();
                which.add(SectionPos.x(node) + " " + SectionPos.y(node) + " " + SectionPos.z(node));
            }
        }
        return which.toString();
    }

    /**
     * How many sections that were drawn in {@code before} are drawn from another mesh now, or are not
     * drawn at all.
     */
    private static int redrawnSince(Map<Long, SectionMesh> before, Minecraft mc) {
        int redrawn = 0;
        for (RenderSection section : ((LevelRendererAccessor) mc.levelRenderer).oleland$viewArea().sections) {
            if (section == null) {
                continue;
            }
            SectionMesh mesh = section.getSectionMesh();
            if (mesh == CompiledSectionMesh.UNCOMPILED ? before.containsKey(section.getSectionNode())
                    : before.get(section.getSectionNode()) != mesh) {
                redrawn++;
            }
        }
        return redrawn;
    }

    /**
     * The snapshot's chunks aside, the sandbox has no blocks: what its server makes for that space is
     * empty. What was drawn of the real world there is the picture for as long as the sandbox is on the
     * screen, and is not to be drawn again from nothing.
     */
    private void checkFarPicture(Minecraft mc, SelfTestRun run) {
        Map<Long, SectionMesh> now = meshesOf(mc);
        int kept = 0;
        int total = 0;
        int radius = SandboxManager.DEFAULT_RADIUS_CHUNKS;
        for (Map.Entry<Long, SectionMesh> entry : meshesBefore.entrySet()) {
            long node = entry.getKey();
            if (Math.abs(SectionPos.x(node) - (Mth.floor(pressedAt.x) >> 4)) <= radius
                    && Math.abs(SectionPos.z(node) - (Mth.floor(pressedAt.z) >> 4)) <= radius) {
                continue;
            }
            total++;
            if (now.get(node) == entry.getValue()) {
                kept++;
            }
        }
        run.check("far-picture-kept" + tag(), kept == total, total + " sections beyond the snapshot's chunks were drawn before the sandbox; "
                + kept + " of them still are when leaving");
    }

    /** The sections the renderer draws: those in its list of what to draw whose mesh has something to draw. */
    private static Set<Long> drawnSections(Minecraft mc) {
        Set<Long> drawn = new HashSet<>();
        for (RenderSection section : mc.levelRenderer.getVisibleSections()) {
            if (section.getSectionMesh().hasRenderableLayers()) {
                drawn.add(section.getSectionNode());
            }
        }
        return drawn;
    }

    /**
     * The sections on the screen are the ones that were when the key was pressed. The sandbox begins as
     * the real world, seen from the same camera, and the real world is back after the return with the same
     * camera, so working out what can be seen has to come to the same sections either time, far beyond
     * the snapshot's chunks included.
     */
    private void checkDrawn(Minecraft mc, SelfTestRun run, String when) {
        Set<Long> now = drawnSections(mc);
        Set<Long> gone = new TreeSet<>(drawnBefore);
        gone.removeAll(now);
        Set<Long> added = new TreeSet<>(now);
        added.removeAll(drawnBefore);
        run.check("picture-drawn-" + when + tag(), gone.isEmpty() && added.isEmpty(),
                drawnBefore.size() + " sections were on the screen when the key was pressed; " + now.size() + " are " + when
                        + "; no longer: " + sections(gone) + "; new: " + sections(added));
    }

    /** Sections by coordinates, the first dozen of them, as text. */
    private static String sections(Set<Long> sections) {
        StringBuilder text = new StringBuilder("[");
        for (long node : sections) {
            if (text.length() > 200) {
                text.append("...");
                break;
            }
            if (text.length() > 1) {
                text.append(", ");
            }
            text.append(SectionPos.x(node)).append(' ').append(SectionPos.y(node)).append(' ').append(SectionPos.z(node));
        }
        return text.append(']').toString();
    }

    /** What counts as a few sections drawn again: a handful, or a twentieth, whichever is more. */
    private int fewRedrawn() {
        return Math.max(FEW_REDRAWN, meshesBefore.size() / TWENTIETH);
    }

    /** The section a position is in. */
    private static long sectionOf(BlockPos pos) {
        return SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
    }

    /** Whether nothing in the world is being drawn again and no light of it is waiting to be applied. */
    private static boolean worldIsStill(Minecraft mc) {
        return mc.levelRenderer.getSectionRenderDispatcher().isQueueEmpty()
                && ((ClientLevelAccessor) mc.level).oleland$lightUpdates().isEmpty()
                && !mc.level.getChunkSource().getLightEngine().hasLightWork();
    }

    private Stage advance(Part next) {
        part = next;
        partTicks = 0;
        if (next == Part.ENTERING) {
            jumpTicks = 0;
            titleAskedWhileOpening = false;
        }
        if (next == Part.RETURNING) {
            exitSeen = false;
            exitHoldMillis = -1;
        }
        return this;
    }

    /** The player's horizontal angle for an iteration: turned further each time, and not wrapped. */
    private static float yawFor(int iteration) {
        return -150.0f + iteration * 75.0f;
    }

    /** The player's vertical angle for an iteration, looking down and up in turn. */
    private static float pitchFor(int iteration) {
        return (iteration % 5 - 2) * 30.0f;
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
        checkInputOut(mc, run, "at the start");
        JoinWorld.requireAlone(mc, run, "alone-in-the-world" + tag());
        SelfTest.strikeForwardKeyLater("keys-kept-out" + tag());
    }

    /** Whoever is at the computer must have no hold on the player, see SelfTest.keepInputOut. */
    private static void checkInputOut(Minecraft mc, SelfTestRun run, String when) {
        boolean out = !mc.isWindowActive() && !mc.mouseHandler.isMouseGrabbed();
        run.check("input-kept-out-" + when, out, "window counted as in front=" + mc.isWindowActive()
                + ", mouse grabbed=" + mc.mouseHandler.isMouseGrabbed());
    }

    /**
     * The sandbox took the place of the picture without anything else being seen in between: the
     * picture stayed the whole time, no screen came up, and the first frame of the sandbox is drawn from
     * where the camera was.
     */
    private void checkEntry(Minecraft mc, SelfTestRun run) {
        boolean kept = pictureKept && !FrameHold.gaveUp() && FrameHold.withheldFrames() > 0;
        run.check("picture-kept" + tag(), kept, "kept on every tick=" + pictureKept + ", gave up=" + FrameHold.gaveUp()
                + ", frames not shown=" + FrameHold.withheldFrames() + ", kept for " + FrameHold.heldMillis() + " ms");
        run.check("no-screen-when-shown" + tag(), mc.screen == null, "screen=" + mc.screen);
        checkTitle(mc, run, "title-in-sandbox");
        int redrawn = redrawnSince(meshesBefore, mc);
        run.check("few-sections-redrawn" + tag(), redrawn <= fewRedrawn(),
                "the sandbox began as what was drawn before, yet " + redrawn + " of " + meshesBefore.size()
                        + " sections were drawn all over again: " + redrawnWhich(meshesBefore, mc));
        checkDrawn(mc, run, "in-sandbox");
        float turned = Mth.wrapDegrees(mc.player.getViewYRot(1.0F) - shownYaw);
        float tilted = mc.player.getViewXRot(1.0F) - shownPitch;
        boolean looking = Math.abs(turned) < LOOK_TOLERANCE && Math.abs(tilted) < LOOK_TOLERANCE;
        run.check("view-continues" + tag(), looking, "the camera was looking " + shownYaw + "° / " + shownPitch + "°; the sandbox has its player looking "
                + mc.player.getViewYRot(1.0F) + "° / " + mc.player.getViewXRot(1.0F) + "°, taken from the picture="
                + SandboxSession.current().goesOnFromPicture() + "; pose " + SandboxSession.current().describeView()
                + "; sandbox player at " + mc.player.position() + ", eye height " + mc.player.getEyeHeight() + ", pose " + mc.player.getPose()
                + ", scale " + mc.player.getScale());
        // Where the player stood when the key was pressed is where they stand in the sandbox, exactly.
        // From the air the sandbox is opened later, from where the player has come down by then.
        boolean standing = iteration == JUMP_ITERATION || mc.player.position().distanceToSqr(pressedAt) < POSITION_TOLERANCE * POSITION_TOLERANCE;
        run.check("player-stays" + tag(), standing, iteration == JUMP_ITERATION ? "opened from the air at " : "the player stood at " + pressedAt
                + "; the sandbox has them at " + mc.player.position());
        // The first picture of the sandbox is complete when every section in view is drawn, whichever mesh it is drawn from.
        int undrawn = 0;
        for (RenderSection section : mc.levelRenderer.getVisibleSections()) {
            if (section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
                undrawn++;
            }
        }
        var dispatcher = mc.levelRenderer.getSectionRenderDispatcher();
        run.check("view-complete-when-shown" + tag(), !mc.levelRenderer.getVisibleSections().isEmpty() && undrawn == 0,
                "sections in view without a mesh=" + undrawn + ", left to compile=" + dispatcher.getCompileQueueSize() + ", left to upload="
                        + dispatcher.getToUpload());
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
        // The world keeps the angle of the spawn point wrapped, so it cannot take one past ±180° as it is.
        float turned = Mth.wrapDegrees(mc.player.getYRot() - lookYaw);
        run.check("same-look" + tag(), Math.abs(turned) < LOOK_TOLERANCE,
                "looking " + lookYaw + "° outside, " + mc.player.getYRot() + "° inside; pitch " + lookPitch + "° outside, "
                        + mc.player.getXRot() + "° inside");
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
        // The launcher's markers lie on the grass. Vanilla has grass under an opaque block turn to dirt
        // now and then, a few ticks in: that is the sandbox being vanilla, not a wrong copy.
        List<BlockPos> coveredGrass = new ArrayList<>();
        for (Marker marker : markers) {
            coveredGrass.add(marker.pos().below());
        }
        int settled = 0;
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
                                if (expected.is(Blocks.GRASS_BLOCK) && actual.is(Blocks.DIRT) && coveredGrass.contains(pos)) {
                                    settled++;
                                } else {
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
        }
        run.check("chunks-received" + tag(), loaded >= MIN_CHUNKS,
                loaded + " of " + snapshotChunks + " snapshot chunks arrived after " + partTicks + " ticks");
        run.check("blocks-match" + tag(), mismatched == 0 && compared >= MIN_COMPARED,
                compared + " positions compared, " + mismatched + " differ" + (settled == 0 ? "" : ", " + settled
                        + " turned from grass to dirt under a marker as vanilla does") + (firstMismatch == null ? "" : "; first at " + firstMismatch));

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
