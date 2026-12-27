package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.jar.*;

/** Disposable test peer. The parent never terminates processes that it did not start. */
public final class ProcessFailureTest {
    private static final String PREFIX = "io/github/kelemiao/oleland/kernel/execution/";

    private static void peer(String ticket) throws Exception {
        var mode = Files.readString(Path.of("mode"));
        if (mode.equals("exit")) System.exit(23);
        try (var socket = ClockBridge.connect(ticket)) {
            socket.acknowledge(true);
            socket.serve(command -> {
                if (command != null) throw new AssertionError("expected capture first");
                return new ClockBridge.State(true, 5, true, false, 20);
            }, (x, z) -> {
                if (x == 1) return new ChunkSnapshot(x, z, 5, new byte[]{10});
                Files.createFile(Path.of("second"));
                if (mode.equals("cancel")) {
                    if (!"stop".equals(new BufferedReader(new InputStreamReader(System.in)).readLine()))
                        throw new IOException("expected orderly stop");
                    System.exit(0);
                }
                while (!Files.exists(Path.of("exit"))) Thread.sleep(5);
                System.exit(24);
                return null;
            });
        }
    }

    private static Path prepare(Path classes, Path eula, String mode) throws IOException {
        Path dir = Files.createTempDirectory(classes, "failure-");
        Files.copy(eula, dir.resolve("eula.txt"));
        Files.writeString(dir.resolve("mode"), mode);
        Files.writeString(dir.resolve("server.properties"), "server-ip=127.0.0.1\nlevel-name=world\n");
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, ProcessFailureTest.class.getName());
        try (var jar = new JarOutputStream(Files.newOutputStream(dir.resolve("server.jar")), manifest);
             var files = Files.newDirectoryStream(classes.resolve(PREFIX), "*.class")) {
            for (Path file : files) {
                jar.putNextEntry(new JarEntry(PREFIX + file.getFileName()));
                Files.copy(file, jar);
                jar.closeEntry();
            }
        }
        return dir;
    }

    private static void failed(CompletionStage<?> pending, Class<? extends Throwable> reason) throws Exception {
        try {
            pending.toCompletableFuture().get(3, TimeUnit.SECONDS);
            throw new AssertionError("unexpected success");
        } catch (ExecutionException error) {
            if (!reason.isInstance(error.getCause())) throw error;
        } catch (CancellationException cancelled) {
            if (reason != CancellationException.class) throw cancelled;
        }
    }

    private static void trial(Path java, Path dir, String mode, Executor loader) throws Exception {
        var backend = FabricProcessBackend.snapshots(java, dir, System.err::println, null);
        var run = BackendRun.start(backend, loader, ExecutionBackend.Capability.CHUNK_SNAPSHOT);
        FabricProcessBackend.Link link;
        try (run) {
            link = run.host();
            if (mode.equals("exit")) {
                if (!run.awaitRetired(10000) || link.phase() != FabricProcessBackend.Link.Phase.CONNECT
                        || !(link.failure() instanceof IOException) || !link.failure().getMessage().contains("code 23"))
                    throw new AssertionError("early exit was not reported", link.failure());
            } else {
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while (!link.readyForLogin()) {
                    if (System.nanoTime() > end || link.failure() != null)
                        throw new AssertionError("not ready", link.failure());
                    Thread.sleep(5);
                }
                var group = link.captureGroup(List.of(new ChunkBatch.Position(1, 1), new ChunkBatch.Position(2, 1)));
                while (!Files.exists(dir.resolve("second"))) {
                    if (System.nanoTime() > end) throw new AssertionError("no second capture", link.failure());
                    Thread.sleep(5);
                }
                var pending = link.apply(TickCommand.RESUME);
                var queued = link.readClock();
                boolean cancel = mode.equals("cancel");
                if (cancel) link.requestStop();
                else Files.createFile(dir.resolve("exit"));
                for (var request : List.of(group, pending, queued))
                    failed(request, cancel ? CancellationException.class : IOException.class);
                if (cancel != (link.failure() == null)) throw new AssertionError("wrong stop reason", link.failure());
            }
        } finally {
            if (!run.awaitRetired(10000)) throw new AssertionError("failed to retire");
        }
        failed(link.readClock(), RejectedExecutionException.class);
        int expected = switch (mode) { case "exit" -> 23; case "cancel" -> 0; default -> 24; };
        if (!(link.termination().toCompletableFuture().get(2, TimeUnit.SECONDS) instanceof Process child)
                || child.isAlive() || child.exitValue() != expected || link.readyForLogin())
            throw new AssertionError("unexpected exit during " + mode, link.failure());
        System.out.println("PASS " + mode + ", phase=" + link.phase() + " exit=" + child.exitValue());
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "nogui".equals(args[0])) {
            peer(System.getenv(ClockBridge.ENV));
            return;
        }
        Path classes = Path.of(ProcessFailureTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path java = Path.of(ProcessHandle.current().info().command().orElseThrow());
        try (var loader = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String mode : List.of("exit", "disconnect", "cancel"))
                trial(java, prepare(classes, Path.of(args[0]), mode), mode, loader);
        }
    }
}
