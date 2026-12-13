package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.mixin.session.ClientLevelAccessor;
import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.mixin.session.FabricAddonAccessor;
import io.github.kelemiao.oleland.mixin.session.LevelRendererAccessor;
import io.github.kelemiao.oleland.mixin.session.MinecraftAccessor;
import io.github.kelemiao.oleland.mixin.session.OptionsAccessor;
import io.github.kelemiao.oleland.sandbox.FrameClock;
import io.github.kelemiao.oleland.sandbox.PacketRoutes;
import io.github.kelemiao.oleland.sandbox.RemoteTransient;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import io.github.kelemiao.oleland.selftest.JoinWorld.Marker;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderSet;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Scenario "sandbox": open and close the sandbox a number of times while connected to the test
 * server, and show each time that the sandbox takes over without anything on the screen changing,
 * that what is done in it stays in it, and that the real world is as it was afterwards.
 *
 * <p>{@link JoinWorld} joins and waits for three markers the launcher places around the player: gold to
 * the east, diamond to the west, emerald to the north. Each iteration presses the key and looks at what
 * is the same before and after the sandbox takes over: the world, the player, the game mode's object,
 * the connection, what is drawn on the screen, the camera, the registries and their tags. In the sandbox
 * the gold marker is removed by a command, the diamond one is broken by hand, a stone taken from the
 * creative inventory is placed by hand, and the player walks off and turns. Leaving has to undo all of
 * that and put the player back where the body stood, looking where it looked. In the first iteration a
 * block falls from the sky in the real world while the sandbox is open: it must not show before the
 * player is back, and must show then. The player looks somewhere else each time, at angles that go past
 * ±180° after a few turns; in the second iteration the key is pressed while the player is up in the
 * air from a jump.
 *
 * <p>A sandbox is made ready in the background while the player is on the server: from the second
 * iteration on the key finds one waiting, and the sandbox is in charge within a tick or two. The first
 * iteration is given none, so that the other way is seen too: asked for before one is ready, the
 * sandbox is made from the key on. Before the key the test sees that the one made ready is of no
 * account to the game: nothing is open, Fabric API's addon is the real server's, and the sandbox's
 * player waits in a dimension of the sandbox's own.
 *
 * <p>Nothing is held while the sandbox is prepared: the game goes on. The longest pause between two
 * frames is measured from the key to some ticks after the sandbox is in charge, and again around
 * leaving. At the end a command shows that the real server still answers, and the launcher, which reads
 * the markers from the server afterwards, shows that nothing done in the sandbox reached it.
 *
 * <p>Every clientbound packet class of the game is held against the sandbox's routing table once.
 *
 * <p>The sandbox's server is to have the world as the screen has it, and the screen is its from the
 * moment it takes over: in the {@link #RAIN_ITERATION}third iteration it rains, the world is hard, has
 * a border of its own and the player is quick when the key is pressed, and the time, the weather and
 * the difficulty are changed by commands in the sandbox; the one after comes while the rain is still
 * going down.
 */
final class SandboxTest implements Stage {
    private static final int SETTLE_TICKS = 20;
    /**
     * Ticks in a row the picture on the screen may take to show where the player turned and be still,
     * after which the test says so. Counted in a row, and not from the turn: a sandbox made ready is
     * waited for in between, for as long as it takes (run 178), and one tick in which something is
     * drawn again after that is no "never still".
     */
    private static final int LOOK_WAIT_TICKS = 100;
    /**
     * How often, in ticks, a server sets its clients' time to its own: {@code MinecraftServer.tickChildren}
     * sends {@code ClientboundSetTimePacket} every 20th tick, and the client sets its day time and game
     * time to what it says ({@code ClientLevel.setTimeFromServer}). The clock is looked at for what the
     * sandbox does beyond that, see {@code time-does-not-jump}.
     */
    private static final int TIME_SYNC_TICKS = 20;
    /**
     * Ticks for which the sections on the screen have to stay the same before the key is pressed. The
     * renderer brings sections into view a frame or two after it has drawn the ones they are seen through.
     */
    private static final int PICTURE_SETTLE_TICKS = 5;
    /** Ticks to be in the sandbox each time, beyond what the actions in it need. */
    private static final int STAY_TICKS = 40;
    /** Ticks for what the player does in the sandbox to be answered. */
    private static final int ACTION_WAIT_TICKS = 200;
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
    /** The iteration in which the key is pressed while the body is up in the air. The one after the last, QUICK, is never it. */
    private static final int JUMP_ITERATION = 2;
    /** Ticks after the jump at which the key is pressed: the body is well off the ground by then. */
    private static final int AIRBORNE_TICKS = 3;
    /** Ticks the sandbox may take to open once asked for in the air: a jump lasts about twelve. */
    private static final int LANDING_WAIT_TICKS = 100;
    /**
     * How long after the key the sandbox may take to be in charge when one was made ready. Nothing is seen
     * of that time: the world on the screen goes on as it is. The sandbox's server moves its player in at
     * once; then it has to end a tick, at the latest the one after, before the chunks around the player
     * tick and are the player's, and a frame brings the word, see acts-at-once. Measured 89 to 140 ms; six
     * ticks leave room for a machine that is busy with other things.
     */
    private static final long AT_ONCE_MILLIS = 300L;
    /** Ticks the test waits for a sandbox to be made ready in the background before it says so. */
    private static final int READY_WAIT_TICKS = 200;
    /** Where the stone of {@code acts-at-once} is put: over the player's head, out of the way of everything else. */
    private static final int AT_ONCE_ABOVE = 4;
    private static final int AT_ONCE_WAIT_TICKS = 20;
    /** What the launcher calls the world it leaves behind for {@code leftovers-swept}. */
    private static final String LEFTOVER = "sandbox-launchers-leftover";
    /**
     * Ticks to be in the sandbox after entering from the air. The server kicks a body that hovers after
     * 80, and a body that sends nothing keeps hovering as far as the server can tell.
     */
    private static final int HOVER_TICKS = 100;
    private static final float LOOK_TOLERANCE = 1.0e-3f;
    /** The player does not move between two ticks before the sandbox takes over, so where they are is known exactly. */
    private static final double STILL_TOLERANCE = 1.0e-10;
    /** How far the sandbox's server may have its player from where the client has them: it goes by what arrived last. */
    private static final double SERVER_TOLERANCE = 1.0e-3;
    /**
     * How long the screen may go without a new frame around the sandbox taking over, or around leaving.
     * A hundredth of a second is a dropped frame or two, which nobody sees; the first time, the classes
     * of a server have to be loaded, and a few more may go.
     */
    private static final long FRAME_LIMIT_MILLIS = 100L;
    private static final long FIRST_FRAME_LIMIT_MILLIS = 400L;
    private static final long OPEN_TIMEOUT_MILLIS = 120_000L;
    private static final long COMMAND_TIMEOUT_MILLIS = 30_000L;
    private static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    /** How far the reported day time may have advanced since the server applied the command. */
    private static final long TIME_TOLERANCE_TICKS = 100L;
    private static final long DAY_LENGTH_TICKS = 24000L;
    /**
     * How many sections may be drawn again although nothing changed in them. The world goes on drawing a
     * section again here and there for light that arrives late or a block a random tick changed.
     */
    private static final int FEW_REDRAWN = 4;
    /** Beyond this share of the sections, "a few" is no longer few. */
    private static final int TWENTIETH = 20;
    /**
     * Sections around one whose light changed: light passes section borders, so vanilla has a section and
     * its 26 neighbours drawn again.
     */
    private static final int LIGHT_NEIGHBOURHOOD = 27;
    /** What changes a block in an iteration: the gold marker removed, the diamond one broken, a stone placed, and in the first iteration the real server's block. */
    private static final int CHANGES_PER_ITERATION = 4;
    /** Blocks east of the player where the real server's block lands, and how far above the ground it starts. */
    private static final int SERVER_CHANGE_AWAY = 7;
    private static final int SERVER_CHANGE_ABOVE = 24;
    /** How many chunks away, on both axes, the block is that the sandbox is to have beyond the reach it once had. */
    private static final int FAR_CHUNKS = 5;
    /**
     * The iteration in which it rains when the key is pressed, and the world is hard, has a border of its
     * own and the player is quick: the sandbox's server is to have all of that, as the screen does. In the
     * sandbox the time, the weather and the difficulty are then changed by commands, which are to show on
     * the screen, and not to outlast the sandbox.
     */
    private static final int RAIN_ITERATION = 3;
    /** The iteration after it: the weather, the difficulty and the border are put back, and the key comes while the rain is still going down. */
    private static final int CLEAR_ITERATION = RAIN_ITERATION + 1;
    /** How wide the world border is made before the key in the rainy iteration: small enough to be told from the default. */
    private static final int SMALL_BORDER = 64;
    /** How long the world border is by default, as wide as a world gets. */
    private static final int WHOLE_WORLD = 59999968;
    /** For how many seconds the player is made quick before the rainy iteration: long enough for the rain to come up first. */
    private static final int QUICK_SECONDS = 30;
    /**
     * Ticks the test waits for the rain to be up, or gone, once asked for: the level moves by a hundredth
     * a tick, so five seconds for the whole way. The same again is how long the commands of the rainy
     * iteration may take to show in the sandbox.
     */
    private static final int WEATHER_WAIT_TICKS = 300;
    /**
     * How far the rain may have moved between the last tick before the sandbox took over and its first
     * one in charge: it goes down while it clears, by a hundredth a tick, and the way in takes a few ticks.
     */
    private static final float RAIN_TOLERANCE = 0.1f;
    /** The day time asked for in the sandbox in the rainy iteration: night. */
    private static final long NIGHT = 18000L;
    /**
     * Ticks after the command by which the sandbox must have told its client of the time it was asked
     * for: it does so with its sync, every {@link #TIME_SYNC_TICKS}, see {@code MinecraftServer.tickChildren}.
     */
    private static final int TIME_SHOWN_TICKS = TIME_SYNC_TICKS + 5;
    /**
     * How far the day time may go back, and on, between the last tick of the sandbox and the first one
     * back in the real world. The real server's last word of the time is handed over as of now, so it
     * goes on by a tick or two; the two servers' clocks are not the client's to the tick, and a server
     * that is not on this machine adds its latency.
     */
    private static final long TIME_STEP_BACK_LIMIT = 3L;
    /**
     * By how much the rain goes up or down in a tick, in {@code ServerLevel.advanceWeatherCycle}: a
     * hundredth, so five seconds from dry to raining.
     */
    private static final float RAIN_PER_TICK = 0.01f;
    /**
     * How many ticks' worth of rain the sandbox's world may be behind the screen as the sandbox takes
     * over: it was given the rain at the key, and the real server's went on until the sandbox was in
     * charge. Measured four (run 196).
     */
    private static final int ADOPTION_SLACK_TICKS = 8;
    private static final long TIME_STEP_ON_LIMIT = 25L;

    private enum Part {
        BASELINE,
        STOCK,
        TURN,
        PREPARING,
        IN_SANDBOX,
        COMMAND,
        ACT,
        LEAVING,
        VERIFY_REAL,
        /** Once, after the last sandbox: the key at once, while the next one is still being made ready. */
        QUICK,
        WAIT_LAUNCHER
    }

    private Part part = Part.BASELINE;
    private final Path ackFile;
    private final int iterations;
    private int partTicks;
    /** Counts from 1. */
    private int iteration = 1;
    private List<Marker> markers = List.of();

    private ClientLevel realLevel;
    private LocalPlayer realPlayer;
    private MultiPlayerGameMode realMode;
    private ClientPacketListener realListener;
    private GameType realModeType;
    private Map<String, Integer> threadsBefore;
    /** Taken after the first return: the first sandbox starts threads that are shared from then on. */
    private Map<String, Integer> threadsSettled;
    private SandboxServer server;
    private Path serverDirectory;
    /** Where the player looks when the key is pressed. */
    private float lookYaw;
    private float lookPitch;
    /** Ticks gone by since the player was made to jump, in the iteration that presses the key in the air. */
    private int jumpTicks;
    /** What is written over the window. It says how the game is connected and must not change because a sandbox opens. */
    private String title = "";
    /**
     * What the renderer had drawn for each chunk section when the key was pressed: the mesh objects
     * themselves. A section that is drawn again gets another mesh, so this tells a section that was kept
     * from one that was drawn all over.
     */
    private Map<Long, SectionMesh> meshesBefore = Map.of();
    /** The sections on the screen when the key was pressed: those in the renderer's list of what to draw whose mesh has something to draw. */
    private Set<Long> drawnBefore = Set.of();
    /** The sections on the screen at the end of the last tick in which they had stopped changing, and for how many ticks. */
    private Set<Long> settledScreen = Set.of();
    private int settledTicks;
    /** Ticks in a row in which the picture on the screen was not ready for the key; see {@link #LOOK_WAIT_TICKS}. */
    private int pictureTicks;
    /** Where the player stood and looked at the end of the last tick before the sandbox took over. */
    private Vec3 lastPos = Vec3.ZERO;
    private float lastYaw;
    private float lastPitch;
    private long lastDayTime;
    private long lastGameTime;
    /** Where the player stood when the key was pressed. */
    private Vec3 pressedAt = Vec3.ZERO;
    private long tookOverDayTime;
    private long tookOverGameTime;
    private long firstOpenMillis;
    /** Where the body was left when the sandbox took over. */
    private Vec3 bodyPos = Vec3.ZERO;
    /** What the player had before the sandbox, to have again afterwards. */
    private List<ItemStack> inventoryBefore = List.of();
    /** A block on the ground some way off, as the client had it when the key was pressed. */
    private BlockPos farPos;
    private BlockState farBefore;
    /** What the sandbox's server has there, read on its own thread once it has loaded that chunk. */
    private ServerReading<BlockState> farState;
    private boolean farChecked;
    /** Whether the cost of copying a chunk at the worst was noted; once is enough. */
    private boolean copyCostNoted;
    private int selectedBefore;
    private float healthBefore;
    private int experienceBefore;
    private int chatBefore;
    private float rainBefore;
    private boolean rainingBefore;
    /** Counts the ticks of the client, to tell how many went by between two moments. */
    private long ticks;
    private long ticksAtKey;
    private long ticksAtTakeOver;
    /** The world as the screen had it when the key was pressed. */
    private Difficulty difficultyAtKey;
    private long dayTimeAtKey;
    /** The same when the sandbox took over, and in the last tick of it. */
    private WorldOnScreen screenAtTakeOver;
    private WorldOnScreen screenAtLeaving;
    private long ticksAtLeaving;
    /** What the sandbox's server has of the world, read on its own thread. */
    private ServerReading<WorldOnServer> worldOnServer;
    private boolean worldAnswered;
    /** Whether the world is as this iteration wants it before the key; see {@link #theWorldIsAsAsked}. */
    private boolean weatherReady;
    /** Where the border was centred and how wide it was before the rainy iteration made it its own. */
    private double[] borderBefore;
    private double borderX;
    private double borderZ;
    /** Whether the three commands of the rainy iteration have shown on the screen. */
    private boolean timeShown;
    private boolean weatherShown;
    private boolean peaceShown;
    /** In the rainy iteration the sandbox is stayed in longer than usual; the pause around entering is read as of the usual moment. */
    private long pauseAtStay;
    /** A tag of the game's own registry, the dimension type and the world's registries: they must be the same objects throughout. */
    private HolderSet.Named<Block> tagBefore;
    private Object dimensionTypeBefore;
    private Object registriesBefore;
    private long entryPause;
    private long exitPause;
    private long entryPauseTotal;
    private long exitPauseTotal;
    private long openMillisTotal;
    private long exitMillisTotal;
    private long returnStarted;
    /** Where a block the real server places lands while the sandbox is open, in the first iteration. */
    private BlockPos serverChange;
    /** Whether the real server's block was seen to be kept for the way back, in the first iteration. */
    private boolean changeChecked;
    /** Whether the block above the emerald marker, where a stone is placed in the sandbox, was seen to be air. */
    private boolean roomChecked;
    private boolean leftoverChecked;
    private boolean timeRequested;
    private long timeTarget;
    /** How far the player got with what they do in the sandbox, and from which tick the answer is waited for. */
    private int actStep;
    private int actWaitFrom;
    /** Where the player was put when they walked off: two blocks away, where there is room to stand. */
    private Vec3 stepTo = Vec3.ZERO;
    /** Whether the key was pressed with a sandbox made ready, as is so from the second iteration on. */
    private boolean pressedWithOneReady;
    /** Whether what has to be so before the key was seen to be, once per iteration; see {@link #readyForTheKey}. */
    private boolean readyChecked;
    /**
     * How long the sandbox may take to be in charge when the key came while it was still being made ready.
     * It is begun the moment the last one is left and takes half a second to be ready, a little more on
     * a busy machine; a server started from the key on takes two.
     */
    private static final long WAIT_FOR_READY_MILLIS = 1500L;
    /** Ticks QUICK waits for a sandbox to be being made, and for the picture to be still, before it presses anyway. */
    private static final int QUICK_WAIT_TICKS = 40;
    /** The sandbox that was being made ready when QUICK pressed the key. */
    private SandboxSession beingMade;
    private boolean beingMadeHadServer;
    /** Whether the one entry that comes while the next sandbox is still being made ready has been made. */
    private boolean quickAgain;
    /** How far the server of the sandbox made ready lets its player see and simulates, read on its own thread. */
    private ServerReading<int[]> waitingReach;
    /** The same for the sandbox in charge. */
    private ServerReading<int[]> reachInCharge;
    /** Whether the server in charge has said how far it sees. */
    private boolean reachAnswered;
    /** What the sandbox's server says of where its player waits, asked on its own thread. */
    private ServerReading<ResourceKey<Level>> waitingIn;
    /** The stone put over the player's head by a command in the first tick of the sandbox, and whether it was seen. */
    private BlockPos atOnce;
    private boolean atOnceChecked;
    private boolean threadsCountedAtTheEnd;
    /** Where the sandbox's server has its one player, asked of the server on its own thread; the client's thread does not wait for the answer. */
    private ServerReading<Vec3> playersPosition;
    /** Whether the server has said where it started its player. */
    private boolean stanceAnswered;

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
            case PREPARING -> OPEN_TIMEOUT_MILLIS;
            case COMMAND, ACT, WAIT_LAUNCHER -> COMMAND_TIMEOUT_MILLIS;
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
        ticks++;
        switch (part) {
            case BASELINE -> {
                JoinWorld.requireInWorld(mc, run);
                if (!leftoverChecked) {
                    // The launcher left a world of a sandbox where the game keeps them, as an earlier run
                    // of the game leaves one behind when it crashes or is killed. Nothing is left to do
                    // that by hand: the game removes what it finds there when it starts.
                    leftoverChecked = true;
                    Path leftover = SandboxServer.root().resolve(LEFTOVER);
                    boolean there = Files.exists(leftover);
                    run.check("leftovers-swept", !there, "a world left behind where the game keeps those of sandboxes, "
                            + leftover + ", " + (there ? "is still there" : "is gone"));
                }
                if (!roomChecked) {
                    // Above the emerald marker is where a stone is placed in the sandbox. The launcher clears
                    // it after placing the markers, for the soak leaves blocks around the player's spot and
                    // the test world is kept between runs; that may still be on its way.
                    BlockPos aboveEmerald = markers.get(2).pos().above();
                    if (!mc.level.getBlockState(aboveEmerald).isAir()) {
                        if (partTicks < 100) {
                            return this;
                        }
                        run.check("room-above-the-markers", false, "above the emerald marker is still " + mc.level.getBlockState(aboveEmerald));
                    }
                    roomChecked = true;
                    run.check("room-above-the-markers", true, "above the emerald marker is air");
                }
                if (partTicks >= SETTLE_TICKS) {
                    takeBaseline(mc, run);
                    // The player has something to lose: what the sandbox does to the inventory has to be undone.
                    // What an earlier run left in the first slot goes first; the test world is kept between runs.
                    mc.getConnection().sendCommand("item replace entity @s hotbar.0 with minecraft:air");
                    mc.getConnection().sendCommand("give @s minecraft:stone 5");
                    // The test world is kept between runs, and an earlier one may have stopped in the rainy
                    // iteration: the weather, the difficulty, the border and the player's effects are put back.
                    putTheWorldBack(mc);
                    return advance(Part.STOCK);
                }
            }
            case STOCK -> {
                JoinWorld.requireInWorld(mc, run);
                ItemStack stack = mc.player.getInventory().getItem(0);
                if (stack.is(Blocks.STONE.asItem()) && stack.getCount() == 5) {
                    run.note("the player carries " + stack + " in the first slot");
                    return advance(Part.TURN);
                }
                if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("player-stocked", false, "the first slot holds " + stack + " after asking for five stones");
                }
            }
            case TURN -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks == 1) {
                    settledScreen = Set.of();
                    settledTicks = 0;
                    pictureTicks = 0;
                    readyChecked = false;
                    weatherReady = false;
                    if (rainyIteration()) {
                        // It rains, it is hard, the world has a border of its own and the player is quick. The
                        // rain takes five seconds to come up: the sandbox's server is to have all of that, as
                        // the screen does, when the key is pressed.
                        WorldBorder border = mc.level.getWorldBorder();
                        borderBefore = new double[]{border.getCenterX(), border.getCenterZ(), border.getSize()};
                        borderX = mc.player.getBlockX();
                        borderZ = mc.player.getBlockZ();
                        // With a decimal point: a whole number is taken as the middle of that block.
                        mc.player.connection.sendCommand("worldborder center " + borderX + " " + borderZ);
                        mc.player.connection.sendCommand("worldborder set " + SMALL_BORDER);
                        mc.player.connection.sendCommand("difficulty hard");
                        mc.player.connection.sendCommand("effect give @s minecraft:speed " + QUICK_SECONDS + " 0");
                        mc.player.connection.sendCommand("weather rain");
                    } else if (iteration == CLEAR_ITERATION && !quickAgain) {
                        // Asked to stop a moment ago: the key is to come while the rain is still going down.
                        putTheWorldBack(mc);
                    }
                    // The player looks somewhere else every time. The angle is not wrapped: it goes on past
                    // ±180° after enough turns, and the sandbox has to cope with that.
                    lookYaw = yawFor(iteration);
                    lookPitch = pitchFor(iteration);
                    mc.player.setYRot(lookYaw);
                    mc.player.setXRot(lookPitch);
                    return this;
                }
                // A person turns, sees where they look, and presses afterwards: the test presses once the
                // last picture drawn shows the new look. Ticks can pass without a frame in between, so
                // ticks are not what to count.
                boolean drawn = Math.abs(Mth.wrapDegrees(mc.gameRenderer.getMainCamera().yRot() - lookYaw)) < LOOK_TOLERANCE
                        && Math.abs(mc.gameRenderer.getMainCamera().xRot() - lookPitch) < LOOK_TOLERANCE;
                if (!drawn) {
                    if (++pictureTicks > LOOK_WAIT_TICKS) {
                        run.check("picture-shows-the-look#" + iteration, false, "the player looks " + lookYaw + "° / " + lookPitch
                                + "°; the last picture drawn shows " + mc.gameRenderer.getMainCamera().yRot() + "° / "
                                + mc.gameRenderer.getMainCamera().xRot() + "° after " + pictureTicks + " ticks");
                    }
                    return this;
                }
                if (!worldIsStill(mc)) {
                    // The real world is still drawing something again, or still applying light it received.
                    if (++pictureTicks > LOOK_WAIT_TICKS) {
                        run.check("world-becomes-still#" + iteration, false, "after " + pictureTicks + " ticks in a row: left to compile="
                                + mc.levelRenderer.getSectionRenderDispatcher().getCompileQueueSize() + ", waiting to be uploaded="
                                + mc.levelRenderer.getSectionRenderDispatcher().getToUpload() + ", light updates waiting="
                                + ((ClientLevelAccessor) mc.level).oleland$lightUpdates().size() + ", light work="
                                + mc.level.getChunkSource().getLightEngine().hasLightWork() + ", chunks the server shows that are not on the client="
                                + notShownYet(mc, ((OptionsAccessor) mc.options).oleland$serverRenderDistance(), null));
                    }
                    return this;
                }
                // What is on the screen has to have stopped changing as well: the renderer works out what
                // can be seen a little at a time, and a section it has just drawn can bring others into view.
                Set<Long> onScreen = drawnSections(mc);
                if (onScreen.equals(settledScreen)) {
                    settledTicks++;
                } else {
                    settledScreen = onScreen;
                    settledTicks = 1;
                }
                if (settledTicks < PICTURE_SETTLE_TICKS) {
                    if (++pictureTicks > LOOK_WAIT_TICKS) {
                        run.check("picture-settles#" + iteration, false, "after " + pictureTicks + " ticks in a row the sections on the screen are"
                                + " still changing: " + onScreen.size() + " now");
                    }
                    return this;
                }
                pictureTicks = 0;
                if (!weatherReady && !theWorldIsAsAsked(mc)) {
                    // The rain takes five seconds to come up, or to go; the rest comes at once. It is
                    // waited for before the sandbox made ready is looked at, so that that is looked at
                    // right before the key: another is made ready in the meantime, as after any wait.
                    if (partTicks > WEATHER_WAIT_TICKS) {
                        run.check("world-as-asked#" + iteration, false, howTheWorldIs(mc));
                    }
                    return this;
                }
                weatherReady = true;
                if (!readyChecked) {
                    if (!readyForTheKey(mc, run)) {
                        // A sandbox is being made ready in the background since the last one was left.
                        return this;
                    }
                    // Asked once. The player is in the air for a few ticks before the key, and the test
                    // comes back here every tick of it.
                    readyChecked = true;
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
                return press(mc, run);
            }
            case PREPARING -> {
                JoinWorld.requireInWorld(mc, run);
                if (!SandboxManager.isActive()) {
                    // Asked for in the air: the sandbox is opened once the body has something to stand on.
                    if (iteration == JUMP_ITERATION && !quickAgain && partTicks < LANDING_WAIT_TICKS) {
                        return this;
                    }
                    run.check("sandbox-opens#" + iteration, false, "it was asked for " + partTicks + " ticks ago and nothing is on its way: "
                            + SandboxSession.lastFailure());
                }
                if (SandboxManager.state() != SandboxManager.State.ACTIVE) {
                    // The sandbox is being made ready. Nothing of that is to show: the world is the real one and goes on.
                    boolean goesOn = mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode
                            && mc.getConnection() == realListener && mc.screen == null && mc.getSingleplayerServer() == null;
                    run.check("world-goes-on-while-preparing#" + iteration, goesOn, "level is the real one=" + (mc.level == realLevel)
                            + ", player=" + (mc.player == realPlayer) + ", game mode=" + (mc.gameMode == realMode) + ", screen=" + mc.screen
                            + ", singleplayerServer=" + mc.getSingleplayerServer() + ", after " + partTicks + " ticks");
                    lastPos = mc.player.position();
                    lastYaw = mc.player.getYRot();
                    lastPitch = mc.player.getXRot();
                    lastDayTime = mc.level.getDayTime();
                    lastGameTime = mc.level.getGameTime();
                    rainBefore = mc.level.getRainLevel(1.0F);
                    rainingBefore = mc.level.isRaining();
                    chatBefore = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
                    return this;
                }
                tookOver(mc, run);
                return advance(Part.IN_SANDBOX);
            }
            case IN_SANDBOX -> {
                requireInSandbox(mc, run);
                if (!stanceAnswered) {
                    // Where the sandbox's server has its player, compared with where the body was left. The
                    // client's thread does not wait for the answer: the server may be busy with its chunks.
                    Vec3 onServer = playersPosition.take();
                    if (onServer != null) {
                        stanceAnswered = true;
                        run.check("server-starts-where-the-body-is" + tag(), onServer.distanceToSqr(bodyPos) < SERVER_TOLERANCE * SERVER_TOLERANCE,
                                "the body was left at " + bodyPos + "; the sandbox's server has its player at " + onServer);
                    } else if (partTicks > 100) {
                        run.check("server-starts-where-the-body-is" + tag(), false, "the sandbox's server did not say in " + partTicks
                                + " ticks where its player is; it is " + (server == null ? "gone" : "up with " + server.getPlayerCount() + " player(s)"));
                    }
                }
                if (rainyIteration() && partTicks == 1) {
                    // By commands to the sandbox, as a player would who wants to see their build at night and
                    // dry: the screen is the sandbox's from now on, so all three are to show.
                    mc.player.connection.sendCommand("time set " + NIGHT);
                    mc.player.connection.sendCommand("weather clear");
                    mc.player.connection.sendCommand("difficulty peaceful");
                }
                if (!worldAnswered && server != null) {
                    // What the sandbox's server has of the world, read on its own thread: it is to be what the
                    // screen had when the sandbox took over.
                    worldOnServer.ask(server, () -> theWorldOnTheServer(server));
                    WorldOnServer onServer = worldOnServer.take();
                    if (onServer == null) {
                        if (partTicks > ACTION_WAIT_TICKS) {
                            worldAnswered = true;
                            run.check("sandbox-has-the-world" + tag(), false, "the sandbox's server did not say in " + partTicks
                                    + " ticks what it has of the world");
                        }
                    } else {
                        worldAnswered = true;
                        askTheServerChecks(mc, run, onServer);
                    }
                }
                if (partTicks == 1) {
                    // The first thing done in the sandbox is done in the first tick of it: a block is put
                    // over the player's head by a command. The sandbox's server has had its player in the
                    // snapshot for a tick at most, and the chunks around them are still being made.
                    atOnce = mc.player.blockPosition().above(AT_ONCE_ABOVE);
                    atOnceChecked = false;
                    mc.player.connection.sendCommand("setblock " + atOnce.getX() + " " + atOnce.getY() + " " + atOnce.getZ() + " minecraft:stone");
                }
                if (!reachAnswered && server != null) {
                    // In charge, the sandbox reaches as far as the real server let the player see and be simulated,
                    // and not as far as this client's own settings would have its singleplayer worlds go.
                    int[] reach = reachInCharge.take();
                    if (reach != null) {
                        reachAnswered = true;
                        int sees = ((OptionsAccessor) mc.options).oleland$serverRenderDistance();
                        int simulates = ((ClientPacketListenerAccessor) realListener).oleland$serverSimulationDistance();
                        run.check("sandbox-sees-as-far#" + iteration, reach[0] == sees && (simulates <= 0 || reach[1] == simulates),
                                "the real server lets the player see " + sees + " chunks far and simulates " + simulates
                                        + "; the sandbox's server sees " + reach[0] + " and simulates " + reach[1]);
                    } else if (partTicks > 100) {
                        reachAnswered = true;
                        run.check("sandbox-sees-as-far#" + iteration, false, "the sandbox's server did not say in " + partTicks + " ticks");
                    }
                }
                if (!farChecked && server != null) {
                    // The snapshot has every chunk the client had around it, as far as the server let it see, and
                    // the sandbox's server loads what was in them. The screen keeps the client's own chunks, so
                    // whatever is on it beyond the snapshot would be ground to the eye and void underfoot.
                    WorldSnapshot snapshot = SandboxSession.current().snapshot();
                    int sees = ((OptionsAccessor) mc.options).oleland$serverRenderDistance();
                    int shown = chunksTheServerShows(sees);
                    farState.ask(server, () -> theSandboxHas(server, farPos));
                    BlockState onServer = farState.take();
                    if (onServer != null || partTicks > ACTION_WAIT_TICKS) {
                        farChecked = true;
                        List<String> notInSnapshot = new ArrayList<>();
                        int without = notShownYet(mc, sees, notInSnapshot);
                        run.check("snapshot-as-wide-as-loaded#" + iteration, snapshot.radiusChunks() >= sees && without == 0 && onServer == farBefore,
                                "the server lets the client see " + sees + " chunks far, which is " + shown + " chunks; the snapshot was taken "
                                + snapshot.radiusChunks() + " far and has " + snapshot.chunkCount() + " chunks; " + without + " of those " + shown
                                + " are not in it" + (notInSnapshot.isEmpty() ? "" : ": " + notInSnapshot) + "; the client had " + farBefore
                                + " on the ground at " + farPos + " when the key was pressed, and the sandbox's server has "
                                + (onServer == null ? "not loaded that chunk" : onServer) + " there " + partTicks + " ticks after taking over");
                    }
                }
                if (atOnce != null && !atOnceChecked) {
                    if (mc.level.getBlockState(atOnce).is(Blocks.STONE)) {
                        atOnceChecked = true;
                        run.check("acts-at-once" + tag(), true, "a stone put over the player's head by a command in the first tick of the"
                                + " sandbox is on the screen in its tick " + partTicks);
                        mc.player.connection.sendCommand("setblock " + atOnce.getX() + " " + atOnce.getY() + " " + atOnce.getZ() + " minecraft:air");
                    } else if (partTicks > AT_ONCE_WAIT_TICKS) {
                        atOnceChecked = true;
                        run.check("acts-at-once" + tag(), false, "a stone was asked for over the player's head in the first tick; after "
                                + partTicks + " ticks there is " + mc.level.getBlockState(atOnce) + " at " + atOnce);
                    }
                }
                if (iteration == 1 && partTicks == 1) {
                    // Something changes in the real world now that the sandbox is open. A block falls from
                    // the sky and lands a second or so later, next to the player; it is the real server that
                    // places it, from the launcher's console, which is not the client's way to the server.
                    run.state("SANDBOX_CHANGE", "x", Integer.toString(serverChange.getX()),
                            "y", Integer.toString(serverChange.getY() + SERVER_CHANGE_ABOVE), "z", Integer.toString(serverChange.getZ()));
                }
                if (iteration == JUMP_ITERATION && !quickAgain && partTicks == HOVER_TICKS) {
                    // Long enough for the real server to have kicked a hovering body.
                    boolean connected = realListener.getConnection().isConnected();
                    run.check("not-kicked-for-hovering#" + iteration, connected,
                            "the real server's connection after " + partTicks + " ticks in the sandbox: connected=" + connected);
                }
                if (iteration == 1 && !changeChecked && SandboxSession.current().deferredBlockUpdatesAt(serverChange) > 0) {
                    // The real server's block has landed and what it said is kept for the way back. It is not on the screen.
                    changeChecked = true;
                    BlockState shown = mc.level.getBlockState(serverChange);
                    run.check("real-change-kept#1", !shown.is(Blocks.DIAMOND_BLOCK), "the real server changed " + serverChange
                            + " while the sandbox is open, and the screen shows " + shown);
                }
                if (rainyIteration() && partTicks == STAY_TICKS) {
                    pauseAtStay = FrameClock.longestPauseMillis();
                }
                // The rainy iteration stays until its three commands have shown, see commandsShown.
                boolean shown = !rainyIteration() || commandsShown(mc, run, partTicks > STAY_TICKS + WEATHER_WAIT_TICKS);
                if (partTicks >= STAY_TICKS && (iteration != 1 || changeChecked) && shown) {
                    if (iteration == 1) {
                        run.check("real-change-kept#1", changeChecked, "the real server's block was to land at " + serverChange
                                + " while the sandbox is open");
                    }
                    // Day time goes on as game time does: nothing sets one without the other while the sandbox
                    // is open. In the rainy iteration the day time was set by a command, which is that's doing.
                    if (!rainyIteration()) {
                        run.check("time-goes-on" + tag(), mc.level.getDayTime() - tookOverDayTime == mc.level.getGameTime() - tookOverGameTime,
                                "since the sandbox took over the game time went on by " + (mc.level.getGameTime() - tookOverGameTime)
                                        + " and the day time by " + (mc.level.getDayTime() - tookOverDayTime));
                    }
                    // A moment after the sandbox took over: the pause between two frames around it is known by
                    // now. In the rainy iteration it was read at that moment, see above, so that the longer
                    // stay adds nothing to it.
                    entryPause = pauseAtStay > 0L ? pauseAtStay : FrameClock.longestPauseMillis();
                    if (!quickAgain) {
                        // The one asked for while it was being made ready waited for its server; it is not
                        // one of the others.
                        entryPauseTotal += entryPause;
                    }
                    run.check("no-stutter-when-entering" + tag(), entryPause <= frameLimit(), "the longest the screen went without a new frame"
                            + " from the key to " + partTicks + " ticks after the sandbox took over: " + entryPause + " ms, ending "
                            + ((FrameClock.longestPauseEndedNanos() - SandboxSession.current().openedNanos()) / 1_000_000L)
                            + " ms after the key; the sandbox was in"
                            + " charge " + SandboxSession.current().inChargeAfterMillis() + " ms after the key");
                    SandboxSession session = SandboxSession.current();
                    run.note("entry " + iteration + ": in charge " + session.inChargeAfterMillis() + " ms after the key, its server started after "
                            + session.serverUpAfterMillis() + " ms; " + partTicks + " ticks later the longest pause between frames was "
                            + entryPause + " ms; " + session.snapshot().chunkCount() + " chunks in the snapshot");
                    if (!quickAgain) {
                        openMillisTotal += session.inChargeAfterMillis();
                    }
                    run.state("SANDBOX", "iteration", Integer.toString(iteration), "millis", Long.toString(session.inChargeAfterMillis()));
                    if (iteration == 1) {
                        mc.player.connection.sendCommand(
                                "setblock " + markers.get(0).pos().getX() + " " + markers.get(0).pos().getY() + " " + markers.get(0).pos().getZ()
                                        + " minecraft:air");
                        return advance(Part.COMMAND);
                    }
                    actStep = 0;
                    return advance(Part.ACT);
                }
            }
            case COMMAND -> {
                requireInSandbox(mc, run);
                BlockPos gold = markers.get(0).pos();
                if (mc.level.getBlockState(gold).isAir()) {
                    run.check("sandbox-command#1", true, "the gold marker was removed in the sandbox, by a command to its server");
                    actStep = 0;
                    return advance(Part.ACT);
                }
                if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("sandbox-command#1", false, "the gold marker is still " + mc.level.getBlockState(gold) + " after " + partTicks + " ticks");
                }
            }
            case ACT -> {
                requireInSandbox(mc, run);
                if (act(mc, run)) {
                    return advance(Part.LEAVING);
                }
                if (partTicks > actWaitFrom + ACTION_WAIT_TICKS) {
                    run.check("sandbox-action" + tag(), false, whatIsWrong(mc));
                }
            }
            case LEAVING -> {
                if (partTicks == 1) {
                    requireInSandbox(mc, run);
                    whatTheSandboxSent(run);
                    screenAtLeaving = WorldOnScreen.of(mc.level);
                    ticksAtLeaving = ticks;
                    returnStarted = System.nanoTime();
                    FrameClock.mark();
                    SandboxManager.requestReturn();
                    return this;
                }
                if (partTicks == 2) {
                    // The request was carried out at the end of the tick before, in the tick after it was made.
                    left(mc, run);
                    return this;
                }
                JoinWorld.requireInWorld(mc, run);
                if (partTicks == 4) {
                    exitPause = FrameClock.longestPauseMillis();
                    if (!quickAgain) {
                        exitPauseTotal += exitPause;
                    }
                    run.check("no-stutter-when-leaving" + tag(), exitPause <= frameLimit(), "the longest the screen went without a new frame"
                            + " from asking to leave to " + partTicks + " ticks after: " + exitPause + " ms; leaving itself took "
                            + SandboxSession.lastExitMillis() + " ms in the tick");
                    return advance(Part.VERIFY_REAL);
                }
            }
            case VERIFY_REAL -> {
                JoinWorld.requireInWorld(mc, run);
                // Back in the real world: only what changed may have been drawn again. The world has to be
                // still first, and the sandbox's server to have stopped and its world to be gone.
                boolean still = worldIsStill(mc) && mc.levelRenderer.getSectionRenderDispatcher().getToUpload() == 0;
                boolean gone = serverDirectory == null || Files.notExists(serverDirectory);
                if ((!still || !gone) && partTicks < DELETE_WAIT_TICKS) {
                    return this;
                }
                int redrawn = redrawnSince(meshesBefore, mc);
                int allowed = fewRedrawn() + CHANGES_PER_ITERATION * LIGHT_NEIGHBOURHOOD;
                run.check("few-sections-redrawn-after-return" + tag(), redrawn <= allowed,
                        "nothing changed in most of the world, yet " + redrawn + " of " + meshesBefore.size()
                                + " sections were drawn all over again to show the real world: " + redrawnWhich(meshesBefore, mc));
                run.note("after leaving " + iteration + ": the sandbox's server stopped and its world was gone " + elapsedMillis(returnStarted)
                        + " ms after leaving was asked for");
                inspectReturned(mc, run);
                if (iteration < iterations) {
                    iteration++;
                    return advance(Part.TURN);
                }
                if (!quickAgain) {
                    // A player who leaves and comes straight back finds the next sandbox still being made.
                    // That is tried once, here, while it is: see QUICK.
                    quickAgain = true;
                    iteration++;
                    return advance(Part.QUICK);
                }
                run.note("opened " + iterations + " sandboxes, and once more while the next was still being made ready; each of the "
                        + iterations + " was in charge " + openMillisTotal / iterations + " ms after the key on"
                        + " average (the first " + firstOpenMillis + " ms), and leaving took " + exitMillisTotal / iterations + " ms in the tick"
                        + " on average; the longest the screen went without a new frame was at the most " + entryPauseTotal / iterations
                        + " ms around entering and " + exitPauseTotal / iterations + " ms around leaving, on average");
                run.state("SANDBOX_DONE", "iterations", Integer.toString(iterations));
                return advance(Part.WAIT_LAUNCHER);
            }
            case QUICK -> {
                JoinWorld.requireInWorld(mc, run);
                // The last sandbox was left a few ticks ago, and another has been being made ready since.
                // The key is pressed at once, while that one is still being made: the player is not to
                // wait for a second server to be started beside it.
                if (partTicks == 1) {
                    beingMade = SandboxSession.parked();
                    pressedWithOneReady = false;
                    return this;
                }
                if (beingMade == null && partTicks < QUICK_WAIT_TICKS) {
                    return this;
                }
                if (!worldIsStill(mc) && partTicks < QUICK_WAIT_TICKS) {
                    // What the sandbox finds on the screen is to be still, as before any other entry.
                    return this;
                }
                boolean making = beingMade != null && beingMade == SandboxSession.parked() && !beingMade.isReady();
                run.check("pressed-while-one-is-being-made" + tag(), making, beingMade == null ? "no sandbox is being made ready "
                        + partTicks + " ticks after the last one was left" : "the sandbox made since the last one was left is "
                        + (beingMade.isReady() ? "ready already" : "being made ready, its server "
                        + (beingMade.server() == null ? "not started yet" : "started")) + ", " + partTicks + " ticks after leaving");
                beingMadeHadServer = beingMade != null && beingMade.server() != null;
                return press(mc, run);
            }
            case WAIT_LAUNCHER -> {
                // The launcher asks the server where the player's body is and whether the markers are still
                // there, see SANDBOX_DONE. The game stays open until that is answered.
                JoinWorld.requireInWorld(mc, run);
                if (!(ackFile == null || Files.exists(ackFile))) {
                    return this;
                }
                if (!threadsCountedAtTheEnd) {
                    if (!anotherIsReady(mc, run)) {
                        return this;
                    }
                    countThreads(mc, run, iteration);
                    threadsCountedAtTheEnd = true;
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
                                        + iteration + " sandboxes");
                        return null;
                    }
                }
            }
        }
        return this;
    }

    /**
     * What is to be so before the key is pressed. From the second iteration on, a sandbox has been made
     * ready in the background since the last one was left, and the key takes that one. Nothing of it is
     * to show: no sandbox is open, Fabric API's addon is still the real server's, and the sandbox's
     * player waits in a dimension of the sandbox world's own, not in the snapshot. The threads are
     * counted then too, when that one is up and logged into and no other is there. In the first
     * iteration there is to be none: one is made from the key on, which is how it goes whenever the key
     * comes before a sandbox is ready.
     */
    private boolean readyForTheKey(Minecraft mc, SelfTestRun run) {
        SandboxSession ready = SandboxSession.parked();
        if (iteration == 1) {
            if (ready != null && SandboxSession.giveUpTheReadyOne()) {
                run.note("a sandbox was already being made ready; it is given up, so that the first one is made from the key on");
            }
            pressedWithOneReady = false;
            return true;
        }
        if (!readyNow(mc, run, ready, "sandbox-ready-before-the-key#" + iteration)) {
            return false;
        }
        if (waitingIn == null) {
            waitingIn = new ServerReading<>();
        }
        SandboxServer waiting = ready.server();
        if (waitingReach == null) {
            waitingReach = new ServerReading<>();
        }
        waitingIn.ask(waiting, () -> thePlayersDimension(waiting));
        waitingReach.ask(waiting, () -> theServersReach(waiting));
        ResourceKey<Level> in = waitingIn.peek();
        int[] reach = waitingReach.peek();
        if (in == null || reach == null) {
            // Asked; an answer that has come waits for the other. They are not taken one at a time:
            // taken, that one is asked anew and answered a tick after the other, every tick, and the
            // two never come together (run 176 waited 120 s so, runs 172 and 177 128 and 77 ticks).
            return false;
        }
        waitingIn.take();
        waitingReach.take();
        run.check("no-sandbox-open-before-the-key#" + iteration, SandboxSession.current() == null && !SandboxManager.isActive(),
                "session=" + SandboxSession.current() + ", state=" + SandboxManager.state());
        run.check("addon-stays-the-real-servers#" + iteration, addonConnection() == realListener.getConnection(), "connection="
                + addonConnection() + ", the real server's=" + realListener.getConnection());
        run.check("sandbox-waits-apart#" + iteration, in != mc.level.dimension(), "the player is in " + mc.level.dimension()
                + "; the sandbox's server has its player in " + in);
        // While it waits there is nothing around its player but the floor they stand on. A server that saw
        // as far as the real one would have the machine make a world of that size, and keep it, for as long
        // as the player is on the server and for nothing.
        run.check("sandbox-waits-small#" + iteration, reach[0] == SandboxServer.PARKED_DISTANCE && reach[1] == SandboxServer.PARKED_DISTANCE,
                "while it waits the sandbox's server lets its player see " + reach[0] + " chunks far and simulates " + reach[1]
                        + "; it is made to " + SandboxServer.PARKED_DISTANCE);
        countThreads(mc, run, iteration - 1);
        pressedWithOneReady = true;
        return true;
    }

    /** After the last sandbox: another is made ready, and with it the threads are as after the first. */
    private boolean anotherIsReady(Minecraft mc, SelfTestRun run) {
        if (!readyNow(mc, run, SandboxSession.parked(), "sandbox-ready-after-the-last#" + iterations)) {
            return false;
        }
        run.check("back-to-no-sandbox", SandboxSession.current() == null && !SandboxManager.isActive(),
                "session=" + SandboxSession.current() + ", state=" + SandboxManager.state());
        return true;
    }

    /** Waits, up to {@link #READY_WAIT_TICKS}, for the sandbox made ready to be up and logged into; says so if it never is. */
    private boolean readyNow(Minecraft mc, SelfTestRun run, SandboxSession ready, String name) {
        if (ready == null || !ready.isReady()) {
            if (partTicks > READY_WAIT_TICKS) {
                run.check(name, false, "no sandbox was made ready in " + partTicks + " ticks: "
                        + (ready == null ? "none is being made" : "one is, and its server is "
                        + (ready.server() == null ? "not started yet" : "started with " + ready.server().getPlayerCount() + " player(s)")));
            }
            return false;
        }
        run.check(name, true, "one has been made ready: its server is up with " + ready.server().getPlayerCount()
                + " player(s), the client is logged into it, and the game goes on in the real world");
        return true;
    }

    /**
     * The threads there are with one sandbox made ready and none open, after {@code sandboxes} of them
     * were left. The first count is the measure for the others: the threads of the sandbox that was
     * left are to be gone by then, and the one made ready has the same few as any other.
     */
    private void countThreads(Minecraft mc, SelfTestRun run, int sandboxes) {
        Map<String, Integer> threads = threadNames();
        if (threadsSettled == null) {
            threadsSettled = threads;
            run.note("threads: " + count(threadsBefore) + " before the first sandbox, " + count(threadsSettled)
                    + " after leaving it with another made ready. New since the baseline: " + difference(threadsSettled, threadsBefore));
            return;
        }
        run.note("threads after " + sandboxes + " sandboxes, with another made ready: " + difference(threads, threadsSettled));
        // Threads of the shared pools are left out: the bounded check at the end covers them.
        int own = count(threads) - countNamed(threads, POOL_THREAD_PREFIXES);
        int settled = count(threadsSettled) - countNamed(threadsSettled, POOL_THREAD_PREFIXES);
        run.check("threads-settled#" + sandboxes, own <= settled + THREAD_SLACK,
                own + " threads after " + sandboxes + " sandboxes, " + settled + " after the first (threads of shared pools not counted)");
    }

    /** What the sandbox's server has at {@code pos}, or {@code null} while it has not loaded that chunk. */
    private static BlockState theSandboxHas(SandboxServer server, BlockPos pos) {
        ServerLevel level = (ServerLevel) server.getPlayerList().getPlayers().get(0).level();
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null ? null : level.getBlockState(pos);
    }

    /**
     * Notes what copying a chunk costs at the worst: each of its sections full of blocks of more kinds
     * than the smallest palettes hold, so that each is stored in full. The world of the test is flat, and
     * its chunks copy almost for nothing; this is the measure for a world that is not.
     */
    private static void noteTheCostOfACopy(Minecraft mc, SelfTestRun run) {
        LevelChunkSection packed = new LevelChunkSection(mc.level.palettedContainerFactory());
        List<BlockState> states = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (!state.isAir() && states.size() < 300) {
                    states.add(state);
                }
            }
        }
        Random random = new Random(1);
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    packed.setBlockState(x, y, z, states.get(random.nextInt(states.size())));
                }
            }
        }
        int sections = mc.level.getSectionsCount();
        for (int i = 0; i < 2 * sections; i++) {
            packed.copy();
        }
        long started = System.nanoTime();
        int chunks = 20;
        for (int i = 0; i < chunks * sections; i++) {
            packed.copy();
        }
        long perChunk = (System.nanoTime() - started) / chunks;
        int seen = 2 * 16 + 1;
        run.note("a chunk of " + sections + " sections, each full of blocks of " + states.size() + " kinds, takes " + perChunk / 1_000 + " µs to copy:"
                + " " + perChunk * seen * seen / 1_000_000 + " ms for the " + seen * seen + " chunks a player is shown 16 chunks around them");
    }

    /** How far the server of the sandbox lets its player see, and how far it simulates: {view, simulation}. */
    private static int[] theServersReach(SandboxServer server) {
        return new int[]{server.getPlayerList().getViewDistance(), server.getPlayerList().getSimulationDistance()};
    }

    /** In which dimension the server of the sandbox has its one player; it has none, or is gone, when this throws. */
    private static ResourceKey<Level> thePlayersDimension(SandboxServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.size() != 1) {
            throw new IllegalStateException("the sandbox's server has " + players.size() + " player(s)");
        }
        return players.get(0).level().dimension();
    }

    /** The connection of the addon Fabric API hands out for the client now. */
    private static Connection addonConnection() {
        ClientPlayNetworkAddon addon = ClientNetworkingImpl.getClientPlayAddon();
        return addon == null ? null : ((FabricAddonAccessor) (Object) addon).oleland$connection();
    }

    /** The key is pressed. The game goes on; the sandbox is in charge from the end of some later tick. */
    private Stage press(Minecraft mc, SelfTestRun run) {
        boolean onGroundBefore = mc.player.onGround();
        String whereBefore = String.valueOf(mc.player.position());
        // Read before the sandbox is on its way: what is on the screen has stopped changing by now.
        title = ((MinecraftAccessor) mc).oleland$title();
        meshesBefore = meshesOf(mc);
        drawnBefore = drawnSections(mc);
        lastPos = mc.player.position();
        pressedAt = lastPos;
        lastYaw = mc.player.getYRot();
        lastPitch = mc.player.getXRot();
        lastDayTime = mc.level.getDayTime();
        FrameClock.mark();
        ticksAtKey = ticks;
        dayTimeAtKey = mc.level.getDayTime();
        difficultyAtKey = mc.level.getDifficulty();
        if (iteration == 1) {
            // Where the real server's block is to land while the sandbox is open, see IN_SANDBOX.
            BlockPos column = mc.player.blockPosition().east(SERVER_CHANGE_AWAY);
            serverChange = column.atY(mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ()));
        }
        inventoryBefore = inventoryOf(mc.player);
        selectedBefore = mc.player.getInventory().getSelectedSlot();
        healthBefore = mc.player.getHealth();
        experienceBefore = mc.player.experienceLevel;
        // Ground five chunks off on both axes: within what the server lets the client see, and beyond the
        // nine by nine chunks the sandbox once stopped at.
        BlockPos farColumn = mc.player.blockPosition().offset(FAR_CHUNKS * 16, 0, FAR_CHUNKS * 16);
        farPos = farColumn.atY(mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, farColumn.getX(), farColumn.getZ()) - 1);
        farBefore = mc.level.getBlockState(farPos);
        if (!copyCostNoted) {
            copyCostNoted = true;
            noteTheCostOfACopy(mc, run);
        }
        boolean opened = SandboxManager.enter();
        if (iteration == JUMP_ITERATION && !quickAgain) {
            // The body is in the air. A body that then sends nothing hovers, as far as the real server can
            // tell, and it is kicked for flying after four seconds.
            run.check("asked-for-in-the-air#" + iteration, !onGroundBefore, "on the ground=" + onGroundBefore + " at " + whereBefore);
            run.check("waits-for-the-ground#" + iteration, !opened && !SandboxSession.isActive(),
                    "open=" + opened + ", active=" + SandboxSession.isActive());
        } else {
            run.check("sandbox-opens#" + iteration, opened, SandboxSession.lastFailure() == null ? "nothing held the game up"
                    : SandboxSession.lastFailure().toString());
        }
        return advance(Part.PREPARING);
    }

    /** The first tick in which the sandbox is in charge: nothing on the screen has changed. */
    /**
     * What the sandbox's server said about chunks while it was in charge. The client has the world's
     * chunks, and they are the real server's: the sandbox's server loads its own copies around its
     * player, and what it says of them is not the world on the screen. Outside the snapshot its world is
     * void, whose light would show every cave and every shade beyond it fully lit.
     */
    private void whatTheSandboxSent(SelfTestRun run) {
        SandboxSession session = SandboxSession.current();
        // Light only spreads as far as fifteen blocks: an update is the sandbox's doing only in a chunk
        // where a block changed, or next to one.
        int allowed = session.changedChunks() == 0 ? 0 : 9 * session.changedChunks();
        run.check("light-only-around-changes" + tag(), session.lightsShown() <= allowed,
                "the sandbox changed " + session.changedChunks() + " chunks and sent " + session.lightsShown()
                        + " light updates, which were shown to the client");
        run.check("no-chunks-from-the-sandbox" + tag(), session.chunksFromSandbox() == 0,
                "the sandbox's server sent " + session.chunksFromSandbox() + " whole chunks while it was in charge");
    }

    private void tookOver(Minecraft mc, SelfTestRun run) {
        SandboxSession session = SandboxSession.current();
        ClientPacketListener sandboxListener = session.sandboxListener();
        run.check("same-world" + tag(), mc.level == realLevel, "level=" + mc.level + ", real=" + realLevel);
        run.check("same-player" + tag(), mc.player == realPlayer, "player=" + mc.player + ", real=" + realPlayer);
        run.check("same-game-mode-object" + tag(), mc.gameMode == realMode, "game mode object=" + mc.gameMode + ", real=" + realMode);
        run.check("same-connection" + tag(), mc.getConnection() == realListener, "connection=" + mc.getConnection() + ", real=" + realListener);
        run.check("no-local-server" + tag(), mc.getSingleplayerServer() == null, "singleplayerServer=" + mc.getSingleplayerServer());
        run.check("no-screen" + tag(), mc.screen == null, "screen=" + mc.screen);
        run.check("same-camera" + tag(), mc.getCameraEntity() == realPlayer, "camera=" + mc.getCameraEntity());
        run.check("sandbox-listener-bound-to-the-world" + tag(), sandboxListener != null && sandboxListener != realListener
                && ((ClientPacketListenerAccessor) sandboxListener).oleland$level() == realLevel, "listener=" + sandboxListener + ", its level="
                + (sandboxListener == null ? null : ((ClientPacketListenerAccessor) sandboxListener).oleland$level()));
        run.check("creative-mode" + tag(), mc.gameMode.getPlayerMode() == GameType.CREATIVE, "game mode=" + mc.gameMode.getPlayerMode());
        run.check("real-connection-kept" + tag(), realListener.getConnection().isConnected(), "connection=" + realListener.getConnection());
        // From the second iteration on a sandbox was made ready before the key: the player is taken
        // into it at the end of the tick of the key, and it is in charge a tick or two later. In the
        // first there was none, and one was made from the key on.
        long afterKey = session.inChargeAfterMillis();
        run.check("made-ready-first" + tag(), session.wasReady() == pressedWithOneReady, "the sandbox was made ready before the key="
                + session.wasReady() + ", the key was pressed with one made ready=" + pressedWithOneReady + "; it was in charge "
                + afterKey + " ms after the key");
        if (pressedWithOneReady) {
            run.check("in-charge-at-once" + tag(), afterKey <= AT_ONCE_MILLIS, "the sandbox was in charge " + afterKey
                    + " ms after the key, " + partTicks + " ticks after the end of the one in which it was pressed; at most "
                    + AT_ONCE_MILLIS + " ms");
        } else if (quickAgain) {
            // Asked for while this very sandbox was still being made ready, see QUICK. It is the one in
            // charge, and no other server was started beside it; what it took is the rest of its making ready.
            run.check("took-the-one-being-made" + tag(), session == beingMade, "the sandbox in charge is the one that was being made"
                    + " ready=" + (session == beingMade));
            run.check("in-charge-after-the-wait" + tag(), afterKey <= WAIT_FOR_READY_MILLIS, "the sandbox was in charge " + afterKey
                    + " ms after the key, pressed while it was being made ready, its server " + (beingMadeHadServer ? "started" : "not started yet")
                    + "; at most " + WAIT_FOR_READY_MILLIS + " ms");
        }
        run.check("nothing-kept-back" + tag(), !session.isHolding(), "what the client sends is "
                + (session.isHolding() ? "still kept back" + " from both servers" : "going to the sandbox"));

        SandboxSession.Stance body = session.body();
        boolean stayed = body != null && mc.player.position().distanceToSqr(lastPos) < STILL_TOLERANCE
                && mc.player.getYRot() == lastYaw && mc.player.getXRot() == lastPitch;
        run.check("player-stays" + tag(), stayed, "the player stood at " + lastPos + " at the end of the last tick; now " + mc.player.position()
                + ", looking " + mc.player.getYRot() + "° / " + mc.player.getXRot() + "°; the body was left " + body);
        bodyPos = body == null ? Vec3.ZERO : new Vec3(body.x(), body.y(), body.z());
        run.check("look-unchanged" + tag(), realPlayer.getYRot() == lookYaw && realPlayer.getXRot() == lookPitch,
                "was looking " + lookYaw + "° / " + lookPitch + "°, is " + realPlayer.getYRot() + "° / " + realPlayer.getXRot() + "°");
        // The sandbox's server tells the client what its player carries, as it does any player who logs in.
        // Its player was started with what the client's carried, so that is nothing new.
        run.check("inventory-kept" + tag(), sameInventory(realPlayer, inventoryBefore)
                && realPlayer.getInventory().getSelectedSlot() == selectedBefore,
                "the first slot held " + (inventoryBefore.isEmpty() ? "?" : inventoryBefore.get(0)) + " before and holds "
                        + realPlayer.getInventory().getItem(0) + "; the selected slot was " + selectedBefore + " and is "
                        + realPlayer.getInventory().getSelectedSlot());
        run.check("health-and-experience-kept" + tag(), realPlayer.getHealth() == healthBefore && realPlayer.experienceLevel == experienceBefore,
                "health " + realPlayer.getHealth() + " (before " + healthBefore + "), experience level " + realPlayer.experienceLevel + " (before "
                        + experienceBefore + ")");
        server = session.server();
        serverDirectory = server.directory();
        playersPosition = new ServerReading<>();
        playersPosition.ask(server, () -> thePlayersPosition(server));
        reachInCharge = new ServerReading<>();
        reachInCharge.ask(server, () -> theServersReach(server));
        farState = new ServerReading<>();
        farChecked = false;
        stanceAnswered = false;
        reachAnswered = false;

        // What is on the screen: the same sections, drawn from the same meshes.
        Set<Long> now = drawnSections(mc);
        Set<Long> gone = new TreeSet<>(drawnBefore);
        gone.removeAll(now);
        Set<Long> added = new TreeSet<>(now);
        added.removeAll(drawnBefore);
        run.check("sections-on-screen-unchanged" + tag(), gone.isEmpty() && added.isEmpty(), drawnBefore.size() + " sections were on the screen"
                + " when the key was pressed; " + now.size() + " are now; no longer: " + sections(gone) + "; new: " + sections(added));
        run.check("meshes-kept" + tag(), redrawnSince(meshesBefore, mc) <= fewRedrawn(), "of " + meshesBefore.size() + " sections drawn before, "
                + redrawnSince(meshesBefore, mc) + " are drawn from another mesh now: " + redrawnWhich(meshesBefore, mc));
        run.check("view-complete" + tag(), mc.levelRenderer.getVisibleSections().isEmpty() || mc.levelRenderer.getSectionRenderDispatcher().getCompileQueueSize() == 0,
                "left to compile=" + mc.levelRenderer.getSectionRenderDispatcher().getCompileQueueSize());
        run.check("title-unchanged" + tag(), title.equals(((MinecraftAccessor) mc).oleland$title()), "the window said \"" + title + "\", it says \""
                + ((MinecraftAccessor) mc).oleland$title() + "\"");

        // The sandbox's server does not set the time, see sandbox-time-dropped: the clock goes on as the
        // client's own, a tick a tick. The real server does set it, to its own, every TIME_SYNC_TICKS: that
        // goes on as it would without the sandbox, so one of its intervals is allowed. After a sandbox is
        // left, the latest time packet of the real server is handed over as it was, up to 19 ticks old,
        // and the server's next one makes up for it (run 180: 6 in one tick, in the tick of the key).
        long sinceLastTick = mc.level.getDayTime() - lastDayTime;
        run.check("time-does-not-jump" + tag(), Math.abs(sinceLastTick) <= TIME_SYNC_TICKS, "day time was " + lastDayTime + " at the end of the"
                + " last tick and is " + mc.level.getDayTime() + "; the real server may set it by up to " + TIME_SYNC_TICKS + " ticks in either way,"
                + " the game time went from " + lastGameTime + " to " + mc.level.getGameTime());
        // The sandbox's server has the weather of the screen from the moment it takes the player in, and
        // says nothing of its own on the way in: the rain is as it was at the end of the last tick. It goes
        // down while it clears, by a hundredth a tick, and the way in takes a few ticks.
        float rainNow = mc.level.getRainLevel(1.0F);
        run.check("weather-unchanged" + tag(), Math.abs(rainNow - rainBefore) <= RAIN_TOLERANCE && mc.level.isRaining() == rainingBefore,
                "rain level was " + rainBefore + " and " + (rainingBefore ? "raining" : "not raining") + " at the end of the last tick; now "
                + rainNow + " and " + (mc.level.isRaining() ? "raining" : "not raining"));
        run.check("difficulty-unchanged" + tag(), mc.level.getDifficulty() == difficultyAtKey, "the difficulty was " + difficultyAtKey
                + " when the key was pressed and is " + mc.level.getDifficulty());

        // The registries are the real server's: the sandbox's world did not write its own tags into them.
        run.check("tags-kept" + tag(), BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE) == tagBefore, "the tag "
                + BlockTags.MINEABLE_WITH_PICKAXE + " is " + System.identityHashCode(BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE))
                + " now and was " + System.identityHashCode(tagBefore));
        run.check("registries-kept" + tag(), mc.level.dimensionType() == dimensionTypeBefore && mc.level.registryAccess() == registriesBefore,
                "the dimension type is the same=" + (mc.level.dimensionType() == dimensionTypeBefore) + ", the registries are the same="
                        + (mc.level.registryAccess() == registriesBefore));
        int chatNow = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
        run.check("chat-kept" + tag(), chatNow == chatBefore, "the chat held " + chatBefore + " messages before and holds " + chatNow);
        tookOverDayTime = mc.level.getDayTime();
        tookOverGameTime = mc.level.getGameTime();
        screenAtTakeOver = WorldOnScreen.of(mc.level);
        ticksAtTakeOver = ticks;
        worldOnServer = new ServerReading<>();
        worldAnswered = false;
        timeShown = weatherShown = peaceShown = false;
        pauseAtStay = 0L;
        if (iteration == 1) {
            firstOpenMillis = session.inChargeAfterMillis();
        }
    }

    /** What the player does in the sandbox, as a person would; whether all of it is done and answered. */
    private boolean act(Minecraft mc, SelfTestRun run) {
        BlockPos diamond = markers.get(1).pos();
        BlockPos emerald = markers.get(2).pos();
        BlockPos above = emerald.above();
        LocalPlayer player = mc.player;
        if (actStep == 0) {
            actStep = 1;
            actWaitFrom = partTicks;
            mc.gameMode.startDestroyBlock(diamond, Direction.UP);
            // A stone is taken from the creative inventory into the first slot of the hotbar, the way
            // that screen does it: the slot is set here, and the server is told, which does not echo it.
            ItemStack stone = new ItemStack(Blocks.STONE);
            player.inventoryMenu.getSlot(36).set(stone);
            mc.gameMode.handleCreativeModeItemAdd(stone, 36);
            return false;
        }
        if (actStep == 1) {
            if (!mc.level.getBlockState(diamond).isAir() || !player.getInventory().getItem(0).is(Items.STONE)) {
                return false;
            }
            actStep = 2;
            actWaitFrom = partTicks;
            run.check("break-by-hand" + tag(), true, "the diamond marker was broken by hand in the sandbox");
            run.check("pick-item" + tag(), true, "a stone was taken from the creative inventory into the first slot");
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(above), Direction.UP, emerald, false);
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            return false;
        }
        if (actStep == 2) {
            if (!mc.level.getBlockState(above).is(Blocks.STONE)) {
                return false;
            }
            actStep = 3;
            actWaitFrom = partTicks;
            run.check("place-by-hand" + tag(), true, "a stone was placed on the emerald marker by hand");
            // And then the player walks off and turns, to a place with room for them.
            Vec3 stepTo = JoinWorld.roomToStand(mc, player);
            this.stepTo = stepTo;
            player.setPos(stepTo.x, stepTo.y, stepTo.z);
            player.setYRot(lookYaw + 90.0f);
            player.setXRot(0.0f);
            return false;
        }
        if (partTicks < actWaitFrom + 10) {
            return false;
        }
        SandboxSession session = SandboxSession.current();
        // Asked anew every tick until the server has said where it has its player now.
        playersPosition.ask(server, () -> thePlayersPosition(server));
        Vec3 onServer = playersPosition.take();
        if (onServer == null) {
            return false;
        }
        boolean there = onServer.distanceTo(player.position()) < SERVER_TOLERANCE;
        Vec3 now = player.position();
        run.check("walked-away" + tag(), now.distanceTo(pressedAt) > 1.9, "the player stood at " + pressedAt + ", was put at " + stepTo
                + ", and is at " + now + "; the block at their feet there is " + mc.level.getBlockState(BlockPos.containing(stepTo)));
        run.check("moves-reach-the-sandbox" + tag(), there, "the player is at " + player.position() + " in the sandbox and its server has them at "
                + onServer);
        run.check("nothing-of-the-real-world-touched" + tag(), session.foreignTouches() == 0 && session.addedEntities() == 0,
                session.foreignTouches() + " packets of the sandbox spoke of an entity that was there before it, and it created "
                        + session.addedEntities() + " entities");
        run.check("few-chunks-changed" + tag(), session.changedChunks() <= 3 && session.missingChunks() == 0, session.changedChunks()
                + " chunks changed, " + session.missingChunks() + " of them not loaded");
        return true;
    }

    private String whatIsWrong(Minecraft mc) {
        BlockPos diamond = markers.get(1).pos();
        BlockPos above = markers.get(2).pos().above();
        return "step " + actStep + ": the diamond marker is " + mc.level.getBlockState(diamond) + ", the first slot holds "
                + mc.player.getInventory().getItem(0) + ", above the emerald marker is " + mc.level.getBlockState(above) + "; the sandbox's server is "
                + (server == null ? "gone" : "up with " + server.getPlayerCount() + " player(s)");
    }

    /** The iteration in which it rains at the key and the sandbox's world is changed by commands; never the one after the last. */
    private boolean rainyIteration() {
        return iteration == RAIN_ITERATION && !quickAgain;
    }

    /** Puts the test world back as the iterations want it before the key: dry, normal, no border in sight, no effect on the player. */
    private void putTheWorldBack(Minecraft mc) {
        double x = borderBefore == null ? 0.0 : borderBefore[0];
        double z = borderBefore == null ? 0.0 : borderBefore[1];
        double size = borderBefore == null ? WHOLE_WORLD : borderBefore[2];
        mc.player.connection.sendCommand("weather clear");
        mc.player.connection.sendCommand("difficulty normal");
        mc.player.connection.sendCommand("effect clear @s minecraft:speed");
        mc.player.connection.sendCommand("worldborder center " + x + " " + z);
        mc.player.connection.sendCommand("worldborder set " + (long) size);
    }

    /** Whether the real world is as this iteration wants it before the key. */
    private boolean theWorldIsAsAsked(Minecraft mc) {
        float rain = mc.level.getRainLevel(1.0F);
        if (rainyIteration()) {
            WorldBorder border = mc.level.getWorldBorder();
            return mc.level.isRaining() && rain >= 1.0F && mc.level.getDifficulty() == Difficulty.HARD && border.getSize() == SMALL_BORDER
                    && Math.abs(border.getCenterX() - borderX) < 1.0e-6 && Math.abs(border.getCenterZ() - borderZ) < 1.0e-6
                    && mc.player.hasEffect(MobEffects.SPEED);
        }
        if (iteration == CLEAR_ITERATION && !quickAgain) {
            // The rain was just now asked to stop, and goes down from full: nothing to wait for.
            return mc.level.getDifficulty() == Difficulty.NORMAL;
        }
        return !mc.level.isRaining() && rain == 0.0F && mc.level.getDifficulty() == Difficulty.NORMAL;
    }

    private String howTheWorldIs(Minecraft mc) {
        WorldBorder border = mc.level.getWorldBorder();
        return "rain level " + mc.level.getRainLevel(1.0F) + " (" + (mc.level.isRaining() ? "raining" : "not raining") + "), difficulty "
                + mc.level.getDifficulty() + ", border " + border.getSize() + " wide at " + border.getCenterX() + " / " + border.getCenterZ()
                + ", player quick=" + mc.player.hasEffect(MobEffects.SPEED);
    }

    /**
     * What the sandbox's server has of the world, read on its own thread once the sandbox is in charge.
     */
    private void askTheServerChecks(Minecraft mc, SelfTestRun run, WorldOnServer onServer) {
        WorldOnScreen screen = screenAtTakeOver;
        run.check("sandbox-has-the-weather" + tag(), Math.abs(onServer.rain() - screen.rain()) <= RAIN_TOLERANCE
                && onServer.raining() == screen.raining() && Math.abs(onServer.thunder() - screen.thunder()) <= RAIN_TOLERANCE,
                "the screen had rain level " + screen.rain() + " (" + (screen.raining() ? "raining" : "not raining") + ") and thunder "
                        + screen.thunder() + " when the sandbox took over; its server has rain level " + onServer.rain() + " ("
                        + (onServer.raining() ? "raining" : "not raining") + ") and thunder " + onServer.thunder());
        run.check("sandbox-has-the-time" + tag(), Math.abs(onServer.dayTime() - screen.dayTime()) <= TIME_SYNC_TICKS
                && Math.abs(onServer.gameTime() - screen.gameTime()) <= TIME_SYNC_TICKS && onServer.timeGoes(),
                "the screen had day time " + screen.dayTime() + " and game time " + screen.gameTime() + " when the sandbox took over; its server has "
                        + onServer.dayTime() + " and " + onServer.gameTime() + ", and the day time " + (onServer.timeGoes() ? "goes" : "stands"));
        run.check("sandbox-has-the-difficulty" + tag(), onServer.difficulty() == screen.difficulty(), "the screen had difficulty "
                + screen.difficulty() + " when the sandbox took over; its server's world is " + onServer.difficulty());
        // The weather of the sandbox's world does not change on its own: rain would come to the screen
        // from the sandbox's own cycle, which is not the real server's.
        run.check("sandbox-weather-stays" + tag(), !onServer.weatherGoes(), "the weather of the sandbox's world changes on its own (rule "
                + "advance_weather is " + onServer.weatherGoes() + ")");
        if (rainyIteration()) {
            run.check("sandbox-has-the-border#" + iteration, onServer.borderSize() == SMALL_BORDER
                    && Math.abs(onServer.borderX() - screen.borderX()) < 1.0e-6 && Math.abs(onServer.borderZ() - screen.borderZ()) < 1.0e-6,
                    "the screen had a border " + screen.borderSize() + " wide at " + screen.borderX() + " / " + screen.borderZ()
                            + " when the sandbox took over; its server's world has one " + onServer.borderSize() + " wide at " + onServer.borderX()
                            + " / " + onServer.borderZ());
            run.check("sandbox-has-the-effect#" + iteration, onServer.quick(), "the player is quick on the screen; the sandbox's server's player "
                    + (onServer.quick() ? "is" : "is not"));
        }
    }

    /**
     * Whether the three commands of the rainy iteration have shown on the screen. They are said to once
     * they have, and once when {@code givenUp} and they have not.
     */
    private boolean commandsShown(Minecraft mc, SelfTestRun run, boolean givenUp) {
        if (timeShown && weatherShown && peaceShown) {
            return true;
        }
        long sinceNight = Math.floorMod(mc.level.getDayTime() - NIGHT, DAY_LENGTH_TICKS);
        if (!timeShown && sinceNight <= TIME_SHOWN_TICKS) {
            timeShown = true;
            run.check("time-command-shows#" + RAIN_ITERATION, true, "the day time is " + mc.level.getDayTime() + ", " + NIGHT
                    + " as asked for by a command in the sandbox, " + partTicks + " ticks in");
        }
        if (!peaceShown && mc.level.getDifficulty() == Difficulty.PEACEFUL) {
            peaceShown = true;
            run.check("difficulty-command-shows#" + RAIN_ITERATION, true, "the difficulty is " + mc.level.getDifficulty()
                    + ", as asked for by a command in the sandbox, " + partTicks + " ticks in");
        }
        if (!weatherShown && !mc.level.isRaining() && mc.level.getRainLevel(1.0F) == 0.0F) {
            weatherShown = true;
            run.check("weather-command-shows#" + RAIN_ITERATION, true, "the rain level is " + mc.level.getRainLevel(1.0F)
                    + ", the weather being asked to clear by a command in the sandbox, " + partTicks + " ticks in");
        }
        if (givenUp) {
            if (!timeShown) {
                timeShown = true;
                run.check("time-command-shows#" + RAIN_ITERATION, false, "the day time is " + mc.level.getDayTime() + " " + partTicks
                        + " ticks into the sandbox; " + NIGHT + " was asked for in the first");
            }
            if (!peaceShown) {
                peaceShown = true;
                run.check("difficulty-command-shows#" + RAIN_ITERATION, false, "the difficulty is " + mc.level.getDifficulty() + " " + partTicks
                        + " ticks into the sandbox; peaceful was asked for in the first");
            }
            if (!weatherShown) {
                weatherShown = true;
                run.check("weather-command-shows#" + RAIN_ITERATION, false, "the rain level is " + mc.level.getRainLevel(1.0F) + " ("
                        + (mc.level.isRaining() ? "raining" : "not raining") + ") " + partTicks + " ticks into the sandbox; the weather was asked to clear in the first");
            }
            return true;
        }
        return false;
    }

    /** What the sandbox's server has of the world; read on its own thread. */
    private static WorldOnServer theWorldOnTheServer(SandboxServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.size() != 1) {
            throw new IllegalStateException("the sandbox's server has " + players.size() + " player(s)");
        }
        ServerPlayer player = players.get(0);
        ServerLevel level = (ServerLevel) player.level();
        GameRules rules = level.getGameRules();
        WorldBorder border = level.getWorldBorder();
        return new WorldOnServer(level.getRainLevel(1.0F), level.isRaining(), level.getThunderLevel(1.0F), level.getDifficulty(),
                level.getDayTime(), level.getGameTime(), rules.get(GameRules.ADVANCE_TIME),
                rules.get(GameRules.ADVANCE_WEATHER), border.getCenterX(), border.getCenterZ(), border.getSize(),
                player.hasEffect(MobEffects.SPEED));
    }

    /** The world as a level has it: the screen, or the server of the sandbox. */
    private record WorldOnScreen(float rain, boolean raining, float thunder, Difficulty difficulty, long dayTime, long gameTime,
                                 double borderX, double borderZ, double borderSize) {
        static WorldOnScreen of(ClientLevel level) {
            WorldBorder border = level.getWorldBorder();
            return new WorldOnScreen(level.getRainLevel(1.0F), level.isRaining(), level.getThunderLevel(1.0F), level.getDifficulty(),
                    level.getDayTime(), level.getGameTime(), border.getCenterX(), border.getCenterZ(), border.getSize());
        }
    }

    /** The same, with what only the server knows: whether its clock and its weather go on by themselves. */
    private record WorldOnServer(float rain, boolean raining, float thunder, Difficulty difficulty, long dayTime, long gameTime,
                                 boolean timeGoes, boolean weatherGoes, double borderX, double borderZ, double borderSize, boolean quick) {
    }

    /** In the first tick after leaving was carried out: the player is the body again and the sandbox's doing is gone. */
    private void left(Minecraft mc, SelfTestRun run) {
        LocalPlayer player = mc.player;
        run.check("left-in-the-tick-after" + tag(), !SandboxSession.isActive() && SandboxManager.state() == SandboxManager.State.IDLE,
                "session=" + SandboxSession.current() + ", state=" + SandboxManager.state());
        run.check("same-world-after" + tag(), mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode,
                "level is the real one=" + (mc.level == realLevel) + ", player=" + (mc.player == realPlayer) + ", game mode=" + (mc.gameMode == realMode));
        run.check("same-connection-after" + tag(), mc.getConnection() == realListener && realListener.getConnection().isConnected(),
                "listener=" + mc.getConnection() + ", connected=" + realListener.getConnection().isConnected());
        run.check("no-local-server-after" + tag(), mc.getSingleplayerServer() == null, "singleplayerServer=" + mc.getSingleplayerServer());
        run.check("no-screen-after" + tag(), mc.screen == null, "screen=" + mc.screen);
        run.check("back-at-the-body" + tag(), player.position().distanceToSqr(bodyPos) < STILL_TOLERANCE && player.getYRot() == lastYaw
                && player.getXRot() == lastPitch, "the body was left at " + bodyPos + " looking " + lastYaw + "° / " + lastPitch + "°; the player is at "
                + player.position() + " looking " + player.getYRot() + "° / " + player.getXRot() + "°");
        run.check("mode-restored" + tag(), mc.gameMode.getPlayerMode() == realModeType, "game mode=" + mc.gameMode.getPlayerMode()
                + ", before=" + realModeType);
        BlockState gold = mc.level.getBlockState(markers.get(0).pos());
        BlockState diamond = mc.level.getBlockState(markers.get(1).pos());
        BlockState above = mc.level.getBlockState(markers.get(2).pos().above());
        BlockState emerald = mc.level.getBlockState(markers.get(2).pos());
        run.check("sandbox-edits-discarded" + tag(), gold.is(Blocks.GOLD_BLOCK) && diamond.is(Blocks.DIAMOND_BLOCK) && above.isAir()
                && emerald.is(Blocks.EMERALD_BLOCK), "gold marker: " + gold + ", diamond marker: " + diamond + ", above the emerald marker: "
                + above + ", emerald marker: " + emerald);
        if (iteration == 1) {
            BlockState landed = mc.level.getBlockState(serverChange);
            run.check("real-change-after-return#1", landed.is(Blocks.DIAMOND_BLOCK), "the real server changed " + serverChange
                    + " while the sandbox was open; the screen shows " + landed + " now");
        }
        run.check("inventory-restored" + tag(), sameInventory(player, inventoryBefore) && player.getInventory().getSelectedSlot() == selectedBefore,
                "the first slot holds " + player.getInventory().getItem(0) + ", before " + (inventoryBefore.isEmpty() ? "?" : inventoryBefore.get(0)));
        run.check("health-and-experience-restored" + tag(), player.getHealth() == healthBefore && player.experienceLevel == experienceBefore,
                "health " + player.getHealth() + " (before " + healthBefore + "), experience level " + player.experienceLevel + " (before "
                        + experienceBefore + ")");
        // The real server's word of the world is back on the screen: its clock, as of now; and in the rainy
        // iteration the rain, the time and the difficulty that were changed in the sandbox are undone.
        long sinceTheSandbox = mc.level.getDayTime() - screenAtLeaving.dayTime();
        if (rainyIteration()) {
            long realDayTime = dayTimeAtKey + (ticks - ticksAtKey);
            run.check("real-time-again#" + RAIN_ITERATION, Math.abs(mc.level.getDayTime() - realDayTime) <= TIME_STEP_ON_LIMIT,
                    "the day time was set to " + NIGHT + " in the sandbox; the real server's was " + dayTimeAtKey + " when the key was pressed, "
                            + (ticks - ticksAtKey) + " ticks ago, and the screen has " + mc.level.getDayTime());
            run.check("real-weather-again#" + RAIN_ITERATION, mc.level.isRaining() && mc.level.getRainLevel(1.0F) >= 1.0F - RAIN_TOLERANCE,
                    "it was made to stop raining in the sandbox, and the real server rains on; the screen has rain level "
                            + mc.level.getRainLevel(1.0F));
            run.check("real-difficulty-again#" + RAIN_ITERATION, mc.level.getDifficulty() == Difficulty.HARD,
                    "it was made peaceful in the sandbox, and the real server's world is hard; the screen has " + mc.level.getDifficulty());
        } else {
            // The last word of the real server is up to TIME_SYNC_TICKS old when it is handed over. It is
            // handed over as of now: the clock goes on, and does not go back.
            run.check("time-does-not-step-back" + tag(), -TIME_STEP_BACK_LIMIT <= sinceTheSandbox && sinceTheSandbox <= TIME_STEP_ON_LIMIT,
                    "day time was " + screenAtLeaving.dayTime() + " in the last tick of the sandbox and is " + mc.level.getDayTime()
                            + " in the first tick back in the real world: " + sinceTheSandbox);
        }
        if (iteration == CLEAR_ITERATION && !quickAgain) {
            // The rain was going down when the key came, and went on going down in the sandbox at the same
            // pace: its world was given not only how much rain there was, but which way it was going.
            float behind = Math.max(0.0F, ADOPTION_SLACK_TICKS * RAIN_PER_TICK - (ticksAtLeaving - ticksAtTakeOver) * RAIN_PER_TICK);
            run.check("rain-goes-on-going-down#" + iteration, screenAtLeaving.rain() <= screenAtTakeOver.rain() + behind,
                    "the rain level was " + screenAtTakeOver.rain() + " when the sandbox took over and is " + screenAtLeaving.rain() + " in its last tick, "
                            + (ticksAtLeaving - ticksAtTakeOver) + " ticks later; at " + RAIN_PER_TICK + " a tick it is at most "
                            + (screenAtTakeOver.rain() + behind));
        }
        if (!quickAgain) {
            exitMillisTotal += SandboxSession.lastExitMillis();
        }
    }

    /** The packets that were on their way when the player came back are applied by now; the server of the sandbox is gone. */
    private void inspectReturned(Minecraft mc, SelfTestRun run) {
        run.check("back-in-world" + tag(), mc.level != null && mc.player != null, "level=" + mc.level + ", player=" + mc.player + ", screen=" + mc.screen);
        run.check("still-the-same-world" + tag(), mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode && mc.getConnection() == realListener,
                "level is the real one=" + (mc.level == realLevel) + ", player=" + (mc.player == realPlayer) + ", listener is the real one="
                        + (mc.getConnection() == realListener));
        BlockState gold = mc.level.getBlockState(markers.get(0).pos());
        BlockState diamond = mc.level.getBlockState(markers.get(1).pos());
        BlockState above = mc.level.getBlockState(markers.get(2).pos().above());
        run.check("world-unchanged-by-the-sandbox" + tag(), gold.is(Blocks.GOLD_BLOCK) && diamond.is(Blocks.DIAMOND_BLOCK) && above.isAir()
                && mc.level.getBlockState(markers.get(2).pos()).is(Blocks.EMERALD_BLOCK), "gold marker: " + gold + ", diamond marker: " + diamond
                + ", above the emerald marker: " + above);
        boolean unmoved = mc.player.position().distanceToSqr(bodyPos) < STILL_TOLERANCE;
        run.check("position-unchanged" + tag(), unmoved, "the body was left at " + bodyPos + ", the player is at " + mc.player.position());
        run.check("tags-kept-after" + tag(), BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE) == tagBefore, "the tag " + BlockTags.MINEABLE_WITH_PICKAXE
                + (BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE) == tagBefore ? " is the same object as before" : " is another object now"));
        run.check("sandbox-server-stopped" + tag(), server.isShutdown(), "thread alive=" + !server.isShutdown());
        run.check("sandbox-world-deleted" + tag(), Files.notExists(serverDirectory), "the directory of its world " + (Files.notExists(serverDirectory) ? "is gone" : "is still there: " + serverDirectory));
        // The threads are counted before the next key is pressed, see readyForTheKey: a sandbox is made
        // ready as soon as this one is left, and the count is worth comparing once it is up.
        // The window must still say what it said in the real world.
        run.check("title-after-return" + tag(), title.equals(((MinecraftAccessor) mc).oleland$title()), "the window said \"" + title + "\", it says \""
                + ((MinecraftAccessor) mc).oleland$title() + "\"");
    }

    /**
     * Every packet class the game has for the client is named in the sandbox's routing table, and none of
     * them is missing from the list of the real server's packets that are over when the player is back
     * without being in that table too. Read from where the game's classes are loaded from.
     */
    private void checkRoutes(Minecraft mc, SelfTestRun run) {
        List<Class<?>> packets;
        try {
            packets = clientboundPacketClasses();
        } catch (IOException | URISyntaxException | ReflectiveOperationException e) {
            run.check("packet-classes-readable", false, e.toString());
            throw new IllegalStateException("unreachable: a failed check ends the scenario");
        }
        List<String> unrouted = new ArrayList<>();
        for (Class<?> type : packets) {
            if (PacketRoutes.of(type) == null) {
                unrouted.add(type.getName());
            }
        }
        run.check("every-packet-routed", unrouted.isEmpty() && !packets.isEmpty(), packets.size() + " clientbound packet classes in the game"
                + ", " + PacketRoutes.namedClasses() + " named in the routing table; not routed: " + unrouted);
        List<String> transientNotPackets = new ArrayList<>();
        for (Class<?> type : packets) {
            if (PacketRoutes.of(type) == PacketRoutes.Handling.DROP && RemoteTransient.isType(type)) {
                transientNotPackets.add(type.getSimpleName());
            }
        }
        run.check("transient-classes-exist", transientNotPackets.isEmpty(), "named in both tables: " + transientNotPackets);
        // Once the sandbox is in charge, the time on the screen is its server's to say, as any server's is
        // its client's: its clock was made the screen's when the player was taken in, see
        // sandbox-has-the-time, and a /time set in the sandbox is to show. What it says on the way in is
        // left out, see SandboxSession.fromSandbox.
        run.check("sandbox-time-shows", PacketRoutes.of(ClientboundSetTimePacket.class) == PacketRoutes.Handling.APPLY,
                "what becomes of the sandbox's time packet once the sandbox is in charge: " + PacketRoutes.of(ClientboundSetTimePacket.class));
    }

    /** Every concrete class of the game that is a clientbound packet. */
    private static List<Class<?>> clientboundPacketClasses() throws IOException, URISyntaxException, ReflectiveOperationException {
        URL source = ClientboundLoginPacket.class.getProtectionDomain().getCodeSource().getLocation();
        String game = "net/minecraft/network/protocol/game/Clientbound";
        String common = "net/minecraft/network/protocol/common/Clientbound";
        List<String> names = new ArrayList<>();
        Path root = Path.of(source.toURI());
        if (Files.isDirectory(root)) {
            for (String prefix : List.of(game, common)) {
                Path directory = root.resolve(prefix);
                if (!Files.isDirectory(directory)) {
                    continue;
                }
                try (Stream<Path> files = Files.list(directory)) {
                    for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".class")).toList()) {
                        names.add(prefix + "/" + file.getFileName());
                    }
                }
            }
        } else {
            try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(root))) {
                for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    String name = entry.getName();
                    if (name.startsWith(game) || name.startsWith(common)) {
                        names.add(name);
                    }
                }
            }
        }
        names.sort(String::compareTo);
        List<Class<?>> packets = new ArrayList<>();
        for (String name : names) {
            String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
            Class<?> type = Class.forName(className, false, SandboxTest.class.getClassLoader());
            if (!Modifier.isAbstract(type.getModifiers()) && Packet.class.isAssignableFrom(type)) {
                packets.add(type);
            }
        }
        return packets;
    }

    private Stage advance(Part next) {
        part = next;
        partTicks = 0;
        if (next == Part.TURN) {
            jumpTicks = 0;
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

    private long frameLimit() {
        return iteration == 1 ? FIRST_FRAME_LIMIT_MILLIS : FRAME_LIMIT_MILLIS;
    }

    private String tag() {
        return "#" + iteration;
    }

    private void takeBaseline(Minecraft mc, SelfTestRun run) {
        realLevel = mc.level;
        realPlayer = mc.player;
        realMode = mc.gameMode;
        realModeType = mc.gameMode.getPlayerMode();
        realListener = mc.getConnection();
        tagBefore = BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE);
        dimensionTypeBefore = mc.level.dimensionType();
        registriesBefore = mc.level.registryAccess();
        threadsBefore = threadNames();
        run.note("baseline: position " + mc.player.position() + " in " + mc.player.blockPosition() + ", " + count(threadsBefore) + " threads, game mode "
                + realModeType);
        checkInputOut(mc, run, "at the start");
        JoinWorld.requireAlone(mc, run, "alone-in-the-world" + tag());
        SelfTest.strikeForwardKeyLater("keys-kept-out" + tag());
        // Read from where the game's classes are loaded from: that takes a moment, and the take-over is
        // not the time for it.
        checkRoutes(mc, run);
    }

    /** Whoever is at the computer must have no hold on the player, see SelfTest.keepInputOut. */
    private static void checkInputOut(Minecraft mc, SelfTestRun run, String when) {
        boolean out = !mc.isWindowActive() && !mc.mouseHandler.isMouseGrabbed();
        run.check("input-kept-out-" + when, out, "window counted as in front=" + mc.isWindowActive()
                + ", mouse grabbed=" + mc.mouseHandler.isMouseGrabbed());
    }

    /** What the player has, slot by slot, as copies. */
    private static List<ItemStack> inventoryOf(LocalPlayer player) {
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            items.add(player.getInventory().getItem(i).copy());
        }
        return items;
    }

    private static boolean sameInventory(LocalPlayer player, List<ItemStack> before) {
        for (int i = 0; i < before.size(); i++) {
            if (!ItemStack.isSameItemSameComponents(player.getInventory().getItem(i), before.get(i))
                    || player.getInventory().getItem(i).getCount() != before.get(i).getCount()) {
                return false;
            }
        }
        return true;
    }

    /** Where the server of the sandbox has its one player; it has none, or is gone, when this throws. */
    private static Vec3 thePlayersPosition(SandboxServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.size() != 1) {
            throw new IllegalStateException("the sandbox's server has " + players.size() + " player(s)");
        }
        return players.get(0).position();
    }

    /**
     * A reading of the sandbox's server, taken on its own thread. The client's thread asks and goes on:
     * it never waits, for the server may be busy for a moment, and the test is to measure the game and
     * not its own waiting.
     */
    private static final class ServerReading<T> {
        /** Ticks after asking at which the server's thread is looked at when it has not answered yet. */
        private static final int[] LOOK_AFTER = {3, 10, 30};

        private CompletableFuture<T> pending;
        private SandboxServer asked;
        private int askedAt;
        private int waits;

        /** Asks, unless an answer is already on its way. */
        void ask(SandboxServer server, Supplier<T> read) {
            if (pending != null) {
                return;
            }
            // The server's thread completes this very future, and not whatever the field holds by then.
            CompletableFuture<T> answer = new CompletableFuture<>();
            pending = answer;
            asked = server;
            askedAt = server.getTickCount();
            waits = 0;
            server.execute(() -> {
                try {
                    answer.complete(read.get());
                } catch (Throwable failure) {
                    answer.completeExceptionally(failure);
                }
            });
        }

        /**
         * The answer if it has come by now, else {@code null}. It stays until it is {@link #take taken},
         * so that two readings asked together are looked at until both have come. A server that goes on
         * ticking answers within a tick or two; one that does not is looked at, and what its thread
         * does is written to the log.
         */
        T peek() {
            CompletableFuture<T> answer = pending;
            if (answer == null) {
                return null;
            }
            if (!answer.isDone()) {
                waits++;
                for (int after : LOOK_AFTER) {
                    if (waits == after) {
                        OlelandClient.LOGGER.warn("A reading asked at tick " + askedAt + " of the sandbox's server has not been answered "
                                + waits + " ticks later; the server is at tick " + asked.getTickCount() + ", its thread:\n"
                                + whereItsThreadIs(asked));
                    }
                }
                return null;
            }
            if (answer.isCompletedExceptionally()) {
                throw new IllegalStateException("the sandbox's server did not answer: " + answer.exceptionNow());
            }
            return answer.getNow(null);
        }

        /** The answer, see {@link #peek}. Taking it ends the reading, be the answer {@code null} or not: the next is asked for anew. */
        T take() {
            CompletableFuture<T> answer = pending;
            T value = peek();
            if (answer != null && answer.isDone()) {
                pending = null;
            }
            return value;
        }
    }

    /** What the thread of the sandbox's server is doing, and what it waits for if it waits. */
    private static String whereItsThreadIs(SandboxServer server) {
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(server.getRunningThread().threadId(), 40);
        return info == null ? "gone" : info.toString();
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

    /** The first of the sections that were drawn in {@code before} and are drawn from another mesh now, as text. */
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

    /** How many sections that were drawn in {@code before} are drawn from another mesh now, or are not drawn at all. */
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

    /** Whether nothing in the world is being drawn again and no light of it is waiting to be applied. */
    private static boolean worldIsStill(Minecraft mc) {
        return mc.levelRenderer.getSectionRenderDispatcher().isQueueEmpty()
                && ((ClientLevelAccessor) mc.level).oleland$lightUpdates().isEmpty()
                && !mc.level.getChunkSource().getLightEngine().hasLightWork()
                // Nor while the server is still sending what lies within view: a person does not build on
                // ground that is not there yet, and the snapshot can only have what the client has.
                && notShownYet(mc, ((OptionsAccessor) mc.options).oleland$serverRenderDistance(), null) == 0;
    }

    /**
     * How many chunks the server shows the player. What it shows is a circle in 1.21.11,
     * {@code ChunkTrackingView.isWithinDistance}: a chunk a good way off the centre counts as one closer on
     * each axis.
     */
    private static int chunksTheServerShows(int sees) {
        int shown = 0;
        for (int dx = -sees; dx <= sees; dx++) {
            for (int dz = -sees; dz <= sees; dz++) {
                if (ChunkTrackingView.isWithinDistance(dx, dz, 0, 0, sees, false)) {
                    shown++;
                }
            }
        }
        return shown;
    }

    /**
     * How many of the chunks the server shows the player the client does not have yet, and, into
     * {@code where}, where the first ones of those are, as "east/south" from the player's chunk.
     */
    private static int notShownYet(Minecraft mc, int sees, List<String> where) {
        ClientChunkCache cache = mc.level.getChunkSource();
        int centreX = mc.player.getBlockX() >> 4;
        int centreZ = mc.player.getBlockZ() >> 4;
        int without = 0;
        for (int dx = -sees; dx <= sees; dx++) {
            for (int dz = -sees; dz <= sees; dz++) {
                if (!ChunkTrackingView.isWithinDistance(centreX + dx, centreZ + dz, centreX, centreZ, sees, false)) {
                    continue;
                }
                LevelChunk chunk = cache.getChunk(centreX + dx, centreZ + dz, ChunkStatus.FULL, false);
                if (chunk == null || chunk.isEmpty()) {
                    without++;
                    if (where != null && where.size() < 12) {
                        where.add(dx + "/" + dz);
                    }
                }
            }
        }
        return without;
    }

    private static long elapsedMillis(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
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
        if (!SandboxManager.isActive() || SandboxSession.current() == null || !SandboxSession.current().inCharge()) {
            run.check("stays-in-sandbox" + tag(), false, "left the sandbox on its own: level=" + mc.level + ", screen=" + mc.screen
                    + ", failure=" + SandboxSession.lastFailure());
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
