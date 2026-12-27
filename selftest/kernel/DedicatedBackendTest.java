import io.github.kelemiao.oleland.kernel.execution.BackendRun;
import io.github.kelemiao.oleland.kernel.execution.DedicatedBackend;
import io.github.kelemiao.oleland.kernel.execution.ExecutionBackend;
import io.github.kelemiao.oleland.kernel.execution.TickCommand;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** A real isolated process. Check the world clock itself instead of accepting a command echo. */
public final class DedicatedBackendTest {
    private static final Pattern TIME = Pattern.compile("The time is ([0-9]+)");
    private static final Pattern RATE = Pattern.compile("Set the target tick rate to (\\d+)(?:[.,]0+)? per second");
    private static final BlockingQueue<Integer> rates = new LinkedBlockingQueue<>();
    private static final BlockingQueue<Long> replies = new LinkedBlockingQueue<>();

    private static long read(DedicatedBackend.ConsoleHost host) throws Exception {
        if (!host.queryGameTime()) throw new AssertionError("query rejected");
        Long value = replies.poll(5, TimeUnit.SECONDS);
        if (value == null) throw new AssertionError("time query unanswered");
        return value;
    }

    private static void mustReject(DedicatedBackend backend) throws IOException {
        try {
            backend.prepare();
            throw new AssertionError("invalid test installation accepted");
        } catch (IOException expected) { }
    }

    // Exercise the checks without starting a process or modifying the actual template.
    private static void checkGuards(Path java, Path stage) throws IOException {
        Path test = Files.createTempDirectory(stage.getParent(), "guards-");
        Files.createFile(test.resolve("server.jar"));
        Path properties = test.resolve("server.properties");
        String localhost = "server-ip=127.0.0.1\n";
        Files.writeString(properties, localhost);
        var backend = new DedicatedBackend(java, test, ignored -> {});
        mustReject(backend);
        Files.copy(stage.resolve("eula.txt"), test.resolve("eula.txt"));
        backend.prepare();
        for (String value : new String[]{"server-ip=0.0.0.0", "enable-rcon=true", "enable-query=true",
                "management-server-enabled=true", "level-name=existing"}) {
            Files.writeString(properties, localhost + value);
            mustReject(backend);
        }
        Files.writeString(properties, localhost);
        Files.createDirectory(test.resolve("world"));
        mustReject(backend);
        System.out.println("PASS dedicated guards: EULA, loopback, remote access and world isolation");
    }

    public static void main(String[] args) throws Exception {
        checkGuards(Path.of(args[0]), Path.of(args[1]));
        var backend = new DedicatedBackend(Path.of(args[0]), Path.of(args[1]), line -> {
            System.out.println(line);
            var match = TIME.matcher(line);
            if (match.find()) replies.add(Long.parseLong(match.group(1)));
            var rate = RATE.matcher(line);
            if (rate.find()) rates.add(Integer.parseInt(rate.group(1)));
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                BackendRun.start(backend, executor, ExecutionBackend.Capability.LOCAL_HANDOFF);
                throw new AssertionError("probe cannot import a player");
            } catch (UnsupportedOperationException expected) { }
            var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.GLOBAL_CLOCK);
            CompletionStage<?> termination;
            try (run) {
                var host = run.host();
                termination = host.termination();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(125);
                while (!host.readyForLogin()) {
                    if (run.isRetired() || System.nanoTime() >= deadline) throw new AssertionError("startup failed");
                    Thread.sleep(50);
                }
                if (!host.control(TickCommand.PAUSE)) throw new AssertionError("pause rejected");
                Thread.sleep(250);
                long initial = read(host);
                Thread.sleep(250);
                if (read(host) != initial) throw new AssertionError("world still moving");
                long time = initial;
                for (int steps : new int[] {1, 10, 100}) {
                    if (!host.control(TickCommand.step(steps))) throw new AssertionError("step rejected");
                    long end = time + steps;
                    long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                    while (time < end && System.nanoTime() < timeout) {
                        Thread.sleep(steps == 100 ? 500 : 100);
                        time = read(host);
                    }
                    if (time != end) throw new AssertionError("clock " + time + ", expected " + end);
                    Thread.sleep(150);
                    if (read(host) != end) throw new AssertionError("clock did not remain paused");
                }
                for (int rate : new int[] {5, 10, 20}) {
                    if (!host.control(TickCommand.rate(rate)) || !Integer.valueOf(rate).equals(rates.poll(5, TimeUnit.SECONDS)))
                        throw new AssertionError("rate not confirmed: " + rate);
                }
                if (read(host) != time) throw new AssertionError("rate change unfroze the world");
                System.out.println("PASS dedicated rates 5/10/20 confirmed while paused");
                if (!host.control(TickCommand.RESUME)) throw new AssertionError("resume rejected");
                Thread.sleep(400);
                if (read(host) <= time) throw new AssertionError("clock not advancing");
                System.out.println("PASS dedicated 1.21.11 world clock " + initial + " -> " + time + ", paused, 1/10/100, resumed");
            } finally {
                if (!run.awaitRetired(30000)) throw new AssertionError("child not reaped");
            }
            if (!(termination.toCompletableFuture().get(3, TimeUnit.SECONDS) instanceof Process proc) || proc.exitValue() != 0)
                throw new AssertionError("unexpected child exit");
            System.out.println("PASS dedicated server exited cleanly");
        }
    }
}
