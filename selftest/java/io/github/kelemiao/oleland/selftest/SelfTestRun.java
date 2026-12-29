package io.github.kelemiao.oleland.selftest;

import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Drives one scenario and reports its outcome.
 *
 * <p>The scenario advances at the end of every client tick. Checks are collected in a report that ends up
 * in the result file, whose first line is "PASS" or "FAIL". Progress is appended to the status file so the
 * launcher can follow along and react. When the scenario is over the game is closed.
 */
final class SelfTestRun {
    /** Thrown by {@link #check} to end the scenario at the first failed check. */
    static final class CheckFailed extends RuntimeException {
        CheckFailed(String message) {
            super(message);
        }
    }

    /** One part of a scenario. It runs once per client tick until it hands over the next part. */
    interface Stage {
        /** Short name, reported to the launcher whenever it changes. */
        String name();

        /**
         * Advances the scenario by one tick.
         *
         * @return the part to continue with, {@code this} to keep waiting, or {@code null} when the scenario is complete
         */
        Stage tick(Minecraft mc, SelfTestRun run);

        /**
         * Called first in the same client tick, before anything in the game has ticked for it. The picture
         * shown last was drawn before, and what it was drawn from can be read here undisturbed. Does
         * nothing unless a part needs it.
         */
        default void tickStart(Minecraft mc) {
        }

        /** How long this part may take before the whole scenario counts as failed. */
        long timeoutMillis();
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("OlelandSelfTest");
    private static final int HEARTBEAT_TICKS = 20;

    private final SelfTestProperties properties;
    private final List<String> report = java.util.Collections.synchronizedList(new ArrayList<>());
    private final long startedNanos = System.nanoTime();

    private Stage stage;
    private String stageName;
    private long stageStartedNanos = startedNanos;
    private int ticks;
    private int nextHeartbeat;
    private boolean finished;

    /** Monotonic clock, independent of Minecraft's own helpers so it works on every version. */
    private static long elapsedMillis(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
    }

    private SelfTestRun(SelfTestProperties properties) {
        this.properties = properties;
    }

    static SelfTestRun start(SelfTestProperties properties) {
        SelfTestRun run = new SelfTestRun(properties);
        run.stage = switch (properties.scenario()) {
            case "smoke" -> {
                SmokeTest scenario = new SmokeTest(properties);
                yield JoinWorld.forGold(properties, scenario);
            }
            case "sandbox" -> {
                SandboxTest scenario = new SandboxTest(properties.ackFile(), properties.iterations());
                yield new JoinWorld(properties, scenario::markers, scenario, true, true);
            }
            case "soak" -> {
                SoakTest scenario = new SoakTest(properties, properties.soakSeconds() * 1000L);
                yield new JoinWorld(properties, scenario::markers, scenario, true, false);
            }
            case "sync" -> JoinWorld.forGold(properties, new SyncTest(properties));
            case "routeprotection" -> JoinWorld.forGold(properties, new RouteProtectionTest());
            case "phaseprobe" -> JoinWorld.forGold(properties,new PhaseProbeTest(io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.Status.OK));
            case "phaseprobe-denied" -> JoinWorld.forGold(properties,new PhaseProbeTest(io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.Status.NOT_ALLOWED));
            case "phaseprobe-disabled" -> JoinWorld.forGold(properties,new PhaseProbeTest(null));
            case "camera" -> JoinWorld.forGold(properties, new CameraTest());
            case "carpet" -> JoinWorld.forGold(properties, new CarpetTest());
            case "carpetplus" -> JoinWorld.forGold(properties, new CarpetPlusTest());
            case "release", "realservux" -> new ReleaseTest(properties);
            case "disconnect" -> new DisconnectTest();
            case "chat" -> new ChatTest();
            case "heavy" -> new HeavyTest();
            case "via26" -> new Via26Test();
            case "nativearchive" -> JoinWorld.forGold(properties,new NativeArchiveTest());
            case "independententry" -> JoinWorld.forGold(properties,new IndependentEntryTest());
            case "modded" -> new ModdedTest();
            case "export" -> JoinWorld.forGold(properties, new ExportTest());
            case "ui" -> JoinWorld.forGold(properties, new FieldUiTest());
            case "uiassets" -> JoinWorld.forGold(properties, new FieldAssetUiTest());
            case "singleplayer" -> new SingleplayerTest(properties.iterations());
            case "integratedarchive" -> new IntegratedArchiveTest();
            case "fabricfork" -> new IntegratedArchiveTest(true);
            case "fabricfork-here" -> new IntegratedArchiveTest(true,false,true);
            case "vanilla-closed-seed" -> new VanillaSeedPeerTest();
            case "vanilla-closed-source" -> new VanillaClosedProductTest();
            case "vanilla-product" -> new VanillaProductTest(false,new IntegratedArchiveTest(false,false,false,true),null);
            case "fabricforkpeer" -> new ForkTargetTest();
            case "fabricfork-saved-admission" -> new SavedAdmissionPeerTest();
            case "fabricfork-saved" -> new IntegratedArchiveTest(true,true);
            case "platformterrainui" -> new PlatformTerrainUiTest();
            case "customcoreui" -> new CustomCoreUiTest();
            case "paperactiveui" -> new PaperActiveUiTest();
            case "litematica" -> JoinWorld.forGold(properties, new LitematicaTest());
            case "dimension" -> JoinWorld.forGold(properties, new DimensionTest());
            case "tntdupe" -> JoinWorld.forGold(properties, new TntDupeTest(properties));
            case "redstoneclock" -> JoinWorld.forGold(properties, new RedstoneClockTest());
            case "pistonclock" -> JoinWorld.forGold(properties, new PistonClockTest(properties));
            default -> throw new IllegalArgumentException("unknown scenario: " + properties.scenario());
        };

        run.stageName = run.stage.name();
        LOGGER.info("[selftest] scenario {} starting", properties.scenario());
        run.state("STARTED",
                "scenario", properties.scenario(),
                "runId", String.valueOf(System.getProperty("oleland.selftest.runId")));
        return run;
    }

    void tick(Minecraft mc) {
        if (finished) {
            return;
        }

        ticks++;
        long elapsed = elapsedMillis(startedNanos);
        if (elapsed > properties.timeoutMillis()) {
            fail(mc, "timed out after " + elapsed / 1000 + " s in " + stage.name());
            return;
        }
        if (elapsedMillis(stageStartedNanos) > stage.timeoutMillis()) {
            fail(mc, stage.name() + " did not finish within " + stage.timeoutMillis() / 1000 + " s");
            return;
        }

        Stage next;
        try {
            if(ticks==1) check("native-return-journal", true, io.github.kelemiao.oleland.sandbox.DeferredPacketChecks.verify());
            if(ticks==1) check("native-attribute-snapshot", true, io.github.kelemiao.oleland.sandbox.AttributeSnapshotChecks.verify());
            next = stage.tick(mc, this);
        } catch (CheckFailed e) {
            fail(mc, e.getMessage());
            return;
        } catch (RuntimeException | Error e) {
            // A bug in the harness or in the mod must still end in a result file, not in a game left running.
            fail(mc, stage.name() + " threw " + e);
            return;
        }

        if (next == null) {
            pass(mc);
            return;
        }
        // A stage may run through parts of its own, each with its own time limit, and then only its name
        // changes while the object stays the same.
        if (next != stage || !next.name().equals(stageName)) {
            stage = next;
            stageName = next.name();
            stageStartedNanos = System.nanoTime();
            state("STAGE", "name", next.name());
        }

        if (ticks >= nextHeartbeat) {
            heartbeat(mc);
            nextHeartbeat = ticks + HEARTBEAT_TICKS;
        }
    }

    /** The server the launcher says the client is to come to. */
    String address() {
        return properties.host() + ":" + properties.port();
    }

    /** Records a check and ends the scenario if it failed. */
    /** See {@link Stage#tickStart}. */
    void tickStart(Minecraft mc) {
        if (finished) {
            return;
        }
        try {
            stage.tickStart(mc);
        } catch (RuntimeException | Error e) {
            fail(mc, stage.name() + " threw " + e + " at the start of a tick");
        }
    }

    void check(String name, boolean condition, String detail) {
        String line = "CHECK " + (condition ? "PASS " : "FAIL ") + name + " (" + detail + ")";
        report.add(line);
        LOGGER.info("[selftest] {}", line);
        if (!condition) {
            throw new CheckFailed(line);
        }
    }

    /**
     * Says that an error is to be in the client's log because the self-test provoked it on purpose, and
     * that its being there is what the self-test checked. The launcher leaves lines of the log that hold
     * {@code text} out when it looks for errors, see {@code run-selftest.ps1}.
     */
    void expectedError(String text) {
        report.add("EXPECTED ERROR " + text);
        LOGGER.info("[selftest] EXPECTED ERROR {}", text);
    }

    /** Adds a line to the report without judging anything. */
    void note(String text) {
        report.add("INFO " + text);
        LOGGER.info("[selftest] INFO {}", text);
    }

    /** Appends a progress line for the launcher: {@code STATE <name> key=value ...}. */
    void state(String name, String... keyValues) {
        StringBuilder line = new StringBuilder("STATE ").append(name);
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            line.append(' ').append(keyValues[i]).append('=').append(keyValues[i + 1]);
        }
        try {
            Files.writeString(properties.statusFile(), line + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            LOGGER.error("[selftest] cannot write status file {}", properties.statusFile(), e);
        }
    }

    private void heartbeat(Minecraft mc) {
        if (mc.player == null) {
            return;
        }
        state("TICK",
                "stage", stage.name(),
                "x", String.format(Locale.ROOT, "%.2f", mc.player.getX()),
                "y", String.format(Locale.ROOT, "%.2f", mc.player.getY()),
                "z", String.format(Locale.ROOT, "%.2f", mc.player.getZ()),
                "threads", Integer.toString(Thread.getAllStackTraces().size()));
    }

    private void pass(Minecraft mc) {
        finish(mc, "PASS", null);
    }

    private void fail(Minecraft mc, String reason) {
        finish(mc, "FAIL", reason);
    }

    private void finish(Minecraft mc, String outcome, String reason) {
        finished = true;

        StringBuilder text = new StringBuilder(outcome).append(System.lineSeparator());
        if (reason != null) {
            text.append("REASON ").append(reason).append(System.lineSeparator());
        }
        text.append("SCENARIO ").append(properties.scenario()).append(System.lineSeparator());
        text.append("STAGE ").append(stage.name()).append(System.lineSeparator());
        text.append("TICKS ").append(ticks).append(System.lineSeparator());
        text.append("MILLIS ").append(elapsedMillis(startedNanos)).append(System.lineSeparator());
        for (String line : List.copyOf(report)) {
            text.append(line).append(System.lineSeparator());
        }

        try {
            Files.writeString(properties.resultFile(), text.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[selftest] cannot write result file {}", properties.resultFile(), e);
        }
        state("RESULT", "outcome", outcome, "stage", stage.name(), "reason", String.valueOf(reason));
        LOGGER.info("[selftest] {}{}", outcome, reason == null ? "" : " - " + reason);

        mc.stop();
    }
}
