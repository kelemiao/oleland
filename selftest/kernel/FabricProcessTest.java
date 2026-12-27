import io.github.kelemiao.oleland.kernel.execution.*;
import java.nio.file.Path;
import java.util.concurrent.*;

/** Independent Fabric JVM, with observations obtained only from its simulation thread. */
public final class FabricProcessTest {
    private static ClockBridge.State reply(CompletionStage<ClockBridge.State> pending) throws Exception {
        var result = pending.toCompletableFuture().get(9, TimeUnit.SECONDS);
        if (!result.accepted()) throw new AssertionError("refused: " + result);
        return result;
    }

    public static void main(String[] args) throws Exception {
        var backend = new FabricProcessBackend(Path.of(args[0]), Path.of(args[1]), System.out::println);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.GLOBAL_CLOCK);
            FabricProcessBackend.Link host;
            try (run) {
                host = run.host();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(125);
                while (!host.readyForLogin()) {
                    if (run.isRetired() || host.failure() != null || System.nanoTime() >= deadline)
                        throw new AssertionError("no clock bridge", host.failure());
                    Thread.sleep(50);
                }
                var first = reply(host.apply(TickCommand.PAUSE));
                if (!first.frozen()) throw new AssertionError(first);
                Thread.sleep(1300);
                if (reply(host.readClock()).gameTime() != first.gameTime()) throw new AssertionError("unstable");
                long time = first.gameTime();
                for (int n : new int[]{1, 10, 100}) {
                    var after = reply(host.apply(TickCommand.step(n)));
                    long target = time + n;
                    long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                    while ((after.gameTime() < target || after.stepping()) && System.nanoTime() < timeout) {
                        Thread.sleep(n == 100 ? 250 : 50);
                        after = reply(host.readClock());
                    }
                    if (!after.frozen() || after.stepping() || after.gameTime() != target)
                        throw new AssertionError("target " + target + " observed " + after);
                    Thread.sleep(100);
                    if (reply(host.readClock()).gameTime() != target) throw new AssertionError("extra tick");
                    time = target;
                }
                var five = host.apply(TickCommand.rate(5));
                var ten = host.apply(TickCommand.rate(10));
                var twenty = host.apply(TickCommand.rate(20));
                if (reply(five).rate() != 5 || reply(ten).rate() != 10 || reply(twenty).rate() != 20)
                    throw new AssertionError("ordered clock replies");
                if (reply(host.readClock()).gameTime() != time) throw new AssertionError("unexpected resume");
                if (reply(host.apply(TickCommand.RESUME)).frozen()) throw new AssertionError("still frozen");
                Thread.sleep(400);
                if (reply(host.readClock()).gameTime() <= time) throw new AssertionError("not advancing");
                System.out.println("PASS Fabric bridge IPC: heartbeat, " + first.gameTime() + " -> " + time
                        + ", exact 1/10/100, ordered rates 5/10/20, resume");
            } finally {
                if (!run.awaitRetired(30000)) throw new AssertionError("child not reaped");
            }
            if (host.control(TickCommand.PAUSE) || host.readyForLogin() || host.failure() != null)
                throw new AssertionError("retired session", host.failure());
            if (!(host.termination().toCompletableFuture().get(3, TimeUnit.SECONDS) instanceof Process child)
                    || child.exitValue() != 0) throw new AssertionError("unexpected exit");
            System.out.println("PASS Fabric bridge exited cleanly and rejects late commands");
        }
    }
}
