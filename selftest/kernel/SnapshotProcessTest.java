import io.github.kelemiao.oleland.kernel.execution.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SnapshotProcessTest {
    private record Observation(List<ChunkSnapshot> frames, List<String> trace) {}

    private static <T> T get(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private static long step(FabricProcessBackend.Link link, int n, long before) throws Exception {
        if (!get(link.apply(TickCommand.step(n))).accepted()) throw new AssertionError("step refused");
        for (int i = 0; i < 100; i++) {
            Thread.sleep(40);
            var now = get(link.readClock());
            if (now.gameTime() == before + n && now.frozen() && !now.stepping()) return now.gameTime();
        }
        throw new AssertionError("step did not settle");
    }

    private static Observation observe(Path java, Path install, ChunkSnapshot initial, Executor loader) throws Exception {
        var trace = new CopyOnWriteArrayList<String>();
        var checked = new AtomicBoolean();
        var backend = FabricProcessBackend.snapshots(java, install, line -> {
            System.out.println(line);
            int start = line.indexOf("TRACE ");
            if (start >= 0 && line.contains("powered=")) trace.add(line.substring(line.indexOf("powered=", start)));
            if (line.contains("VERIFIED loaded chunk -35,42") && line.contains("block entities=1")
                    && line.contains("block ticks=1") && line.contains("fluid ticks=1")) checked.set(true);
        }, initial);
        var run = BackendRun.start(backend, loader, ExecutionBackend.Capability.CHUNK_SNAPSHOT);
        FabricProcessBackend.Link link;
        Observation result;
        try (run) {
            link = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            while (!link.readyForLogin()) {
                if (run.isRetired() || link.failure() != null || System.nanoTime() >= deadline)
                    throw new AssertionError("snapshot handshake failed", link.failure());
                Thread.sleep(50);
            }
            var state = get(link.readClock());
            if (!state.frozen()) throw new AssertionError("initial state was not frozen");
            if (get(link.capture(500, 500)).isPresent()) throw new AssertionError("read created terrain");
            long time = state.gameTime();
            var frames = new ArrayList<ChunkSnapshot>();
            int advance = initial == null ? 4 : 0;
            for (int i = 1; i <= advance; i++) {
                time = step(link, 1, time);
                if (i == 2 || i == 4) {
                    var frame = get(link.capture(-35, 42)).orElseThrow();
                    if (frame.gameTime() != time) throw new AssertionError("mixed ticks");
                    frames.add(frame);
                    System.out.println("Snapshot size=" + frame.size() + " bytes, game time=" + time);
                }
            }
            step(link, 10, time);
            for (int i = 0; i < 50 && trace.size() < advance + 10; i++) Thread.sleep(50);
            if (trace.size() != advance + 10 || trace.stream().noneMatch(s -> s.contains("powered=true"))
                    || trace.getLast().contains("powered=true") || !trace.getLast().contains("waterBelow=true"))
                throw new AssertionError("inactive observer or fluid " + trace);
            result = new Observation(frames, List.copyOf(trace));
            get(link.apply(TickCommand.RESUME));
            if (get(link.capture(-35, 42)).isPresent()) throw new AssertionError("read while running");
            if (initial != null && !checked.get()) throw new AssertionError("no import verification");
        } finally {
            if (!run.awaitRetired(30000)) throw new AssertionError("snapshot process not reaped");
        }
        if (!(get(link.termination()) instanceof Process child) || child.exitValue() != 0)
            throw new AssertionError("unexpected child exit");
        try {
            get(link.capture(-35, 42));
            throw new AssertionError("retired link still responded");
        } catch (ExecutionException expected) {
            if (!(expected.getCause() instanceof RejectedExecutionException)) throw expected;
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        try (var loader = Executors.newVirtualThreadPerTaskExecutor()) {
            Path java = Path.of(args[0]), source = Path.of(args[1]);
            var first = observe(java, source, null, loader);
            for (int i = 0; i < 2; i++) {
                int offset = i == 0 ? 2 : 4;
                var replay = observe(java, source.resolveSibling(i == 0 ? "target" : "powered"), first.frames().get(i), loader);
                for (int t = 0; t < 10; t++) {
                    var expected = first.trace().get(offset + t);
                    var actual = replay.trace().get(t);
                    if (!expected.equals(actual)) throw new AssertionError("GT " + (offset + t + 1) + ": " + expected + " vs " + actual);
                }
                System.out.println("PASS restored at +" + offset + ", next ten observations match the source");
            }
            System.out.println("PASS three independent JVMs, terrain, chest, pending block and fluid ticks");
        }
    }
}
