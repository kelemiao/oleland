import io.github.kelemiao.oleland.kernel.execution.*;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;

/** Real native world, no fabricated samples. The test fixture owns this loopback-only server. */
public final class SignalProcessTest {
    private static <T> T get(CompletionStage<T> reply) throws Exception {
        return reply.toCompletableFuture().get(12, TimeUnit.SECONDS);
    }

    private static void check(boolean value, String detail) {
        if (!value) throw new AssertionError(detail);
    }

    private static long step(FabricProcessBackend.Link link, long time, int amount) throws Exception {
        check(get(link.apply(TickCommand.step(amount))).accepted(), "step refused");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(14);
        while (System.nanoTime() < deadline) {
            var read = get(link.readClock());
            if (!read.stepping() && read.frozen() && read.gameTime() == time + amount) return read.gameTime();
            Thread.sleep(80);
        }
        throw new AssertionError("step did not settle");
    }

    public static void main(String[] args) throws Exception {
        var backend = FabricProcessBackend.instrumented(Path.of(args[0]), Path.of(args[1]), System.out::println);
        var observer = new SignalTrace.Point(-33*16+15, -58, 42*16+8);
        var lamp = new SignalTrace.Point(-32*16, -58, 42*16+8);
        var chest = new SignalTrace.Point(-33*16+4, -58, 42*16+3);
        var missing = new SignalTrace.Point(10_000_000, 64, -10_000_000);
        var points = List.of(observer, lamp, chest, missing);

        try (var loader = Executors.newVirtualThreadPerTaskExecutor()) {
            var run = BackendRun.start(backend, loader, ExecutionBackend.Capability.SIGNAL_RECORDER,
                    ExecutionBackend.Capability.GLOBAL_CLOCK);
            FabricProcessBackend.Link link;
            try (run) {
                link = run.host();
                long ready = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
                while (!link.readyForLogin()) {
                    if (run.isRetired() || link.failure()!=null || System.nanoTime()>=ready)
                        throw new AssertionError("no instrumented bridge", link.failure());
                    Thread.sleep(50);
                }
                check(get(link.apply(TickCommand.PAUSE)).frozen(), "could not freeze");
                var initial = get(link.configureSignals(points));
                check(initial.generation()==1 && initial.points().equals(points) && initial.frames().size()==1,
                        "initial trace " + initial);
                long time = initial.frames().getFirst().gameTime();
                Thread.sleep(750);
                check(get(link.readSignals()).equals(initial), "frozen clock duplicated samples");
                time = step(link, time, 10);
                var trace = get(link.readSignals());
                check(trace.frames().size()==11 && trace.frames().getLast().gameTime()==time, "lost tick samples " + trace);
                boolean high=false, lowAfterHigh=false, lampHigh=false;
                long previous=trace.frames().getFirst().gameTime()-1;
                for (var frame:trace.frames()) {
                    check(frame.gameTime()==previous+1, "gap in native step trace");
                    previous=frame.gameTime();
                    var s=frame.samples();
                    check(s.get(0).block().equals("minecraft:observer") && s.get(1).block().equals("minecraft:redstone_lamp")
                            && s.get(2).block().equals("minecraft:chest") && s.get(2).power()==-1
                            && s.get(3).equals(SignalTrace.Sample.UNLOADED), "bad signal provenance " + frame);
                    if (s.get(0).power()==15) high=true;
                    if (high && s.get(0).power()==0) lowAfterHigh=true;
                    if (s.get(1).power()==15) lampHigh=true;
                }
                check(high && lowAfterHigh && lampHigh, "observer/lamp did not show native pulse " + trace);
                System.out.println("PASS actual observer/lamp trace " + trace.frames().size() + " consecutive GTs, known/unknown/unloaded separate");
                for (int i=0; i<3; i++) time=step(link,time,100);
                var bounded=get(link.readSignals());
                check(bounded.frames().size()==SignalTrace.LIMIT && bounded.frames().getLast().gameTime()==time
                        && bounded.frames().getFirst().gameTime()==time-SignalTrace.LIMIT+1, "unbounded or missing tail");
                try {
                    link.configureSignals(List.of(observer, observer));
                    throw new AssertionError("duplicate probe accepted");
                } catch (IllegalArgumentException expected) {}
                var disabled=get(link.configureSignals(List.of()));
                check(disabled.generation()==2 && disabled.points().isEmpty() && disabled.frames().isEmpty(), "clear");
                time=step(link,time,1);
                check(get(link.readSignals()).equals(disabled), "disabled recorder collected ticks");
                var rebound=get(link.configureSignals(List.of(lamp)));
                check(rebound.generation()==3 && rebound.frames().size()==1 && rebound.frames().getFirst().gameTime()==time,
                        "rebind reused history");
                System.out.println("PASS bounded 240-frame recorder, invalid probes, frozen clock, disable/rebind");
            } finally {
                check(run.awaitRetired(30000), "instrumented process did not retire");
            }
            try {
                get(link.readSignals());
                throw new AssertionError("retired recorder accepted request");
            } catch (ExecutionException expected) {
                check(expected.getCause() instanceof RejectedExecutionException, "unexpected late request " + expected);
            }
            check(get(link.termination()) instanceof Process process && process.exitValue()==0, "unexpected process exit");
            System.out.println("PASS signal process exits cleanly and rejects stale requests");
        }
    }
}
