package io.github.kelemiao.oleland.kernel.execution;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;

/** One reviewed installation, fresh directories for failed import, user cancellation and recovery. */
public final class BridgeRecoveryTest {
    private enum Trial { REJECT, CANCEL, RECOVER }

    private static void exercise(ServerInstallation.Stage stage, Trial trial, Executor executor) throws Exception {
        System.out.println(trial + " work=" + stage.directory());
        // A valid transport envelope carrying an empty NBT compound. No DataVersion, so import must fail.
        ChunkBatch invalid = new ChunkBatch(List.of(new ChunkSnapshot(500, 500, 2, new byte[]{10, 0, 0, 0})));
        var backend = new FabricProcessBackend(stage, System.out::println, trial == Trial.REJECT ? invalid : null);
        var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.CHUNK_SNAPSHOT);
        FabricProcessBackend.Link link;
        try (run) {
            link = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            if (trial == Trial.CANCEL) {
                link.requestStop();
                link.requestStop();
            } else {
                while (link.failure() == null && !link.readyForLogin() && !run.isRetired()) {
                    if (System.nanoTime() > deadline) throw new AssertionError("timeout during " + link.phase());
                    Thread.sleep(20);
                }
                if (trial == Trial.REJECT) {
                    if (link.readyForLogin() || link.phase() != FabricProcessBackend.Link.Phase.BOOTSTRAP
                            || !(link.failure() instanceof ClockBridge.StartupRejected rejected)
                            || rejected.reason() != ClockBridge.Rejection.INSTALL)
                        throw new AssertionError("incorrect rejection at " + link.phase(), link.failure());
                } else {
                    if (!link.readyForLogin() || link.phase() != FabricProcessBackend.Link.Phase.ACTIVE)
                        throw new AssertionError("fresh installation failed", link.failure());
                    var clock = link.apply(TickCommand.PAUSE).toCompletableFuture().get(10, TimeUnit.SECONDS);
                    if (!clock.accepted() || !clock.frozen()) throw new AssertionError("freeze refused");
                }
            }
        } finally {
            if (!run.awaitRetired(30000)) throw new AssertionError("leaked child");
        }
        if (!(link.termination().toCompletableFuture().get(3, TimeUnit.SECONDS) instanceof Process child)
                || child.isAlive() || link.readyForLogin() || link.control(TickCommand.RESUME))
            throw new AssertionError("live process or admitted stale command");
        if (trial == Trial.REJECT && Files.exists(stage.directory().resolve("world/region/r.15.15.mca")))
            throw new AssertionError("invalid snapshot published");
        if (trial != Trial.REJECT && link.failure() != null) throw new AssertionError("unexpected failure", link.failure());
        if (child.exitValue() != 0 || Files.exists(stage.directory().resolve("crash-reports")))
            throw new AssertionError("unclean exit");
        var log = Files.readString(stage.directory().resolve("logs/latest.log"));
        if (trial == Trial.REJECT && (!log.contains("Bridge startup rejected during INSTALL")
                || !log.contains("Snapshot mismatch: DataVersion")))
            throw new AssertionError("missing local rejection detail");
        if (log.contains("Exception stopping the server") || log.contains("Encountered an unexpected exception"))
            throw new AssertionError("server lifecycle failure");
        System.out.println("PASS " + trial + " phase=" + link.phase() + " exit=" + child.exitValue());
    }

    public static void main(String[] args) throws Exception {
        Path java = Path.of(ProcessHandle.current().info().command().orElseThrow());
        var profile = ServerInstallation.inspect(ServerInstallation.Kind.FABRIC, java, Path.of(args[0]), Path.of(args[1]), 1536);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var trial : Trial.values()) exercise(profile.stage(Path.of(args[3]), args[2]), trial, executor);
        }
    }
}
