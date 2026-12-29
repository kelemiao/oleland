package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Scenario "dimension": the sandbox holds one dimension, the one it began in. When the player goes to
 * another one from inside the sandbox (a portal, or {@code /execute in minecraft:the_nether run tp @s}),
 * the sandbox's server sends a respawn packet. That is taken as the sandbox ending, not as its server
 * starting over or breaking: the player goes back to the real world, at the body, in the real dimension.
 *
 * <p>The scenario opens the sandbox, runs {@code execute in minecraft:the_nether run tp @s 0 64 0} in
 * it, and checks that the sandbox ends by itself within a few ticks, that the screen is back in the real
 * dimension at the body, and that the client said why (the log line naming the dimension gone to).
 */
final class DimensionTest implements Stage {
    private static final int WAIT_TICKS = 400;
    private static final int BACK_TICKS = 40;
    private static final long TIMEOUT_MILLIS = 180_000L;
    private static final String COMMAND = "execute in minecraft:the_nether run tp @s 0 64 0";
    private static final String LEFT_LINE = "Sandbox: its player has gone to another dimension (minecraft:the_nether), leaving the sandbox";

    private enum Part {
        ENTER,
        AWAY,
        SETTLE,
        BACK
    }

    private Part part = Part.ENTER;
    private int ticks;
    private ResourceKey<Level> homeDimension;
    private BlockPos homeFeet;
    private double homeX;
    private double homeY;
    private double homeZ;

    @Override
    public String name() {
        return "dimension/" + part;
    }

    @Override
    public long timeoutMillis() {
        return TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case ENTER -> {
                if (ticks == 1) {
                    homeDimension = mc.level.dimension();
                    homeFeet = mc.player.blockPosition();
                    homeX = mc.player.getX();
                    homeY = mc.player.getY();
                    homeZ = mc.player.getZ();
                    boolean asked = SandboxManager.enter();
                    run.check("sandbox-asked-for", asked, "SandboxManager.enter() returned " + asked);
                }
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    run.note("in the sandbox; the real dimension is " + homeDimension.identifier()
                            + " and the body is at " + homeFeet.toShortString());
                    go(Part.AWAY);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-entered", false, "the sandbox did not take charge: current=" + open
                            + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case AWAY -> {
                if (ticks == 1) {
                    mc.player.connection.sendCommand(COMMAND);
                } else if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    run.check("sandbox-left-on-dimension-change", true,
                            "the sandbox ended " + ticks + " ticks after " + COMMAND);
                    go(Part.SETTLE);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-left-on-dimension-change", false,
                            "the sandbox is still there " + ticks + " ticks after " + COMMAND + ": state="
                                    + SandboxManager.state() + ", current=" + SandboxSession.current());
                }
            }
            case SETTLE -> {
                run.check("back-in-the-real-world", mc.level != null && homeDimension.equals(mc.level.dimension()),
                        "dimension=" + (mc.level == null ? "no level" : mc.level.dimension().identifier())
                                + ", home=" + homeDimension.identifier());
                double distance = mc.player == null ? Double.NaN
                        : Math.sqrt(mc.player.distanceToSqr(homeX, homeY, homeZ));
                run.check("back-at-the-body", distance < 2.0,
                        "the player is " + distance + " blocks from the body's spot " + homeFeet.toShortString());
                run.check("the-sandbox-says-why", logSays(mc, LEFT_LINE), "looking for: " + LEFT_LINE);
                go(Part.BACK);
            }
            case BACK -> {
                if (ticks < BACK_TICKS) {
                    return this;
                }
                double distance = mc.player == null ? Double.NaN
                        : Math.sqrt(mc.player.distanceToSqr(homeX, homeY, homeZ));
                run.check("the-real-world-is-at-rest", mc.level != null && homeDimension.equals(mc.level.dimension())
                        && distance < 2.0, "after " + BACK_TICKS + " ticks: dimension="
                        + (mc.level == null ? "no level" : mc.level.dimension().identifier())
                        + ", " + distance + " blocks from the body's spot");
                return new SourceDimensionTest(homeX, homeY, homeZ);
            }
        }
        return this;
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }

    private static boolean logSays(Minecraft mc, String needle) {
        Path log = mc.gameDirectory.toPath().resolve("logs").resolve("latest.log");
        try {
            return Files.readString(log).contains(needle);
        } catch (IOException e) {
            return false;
        }
    }
}
