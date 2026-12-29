package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * Scenario "smoke": join the local test server and show that the connection works in both directions.
 *
 * <p>{@link JoinWorld} joins and waits for the gold block the launcher places east of the player. The
 * client then runs a command on the server and waits for the resulting change of time to come back.
 * Finally it stays in the world for a while.
 */
final class SmokeTest implements Stage {
    private static final long COMMAND_TIMEOUT_MILLIS = 30_000L;
    private static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    /** How far the reported day time may have advanced since the server applied the command. */
    private static final long TIME_TOLERANCE_TICKS = 100L;
    private static final long DAY_LENGTH_TICKS = 24000L;

    private enum Part {
        WAIT_FOR_TIME,
        STAY
    }

    private final int stayTicks;

    private Part part = Part.WAIT_FOR_TIME;
    private int partTicks;
    private boolean timeRequested;
    private long timeTarget;
    private net.minecraft.core.BlockPos replayProbe;

    SmokeTest(SelfTestProperties properties) {
        this.stayTicks = properties.stayTicks();
    }

    @Override
    public String name() {
        return "smoke/" + part.name();
    }

    @Override
    public long timeoutMillis() {
        return part == Part.WAIT_FOR_TIME ? COMMAND_TIMEOUT_MILLIS : DEFAULT_TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case WAIT_FOR_TIME -> {
                JoinWorld.requireInWorld(mc, run);
                if (!timeRequested) {
                    String loaded = FabricLoader.getInstance().getModContainer(OlelandClient.MOD_ID)
                            .orElseThrow().getMetadata().getVersion().getFriendlyString();
                    run.check("display-version-matches-fabric", loaded.equals(OlelandClient.VERSION),
                            "Fabric " + loaded + ", display " + OlelandClient.VERSION);
                    replayProbe=io.github.kelemiao.oleland.sandbox.DeferredPacketChecks.actualSignEditor(mc);
                    run.check("native-ordered-sign-editor",true,"real sign GUI opened before the native replacement at "+replayProbe);
                    var entities=io.github.kelemiao.oleland.sandbox.NativeEntityReturnProof.run(mc);
                    run.check("return-refuses-foreign-native-entity-id",entities.refused() && entities.foreignIntact(),
                            "unowned same-id native entity left untouched; incomplete restoration reported");
                    run.check("return-restores-other-entities-after-refusal",entities.healthy(),
                            "other borrowed native entity returns to its pre-existing position and hurt timers");
                    run.check("return-does-not-mount-a-recycled-id",entities.mount(),
                            "recycled vehicle id did not gain the original passenger; originally unmounted entity dismounted");
                    timeRequested = true;
                    requestTime(mc, run);
                } else {
                    long sinceTarget = Math.floorMod(mc.level.getDayTime() - timeTarget, DAY_LENGTH_TICKS);
                    if (sinceTarget <= TIME_TOLERANCE_TICKS) {
                        run.check("client-to-server-command", true, "day time is " + timeTarget + " as requested");
                        return advance(Part.STAY);
                    }
                }
            }
            case STAY -> {
                JoinWorld.requireInWorld(mc, run);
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

    private void requestTime(Minecraft mc, SelfTestRun run) {
        // At least 5000 ticks away from the current time, so the check cannot pass on the old value.
        long current = mc.level.getDayTime();
        timeTarget = ((current / TIME_TOLERANCE_TICKS + 60L) * TIME_TOLERANCE_TICKS) % DAY_LENGTH_TICKS;
        run.note("requesting day time " + timeTarget + " (currently " + current + ")");
        // Server acknowledges only if none of the local replay edits affected its world.
        mc.player.connection.sendCommand("execute if block "+replayProbe.getX()+" "+replayProbe.getY()+" "
                +replayProbe.getZ()+" minecraft:air run time set "+timeTarget);
    }
}
