import io.github.kelemiao.oleland.kernel.execution.*;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class BackendTest {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static final class Fake implements ExecutionBackend<Fake>, ExecutionBackend.Host {
        final CompletableFuture<Void> exit = new CompletableFuture<>();
        final AtomicInteger launches = new AtomicInteger(), stops = new AtomicInteger(), disposals = new AtomicInteger();
        final CountDownLatch preparing = new CountDownLatch(1), starting = new CountDownLatch(1);
        final CountDownLatch load, spin;
        boolean failLoad, failLaunch;
        Fake(int loading, int starting) {
            load = new CountDownLatch(loading);
            spin = new CountDownLatch(starting);
        }
        public Profile profile() { return new Profile("test", Deployment.PROCESS, Scheduling.SINGLE, Set.of()); }
        public void prepare() throws Exception {
            preparing.countDown();
            check(load.await(2, TimeUnit.SECONDS));
            if (failLoad) throw new Exception("load");
        }
        public Fake launch() throws Exception {
            starting.countDown();
            check(spin.await(2, TimeUnit.SECONDS));
            if (failLaunch) throw new Exception("spin");
            launches.incrementAndGet();
            return this;
        }
        public boolean control(TickCommand action) { return false; }
        public boolean readyForLogin() { return !exit.isDone(); }
        public CompletionStage<?> termination() { return exit; }
        public void requestStop() { stops.incrementAndGet(); }
        public void dispose() {
            check(launches.get() == 0 || exit.isDone());
            check(disposals.incrementAndGet() == 1);
        }
    }

    private static void retired(BackendRun<Fake> run, Fake backend) {
        check(run.awaitRetired(3000) && backend.disposals.get() == 1);
    }

    private static void failed(BackendRun<Fake> run, Fake backend) {
        try {
            run.host();
            throw new AssertionError();
        } catch (CompletionException expected) { }
        retired(run, backend);
    }

    public static void main(String[] args) throws Exception {
        try (var loader = Executors.newSingleThreadExecutor()) {
            Fake a = new Fake(1, 0);
            var preparing = BackendRun.start(a, loader);
            check(a.preparing.await(2, TimeUnit.SECONDS));
            preparing.close();
            a.load.countDown();
            retired(preparing, a);
            check(a.launches.get() == 0);

            for (int i = 0; i < 100; i++) {
                Fake b = new Fake(0, 1), c = new Fake(0, 0), d = new Fake(0, 0);
                var opening = BackendRun.start(b, loader);
                check(b.starting.await(2, TimeUnit.SECONDS));
                opening.close();
                opening.close();
                b.spin.countDown();
                var waiting = BackendRun.start(c, loader);
                var next = BackendRun.start(d, loader);
                loader.submit(() -> {}).get(2, TimeUnit.SECONDS);
                check(b.stops.get() == 1 && !opening.isRetired() && !next.isDone());
                waiting.close();
                retired(waiting, c);
                check(c.launches.get() == 0 && !next.isDone());
                b.exit.complete(null);
                retired(opening, b);
                check(d.starting.await(2, TimeUnit.SECONDS) && next.host() == d);
                next.close();
                d.exit.complete(null);
                retired(next, d);
            }

            Fake bad = new Fake(0, 0);
            bad.failLoad = true;
            failed(BackendRun.start(bad, loader), bad);
            bad = new Fake(0, 0);
            bad.failLaunch = true;
            failed(BackendRun.start(bad, loader), bad);
            Fake rejected = new Fake(0, 0);
            AtomicInteger submits = new AtomicInteger();
            failed(BackendRun.start(rejected, task -> {
                if (submits.getAndIncrement() > 0) throw new RejectedExecutionException();
                loader.execute(task);
            }), rejected);

            Fake crashed = new Fake(0, 0);
            var run = BackendRun.start(crashed, loader);
            check(crashed.starting.await(2, TimeUnit.SECONDS) && run.host() == crashed);
            crashed.exit.completeExceptionally(new IllegalStateException("crash"));
            try {
                run.awaitRetired(2000);
                throw new AssertionError();
            } catch (CompletionException expected) {
                check(crashed.disposals.get() == 1);
            }
            Fake healthy = new Fake(0, 0);
            var replacement = BackendRun.start(healthy, loader);
            check(healthy.starting.await(2, TimeUnit.SECONDS) && replacement.host() == healthy);
            replacement.close();
            healthy.exit.complete(null);
            retired(replacement, healthy);
        }
        try {
            new ExecutionBackend.Profile("region", ExecutionBackend.Deployment.PROCESS, ExecutionBackend.Scheduling.REGIONS,
                    Set.of(ExecutionBackend.Capability.GLOBAL_CLOCK));
            throw new AssertionError();
        } catch (IllegalArgumentException expected) { }
        try {
            TickCommand.step(-1);
            throw new AssertionError();
        } catch (IllegalArgumentException expected) { }
        System.out.println("PASS backend lifecycle, 100 in-flight cancellations, slot recovery, profile and command validation");
    }
}
