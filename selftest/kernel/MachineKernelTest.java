import io.github.kelemiao.oleland.kernel.ConnectionScope;
import io.github.kelemiao.oleland.kernel.ChunkReadiness;
import io.github.kelemiao.oleland.kernel.MachineActivation;
import io.github.kelemiao.oleland.kernel.MachineWakeQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Standalone, using the same mapped Minecraft classes as the development client. */
public final class MachineKernelTest {
    private static long key(int x, int z) {
        return ChunkPos.asLong(x, z);
    }

    private static long key(BlockPos pos) {
        return key(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void activation() {
        long a = key(-1, -1), b = key(0, 0), c = key(1, 0);
        long stone = key(3, 0), distant = key(20, 20);
        var machines = new MachineActivation(Set.of(a, b, c, stone, distant));
        var halo = machines.dependencies(a);
        check(halo.contains(key(2, 1)) && !halo.contains(stone) && halo.contains(key(-2, -2)));
        machines.stoneFormed(stone);
        var gate = new ChunkReadiness();
        gate.beginScan(key(2, 0));
        gate.scanned(key(2, 0), 1);
        for (int i = 0; i < 8; i++) check(machines.advance(gate::readyAround).isEmpty());
        check(machines.advance(gate::readyAround).equals(Set.of(distant)));
        check(!machines.holds(distant) && machines.holds(a) && machines.holds(b) && machines.holds(c));
        gate.completed(key(2, 0), 1);
        check(machines.advance(gate::readyAround).equals(Set.of(a, b, c)));
        check(machines.heldCount() == 1 && !machines.holds(a) && machines.holds(stone));
        for (int i = 10; i < 30; i++) check(machines.advance(gate::readyAround).isEmpty());
        check(machines.advance(gate::readyAround).equals(Set.of(stone)));
        check(machines.heldCount() == 0 && machines.advance(gate::readyAround).isEmpty());
    }

    private static void readiness() throws Exception {
        var gate = new ChunkReadiness();
        var pending = new HashMap<Long, Integer>();
        var rng = new Random(7511);
        for (int i = 0; i < 100_000; i++) {
            int x = rng.nextInt(17) - 8, z = rng.nextInt(17) - 8;
            long k = key(x, z);
            if (!pending.containsKey(k)) {
                gate.beginScan(k);
                check(!gate.ready(k) && !gate.readyAround(k));
                int n = rng.nextInt(5);
                gate.scanned(k, n);
                if (n > 0) pending.put(k, n);
            } else {
                gate.beginScan(k);
                gate.scanned(k, -1);
                gate.completed(k, 1);
                if (pending.merge(k, -1, Integer::sum) == 0) pending.remove(k);
            }
            check(gate.ready(k) == !pending.containsKey(k));
            for (int j = 0; j < 4; j++) {
                int a = x + rng.nextInt(11) - 5, b = z + rng.nextInt(11) - 5;
                boolean ready = true;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    ready &= !pending.containsKey(key(a + dx, b + dz));
                check(ready == gate.readyAround(key(a, b)));
            }
            if (i % 87 == 0) {
                gate.clear();
                pending.clear();
            }
        }
        gate.clear();
        gate.beginScan(Long.MIN_VALUE);
        gate.completed(Long.MIN_VALUE, 1);
        check(!gate.readyAround(Long.MIN_VALUE));
        gate.scanned(Long.MIN_VALUE, 2);
        check(!gate.readyAround(Long.MIN_VALUE));
        gate.completed(Long.MIN_VALUE, 1);
        check(gate.readyAround(Long.MIN_VALUE));
        gate.beginScan(0);
        gate.scanned(0, 100_000);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Runnable deliver = () -> {
                for (int i = 0; i < 50_000; i++) gate.completed(0, 1);
            };
            var first = executor.submit(deliver);
            var second = executor.submit(deliver);
            first.get();
            second.get();
            check(gate.readyAround(0));
            gate.beginScan(key(0, 1));
            gate.scanned(key(0, 1), 1);
            var reader = executor.submit(() -> {
                for (int i = 0; i < 1_000_000; i++) check(!gate.readyAround(i % 2));
            });
            var writer = executor.submit(() -> {
                for (int i = 0; i < 100_000; i++) {
                    gate.beginScan(1);
                    gate.scanned(1, 0);
                }
            });
            reader.get();
            writer.get();
        }
    }

    private static void queue() throws Exception {
        var queue = new MachineWakeQueue();
        var fifo = new ArrayDeque<BlockPos>();
        var reserved = new HashSet<Long>();
        var rng = new Random(1235123L);
        var mutable = new BlockPos.MutableBlockPos();
        for (int step = 0; step < 25_000; step++) {
            for (int i = 0; i < 8; i++) {
                mutable.set(rng.nextInt(-32, 32), rng.nextInt(-5, 5), rng.nextInt(-32, 32));
                queue.offer(mutable);
                queue.offer(mutable);
                if (reserved.add(mutable.asLong())) fifo.add(mutable.immutable());
            }
            var batch = new ArrayList<BlockPos>();
            if (rng.nextInt(4) == 0) {
                var chunks = new HashSet<Long>();
                for (int i = 0; i < 4; i++) chunks.add(key(rng.nextInt(-3, 3), rng.nextInt(-3, 3)));
                int n = fifo.size();
                for (int i = 0; i < n; i++) {
                    var pos = fifo.remove();
                    if (chunks.contains(key(pos))) batch.add(pos);
                    else fifo.add(pos);
                }
                check(queue.takeMachine(chunks).equals(batch));
                Collections.reverse(batch);
            } else {
                int n = Math.min(fifo.size(), rng.nextInt(8));
                for (int i = 0; i < n; i++) {
                    var pos = fifo.remove();
                    check(pos.equals(queue.poll()));
                    batch.add(pos);
                }
            }
            for (var pos : batch) {
                queue.offer(pos);
                if (rng.nextBoolean()) {
                    fifo.add(pos);
                    queue.defer(pos);
                } else {
                    reserved.remove(pos.asLong());
                    queue.complete(pos);
                }
            }
            check(fifo.size() == queue.size());
        }
        while (!fifo.isEmpty()) {
            var pos = fifo.remove();
            check(pos.equals(queue.poll()));
            queue.complete(pos);
        }
        check(queue.poll() == null);
        try (var producers = Executors.newFixedThreadPool(6)) {
            var jobs = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 6; i++) jobs.add(producers.submit(() -> {
                for (int j = 0; j < 50_000; j++) queue.offer(new BlockPos(-j, 0, j));
            }));
            for (var job : jobs) job.get(30, TimeUnit.SECONDS);
        }
        check(queue.size() == 50_000);
        for (int j = 0; j < 50_000; j++) {
            var pos = queue.poll();
            check(pos.equals(new BlockPos(-j, 0, j)));
            queue.complete(pos);
        }
        check(queue.size() == 0);
    }

    private static void connections() throws Exception {
        var scope = new ConnectionScope<String, String, String>();
        String local = new String("wire"), real = new String("wire");
        String a = new String("listener"), b = new String("listener");
        scope.markLocal(local);
        scope.bind(a, local);
        scope.bind(b, real);
        check(scope.owner(a) == local && scope.binding(a).local());
        check(scope.owner(b) == real && !scope.binding(b).local());
        check(!scope.isLocal(real) && !scope.isLocal(null) && scope.owner(null) == null);
        scope.binding(a).clear(); // simulate a late task after the wire was collected
        check(scope.owner(a) == null && scope.binding(a).local());

        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            scope.handle(false, () -> scope.replyFor("outer", () -> {
                check(scope.handling() && !scope.quiet());
                try {
                    check(workers.submit(() -> !scope.handling() && !scope.quiet() && scope.replyingFor() == null).get());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                RuntimeException expected = new RuntimeException();
                try {
                    scope.handle(true, () -> scope.replyFor("inner", () -> {
                        check(scope.handling() && scope.quiet() && "inner".equals(scope.replyingFor()));
                        throw expected;
                    }));
                    throw new AssertionError();
                } catch (RuntimeException caught) {
                    check(caught == expected);
                }
                check(scope.handling() && !scope.quiet() && "outer".equals(scope.replyingFor()));
            }));
        }
        check(!scope.handling() && !scope.quiet() && scope.replyingFor() == null);
        // Both addons can independently belong to a retiring, real or newly logging-in wire.
        for (String retiring : new String[] { null, local }) {
            for (String config : new String[] { null, local, real }) {
                for (String play : new String[] { null, local, real }) {
                    var decision = ConnectionScope.cleanup(retiring, config, play);
                    boolean clear = decision == ConnectionScope.Cleanup.CLEAR_CONFIG || decision == ConnectionScope.Cleanup.CLEAR_AND_RESTORE;
                    boolean restore = decision == ConnectionScope.Cleanup.RESTORE_PLAY || decision == ConnectionScope.Cleanup.CLEAR_AND_RESTORE;
                    check(clear == (config != null && config == retiring));
                    check(restore == ((config == null || config == retiring) && (play == null || play == retiring)));
                }
            }
        }
        System.out.println("PASS listener identity, late packet origin, thread isolation, nested exception, 18 addon ownership cases");
    }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        PistonHandoffTest.run();
        connections();
        activation();
        readiness();
        queue();
        System.out.println("PASS machine activation, 400000 readiness comparisons, 25000 FIFO rounds, 6 producers");
    }
}
