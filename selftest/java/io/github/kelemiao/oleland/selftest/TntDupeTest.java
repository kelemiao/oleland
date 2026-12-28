package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.RedstoneSide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Scenario "tntdupe": a TNT duper, a redstone machine that is exact about ticks. It is built on the real
 * test server and runs there; then the player goes into the sandbox, and the machine has to go on
 * duplicating there: pistons that are moving, redstone that is scheduled, TNT that is lit, all carried
 * over from whatever phase the machine was in when the key was pressed. What is done to it in the sandbox
 * must stay there.
 *
 * <p>The machine, everything relative to {@code origin}, the piston M: M pushes the slime A east. North of
 * A sits the slime SS; SS takes the TNT T (north of it) and the slime S5 below it along. S5's line east is
 * the slime SWb; north of S5 is the coral fan F, which hangs on the stone W east of it. When the piston
 * pushes, W is moved first and F is moved into W's place: F loses its support while it is still where it
 * was, breaks, and the update reaches T. T is powered by then: it is primed, and it is still moved as the
 * block the piston captured, so it comes back one block east and is pulled home afterwards. One TNT every
 * 32 ticks.
 *
 * <p>T is powered without being told. The wire X west of it is always powered by the redstone block behind
 * it. While the redstone block R sits north of X, X is a corner and does not point at T; when the helper
 * piston H above R pushes it down, X becomes a line that powers T. A wire that only changes its shape sends
 * no block update. The block of obsidian above X stops a primed TNT from drifting onto the rim of the
 * stone under X while it is in the air; such a TNT would sit there until it went off in the machine.
 *
 * <p>The clock is a torch ring: the standing torch powers the block above it, which reaches the torch's
 * support through repeaters and puts the torch out. Half a period is 16 ticks. The helper piston H is fed
 * by wire only, the piston M through two repeaters, so T is powered four ticks before the push.
 *
 * <p>Nothing carries power while the layout is laid, and the clock is started at the end by its torch. A
 * repeater set down by setblock does not look at its input, and it turns on when its first tick comes
 * without looking again: laid behind a wire that was on, the repeater in front of M stayed off until the
 * clock's first falling edge, then gave a pulse of two ticks, and M pushed without pulling back. So the
 * torch comes last, with the wire next to the clock block set again so that it reads the block: one rising
 * edge, and every repeater starts in the state its input says.
 *
 * <p>The first key is pressed as the third push arrives, and the sandbox takes charge between two
 * strokes. The second is pressed {@link #LATE_KEY_TICKS} ticks after a push is seen, which has the
 * sandbox's word come while the helper piston is pulling its block home. A stroke is told by the
 * real server in packets over three ticks, and what the piston moves is in none of them: the server
 * sends the piston's block event to players within 64 blocks only, and the machine stands 100 blocks
 * up, so the screen does not have it either. A change made in the middle of the stroke leaves the
 * sandbox the place the block left and no block (the code before the fix, six runs out of six at
 * this key: the redstone block never came back, the wire pointed at the TNT for good, and the TNT
 * was lit as it was pulled home). So the change waits for the stroke to be told whole, a few ticks.
 * {@code pistonclock} has the same stroke met in the middle by a machine near the player, where the
 * screen does have it.
 *
 * <p>While the machine runs, the scenario takes every primed TNT away within a few ticks, so that none of
 * them can go off in or near the machine. The launcher looks at the real server twice while a sandbox is
 * open and after the cleanup, see {@code run-selftest.ps1}. The machine as the screen shows it and as
 * the sandbox's server has it, a tick a line, is left next to the result in {@code result.txt.trace}.
 */
final class TntDupeTest implements Stage {
    /** One block of the layout, relative to the origin. */
    private record Placed(int x, int y, int z, String state) {
    }

    /** What the machine did since the count began, as the screen shows it. */
    private static final class Tally {
        /** The TNT entities counted as made, by id. */
        private final Set<Integer> counted = new HashSet<>();
        /** The fuse an entity had when it was last seen, by id. */
        private final Map<Integer, Integer> fuse = new HashMap<>();
        /** How many ticks each entity near the machine has been seen for, by id. */
        private final Map<Integer, Integer> life = new HashMap<>();
        private int arrivals;
        private int made;
        private int fuseTicks;
        private int sinceArrival;
        private int longestLife;
        private boolean movedHadTnt;

        /** Takes the machine as it is now: the state it is in is not a push, and the TNT already lit is not one made. */
        void prime(Minecraft mc, BlockPos origin, BlockPos tntMoved) {
            movedHadTnt = mc.level.getBlockState(tntMoved).is(Blocks.TNT);
            sinceArrival = 0;
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof PrimedTnt tnt && entity.distanceToSqr(origin.getCenter()) <= NEAR * NEAR) {
                    counted.add(tnt.getId());
                }
            }
        }

        /** A TNT block that arrives one block east of its rest position is a push; a TNT entity first seen with most of its fuse is one made. */
        void observe(Minecraft mc, BlockPos origin, BlockPos tntMoved) {
            boolean movedIsTnt = mc.level.getBlockState(tntMoved).is(Blocks.TNT);
            if (movedIsTnt && !movedHadTnt) {
                arrivals++;
                sinceArrival = 0;
            }
            movedHadTnt = movedIsTnt;
            sinceArrival++;
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof PrimedTnt tnt && entity.distanceToSqr(origin.getCenter()) <= NEAR * NEAR) {
                    int id = tnt.getId();
                    Integer before = fuse.put(id, tnt.getFuse());
                    if (before != null && tnt.getFuse() < before) {
                        fuseTicks++;
                    }
                    if (counted.add(id) && tnt.getFuse() >= FRESH_FUSE) {
                        made++;
                    }
                    int seen = life.merge(id, 1, Integer::sum);
                    longestLife = Math.max(longestLife, seen);
                }
            }
        }
    }

    /** Where the machine stands: 100 blocks over the player, far from what the other scenarios build. */
    private static final int HEIGHT = 100;
    private static final int COMMANDS_A_TICK = 8;
    private static final int ACTION_TICKS = 200;
    private static final int READY_WAIT_TICKS = 400;
    /** How many ticks after a push is seen the second key is pressed: the sandbox's word comes two or three ticks later, while the helper piston is pulling its block home, and the change then waits for that stroke. */
    private static final int LATE_KEY_TICKS = 9;
    private static final int ENTER_WAIT_TICKS = 400;
    private static final int LEAVE_WAIT_TICKS = 200;
    private static final long TIMEOUT_MILLIS = 180_000L;
    /** A TNT is counted as made by the machine when it is first seen with at least this much fuse left. */
    private static final int FRESH_FUSE = 60;
    private static final int WANTED = 3;
    private static final int SILENT_TICKS = 40;
    /** Primed TNT within this many blocks of the machine is taken away every few ticks. */
    private static final int NEAR = 12;
    private static final int TAKE_AWAY_EVERY_TICKS = 8;
    /** What a primed TNT may be seen for: taken away within a few ticks, it never lives long. */
    private static final int LINGER_TICKS = TAKE_AWAY_EVERY_TICKS * 4;
    /** The machine, then the clock and the two lines to the pistons, in the order they are laid down. */
    private static final List<Placed> LAYOUT = List.of(
            p(0, 0, 0, "minecraft:sticky_piston[facing=east]"),
            p(1, 0, 0, "minecraft:slime_block"),
            p(1, 0, -1, "minecraft:slime_block"),
            p(1, -1, -1, "minecraft:slime_block"),
            p(2, -1, -1, "minecraft:slime_block"),
            p(1, 0, -2, "minecraft:tnt"),
            p(2, -1, -2, "minecraft:smooth_stone"),
            p(1, -1, -2, "minecraft:dead_brain_coral_wall_fan[facing=west,waterlogged=false]"),
            p(0, -1, -2, "minecraft:smooth_stone"),
            p(0, 0, -2, "minecraft:redstone_wire"),
            p(0, 1, -2, "minecraft:obsidian"),
            p(0, 1, -3, "minecraft:sticky_piston[facing=down]"),
            p(0, 0, -3, "minecraft:redstone_block"),
            p(-1, 0, -2, "minecraft:redstone_block"),
            p(-1, -1, 0, "minecraft:smooth_stone"),
            p(-1, 0, 0, "minecraft:repeater[facing=west,delay=1]"),
            p(-13, -2, -2, "minecraft:smooth_stone"),
            p(-13, 0, -2, "minecraft:smooth_stone"),
            p(-14, -1, -2, "minecraft:smooth_stone"),
            p(-14, 0, -2, "minecraft:redstone_wire"),
            p(-15, -1, -2, "minecraft:smooth_stone"),
            p(-15, 0, -2, "minecraft:repeater[facing=east,delay=4]"),
            p(-16, -1, -2, "minecraft:smooth_stone"),
            p(-16, 0, -2, "minecraft:redstone_wire"),
            p(-17, -1, -2, "minecraft:smooth_stone"),
            p(-17, 0, -2, "minecraft:repeater[facing=east,delay=2]"),
            p(-18, -1, -2, "minecraft:smooth_stone"),
            p(-18, 0, -2, "minecraft:redstone_wire"),
            p(-18, -1, -1, "minecraft:smooth_stone"),
            p(-18, 0, -1, "minecraft:redstone_wire"),
            p(-18, -2, 0, "minecraft:smooth_stone"),
            p(-18, -1, 0, "minecraft:redstone_wire"),
            p(-18, -3, 1, "minecraft:smooth_stone"),
            p(-18, -2, 1, "minecraft:redstone_wire"),
            p(-17, -3, 1, "minecraft:smooth_stone"),
            p(-17, -2, 1, "minecraft:redstone_wire"),
            p(-16, -3, 1, "minecraft:smooth_stone"),
            p(-16, -2, 1, "minecraft:redstone_wire"),
            p(-15, -3, 1, "minecraft:smooth_stone"),
            p(-15, -2, 1, "minecraft:redstone_wire"),
            p(-14, -3, 1, "minecraft:smooth_stone"),
            p(-14, -2, 1, "minecraft:redstone_wire"),
            p(-13, -3, 1, "minecraft:smooth_stone"),
            p(-13, -2, 1, "minecraft:redstone_wire"),
            p(-13, -3, 0, "minecraft:smooth_stone"),
            p(-13, -2, 0, "minecraft:redstone_wire"),
            p(-13, -3, -1, "minecraft:smooth_stone"),
            p(-13, -2, -1, "minecraft:repeater[facing=south,delay=1]"),
            p(-14, -1, -3, "minecraft:smooth_stone"),
            p(-14, 0, -3, "minecraft:redstone_wire"),
            p(-13, -1, -3, "minecraft:smooth_stone"),
            p(-13, 0, -3, "minecraft:redstone_wire"),
            p(-12, -1, -3, "minecraft:smooth_stone"),
            p(-12, 0, -3, "minecraft:redstone_wire"),
            p(-11, -1, -3, "minecraft:smooth_stone"),
            p(-11, 0, -3, "minecraft:redstone_wire"),
            p(-10, -1, -3, "minecraft:smooth_stone"),
            p(-10, 0, -3, "minecraft:redstone_wire"),
            p(-9, -1, -3, "minecraft:smooth_stone"),
            p(-9, 0, -3, "minecraft:redstone_wire"),
            p(-9, -1, -2, "minecraft:smooth_stone"),
            p(-9, 0, -2, "minecraft:redstone_wire"),
            p(-8, -1, -2, "minecraft:smooth_stone"),
            p(-8, 0, -2, "minecraft:redstone_wire"),
            p(-7, -1, -2, "minecraft:smooth_stone"),
            p(-7, 0, -2, "minecraft:redstone_wire"),
            p(-8, -1, -1, "minecraft:smooth_stone"),
            p(-8, 0, -1, "minecraft:redstone_wire"),
            p(-8, -1, 0, "minecraft:smooth_stone"),
            p(-8, 0, 0, "minecraft:redstone_wire"),
            p(-7, -1, 0, "minecraft:smooth_stone"),
            p(-7, 0, 0, "minecraft:redstone_wire"),
            p(-6, -1, 0, "minecraft:smooth_stone"),
            p(-6, 0, 0, "minecraft:redstone_wire"),
            p(-8, -1, -3, "minecraft:smooth_stone"),
            p(-8, 0, -3, "minecraft:redstone_wire"),
            p(-7, -1, -3, "minecraft:smooth_stone"),
            p(-7, 0, -3, "minecraft:redstone_wire"),
            p(-6, -1, -3, "minecraft:smooth_stone"),
            p(-6, 0, -3, "minecraft:redstone_wire"),
            p(-5, 0, -3, "minecraft:smooth_stone"),
            p(-5, 1, -3, "minecraft:redstone_wire"),
            p(-4, 0, -3, "minecraft:smooth_stone"),
            p(-4, 1, -3, "minecraft:redstone_wire"),
            p(-3, 0, -3, "minecraft:smooth_stone"),
            p(-3, 1, -3, "minecraft:redstone_wire"),
            p(-2, 0, -3, "minecraft:smooth_stone"),
            p(-2, 1, -3, "minecraft:redstone_wire"),
            p(-1, 0, -3, "minecraft:smooth_stone"),
            p(-1, 1, -3, "minecraft:redstone_wire"),
            p(-4, -1, 0, "minecraft:smooth_stone"),
            p(-4, 0, 0, "minecraft:redstone_wire"),
            p(-3, -1, 0, "minecraft:smooth_stone"),
            p(-3, 0, 0, "minecraft:redstone_wire"),
            p(-2, -1, 0, "minecraft:smooth_stone"),
            p(-2, 0, 0, "minecraft:redstone_wire"),
            p(-5, -1, 0, "minecraft:smooth_stone"),
            p(-5, 0, 0, "minecraft:repeater[facing=west,delay=1]"));
    /** The start: the clock's torch, and the wire next to the clock block set again so that it reads the block. */
    private static final List<Placed> START = List.of(
            p(-13, -1, -2, "minecraft:redstone_torch"),
            p(-14, 0, -2, "minecraft:redstone_wire"));
    /** Where a scheduled tick is looked for on the sandbox server: the repeaters and the torch of the clock and of M's line. */
    private static final List<Placed> TICKING = List.of(
            p(-15, 0, -2, "minecraft:repeater"), p(-17, 0, -2, "minecraft:repeater"), p(-13, -2, -1, "minecraft:repeater"),
            p(-5, 0, 0, "minecraft:repeater"), p(-1, 0, 0, "minecraft:repeater"), p(-13, -1, -2, "minecraft:redstone_torch"));
    /** What the layout takes up with room for the piston's stroke and the marker: cleared first and last. */
    private static final int MIN_X = -18;
    private static final int MAX_X = 4;
    private static final int MIN_Y = -3;
    private static final int MAX_Y = 1;
    private static final int MIN_Z = -3;
    private static final int MAX_Z = 1;
    /** The wires of the clock and of M's line, whose strength the report gives in this order. */
    private static final List<Placed> WIRES = List.of(
            p(-14, 0, -2, "minecraft:redstone_wire"), p(-16, 0, -2, "minecraft:redstone_wire"), p(-18, 0, -2, "minecraft:redstone_wire"),
            p(-13, -2, 1, "minecraft:redstone_wire"), p(-14, 0, -3, "minecraft:redstone_wire"), p(-6, 0, 0, "minecraft:redstone_wire"),
            p(-2, 0, 0, "minecraft:redstone_wire"), p(-1, 1, -3, "minecraft:redstone_wire"));
    /** Where moving pistons are looked for on the sandbox server, around the pushed structure. */
    private static final int CORE_MIN_X = 0;
    private static final int CORE_MAX_X = 4;
    private static final int CORE_MIN_Y = -2;
    private static final int CORE_MAX_Y = 2;
    private static final int CORE_MIN_Z = -3;
    private static final int CORE_MAX_Z = 1;

    private static Placed p(int x, int y, int z, String state) {
        return new Placed(x, y, z, state);
    }

    private enum Part {
        CLEARING, BUILDING, STARTING, REAL_RUN, ENTERING, SANDBOX_RUN, SANDBOX_BREAK, BREAK_HEARD,
        LEAVING, REAL_AGAIN, SECOND_READY, SECOND_ENTERING, SECOND_RUN, SECOND_LEAVING, CLEANING, CLEAN_HEARD
    }

    private final SelfTestProperties properties;
    private Part part = Part.CLEARING;
    private int partTicks;
    private int laid;
    private BlockPos origin;
    private BlockPos piston;
    private BlockPos tnt;
    private BlockPos tntMoved;
    private BlockPos fan;
    private BlockPos wire;
    private BlockPos helper;
    private BlockPos helperBlock;
    /** Where the helper piston pushes its redstone block to. */
    private BlockPos rDown;
    private BlockPos clockTorch;
    private BlockPos marker;
    private SandboxSession session;
    private Tally tally = new Tally();
    /** What the sandbox server itself had, read on its own thread. */
    private volatile boolean serverSawRest;
    private volatile boolean serverSawMoved;
    private volatile boolean splitClock;
    private volatile int serverMovingSeen;
    private volatile int serverTicksSeen;
    private volatile boolean serverRead;
    /** How many ticks of the sandbox server's machine the report keeps. */
    private static final int TRACE_TICKS = 420;
    /** How many lines at the start and at the end of the sandbox server's trace the report quotes when the machine does not duplicate. */
    private static final int TRACE_FIRST_QUOTED = 60;
    private static final int TRACE_LAST_QUOTED = 120;
    /** How many lines of each trace are kept for the file the run leaves. */
    private static final int TRACE_KEPT = 3000;
    /** The clock as the sandbox server last had it, for the report when the machine stands still. */
    private volatile String serverClock = "";
    /** The machine as the sandbox server has it, one line a tick, the last few seconds: for the report when it does not duplicate. */
    private final java.util.concurrent.ConcurrentLinkedDeque<String> serverTrace = new java.util.concurrent.ConcurrentLinkedDeque<>();
    /** Every line of that trace while the first sandbox is run, and the machine as the screen shows it, one line a client tick: for the file. */
    private final java.util.concurrent.ConcurrentLinkedDeque<String> serverLines = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private final List<String> screenLines = new ArrayList<>();
    /** The key that was pressed last, in nanoseconds of {@link System#nanoTime}: the screen's lines say how long after it they are. */
    private long keyNanos;
    private int screenLinesKept;
    /** How many lines of the sandbox server's trace are kept for the file; used on that server's thread only. */
    private int serverLinesKept;
    /** How many ticks have passed since a push was seen before the second key. */
    private int lateTicks;
    private PretendServux pretend;
    private static final Placed DELAYED = p(-16, -3, 0, "minecraft:chest");
    /** Whether the count of the part that runs the machine has begun: at its first tick without the takeover freeze. */
    private boolean counting;

    TntDupeTest(SelfTestProperties properties) {
        this.properties = properties;
    }

    @Override
    public String name() {
        return "tntdupe/" + part;
    }

    @Override
    public long timeoutMillis() {
        return TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        if (pretend != null) {
            pretend.answer();
        }
        if (part != Part.CLEARING && part != Part.BUILDING && part != Part.STARTING && screenLines.size() < TRACE_KEPT) {
            SandboxSession open = SandboxSession.current();
            screenLines.add((System.nanoTime() - keyNanos) / 1_000_000L + "ms t" + mc.level.getGameTime() + " " + part + "/" + partTicks
                    + (open != null && open.inCharge() ? " in-charge" : "")
                    + (open != null && open.isSimulationFrozenForTakeIn() ? " frozen" : "")
                    + " " + describe(mc) + ", R below " + name(mc.level.getBlockState(rDown)) + ", fan " + name(mc.level.getBlockState(fan)));
        }
        switch (part) {
            case CLEARING -> {
                if (partTicks == 1) {
                    origin = mc.player.blockPosition().offset(2, HEIGHT, -2);
                    piston = at(0, 0, 0);
                    tnt = at(1, 0, -2);
                    tntMoved = tnt.east();
                    fan = at(1, -1, -2);
                    wire = at(0, 0, -2);
                    helper = at(0, 1, -3);
                    helperBlock = at(0, 0, -3);
                    rDown = at(0, -1, -3);
                    clockTorch = at(-13, -1, -2);
                    marker = at(MAX_X, 0, 0);
                    mc.player.connection.sendCommand(fill("minecraft:air"));
                    run.note("the machine stands at " + origin + ", 100 blocks up; the TNT it makes falls into the void below the world");
                } else if (partTicks >= 6) {
                    go(Part.BUILDING);
                }
            }
            case BUILDING -> {
                // The world is used by every scenario: what an earlier run left up there has to be gone
                // before the first block is laid.
                if (laid == 0) {
                    boolean clear = mc.level.getBlockState(piston).isAir() && mc.level.getBlockState(tnt).isAir()
                            && mc.level.getBlockState(fan).isAir() && mc.level.getBlockState(wire).isAir()
                            && mc.level.getBlockState(clockTorch).isAir() && mc.level.getBlockState(marker).isAir();
                    if (!clear) {
                        if (partTicks > 10) {
                            run.check("build-area-clear", false, "after the fill: piston " + mc.level.getBlockState(piston)
                                    + ", T " + mc.level.getBlockState(tnt) + ", fan " + mc.level.getBlockState(fan) + ", X "
                                    + mc.level.getBlockState(wire) + ", clock torch " + mc.level.getBlockState(clockTorch)
                                    + ", marker " + mc.level.getBlockState(marker));
                        }
                        return this;
                    }
                }
                int budget = COMMANDS_A_TICK;
                while (laid < LAYOUT.size() && budget-- > 0) {
                    Placed placed = LAYOUT.get(laid++);
                    mc.player.connection.sendCommand("setblock " + coords(placed) + " " + placed.state());
                }
                if (laid >= LAYOUT.size()) {
                    mc.player.connection.sendCommand("setblock " + coords(DELAYED) + " " + DELAYED.state());
                    go(Part.STARTING);
                }
            }
            case STARTING -> {
                // Two ticks for the last batch to arrive, then the machine has to stand complete and at rest.
                boolean complete = mc.level.getBlockState(piston).is(Blocks.STICKY_PISTON) && tntAtRest(mc)
                        && mc.level.getBlockState(fan).is(Blocks.DEAD_BRAIN_CORAL_WALL_FAN)
                        && mc.level.getBlockState(wire).is(Blocks.REDSTONE_WIRE)
                        && mc.level.getBlockState(helper).is(Blocks.STICKY_PISTON)
                        && mc.level.getBlockState(helperBlock).is(Blocks.REDSTONE_BLOCK)
                        && mc.level.getBlockState(clockTorch).isAir();
                boolean atRest = complete && !isExtended(mc, piston) && !isExtended(mc, helper);
                if (atRest && partTicks >= 3) {
                    run.check("machine-built-and-at-rest", true, "the layout of " + LAYOUT.size() + " blocks stands complete and "
                            + "nothing moves or is powered " + partTicks + " ticks after the last block: " + describe(mc));
                    tally = new Tally();
                    tally.prime(mc, origin, tntMoved);
                    for (Placed placed : START) {
                        mc.player.connection.sendCommand("setblock " + coords(placed) + " " + placed.state());
                    }
                    go(Part.REAL_RUN);
                } else if (partTicks > 10) {
                    run.check("machine-built-and-at-rest", false, partTicks + " ticks after the last block, complete=" + complete
                            + ": " + describe(mc) + ", fan " + mc.level.getBlockState(fan) + ", helper "
                            + mc.level.getBlockState(helper) + ", R " + mc.level.getBlockState(helperBlock) + ", clock torch "
                            + mc.level.getBlockState(clockTorch));
                }
            }
            case REAL_RUN -> {
                observe(mc);
                if (tally.arrivals >= WANTED && tally.made >= WANTED) {
                    run.check("duplicates-on-the-real-server", true, tally.arrivals + " pushes and " + tally.made
                            + " TNT made " + partTicks + " ticks after the clock was started; " + describe(mc));
                    pretend = new PretendServux(2, mc.level.registryAccess(), mc.getConnection());
                    pretend.answerWhatItFinds(mc.level);
                    pretend.hold(pos(DELAYED), 24);
                    pretend.saysWhatItIs();
                    keyNanos = System.nanoTime();
                    boolean asked = SandboxManager.enter();
                    run.check("sandbox-asked-for", asked || SandboxSession.current() != null,
                            "opened=" + asked + ", current=" + SandboxSession.current() + ", failure=" + SandboxSession.lastFailure());
                    run.note("at the key: " + describe(mc));
                    go(Part.ENTERING);
                } else if (partTicks > ACTION_TICKS * 2) {
                    run.check("duplicates-on-the-real-server", false, partTicks + " ticks after the clock was started: "
                            + tally.arrivals + " pushes, " + tally.made + " TNT made; " + describe(mc));
                }
            }
            case ENTERING -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    session = open;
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
                                "the sandbox simulation was still frozen " + partTicks + " ticks after the key");
                    }
                    return this;
                }
                if (!counting) {
                    counting = true;
                    // The machine ran on the real server until the key: the state it is in now is not a push,
                    // and the TNT that is lit already was not made here. The simulation may be frozen for
                    // the takeover refresh when the sandbox first says it is in charge.
                    tally = new Tally();
                    tally.prime(mc, origin, tntMoved);
                    run.note("once in charge: " + describe(mc));
                    readSandbox(session);
                    return this;
                }
                readSandbox(session);
                observe(mc);
                if (tally.arrivals >= WANTED && tally.made >= WANTED && tally.made == tally.arrivals) {
                    run.check("machine-chunks-resume-together", !splitClock, "split clock=" + splitClock);
                    run.check("machine-waited-for-servux", pretend.answeredAtTick(pos(DELAYED)) >= 24
                                    && session.heldUntilTold() > 0,
                            "chest answered on tick " + pretend.answeredAtTick(pos(DELAYED))
                                    + ", simulation held " + session.heldUntilTold() + " times");
                    run.check("duplicates-in-the-sandbox", true, tally.arrivals + " pushes and " + tally.made
                            + " TNT made " + partTicks + " ticks after the sandbox took charge; " + describe(mc));
                    run.check("moving-pistons-tick-in-the-sandbox", serverMovingSeen > 0,
                            "a moving piston's block entity was seen " + serverMovingSeen + " times in the machine on the sandbox server");
                    run.check("scheduled-ticks-run-in-the-sandbox", serverTicksSeen > 0,
                            "a scheduled tick was seen " + serverTicksSeen + " times on the sandbox server's repeaters and torch");
                    run.check("tnt-fuse-runs-in-the-sandbox", tally.fuseTicks > 0, "the fuse of a TNT went down " + tally.fuseTicks + " times");
                    run.check("primed-tnt-taken-away", tally.longestLife <= LINGER_TICKS, "a primed TNT was seen for at most "
                            + tally.longestLife + " ticks near the machine; it is taken away every " + TAKE_AWAY_EVERY_TICKS);
                    writeTrace("duplicates-in-the-sandbox passed, " + partTicks + " ticks after the sandbox took charge");
                    go(Part.SANDBOX_BREAK);
                } else if (partTicks > ACTION_TICKS * 2) {
                    writeTrace("duplicates-in-the-sandbox failed, " + partTicks + " ticks after the sandbox took charge");
                    run.check("duplicates-in-the-sandbox", false, partTicks + " ticks after the key: " + tally.arrivals
                            + " pushes, " + tally.made + " TNT made; " + describe(mc) + "; on the sandbox server: T at rest seen="
                            + serverSawRest + ", T one east seen=" + serverSawMoved + ", moving pistons seen=" + serverMovingSeen
                            + "; the sandbox server's machine, its first and last ticks, a tick a line: " + quoted(serverTrace));
                }
            }
            case SANDBOX_BREAK -> {
                if (partTicks == 1) {
                    tally = new Tally();
                    tally.prime(mc, origin, tntMoved);
                    SandboxSession open = session;
                    open.server().execute(() -> {
                        try {
                            ServerLevel level = open.server().sandboxLevel();
                            level.setBlock(piston, Blocks.AIR.defaultBlockState(), 3);
                            level.setBlock(marker, Blocks.EMERALD_BLOCK.defaultBlockState(), 3);
                        } catch (RuntimeException ignored) {
                        }
                    });
                    run.state("TNTDUPE_BROKEN",
                            "pistonX", Integer.toString(piston.getX()), "pistonY", Integer.toString(piston.getY()),
                            "pistonZ", Integer.toString(piston.getZ()),
                            "markerX", Integer.toString(marker.getX()), "markerY", Integer.toString(marker.getY()),
                            "markerZ", Integer.toString(marker.getZ()));
                }
                // The real server goes on running its own copy of the machine while the sandbox is open; what
                // it sends for the piston's place must not overwrite the local simulation, so the place has
                // to stay air on the screen. (The launcher looks at the real server's piston next.)
                observe(mc);
                boolean stopped = tally.sinceArrival >= SILENT_TICKS && mc.level.getBlockState(piston).isAir()
                        && tally.made == 0;
                if (stopped) {
                    run.check("break-stops-the-sandbox-machine", true,
                            "the piston taken out in the sandbox left it " + SILENT_TICKS + " ticks without a push and without a TNT made; "
                                    + session.ownedRealUpdatesIgnored() + " real-server updates for sandbox-owned positions were ignored");
                    go(Part.BREAK_HEARD);
                } else if (partTicks > ACTION_TICKS) {
                    run.check("break-stops-the-sandbox-machine", false,
                            "after " + partTicks + " ticks: piston " + mc.level.getBlockState(piston) + ", " + tally.sinceArrival
                                    + " ticks since the last push, " + tally.made + " TNT made, real updates ignored="
                                    + session.ownedRealUpdatesIgnored());
                }
            }
            case BREAK_HEARD -> {
                if (fileSays(properties.ackFile(), "break-ok")) {
                    run.check("real-machine-untouched-while-in-the-sandbox", true,
                            "the launcher found the piston still on the real server and the marker's place air there, with the sandbox open");
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                } else if (partTicks > ACTION_TICKS) {
                    run.check("real-machine-untouched-while-in-the-sandbox", false,
                            "the launcher did not confirm the real machine within " + partTicks + " ticks");
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    boolean intact = intact(mc);
                    if (intact || partTicks > 40) {
                        run.check("real-machine-intact-after-leaving", intact, describe(mc) + ", piston " + mc.level.getBlockState(piston)
                                + ", fan " + mc.level.getBlockState(fan) + ", marker " + mc.level.getBlockState(marker));
                        tally = new Tally();
                        tally.prime(mc, origin, tntMoved);
                        go(Part.REAL_AGAIN);
                    }
                } else if (partTicks > LEAVE_WAIT_TICKS) {
                    run.check("left-the-sandbox", false, "still in the sandbox " + partTicks + " ticks after leaving was asked for");
                }
            }
            case REAL_AGAIN -> {
                observe(mc);
                if (tally.arrivals >= 2 && tally.made >= 2) {
                    run.check("duplicates-again-on-the-real-server", true, tally.arrivals + " pushes and " + tally.made
                            + " TNT made " + partTicks + " ticks after coming back");
                    go(Part.SECOND_READY);
                } else if (partTicks > ACTION_TICKS * 2) {
                    run.check("duplicates-again-on-the-real-server", false, partTicks + " ticks after coming back: "
                            + tally.arrivals + " pushes, " + tally.made + " TNT made; " + describe(mc));
                }
            }
            case SECOND_READY -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    if (!counting) {
                        counting = true;
                        tally = new Tally();
                        tally.prime(mc, origin, tntMoved);
                    }
                    // The first key came between two strokes. This one comes once a push is seen and
                    // LATE_KEY_TICKS ticks more: about as the sandbox takes charge, the helper piston is
                    // pulling its block home.
                    observe(mc);
                    if (tally.arrivals >= 1 && tally.made >= 1) {
                        lateTicks++;
                    }
                    if (lateTicks >= LATE_KEY_TICKS) {
                        keyNanos = System.nanoTime();
                        boolean asked = SandboxManager.enter();
                        run.check("second-sandbox-asked-for", asked || SandboxSession.current() != null,
                                "opened=" + asked + ", current=" + SandboxSession.current() + ", failure=" + SandboxSession.lastFailure());
                        run.note("at the second key, " + lateTicks + " ticks after a push was seen: " + describe(mc));
                        go(Part.SECOND_ENTERING);
                    } else if (partTicks > READY_WAIT_TICKS) {
                        run.check("second-sandbox-ready", false, "no push was seen " + partTicks + " ticks after leaving the first, with "
                                + tally.arrivals + " pushes and " + tally.made + " TNT made; " + describe(mc));
                    }
                } else if (partTicks > READY_WAIT_TICKS) {
                    run.check("second-sandbox-ready", false, "no sandbox was made ready " + partTicks + " ticks after leaving the first");
                }
            }
            case SECOND_ENTERING -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    session = open;
                    go(Part.SECOND_RUN);
                } else if (partTicks > ENTER_WAIT_TICKS) {
                    run.check("in-the-second-sandbox", false, "the second sandbox did not take over in " + partTicks
                            + " ticks: current=" + open + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case SECOND_RUN -> {
                if (session.isSimulationFrozenForTakeIn()) {
                    if (partTicks > ACTION_TICKS) {
                        run.check("second-takeover-refresh-releases-simulation", false,
                                "the second sandbox's simulation was still frozen " + partTicks + " ticks after the key");
                    }
                    return this;
                }
                if (!counting) {
                    counting = true;
                    // The machine was running before the key: the state it is in now is not a push.
                    tally = new Tally();
                    tally.prime(mc, origin, tntMoved);
                    run.note("once in charge of the second sandbox: " + describe(mc));
                    readSandbox(session);
                    return this;
                }
                readSandbox(session);
                observe(mc);
                if (tally.arrivals >= WANTED && tally.made >= WANTED && tally.made == tally.arrivals) {
                    run.check("duplicates-in-the-second-sandbox", true, tally.arrivals + " pushes and " + tally.made
                            + " TNT made " + partTicks + " ticks after the second key");
                    SandboxManager.requestReturn();
                    go(Part.SECOND_LEAVING);
                } else if (partTicks > ACTION_TICKS * 2) {
                    writeTrace("duplicates-in-the-second-sandbox failed, " + partTicks + " ticks after the second key");
                    run.check("duplicates-in-the-second-sandbox", false, partTicks + " ticks after the second key: "
                            + tally.arrivals + " pushes, " + tally.made + " TNT made; " + describe(mc)
                            + "; the sandbox server's machine, its first and last ticks, a tick a line: " + quoted(serverTrace));
                }
            }
            case SECOND_LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    run.check("left-the-second-sandbox", true, "the second sandbox ended " + partTicks + " ticks after leaving was asked for");
                    go(Part.CLEANING);
                } else if (partTicks > LEAVE_WAIT_TICKS) {
                    run.check("left-the-second-sandbox", false, "still in the second sandbox " + partTicks + " ticks after leaving was asked for");
                }
            }
            case CLEANING -> {
                if (partTicks == 1) {
                    // A machine left running above the test spot would go on changing blocks under the next
                    // scenario, and the TNT it made has 80 ticks to go.
                    mc.player.connection.sendCommand("kill @e[type=minecraft:tnt]");
                    mc.player.connection.sendCommand(fill("minecraft:air"));
                } else if (partTicks >= 8) {
                    BlockState pistonState = mc.level.getBlockState(piston);
                    boolean gone = pistonState.isAir() && mc.level.getBlockState(tnt).isAir() && mc.level.getBlockState(fan).isAir()
                            && mc.level.getBlockState(clockTorch).isAir() && mc.level.getBlockState(marker).isAir();
                    run.check("dupe-cleared", gone, "piston " + pistonState + ", T " + mc.level.getBlockState(tnt) + ", fan "
                            + mc.level.getBlockState(fan) + ", clock torch " + mc.level.getBlockState(clockTorch) + ", marker "
                            + mc.level.getBlockState(marker));
                    run.state("TNTDUPE_CLEANED",
                            "x1", Integer.toString(origin.getX() + MIN_X), "y1", Integer.toString(origin.getY() + MIN_Y),
                            "z1", Integer.toString(origin.getZ() + MIN_Z),
                            "x2", Integer.toString(origin.getX() + MAX_X), "y2", Integer.toString(origin.getY() + MAX_Y),
                            "z2", Integer.toString(origin.getZ() + MAX_Z));
                    go(Part.CLEAN_HEARD);
                }
            }
            case CLEAN_HEARD -> {
                if (fileSays(properties.ackFile(), "clean-ok")) {
                    run.check("real-server-clean", true,
                            "the launcher found the build area air and no TNT on the real server after the cleanup");
                    writeTrace("the run is over");
                    return null;
                } else if (partTicks > ACTION_TICKS) {
                    run.check("real-server-clean", false, "the launcher did not confirm the cleanup within " + partTicks + " ticks");
                }
            }
        }
        return this;
    }

    /** Counts what the machine did since the tick before, and takes the primed TNT away now and then. */
    private void observe(Minecraft mc) {
        tally.observe(mc, origin, tntMoved);
        // In two steps four ticks apart: a TNT is tagged first and killed only once it is tagged. One that
        // is killed in the tick after it appeared can be shown to the screen and taken from it between
        // two of the screen's ticks, and then it is never seen here: 12 pushes were counted as 7 TNT.
        String near = "execute positioned " + origin.getX() + " " + origin.getY() + " " + origin.getZ()
                + " run ";
        if (partTicks % TAKE_AWAY_EVERY_TICKS == 0) {
            mc.player.connection.sendCommand(near + "tag @e[type=minecraft:tnt,distance=.." + NEAR
                    + ",tag=!oleland_seen] add oleland_seen");
        } else if (partTicks % TAKE_AWAY_EVERY_TICKS == TAKE_AWAY_EVERY_TICKS / 2) {
            mc.player.connection.sendCommand(near + "kill @e[type=minecraft:tnt,distance=.." + NEAR
                    + ",tag=oleland_seen]");
        }
    }

    /** The machine at its rest position, as the launcher sees it on the real server: M, T, F and X in place, the marker's place empty. */
    private boolean intact(Minecraft mc) {
        return mc.level.getBlockState(piston).is(Blocks.STICKY_PISTON) && tntAtRest(mc)
                && mc.level.getBlockState(fan).is(Blocks.DEAD_BRAIN_CORAL_WALL_FAN)
                && mc.level.getBlockState(marker).isAir();
    }

    private boolean tntAtRest(Minecraft mc) {
        return mc.level.getBlockState(tnt).is(Blocks.TNT);
    }

    private static boolean extended(ServerLevel level, BlockPos piston) {
        BlockState state = level.getBlockState(piston);
        return state.hasProperty(BlockStateProperties.EXTENDED) && state.getValue(BlockStateProperties.EXTENDED);
    }

    private static boolean isExtended(Minecraft mc, BlockPos piston) {
        BlockState state = mc.level.getBlockState(piston);
        return state.hasProperty(BlockStateProperties.EXTENDED) && state.getValue(BlockStateProperties.EXTENDED);
    }

    /** What the machine is doing right now, for the report. */
    private String describe(Minecraft mc) {
        BlockState wireState = mc.level.getBlockState(wire);
        StringBuilder text = new StringBuilder("M extended=").append(isExtended(mc, piston))
                .append(", H extended=").append(isExtended(mc, helper))
                .append(", R at its rest position=").append(mc.level.getBlockState(helperBlock).is(Blocks.REDSTONE_BLOCK))
                .append(", X points at T=").append(pointsEast(wireState))
                .append(", X=").append(sides(wireState))
                .append(", R's place=").append(name(mc.level.getBlockState(helperBlock)))
                .append(", T at rest=").append(name(mc.level.getBlockState(tnt)))
                .append(", T one east=").append(name(mc.level.getBlockState(tntMoved)));
        int moving = 0;
        for (BlockPos pos : BlockPos.betweenClosed(at(CORE_MIN_X, CORE_MIN_Y, CORE_MIN_Z), at(CORE_MAX_X, CORE_MAX_Y, CORE_MAX_Z))) {
            moving += mc.level.getBlockState(pos).is(Blocks.MOVING_PISTON) ? 1 : 0;
        }
        text.append(", moving piston blocks=").append(moving);
        List<String> lit = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof PrimedTnt tntEntity
                    && tntEntity.distanceToSqr(origin.getCenter()) <= NEAR * NEAR) {
                lit.add("id " + tntEntity.getId() + " fuse " + tntEntity.getFuse() + " y "
                        + String.format(Locale.ROOT, "%.1f", tntEntity.getY()));
            }
        }
        return text.append(", primed TNT=").append(lit).toString();
    }

    private static boolean pointsEast(BlockState wire) {
        return wire.hasProperty(RedStoneWireBlock.EAST) && wire.getValue(RedStoneWireBlock.EAST) == RedstoneSide.SIDE;
    }

    /** The four sides of a wire, as n/e/s/w with + for a connection, - for none and u for up. */
    private static String sides(BlockState wire) {
        if (!wire.hasProperty(RedStoneWireBlock.EAST)) {
            return name(wire);
        }
        StringBuilder text = new StringBuilder();
        for (var side : List.of(Map.entry("n", RedStoneWireBlock.NORTH), Map.entry("e", RedStoneWireBlock.EAST),
                Map.entry("s", RedStoneWireBlock.SOUTH), Map.entry("w", RedStoneWireBlock.WEST))) {
            text.append(side.getKey()).append(switch (wire.getValue(side.getValue())) {
                case SIDE -> "+";
                case UP -> "u";
                case NONE -> "-";
            });
        }
        return text.toString();
    }

    private static String name(BlockState state) {
        return state.getBlock().getName().getString();
    }

    /** One sign for what a place of the machine holds, for the sandbox server's trace: air, a moving piston, the piston head, the redstone block, TNT or the fan. */
    private static String code(BlockState state) {
        if (state.isAir()) {
            return ".";
        }
        if (state.is(Blocks.MOVING_PISTON)) {
            return "m";
        }
        if (state.is(Blocks.PISTON_HEAD)) {
            return "h";
        }
        if (state.is(Blocks.REDSTONE_BLOCK)) {
            return "R";
        }
        if (state.is(Blocks.TNT)) {
            return "T";
        }
        if (state.is(Blocks.DEAD_BRAIN_CORAL_WALL_FAN)) {
            return "F";
        }
        return state.is(Blocks.STICKY_PISTON) ? "P" : "?";
    }

    /** The trace's first lines, where the sandbox took over, and its last; the whole of it is in the trace file. */
    private static String quoted(java.util.concurrent.ConcurrentLinkedDeque<String> trace) {
        List<String> all = new ArrayList<>(trace);
        if (all.size() <= TRACE_FIRST_QUOTED + TRACE_LAST_QUOTED) {
            return String.join(" | ", all);
        }
        List<String> some = new ArrayList<>(all.subList(0, TRACE_FIRST_QUOTED));
        some.add("...");
        some.addAll(all.subList(all.size() - TRACE_LAST_QUOTED, all.size()));
        return String.join(" | ", some);
    }

    /** Leaves the trace of the run next to its result: the machine as the screen showed it and as the sandbox's server had it. */
    private void writeTrace(String howItStands) {
        Path result = properties.resultFile();
        if (result == null || result.getFileName() == null) {
            return;
        }
        List<String> lines = new ArrayList<>();
        lines.add("tntdupe: " + howItStands);
        lines.add("the screen, a client tick a line: milliseconds after the key, the screen's game time, the part and its tick, then the machine");
        lines.addAll(screenLines);
        lines.add("the sandbox's server, a tick a line: its game time, M and H extended, the wire X, the TNT at rest (T) or one east (U),"
                + " then where the helper's block rests, where it is pushed to, and the fan, then the clock");
        lines.addAll(serverLines);
        try {
            Files.write(result.resolveSibling(result.getFileName() + ".trace"), lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // The trace is to look into a run afterwards; the result does not depend on it.
        }
    }

    /** Reads the machine on the sandbox server's own thread, once a tick: what the screen shows has to agree with it. */
    private void readSandbox(SandboxSession open) {
        SandboxServer server = open.server();
        if (server == null || server.isShutdown() || serverRead) {
            return;
        }
        serverRead = true;
        BlockPos tntAt = tnt;
        BlockPos movedAt = tntMoved;
        BlockPos coreFrom = at(CORE_MIN_X, CORE_MIN_Y, CORE_MIN_Z);
        BlockPos coreTo = at(CORE_MAX_X, CORE_MAX_Y, CORE_MAX_Z);
        List<BlockPos> ticking = new ArrayList<>();
        for (Placed placed : TICKING) {
            ticking.add(pos(placed));
        }
        BlockPos pistonAt = piston;
        BlockPos helperAt = helper;
        BlockPos wireAt = wire;
        BlockPos rRestAt = helperBlock;
        BlockPos rDownAt = rDown;
        BlockPos fanAt = fan;
        server.execute(() -> {
            try {
                ServerLevel level = server.sandboxLevel();
                // The delayed chest is one chunk west of the piston, outside the eastern
                // neighbour's Servux ring. Both ends of the stroke must still resume together.
                if (!open.isSimulationFrozenForTakeIn()) {
                    splitClock |= SandboxSession.chunkMayTick(level, new ChunkPos(pistonAt).toLong())
                            != SandboxSession.chunkMayTick(level, new ChunkPos(pistonAt.east(4)).toLong());
                }
                serverSawRest |= level.getBlockState(tntAt).is(Blocks.TNT);
                serverSawMoved |= level.getBlockState(movedAt).is(Blocks.TNT);
                int moving = 0;
                for (BlockPos pos : BlockPos.betweenClosed(coreFrom, coreTo)) {
                    moving += level.getBlockEntity(pos) instanceof PistonMovingBlockEntity ? 1 : 0;
                }
                serverMovingSeen += moving;
                int scheduled = 0;
                StringBuilder clock = new StringBuilder();
                for (BlockPos pos : ticking) {
                    BlockState state = level.getBlockState(pos);
                    boolean tick = level.getBlockTicks().hasScheduledTick(pos, state.getBlock());
                    scheduled += tick ? 1 : 0;
                    clock.append(state.getBlock() == Blocks.REPEATER
                            ? (state.getValue(BlockStateProperties.POWERED) ? "on" : "off")
                            : (state.getValue(BlockStateProperties.LIT) ? "lit" : "out")).append(tick ? "(tick) " : " ");
                }
                for (Placed placed : WIRES) {
                    BlockPos pos = pos(placed);
                    BlockState state = level.getBlockState(pos);
                    clock.append(state.hasProperty(RedStoneWireBlock.POWER) ? state.getValue(RedStoneWireBlock.POWER) : "x").append(' ');
                }
                serverClock = clock.toString().trim();
                serverTicksSeen += scheduled;
                BlockState wireState = level.getBlockState(wireAt);
                String line = level.getGameTime() % 1000 + ":"
                        + (extended(level, pistonAt) ? "M+" : "M-") + (extended(level, helperAt) ? "H+" : "H-")
                        + "X" + sides(wireState)
                        + (level.getBlockState(tntAt).is(Blocks.TNT) ? "T" : level.getBlockState(movedAt).is(Blocks.TNT) ? "U" : ".")
                        + " R" + code(level.getBlockState(rRestAt)) + "r" + code(level.getBlockState(rDownAt))
                        + "f" + code(level.getBlockState(fanAt))
                        + " " + serverClock;
                serverTrace.addLast(line);
                while (serverTrace.size() > TRACE_TICKS) {
                    serverTrace.pollFirst();
                }
                if (serverLinesKept < TRACE_KEPT) {
                    serverLinesKept++;
                    serverLines.addLast(line);
                }
            } catch (RuntimeException ignored) {
                // The server may be stopping; the checks time out with what they had.
            } finally {
                serverRead = false;
            }
        });
    }

    private BlockPos pos(Placed placed) {
        return at(placed.x(), placed.y(), placed.z());
    }

    /** The block's coordinates as a command takes them. */
    private String coords(Placed placed) {
        BlockPos pos = pos(placed);
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private BlockPos at(int x, int y, int z) {
        return origin.offset(x, y, z);
    }

    private String fill(String state) {
        BlockPos from = at(MIN_X, MIN_Y, MIN_Z);
        BlockPos to = at(MAX_X, MAX_Y, MAX_Z);
        return "fill " + from.getX() + " " + from.getY() + " " + from.getZ() + " " + to.getX() + " " + to.getY() + " " + to.getZ()
                + " " + state;
    }

    private static boolean fileSays(Path file, String word) {
        if (file == null || !Files.isRegularFile(file)) {
            return false;
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8).contains(word);
        } catch (IOException e) {
            return false;
        }
    }

    private void go(Part next) {
        part = next;
        partTicks = 0;
        counting = false;
        lateTicks = 0;
    }
}
