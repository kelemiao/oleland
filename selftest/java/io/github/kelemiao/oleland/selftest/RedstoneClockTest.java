package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.Arrays;

/** An observer pair drives a two-delay repeater across a chunk border, with no moving blocks or TNT. */
final class RedstoneClockTest implements Stage {
    private static final String[] ROW = {
            "observer[facing=east]", "observer[facing=west]", "redstone_wire",
            "repeater[facing=west,delay=2]", "redstone_wire", "comparator[facing=west]",
            "redstone_wire", "stone", "redstone_wall_torch[facing=east]", "redstone_lamp"
    };
    private static final int[] CHECK = {0, 1, 3, 5, 6, 8, 9};
    private final int[] changes = new int[CHECK.length];
    private final Object[] previous = new Object[CHECK.length];
    private BlockPos start;
    private int ticks, split, invalid, leaving, lowTicks;
    private boolean requested;
    private volatile int samples;
    private final StringBuilder steadyTrace = new StringBuilder();
    private final StringBuilder original = new StringBuilder();
    private final StringBuilder local = new StringBuilder();
    private static char pair(net.minecraft.world.level.BlockGetter level, BlockPos base) {
        return (char) ('0' + (level.getBlockState(base).getValue(BlockStateProperties.POWERED) ? 1 : 0)
                + (level.getBlockState(base.east()).getValue(BlockStateProperties.POWERED) ? 2 : 0));
    }

    public String name() { return "redstoneclock"; }
    public long timeoutMillis() { return 120000; }

    private void measure(MinecraftServer server) {
        SandboxSession session = SandboxSession.current();
        if (session == null || session.server() != server || !session.inCharge()
                || session.isSimulationFrozenForTakeIn() || samples >= 109) return;
        var level = session.server().sandboxLevel();
        boolean left = SandboxSession.chunkMayTick(level, new ChunkPos(start).toLong());
        boolean right = SandboxSession.chunkMayTick(level, new ChunkPos(start.east(9)).toLong());
        if (left != right) split++;
        if (!left || !right) return;
        if (samples < 36) local.append(pair(level, start));
        BlockPos pos = start.east(5);
        if (!level.getBlockState(pos.east()).hasProperty(BlockStateProperties.POWER)
                || !(level.getBlockEntity(pos) instanceof ComparatorBlockEntity comparator)
                || (comparator.getOutputSignal() > 0) != level.getBlockState(pos).getValue(BlockStateProperties.POWERED)
                || comparator.getOutputSignal() != level.getBlockState(pos.east()).getValue(BlockStateProperties.POWER)) {
            invalid++;
        }
        if (!level.getBlockState(start.south(3).east(3)).getValue(BlockStateProperties.POWERED)) lowTicks++;
        if (samples >= 12) {
            for (int i = 0; i < CHECK.length; i++) {
                var state = level.getBlockState(start.east(CHECK[i]));
                if (previous[i] != null && previous[i] != state) changes[i]++;
                previous[i] = state;
            }
        }
        samples++;
    }

    public Stage tick(Minecraft mc, SelfTestRun run) {
        ++ticks;
        if (ticks == 1) {
            var here = mc.player.blockPosition();
            start = new BlockPos(((here.getX() + 8) >> 4) * 16 - 3, here.getY() + 16, here.getZ());
            ServerTickEvents.END_SERVER_TICK.register(this::measure);
            mc.player.connection.sendCommand(clear());
        } else if (ticks == 5) {
            mc.player.connection.sendCommand("fill " + coordinates(start.below())
                    + " " + coordinates(start.east(9).south(3).below()) + " stone");
        } else if (ticks >= 8 && ticks < 8 + ROW.length) {
            int x = ticks - 8;
            // Do not arm the pair while its output row is still being installed. Separate client
            // commands can land in the same server tick. That can seed a four-tick oscillator
            // on the origin itself, for which the six-tick reference below would be invalid.
            if (x != 1) mc.player.connection.sendCommand("setblock " + coordinates(start.east(x)) + " " + ROW[x]);
            if (x == 0) {
                // Place the bridge in the same tick so its initial state is independent
                // of the observer pair's phase while the test row is being built.
                for (int i = 0; i < 4; i++) {
                    mc.player.connection.sendCommand("setblock " + coordinates(start.south(3).east(i))
                            + " " + ROW[i].replace("delay=2", "delay=3"));
                }
            }
        } else if (ticks == 28) {
            mc.player.connection.sendCommand("setblock " + coordinates(start.east()) + " " + ROW[1]);
        } else if (ticks >= 48 && ticks < 96) {
            original.append(pair(mc.level, start));
            steadyTrace.append(mc.level.getBlockState(start.south(3).east(3)).getValue(BlockStateProperties.POWERED) ? '1' : '0');
        } else if (!requested && ticks >= 100 && SandboxSession.parked() != null && SandboxSession.parked().isReady()) {
            run.note("three-delay trace " + steadyTrace);
            // A six-tick pair has two low ticks per cycle. The four-tick mode never has both low.
            run.check("clock-six-tick-origin", original.indexOf("0") >= 0 && original.indexOf("1") >= 0
                    && original.indexOf("2") >= 0, "origin trace " + original);
            run.check("steady-repeater-on-origin",
                    steadyTrace.indexOf("0") < 0,
                    "the second output stays on across the low interval");
            requested = true;
            run.check("clock-enter", SandboxManager.enter(), "observer row at " + start);
        } else if (samples == 109 && leaving == 0) {
            run.note("observer pair: real client " + original + ", sandbox server " + local);
            run.check("clock-same-release", split == 0, "partial ticks " + split);
            run.check("clock-comparator-output", invalid == 0, "inconsistent ticks " + invalid);
            run.check("steady-repeater-in-sandbox", lowTicks == 0, "unexpected low ticks " + lowTicks);
            run.check("clock-cadence", Arrays.equals(changes, new int[]{32, 32, 16, 16, 16, 16, 16}),
                    "changes over 96 ticks " + Arrays.toString(changes));
            SandboxManager.requestReturn();
            leaving = ticks;
        } else if (leaving > 0 && SandboxSession.current() == null) {
            mc.player.connection.sendCommand(clear());
            leaving = -ticks;
        } else if (leaving < 0 && ticks + leaving >= 8) {
            run.check("clock-cleared", mc.level.getBlockState(start).isAir(), "removed the test row");
            return null;
        }
        return this;
    }

    private static String coordinates(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private String clear() {
        return "fill " + coordinates(start.below()) + " "
                + coordinates(start.east(9).south(3)) + " air";
    }
}
