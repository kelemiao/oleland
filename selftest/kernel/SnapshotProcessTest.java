import io.github.kelemiao.oleland.kernel.execution.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class SnapshotProcessTest {
    private record Observation(List<ChunkBatch> frames, List<String> trace, String atRestore) {}

    private static boolean group;
    private static List<Integer> phases;
    private static List<ChunkBatch.Position> positions;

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

    private static Observation observe(Path java, Path install, ChunkBatch initial, Executor loader) throws Exception {
        var trace = new CopyOnWriteArrayList<String>();
        var checked = new AtomicBoolean();
        var verifiedEntities = new AtomicReference<Integer>();
        var verifiedEvents = new AtomicReference<Integer>();
        var atRestore = new AtomicReference<String>();
        java.util.function.Consumer<String> observer = line -> {
            System.out.println(line);
            String entities = "VERIFIED active entities=";
            if (line.contains(entities))
                verifiedEntities.set(Integer.parseInt(line.substring(line.indexOf(entities) + entities.length()).trim()));
            String queue = "VERIFIED pending block events=";
            if (line.contains(queue)) verifiedEvents.set(Integer.parseInt(line.substring(line.indexOf(queue) + queue.length()).trim()));
            int start = line.indexOf("TRACE ");
            if (start >= 0 && line.contains("powered=")) trace.add(line.substring(line.indexOf("powered=", start)));
            if (line.contains("RESTORED hopper=")) atRestore.set(line.substring(line.indexOf("hopper=")));
            if (line.contains("VERIFIED loaded chunk " + positions.getFirst().x() + ",42")
                    && (group ? line.matches(".*block entities=[3456] .*") : line.contains("block entities=1 "))) checked.set(true);
        };
        var backend = initial == null ? FabricProcessBackend.snapshots(java, install, observer, null)
                : FabricProcessBackend.restore(java, install, observer, initial);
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
            if (get(link.captureGroup(List.of(positions.getFirst(), new ChunkBatch.Position(500, 500)))).isPresent())
                throw new AssertionError("published partial group");
            var frames = new ArrayList<ChunkBatch>();
            int advance = initial == null ? (group ? 7 : 4) : 0;
            for (int i = 1; i <= advance; i++) {
                time = step(link, 1, time);
                if (phases.contains(i)) {
                    var frame = get(link.captureGroup(positions)).orElseThrow();
                    if (frame.frames().size() != positions.size()) throw new AssertionError("partial group");
                    if (frame.gameTime() != time) throw new AssertionError("mixed ticks");
                    frames.add(frame);
                    System.out.println("Snapshot size=" + frame.size() + " bytes, game time=" + time);
                }
            }
            step(link, 10, time);
            for (int i = 0; i < 50 && trace.size() < advance + 10; i++) Thread.sleep(50);
            if (trace.size() != advance + 10 || (initial == null && trace.stream().noneMatch(s -> s.contains("powered=true")))
                    || trace.getLast().contains("powered=true") || !trace.getLast().contains("waterBelow=true"))
                throw new AssertionError("inactive observer or fluid " + trace);
            if (group && (trace.stream().noneMatch(s -> s.contains("lamp=true")) || trace.getLast().contains("lamp=true")))
                throw new AssertionError("no cross-region lamp cycle " + trace);
            if (group && initial == null && (trace.stream().noneMatch(s -> s.contains("load=extend/0.5/"))
                    || trace.stream().noneMatch(s -> s.contains("base=retract/"))
                    || !trace.getLast().contains("load=Block{minecraft:stone}")
                    || !trace.get(2).contains("pendingLoads=[extend/0.5/")
                    || !trace.getLast().contains("pendingLoads=[Block{minecraft:diorite}, Block{minecraft:diorite}, Block{minecraft:diorite}]")
                    || !trace.getFirst().contains("hopper=5/1 ") || !trace.getLast().contains("hopper=3/3 ")))
                throw new AssertionError("inactive piston or hopper " + trace);
            if (group && initial == null
                    && (!trace.get(1).contains("shard/17/2@-33:") || !trace.get(1).contains("tnt/71@-32:")
                    || !trace.get(6).contains("resting/3/7/true@-33:")
                    || !trace.get(6).contains("shard/17/7@-32:") || !trace.get(6).contains("tnt/66@-33:")
                    || !trace.get(1).matches(".*sand/2/[^@]+@-33:.*")
                    || !trace.get(6).matches(".*sand/7/[^@]+@-32:.*")
                    || trace.stream().noneMatch(s -> s.matches(".*landedSand=\\[-5[01][0-9]\\].*"))))
                throw new AssertionError("expected both entities to cross the region boundary " + trace.get(6));
            result = new Observation(frames, List.copyOf(trace), atRestore.get());
            get(link.apply(TickCommand.RESUME));
            if (get(link.captureGroup(positions)).isPresent()) throw new AssertionError("read while running");
            if (initial != null && !checked.get()) throw new AssertionError("no import verification");
            if (initial != null) {
                if (!Integer.valueOf(group ? 4 : 0).equals(verifiedEntities.get()))
                    throw new AssertionError("wrong restored entity count " + verifiedEntities.get());
                int expected = group && trace.getFirst().contains("pendingLoads=[extend/0.5/") ? 3 : 0;
                if (!Integer.valueOf(expected).equals(verifiedEvents.get()))
                    throw new AssertionError("wrong restored event count " + verifiedEvents.get());
            }
        } finally {
            if (!run.awaitRetired(30000)) throw new AssertionError("snapshot process not reaped");
        }
        if (!(get(link.termination()) instanceof Process child) || child.exitValue() != 0)
            throw new AssertionError("unexpected child exit");
        try {
            get(link.captureGroup(positions));
            throw new AssertionError("retired link still responded");
        } catch (ExecutionException expected) {
            if (!(expected.getCause() instanceof RejectedExecutionException)) throw expected;
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        group = args.length > 2 && args[2].equals("group");
        phases = group ? List.of(2, 3, 4, 5, 7) : List.of(2, 4);
        positions = group ? List.of(new ChunkBatch.Position(-33, 42), new ChunkBatch.Position(-32, 42))
                : List.of(new ChunkBatch.Position(-35, 42));
        try (var loader = Executors.newVirtualThreadPerTaskExecutor()) {
            Path java = Path.of(args[0]), source = Path.of(args[1]);
            var first = observe(java, source, null, loader);
            String[] targets = group ? new String[]{"target", "extending", "powered", "retracting", "delayed"}
                    : new String[]{"target", "powered"};
            for (int i = 0; i < phases.size(); i++) {
                int offset = phases.get(i);
                var replay = observe(java, source.resolveSibling(targets[i]), first.frames().get(i), loader);
                if (group) {
                    String checkpoint = first.trace().get(offset - 1);
                    if (!checkpoint.substring(checkpoint.indexOf("hopper=")).equals(replay.atRestore()))
                        throw new AssertionError("machine changed before first step at GT " + offset + ": "
                                + checkpoint + " vs " + replay.atRestore());
                }
                for (int t = 0; t < 10; t++) {
                    var expected = first.trace().get(offset + t);
                    var actual = replay.trace().get(t);
                    if (!expected.equals(actual)) throw new AssertionError("GT " + (offset + t + 1) + ": " + expected + " vs " + actual);
                }
                System.out.println("PASS restored at +" + offset + ", next ten observations match the source");
            }
            System.out.println(group ? "PASS six JVMs, cross-region TNT, item, piston, observer, lamp, hopper and fluid, five phases"
                    : "PASS three independent JVMs, terrain, chest, pending block and fluid ticks");
        }
    }
}
