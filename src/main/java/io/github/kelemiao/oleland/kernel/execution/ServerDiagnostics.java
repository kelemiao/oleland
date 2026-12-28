package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Optional JDK-only tool in the client jar. No game/client classes or user session are loaded. */
public final class ServerDiagnostics {
    private ServerDiagnostics() {}

    public static void main(String[] args) throws Exception {
        boolean inspect = args.length == 5 && "inspect".equals(args[0]);
        boolean probe = args.length == 7 && "probe".equals(args[0]);
        if (!inspect && !probe) throw new IllegalArgumentException(
                "(inspect|probe) (vanilla|fabric|paper|folia) TEMPLATE HEAP_MIB (BRIDGE_JAR|-) [APPROVED_SHA256 RUN_PARENT]");
        var kind = ServerInstallation.Kind.valueOf(args[1].toUpperCase(Locale.ROOT));
        var java = Path.of(ProcessHandle.current().info().command().orElseThrow());
        var profile = ServerInstallation.inspect(kind, java, Path.of(args[2]),
                "-".equals(args[4]) ? null : Path.of(args[4]), Integer.parseInt(args[3]));
        var summary = profile.summary();
        System.out.printf("game=%s kind=%s loader=%s java=%s heapMiB=%d files=%d bytes=%d%n",
                summary.game(), kind, summary.loader(), summary.executable(), summary.heapMiB(), summary.fileCount(), summary.bytes());
        if (inspect) profile.fileDigests().forEach((name, digest) ->
                System.out.println(digest + "  " + name.replaceAll("\\p{Cntrl}", "?")));
        System.out.println("sha256=" + summary.digest());
        if (inspect) return;
        var stage = profile.stage(Path.of(args[6]), args[5]);
        System.out.println("work=" + stage.directory());
        var lines = new ArrayBlockingQueue<String>(32);
        Consumer<String> log = line -> {
            String bounded = line.substring(0, Math.min(512, line.length()));
            if (!lines.offer(bounded)) {
                lines.poll();
                lines.offer(bounded);
            }
        };
        try (var loader = Executors.newVirtualThreadPerTaskExecutor()) {
            if (kind == ServerInstallation.Kind.FABRIC) run(new FabricProcessBackend(stage, log, null), loader);
            else if (kind == ServerInstallation.Kind.PAPER || kind == ServerInstallation.Kind.FOLIA)
                runPlatform(new PlatformProcessBackend(stage, log), loader);
            else run(new DedicatedBackend(stage, log), loader);
        } catch (Exception failure) {
            lines.forEach(System.err::println);
            throw failure;
        }
        System.out.println("PASS process exited cleanly");
    }

    private static void runPlatform(PlatformProcessBackend backend, Executor executor) throws Exception {
        var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.REGION_OBSERVATION);
        PlatformProcessBackend.Link host;
        try (run) {
            host = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            while (!host.readyForLogin()) {
                if (host.failure() != null) throw new IOException("Platform bridge startup failed", host.failure());
                if (run.isRetired() || System.nanoTime() >= deadline) throw new IOException("Platform did not become ready");
                Thread.sleep(50);
            }
            if (backend.profile().scheduling() == ExecutionBackend.Scheduling.SINGLE) {
                var frozen=host.apply(TickCommand.PAUSE).toCompletableFuture().get(10,TimeUnit.SECONDS);
                if (!frozen.accepted() || !frozen.frozen()) throw new IOException("Paper freeze refused");
                var after=host.apply(TickCommand.step(1)).toCompletableFuture().get(10,TimeUnit.SECONDS);
                if(!after.accepted()) throw new IOException("Paper step refused");
                long timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while((after.stepping() || after.gameTime()==frozen.gameTime()) && System.nanoTime()<timeout){
                    Thread.sleep(50);
                    after=host.readClock().toCompletableFuture().get(10,TimeUnit.SECONDS);
                }
                if(after.gameTime()!=frozen.gameTime()+1 || !after.frozen() || after.stepping())
                    throw new IOException("Paper native clock step did not settle");
                System.out.println("PASS Paper scheduler/clock "+frozen.gameTime()+" -> "+after.gameTime());
            } else {
                if(host.control(TickCommand.PAUSE)) throw new IOException("Folia admitted global freeze");
                System.out.println("PASS Folia scheduler heartbeat; no global clock capability");
            }
            var reading=host.observe(new SignalTrace.Point(0,64,0)).toCompletableFuture().get(10,TimeUnit.SECONDS);
            System.out.println("Owned-point observation (may be unavailable): "+reading);
        } finally {
            if(!run.awaitRetired(30000)) throw new IOException("Platform retirement timeout");
        }
        if(!(host.termination().toCompletableFuture().get(5,TimeUnit.SECONDS) instanceof Process child)
                || child.exitValue()!=0) throw new IOException("Unexpected platform exit");
    }

    private static <H extends ExecutionBackend.Host> void run(ExecutionBackend<H> backend, Executor executor) throws Exception {
        var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.GLOBAL_CLOCK);
        H host;
        try (run) {
            host = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            while (!host.readyForLogin()) {
                if (host instanceof FabricProcessBackend.Link link && link.failure() != null)
                    throw new IOException("Bridge startup failed during " + link.phase(), link.failure());
                if (run.isRetired() || System.nanoTime() >= deadline) throw new IOException("Process never became ready");
                Thread.sleep(50);
            }
            if (host instanceof FabricProcessBackend.Link link) {
                var frozen = link.apply(TickCommand.PAUSE).toCompletableFuture().get(10, TimeUnit.SECONDS);
                if (!frozen.accepted() || !frozen.frozen()) throw new IOException("Clock did not freeze");
                var command = link.apply(TickCommand.step(1)).toCompletableFuture().get(10, TimeUnit.SECONDS);
                if (!command.accepted()) throw new IOException("Step refused");
                var after = command;
                long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while ((after.gameTime() == frozen.gameTime() || after.stepping()) && System.nanoTime() < timeout) {
                    Thread.sleep(50);
                    after = link.readClock().toCompletableFuture().get(10, TimeUnit.SECONDS);
                }
                if (!after.frozen() || after.stepping() || after.gameTime() != frozen.gameTime() + 1)
                    throw new IOException("Unexpected time after step");
                System.out.printf("PASS Fabric bridge, game time %d -> %d%n", frozen.gameTime(), after.gameTime());
            } else {
                System.out.println("PASS vanilla server ready");
            }
        } finally {
            if (!run.awaitRetired(30000)) throw new IOException("Process retirement timeout");
        }
        if (!(host.termination().toCompletableFuture().get(5, TimeUnit.SECONDS) instanceof Process process)
                || process.exitValue() != 0) throw new IOException("Unexpected server exit");
    }
}
