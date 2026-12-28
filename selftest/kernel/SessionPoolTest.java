import io.github.kelemiao.oleland.kernel.SessionPool;
import static io.github.kelemiao.oleland.kernel.SessionPool.WarmDecision.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** Pure policy, exact identity and simultaneous promotion observers. */
public final class SessionPoolTest {
    private static final long MS = 1_000_000L;
    private static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void rejected(Runnable op) {
        try { op.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("ownership conflict accepted");
    }

    public static void main(String[] args) throws Exception {
        Object world = new Object(), nextWorld = new Object(), first = new Object(), second = new Object();
        var pool = new SessionPool<Object, Object>();
        require(pool.warmDecision(world, 0, false, true, false, 0, s -> true) == WAIT);
        require(pool.warmDecision(world, 499*MS, false, true, false, 0, s -> true) == WAIT);
        require(pool.warmDecision(world, 500*MS, false, true, false, 0, s -> true) == CREATE);
        pool.publishWarm(first);
        rejected(() -> pool.publishWarm(second));
        rejected(() -> pool.open(first));
        rejected(() -> pool.open(second));
        require(pool.find(s -> s == first) == first);
        require(pool.promoteWarm(s -> false) == null && pool.warm() == first);
        require(pool.promoteWarm(s -> s == first) == first);
        require(pool.active() == first && pool.warm() == null && !pool.releaseWarm(first));
        rejected(() -> pool.promoteWarm(s -> true));
        rejected(() -> pool.open(second));
        require(pool.warmDecision(world, 1000*MS, false, true, false, 0, s -> true) == WAIT);
        require(pool.warmDecision(world, 1000*MS, false, true, true, 199*MS, s -> true) == WAIT);
        require(pool.warmDecision(world, 1000*MS, false, true, true, 200*MS, s -> true) == CREATE);
        pool.publishWarm(second);
        require(!pool.releaseActive(second) && !pool.releaseWarm(first));
        require(pool.warmDecision(world, 1000*MS, true, true, true, 200*MS, s -> true) == DROP);
        require(pool.detachWarm() == second && pool.active() == first);
        require(pool.releaseActive(first) && !pool.releaseActive(first));
        require(pool.find(s -> true) == null);

        // Source listener identities own their own backoff and a public action still works after exhausted prewarm.
        require(pool.noteWarmFailure(world, 2000*MS) == 1);
        require(pool.warmDecision(world, 11999*MS, false, true, false, 0, s -> true) == WAIT);
        require(pool.warmDecision(world, 12000*MS, false, true, false, 0, s -> true) == CREATE);
        require(pool.noteWarmFailure(world, 12000*MS) == 2);
        require(pool.noteWarmFailure(world, 22000*MS) == 3);
        require(pool.warmDecision(world, 50000*MS, false, true, false, 0, s -> true) == WAIT);
        pool.open(first);
        require(pool.releaseActive(first));
        pool.publishWarm(second);
        require(pool.warmDecision(nextWorld, 50000*MS, false, true, false, 0, s -> false) == DROP);
        require(pool.noteWarmFailure(world, 50001*MS) == 0);
        require(pool.releaseWarm(second));
        require(pool.warmDecision(nextWorld, 50500*MS, false, false, false, 0, s -> true) == WAIT);
        require(pool.warmDecision(nextWorld, 50500*MS, false, true, false, 0, s -> true) == CREATE);
        require(pool.noteWarmFailure(nextWorld, 50500*MS) == 1);
        require(pool.warmDecision(null, 50500*MS, false, false, false, 0, s -> true) == WAIT);

        // System.nanoTime wraps; signed elapsed comparison must still hold.
        var wrap = new SessionPool<Object,Object>();
        long start = Long.MAX_VALUE - 100*MS;
        require(wrap.warmDecision(world,start,false,true,false,0,s->true)==WAIT);
        require(wrap.warmDecision(world,start+499*MS,false,true,false,0,s->true)==WAIT);
        require(wrap.warmDecision(world,start+500*MS,false,true,false,0,s->true)==CREATE);

        // Native callbacks may observe an arbitrary interleaving across the whole promotion. They
        // must never see the owned object disappear or occupy two slots. No sleep or timing assumption.
        for (int i=0; i<300; i++) {
            var concurrent = new SessionPool<Object,Object>();
            Object token = new Object();
            concurrent.publishWarm(token);
            var go = new CountDownLatch(1);
            var error = new AtomicReference<Throwable>();
            Thread reader = Thread.ofVirtual().start(() -> {
                try {
                    go.await();
                    for (int n=0;n<500;n++) {
                        require(concurrent.find(s -> s == token) == token);
                        var frame = concurrent.snapshot();
                        require((frame.active() == token) != (frame.warm() == token));
                    }
                } catch (Throwable t) { error.set(t); }
            });
            go.countDown();
            require(concurrent.promoteWarm(s -> true) == token);
            reader.join();
            if(error.get()!=null) throw new AssertionError(error.get());
        }
        System.out.println("PASS SessionPool: identity, retry/source reset, nano wrap, 150000 promotion observations");
    }
}
