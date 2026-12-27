package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Scenario "pistonclock": piston machines that never stand still, over the player's head. Three
 * sticky pistons, each with a redstone block in front of it and a wire next to the block's rest place,
 * which feeds the piston through a repeater. The block at rest turns the wire on and the piston pushes
 * it out; the block leaving turns the wire off at once, and the repeater keeps the piston out a few
 * ticks longer, until the block has landed: then the piston draws back and pulls it home. (With a
 * short delay the piston drew back while its block was still moving, and left it out for good.) A
 * stroke every four or six ticks, and the three clocks are started three ticks apart, so a stroke
 * begins every two or three ticks altogether: the sandbox never finds them all at rest.
 *
 * <p>A piston stroke is told by the real server in packets over three ticks, and what the piston moves
 * is in none of them. With strokes that close together the sandbox finds no moment between two of
 * them to take charge in, and after its bounded wait (see {@code STROKE_WAIT_TICKS} in {@code
 * SandboxSession}) it takes charge in the middle of one, every time. Read as it came, the sandbox had
 * the place the block left empty and no block: the wire stayed off and the clock stood still. So the
 * sandbox finishes a stroke that was half told from what its first packets said of it, see {@code
 * finishTheStrokesOnTheWire} there. Two more things were found with these clocks. The piston block
 * events the frozen sandbox queued while real state was written next to its pistons ran once it was
 * let go: a piston already drawn in drew back once more and took its block away. And for a block the
 * sandbox put down itself nothing told the neighbours, so the wire next to it stayed off. Now not one
 * reading of the sandbox's server finds a clock without its block, and all three go on there and,
 * after leaving, on the real server.
 *
 * <p>{@code tntdupe} has the same stroke cut in the middle for a machine 100 blocks up, which stands
 * still between its strokes: there the change waits for the stroke and takes charge between two.
 */
final class PistonClockTest implements Stage {
    /** One block of a layout, relative to its clock's piston. */
    private record Placed(int x, int y, int z, String state) {
    }

    /** What one clock holds at one reading: where its block is, and whether a stroke is under way in its two places. */
    private record Clock(boolean rest, boolean far, boolean moving) {
        /** The block is there, landed or on its way: a reading without it is the block lost. */
        boolean blockSomewhere() {
            return rest || far || moving;
        }
    }

    /** The clocks stand this many blocks over the player's feet: well within the 64 blocks their block events reach. */
    private static final int HEIGHT = 8;
    private static final int CLOCKS = 3;
    /** How far apart the clocks are along z, and how many ticks between their starts. */
    private static final int CLOCK_SPACING = 6;
    private static final int START_TICKS_APART = 3;
    private static final int COMMANDS_A_TICK = 8;
    private static final int ACTION_TICKS = 200;
    private static final int ENTER_WAIT_TICKS = 400;
    private static final int LEAVE_WAIT_TICKS = 200;
    /** How many ticks the clocks may take to show their blocks in both places. */
    private static final int RUN_WAIT_TICKS = 80;
    private static final long TIMEOUT_MILLIS = 150_000L;
    /** What one layout takes up around its piston, with room for the stroke. */
    private static final int MIN_X = -1;
    private static final int MAX_X = 3;
    private static final int MIN_Y = -2;
    private static final int MAX_Y = 2;
    private static final int MIN_Z = -2;
    private static final int MAX_Z = 3;
    /** The stones under the wire and the repeater, the wire, the repeater, then the piston; nothing carries power while they are laid. */
    private static final List<Placed> LAYOUT = List.of(
            p(0, -1, 1, "minecraft:smooth_stone"),
            p(1, -1, 1, "minecraft:smooth_stone"),
            p(0, -1, 2, "minecraft:smooth_stone"),
            p(1, -1, 2, "minecraft:smooth_stone"),
            p(1, 0, 1, "minecraft:redstone_wire"),
            p(1, 0, 2, "minecraft:redstone_wire"),
            p(0, 0, 2, "minecraft:redstone_wire"),
            p(0, 0, 1, "minecraft:repeater[facing=south,delay=3]"),
            p(0, 0, 0, "minecraft:sticky_piston[facing=east]"));
    /** The start of a clock: the redstone block at its rest place, which turns the wire on. */
    private static final Placed START = p(1, 0, 0, "minecraft:redstone_block");
    /** The wire next to the rest place, whose strength the trace gives. */
    private static final Placed SENSOR = p(1, 0, 1, "minecraft:redstone_wire");

    private static Placed p(int x, int y, int z, String state) {
        return new Placed(x, y, z, state);
    }

    private enum Part {
        CLEARING, BUILDING, STARTING, REAL_RUN, ENTERING, SANDBOX_RUN, LEAVING, REAL_AGAIN, CLEANING
    }

    private final SelfTestProperties properties;
    private final int round;
    private Part part = Part.CLEARING;
    private int partTicks;
    private int laid;
    /** Whether the layouts were found complete and drawn in, and at which tick of the start; then the clocks are started one by one. */
    private boolean built;
    private int builtAt;
    private int started;
    /** The first clock as the screen shows it while the real server runs it, a tick a line: for the report. */
    private final List<String> screenTrace = new ArrayList<>();
    /** Where each clock's piston stands; the block rests east of it and is pushed one block further. */
    private final List<BlockPos> pistons = new ArrayList<>();
    private final List<BlockPos> rests = new ArrayList<>();
    private final List<BlockPos> fars = new ArrayList<>();
    private final List<BlockPos> sensors = new ArrayList<>();
    private BlockPos corner;
    private SandboxSession session;
    /** For each clock, whether its block was seen at rest and far since the count began, as the screen shows it. */
    private final boolean[] sawRest = new boolean[CLOCKS];
    private final boolean[] sawFar = new boolean[CLOCKS];
    private boolean counting;
    /** For each clock, what the sandbox's server has had, read on its own thread. */
    private final boolean[] serverSawRest = new boolean[CLOCKS];
    private final boolean[] serverSawFar = new boolean[CLOCKS];
    private volatile int serverMovingSeen;
    /** How many readings of the sandbox's server found a clock with neither its block nor a stroke in its two places. */
    private volatile int serverLostReadings;
    private volatile int serverReadings;
    /** Whether a reading of the sandbox's server is out; one a tick at most. */
    private volatile boolean serverRead;
    /** Moving pistons in the clocks on the sandbox's server at the change, while frozen; and on the screen: whether there was a stroke to take. */
    private volatile int serverMovingAtTakeOver = -1;
    private int screenMovingAtTakeOver = -1;
    /** The sandbox's server's first readings after the change, each clock's piston, rest place and far place with whether a block entity is there: for the report. */
    private final List<String> firstReadings = new ArrayList<>();
    private int ticksToTakeOver;
    private long keyNanos;
    private long millisToTakeOver;
    /** The clocks as the sandbox's server has them, one line a tick, the last few seconds: for the report when one stands still. */
    private final ConcurrentLinkedDeque<String> serverTrace = new ConcurrentLinkedDeque<>();
    private static final int TRACE_TICKS = 420;
    private static final int TRACE_FIRST_QUOTED = 12;
    private static final int TRACE_LAST_QUOTED = 72;

    PistonClockTest(SelfTestProperties properties) {
        this.properties = properties;
        this.round = 1;
    }

    /** Keep the same live clocks, with a fresh set of readers for each sandbox. */
    private PistonClockTest(PistonClockTest previous) {
        properties = previous.properties;
        round = previous.round + 1;
        corner = previous.corner;
        pistons.addAll(previous.pistons);
        rests.addAll(previous.rests);
        fars.addAll(previous.fars);
        sensors.addAll(previous.sensors);
        beginCounting();
        go(Part.REAL_RUN);
    }

    @Override
    public String name() {
        return "pistonclock/" + part;
    }

    @Override
    public long timeoutMillis() {
        return TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case CLEARING -> {
                if (partTicks == 1) {
                    // The clocks run along z, the middle one over the player's head.
                    BlockPos first = mc.player.blockPosition().offset(0, HEIGHT, -(CLOCKS / 2) * CLOCK_SPACING);
                    for (int i = 0; i < CLOCKS; i++) {
                        BlockPos piston = first.offset(0, 0, i * CLOCK_SPACING);
                        pistons.add(piston);
                        rests.add(piston.east());
                        fars.add(piston.east(2));
                        sensors.add(piston.offset(SENSOR.x(), SENSOR.y(), SENSOR.z()));
                    }
                    corner = first;
                    mc.player.connection.sendCommand(fill("minecraft:air"));
                    run.note(CLOCKS + " clocks stand from " + first + " along z, " + HEIGHT + " blocks over the player, where their block events reach the screen");
                } else if (partTicks >= 6) {
                    go(Part.BUILDING);
                }
            }
            case BUILDING -> {
                // The world is used by every scenario: what an earlier run left there has to be gone
                // before the first block is laid.
                if (laid == 0) {
                    if (!clear(mc)) {
                        if (partTicks > 10) {
                            run.check("build-area-clear", false, "after the fill: piston " + mc.level.getBlockState(pistons.get(0)) + ", rest place "
                                    + mc.level.getBlockState(rests.get(0)) + ", wire " + mc.level.getBlockState(sensors.get(0)) + ", piston of the last clock "
                                    + mc.level.getBlockState(pistons.get(CLOCKS - 1)));
                        }
                        return this;
                    }
                }
                int budget = COMMANDS_A_TICK;
                while (laid < LAYOUT.size() * CLOCKS && budget-- > 0) {
                    Placed placed = LAYOUT.get(laid % LAYOUT.size());
                    BlockPos at = pistons.get(laid / LAYOUT.size()).offset(placed.x(), placed.y(), placed.z());
                    mc.player.connection.sendCommand("setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " " + placed.state());
                    laid++;
                }
                if (laid >= LAYOUT.size() * CLOCKS) {
                    go(Part.STARTING);
                }
            }
            case STARTING -> {
                // Two ticks for the last batch to arrive, then every layout has to stand complete, drawn in, with no block in front of its piston yet.
                if (!built) {
                    boolean complete = true;
                    for (int i = 0; i < CLOCKS && complete; i++) {
                        complete = mc.level.getBlockState(pistons.get(i)).is(Blocks.STICKY_PISTON) && !out(mc.level, pistons.get(i))
                                && mc.level.getBlockState(rests.get(i)).isAir() && mc.level.getBlockState(fars.get(i)).isAir()
                                && mc.level.getBlockState(sensors.get(i)).is(Blocks.REDSTONE_WIRE);
                    }
                    if (complete && partTicks >= 3) {
                        built = true;
                        builtAt = partTicks;
                        run.check("clocks-built-at-rest", true, "the layouts of " + LAYOUT.size() + " blocks each stand complete, every piston drawn in "
                                + partTicks + " ticks after the last block: " + describe(mc));
                    } else if (partTicks > 10) {
                        run.check("clocks-built-at-rest", false, partTicks + " ticks after the last block: " + describe(mc));
                    }
                    return this;
                }
                // One clock is started every START_TICKS_APART ticks: so their strokes are spread over the period.
                if ((partTicks - builtAt) % START_TICKS_APART == 0) {
                    BlockPos at = rests.get(started);
                    mc.player.connection.sendCommand("setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " " + START.state());
                    started++;
                    if (started == CLOCKS) {
                        beginCounting();
                        go(Part.REAL_RUN);
                    }
                }
            }
            case REAL_RUN -> {
                look(mc);
                screenTrace.addLast(partTicks + ":" + clockOnScreen(mc, 0) + " " + clockOnScreen(mc, 1) + " " + clockOnScreen(mc, 2));
                // Do not always cut at the earliest matching position on a periodic machine.
                if (allSeen(sawRest, sawFar) && partTicks >= (round == 1 ? 0 : 10 + round % 14)) {
                    run.note("piston clock handoff " + round + " of " + properties.iterations());
                    run.check("clocks-run-on-the-real-server", true, "every block was seen at both its places " + partTicks
                            + " ticks after the last was set down; " + describe(mc));
                    run.note("the first clock on the real server, a tick a line from its start: " + String.join(" | ", screenTrace));
                    keyNanos = System.nanoTime();
                    boolean asked = SandboxManager.enter();
                    run.check("sandbox-asked-for", asked || SandboxSession.current() != null,
                            "opened=" + asked + ", current=" + SandboxSession.current() + ", failure=" + SandboxSession.lastFailure());
                    go(Part.ENTERING);
                } else if (partTicks > RUN_WAIT_TICKS) {
                    run.check("clocks-run-on-the-real-server", false, partTicks + " ticks after the last block was set down, seen at rest and far per clock: "
                            + seen(sawRest, sawFar) + "; " + describe(mc) + "; the first clock as the screen shows it, a tick a line: "
                            + String.join(" | ", screenTrace));
                }
            }
            case ENTERING -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.inCharge()) {
                    session = open;
                    ticksToTakeOver = partTicks;
                    millisToTakeOver = (System.nanoTime() - keyNanos) / 1_000_000L;
                    screenMovingAtTakeOver = movingOnScreen(mc);
                    readSandbox(open);
                    // The reading comes back on the server's thread; its result is in the report at the first tick of the next part.
                    go(Part.SANDBOX_RUN);
                } else if (partTicks > ENTER_WAIT_TICKS) {
                    run.check("in-the-sandbox", false, "the sandbox did not take over in " + partTicks
                            + " ticks: current=" + open + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case SANDBOX_RUN -> {
                if (session.isSimulationFrozenForTakeIn()) {
                    readSandbox(session);
                    if (partTicks > ACTION_TICKS) {
                        run.check("takeover-refresh-releases-simulation", false,
                                "the sandbox simulation was still frozen " + partTicks + " ticks after the change");
                    }
                    return this;
                }
                readSandbox(session);
                if (!counting) {
                    counting = true;
                    run.note("the change came " + ticksToTakeOver + " ticks (" + millisToTakeOver + " ms) after the key, with "
                            + screenMovingAtTakeOver + " moving pistons on the screen; the sandbox's server had " + serverMovingAtTakeOver
                            + " at its first reading; once unfrozen: " + describe(mc) + "; the sandbox's server, its first readings: "
                            + String.join(" | ", firstReadings));
                    return this;
                }
                look(mc);
                if (allSeen(serverSawRest, serverSawFar)) {
                    run.check("clocks-run-in-the-sandbox", true, "on the sandbox's server every block was seen at both its places " + partTicks
                            + " ticks after the change; " + describe(mc));
                    run.check("blocks-not-lost-at-takeover", serverLostReadings == 0, serverLostReadings + " of " + serverReadings
                            + " readings of the sandbox's server found a clock with neither its block nor a stroke in its two places");
                    run.check("moving-pistons-tick-in-the-sandbox", serverMovingSeen > 0,
                            "a moving piston's block entity was seen " + serverMovingSeen + " times in the clocks on the sandbox's server");
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                } else if (partTicks > RUN_WAIT_TICKS) {
                    run.check("clocks-run-in-the-sandbox", false, partTicks + " ticks after the change the sandbox's server had seen, at rest and far per clock, "
                            + seen(serverSawRest, serverSawFar) + ", readings with a clock without its block " + serverLostReadings + " of " + serverReadings
                            + "; " + describe(mc) + "; the sandbox's server, a tick a line, its first and last ticks: " + quoted(serverTrace));
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    run.check("left-the-sandbox", true, "the sandbox ended " + partTicks + " ticks after leaving was asked for");
                    beginCounting();
                    go(Part.REAL_AGAIN);
                } else if (partTicks > LEAVE_WAIT_TICKS) {
                    run.check("left-the-sandbox", false, "still in the sandbox " + partTicks + " ticks after leaving was asked for");
                }
            }
            case REAL_AGAIN -> {
                look(mc);
                if (allSeen(sawRest, sawFar)) {
                    run.check("clocks-go-on-on-the-real-server", true, "after leaving, every block was seen at both its places " + partTicks
                            + " ticks later; " + describe(mc));
                    if (round < properties.iterations()) return new PistonClockTest(this);
                    go(Part.CLEANING);
                } else if (partTicks > RUN_WAIT_TICKS) {
                    run.check("clocks-go-on-on-the-real-server", false, partTicks + " ticks after leaving, seen at rest and far per clock: "
                            + seen(sawRest, sawFar) + "; " + describe(mc));
                }
            }
            case CLEANING -> {
                if (partTicks == 1) {
                    // Clocks left running over the test spot would go on changing blocks under the next scenario.
                    mc.player.connection.sendCommand(fill("minecraft:air"));
                } else if (partTicks >= 10) {
                    boolean gone = clear(mc);
                    run.check("clocks-cleared", gone, gone ? "the build area is air on the real server" : describe(mc));
                    return null;
                }
            }
        }
        return this;
    }

    /** Forgets what the clocks did: the count of the part that runs them begins now. */
    private void beginCounting() {
        for (int i = 0; i < CLOCKS; i++) {
            sawRest[i] = false;
            sawFar[i] = false;
            serverSawRest[i] = false;
            serverSawFar[i] = false;
        }
        counting = false;
        serverMovingSeen = 0;
        serverLostReadings = 0;
        serverReadings = 0;
        serverMovingAtTakeOver = -1;
        serverTrace.clear();
        firstReadings.clear();
    }

    /** What the screen shows at the blocks' places: landed at rest or far. */
    private void look(Minecraft mc) {
        for (int i = 0; i < CLOCKS; i++) {
            sawRest[i] |= mc.level.getBlockState(rests.get(i)).is(Blocks.REDSTONE_BLOCK);
            sawFar[i] |= mc.level.getBlockState(fars.get(i)).is(Blocks.REDSTONE_BLOCK);
        }
    }

    private static boolean allSeen(boolean[] rest, boolean[] far) {
        for (int i = 0; i < CLOCKS; i++) {
            if (!rest[i] || !far[i]) {
                return false;
            }
        }
        return true;
    }

    /** Per clock, whether its block was seen at rest and far, for the report. */
    private static String seen(boolean[] rest, boolean[] far) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < CLOCKS; i++) {
            text.append(i == 0 ? "" : ", ").append("clock ").append(i).append(": rest ").append(rest[i]).append(", far ").append(far[i]);
        }
        return text.toString();
    }

    /** Whether nothing of the layouts is left. */
    private boolean clear(Minecraft mc) {
        for (int i = 0; i < CLOCKS; i++) {
            for (Placed placed : LAYOUT) {
                if (!mc.level.getBlockState(pistons.get(i).offset(placed.x(), placed.y(), placed.z())).isAir()) {
                    return false;
                }
            }
            if (!mc.level.getBlockState(rests.get(i)).isAir() || !mc.level.getBlockState(fars.get(i)).isAir()) {
                return false;
            }
        }
        return true;
    }

    private int movingOnScreen(Minecraft mc) {
        int moving = 0;
        for (BlockPos piston : pistons) {
            for (BlockPos at : BlockPos.betweenClosed(piston, piston.east(2))) {
                moving += mc.level.getBlockState(at).is(Blocks.MOVING_PISTON) ? 1 : 0;
            }
        }
        return moving;
    }

    /** One clock as the screen shows it now, for a line of the trace: its piston drawn out or in, what its block's places hold, and its wire's strength. */
    private String clockOnScreen(Minecraft mc, int clock) {
        return (out(mc.level, pistons.get(clock)) ? "P+" : "P-") + code(mc.level, rests.get(clock)) + code(mc.level, fars.get(clock))
                + "/" + power(mc.level.getBlockState(sensors.get(clock)));
    }

    /** The clocks as they are now, for the report: each piston drawn out or in, what its block's places hold, and how many moving pistons are on the screen. */
    private String describe(Minecraft mc) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < CLOCKS; i++) {
            text.append(i == 0 ? "" : "; ").append("clock ").append(i).append(": piston out=").append(out(mc.level, pistons.get(i)))
                    .append(", rest=").append(name(mc.level.getBlockState(rests.get(i)))).append(", far=").append(name(mc.level.getBlockState(fars.get(i))));
        }
        return text.append("; moving piston blocks=").append(movingOnScreen(mc)).toString();
    }

    /** Reads the clocks on the sandbox server's own thread, once a tick: whether each block is where it should be, and a line for the trace. */
    private void readSandbox(SandboxSession open) {
        SandboxServer server = open.server();
        if (server == null || server.isShutdown() || serverRead) {
            return;
        }
        serverRead = true;
        List<BlockPos> pistonsAt = List.copyOf(pistons);
        List<BlockPos> restsAt = List.copyOf(rests);
        List<BlockPos> farsAt = List.copyOf(fars);
        List<BlockPos> sensorsAt = List.copyOf(sensors);
        server.execute(() -> {
            try {
                ServerLevel level = server.sandboxLevel();
                int moving = 0;
                int lost = 0;
                StringBuilder line = new StringBuilder(level.getGameTime() % 1000 + ":");
                for (int i = 0; i < CLOCKS; i++) {
                    boolean restThere = level.getBlockState(restsAt.get(i)).is(Blocks.REDSTONE_BLOCK);
                    boolean farThere = level.getBlockState(farsAt.get(i)).is(Blocks.REDSTONE_BLOCK);
                    boolean stroke = level.getBlockEntity(restsAt.get(i)) instanceof PistonMovingBlockEntity
                            || level.getBlockEntity(farsAt.get(i)) instanceof PistonMovingBlockEntity;
                    for (BlockPos at : BlockPos.betweenClosed(pistonsAt.get(i), pistonsAt.get(i).east(2))) {
                        moving += level.getBlockEntity(at) instanceof PistonMovingBlockEntity ? 1 : 0;
                    }
                    serverSawRest[i] |= restThere;
                    serverSawFar[i] |= farThere;
                    if (!new Clock(restThere, farThere, stroke).blockSomewhere()) {
                        lost++;
                    }
                    line.append(' ').append(out(level, pistonsAt.get(i)) ? "P+" : "P-").append(code(level, restsAt.get(i))).append(code(level, farsAt.get(i)))
                            .append('/').append(power(level.getBlockState(sensorsAt.get(i))));
                }
                if (serverMovingAtTakeOver < 0) {
                    serverMovingAtTakeOver = moving;
                }
                if (firstReadings.size() < 3) {
                    StringBuilder detail = new StringBuilder(level.getGameTime() % 1000 + ":");
                    for (int i = 0; i < CLOCKS; i++) {
                        detail.append(' ').append(code(level, pistonsAt.get(i))).append(code(level, restsAt.get(i)))
                                .append(level.getBlockEntity(restsAt.get(i)) != null ? "e" : "-")
                                .append(code(level, farsAt.get(i))).append(level.getBlockEntity(farsAt.get(i)) != null ? "e" : "-");
                    }
                    firstReadings.add(detail.toString());
                }
                serverMovingSeen += moving;
                serverReadings++;
                serverLostReadings += lost > 0 ? 1 : 0;
                serverTrace.addLast(line.append(" m").append(moving).toString());
                while (serverTrace.size() > TRACE_TICKS) {
                    serverTrace.pollFirst();
                }
            } catch (RuntimeException ignored) {
                // The server may be stopping; the checks time out with what they had.
            } finally {
                serverRead = false;
            }
        });
    }

    /** One sign for what a place of a clock holds, for the sandbox's server: air, a moving piston, a piston head or the block. */
    private static String code(BlockGetter level, BlockPos at) {
        BlockState state = level.getBlockState(at);
        if (state.isAir()) {
            return ".";
        }
        if (state.is(Blocks.MOVING_PISTON)) {
            return "m";
        }
        if (state.is(Blocks.PISTON_HEAD)) {
            return "h";
        }
        return state.is(Blocks.REDSTONE_BLOCK) ? "R" : "?";
    }

    /** Whether a piston stands drawn out. */
    private static boolean out(BlockGetter level, BlockPos piston) {
        BlockState state = level.getBlockState(piston);
        return state.hasProperty(BlockStateProperties.EXTENDED) && state.getValue(BlockStateProperties.EXTENDED);
    }

    private static int power(BlockState wire) {
        return wire.hasProperty(BlockStateProperties.POWER) ? wire.getValue(BlockStateProperties.POWER) : -1;
    }

    private static String name(BlockState state) {
        return state.getBlock().getName().getString();
    }

    /** The trace's first lines and its last; a clock that stands still is seen at the end of it. */
    private static String quoted(ConcurrentLinkedDeque<String> trace) {
        List<String> all = List.copyOf(trace);
        if (all.size() <= TRACE_FIRST_QUOTED + TRACE_LAST_QUOTED) {
            return String.join(" | ", all);
        }
        List<String> some = new ArrayList<>(all.subList(0, TRACE_FIRST_QUOTED));
        some.add("...");
        some.addAll(all.subList(all.size() - TRACE_LAST_QUOTED, all.size()));
        return String.join(" | ", some);
    }

    private String fill(String state) {
        BlockPos from = corner.offset(MIN_X, MIN_Y, MIN_Z);
        BlockPos to = pistons.get(CLOCKS - 1).offset(MAX_X, MAX_Y, MAX_Z);
        return "fill " + from.getX() + " " + from.getY() + " " + from.getZ() + " " + to.getX() + " " + to.getY() + " " + to.getZ()
                + " " + state;
    }

    private void go(Part next) {
        part = next;
        partTicks = 0;
    }
}
