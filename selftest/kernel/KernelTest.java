import io.github.kelemiao.oleland.kernel.ServerLane;
import io.github.kelemiao.oleland.kernel.SessionLifecycle;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.github.kelemiao.oleland.kernel.SessionLifecycle.*;
import static io.github.kelemiao.oleland.kernel.SessionLifecycle.Action.*;
import static io.github.kelemiao.oleland.kernel.SessionLifecycle.Status.*;

/** Pure JDK 21. From the repository root run powershell -File selftest/kernel/run.ps1 */
public final class KernelTest {
    public static void main(String[] args) throws Exception {
        entryFailures();
        activationAndReturn();
        delayedRetirement();
        for (int i = 0; i < 500; i++) raceCancellation();
        System.out.println("PASS SessionLifecycle and ServerLane, including 500 cancellation races");
    }

    private static void entryFailures() {
        var slot = new SessionLifecycle();
        eq(START_SPIN, slot.begin(true));
        eq(NONE, slot.begin(false));
        slot.requestReturn();
        eq(false, slot.returnPending());
        eq(NONE, slot.advance(MISSING, 0, true, true, false, false));
        eq(STOP_SPIN, slot.advance(MISSING, 0, false, true, false, false));
        eq(Phase.IDLE, slot.phase());
        eq(START_SPIN, slot.begin(true));
        eq(OPEN, slot.advance(MISSING, 0, true, false, false, false));
        eq(ENTRY_FAILED, slot.opened(false));
        eq(OPEN, slot.begin(false));
        eq(NONE, slot.opened(true));
        eq(NONE, slot.advance(PREPARING, OPEN_TIMEOUT_NANOS, true, false, false, false));
        eq(TIMEOUT, slot.advance(PREPARING, OPEN_TIMEOUT_NANOS + 1, true, false, false, false));
        eq(Phase.RETURNING, slot.phase());
        slot.returned(true, false);
        eq(Phase.OPENING, slot.phase());
        slot.requestReturn();
        eq(RETURN, slot.drainReturn(true, true));
        slot.returned(false, false);
        eq(OPEN, slot.begin(false));
        slot.requestReturn();
        eq(ENTRY_FAILED, slot.advance(MISSING, 0, true, false, false, false));
        eq(false, slot.returnPending());
        eq(OPEN, slot.begin(false));
        slot.requestReturn();
        slot.abandon();
        eq(false, slot.returnPending());
        eq(Phase.IDLE, slot.phase());
    }

    private static void activationAndReturn() {
        var slot = new SessionLifecycle();
        for (int i = 0; i < 4; i++) {
            eq(OPEN, slot.begin(false));
            eq(NONE, slot.opened(true));
            slot.requestReturn();
            eq(ACTIVATE, slot.advance(IN_CHARGE, OPEN_TIMEOUT_NANOS + 1, true, false, false, false));
            eq(Phase.ACTIVE, slot.phase());
            eq(BEGIN_FLIGHT, slot.drainReturn(true, true));
            slot.requestReturn();
            eq(NONE, slot.advance(IN_CHARGE, 0, true, false, false, false));
            if (i == 0) {
                eq(REPLACE_WORLD, slot.advance(REPLACING_WORLD, 0, false, false, false, false));
            } else {
                eq(RETURN, slot.advance(IN_CHARGE, 0, true, false, i == 1, i != 1));
            }
            eq(Phase.RETURNING, slot.phase());
            slot.returned(true, true);
            eq(Phase.ACTIVE, slot.phase());
            eq(NONE, slot.advance(IN_CHARGE, 0, true, false, false, true));
            if (i == 3) {
                eq(LOST, slot.drainReturn(false, false));
            } else {
                eq(RETURN, slot.drainReturn(true, false));
                slot.returned(false, true);
            }
            eq(Phase.IDLE, slot.phase());
        }
    }

    private static void delayedRetirement() throws Exception {
        var lane = new ServerLane();
        var active = lane.request();
        var cancelled = lane.request();
        var next = lane.request();
        var last = lane.request();
        eq(true, allowed(active));
        illegal(() -> active.bind(new Thread()));
        illegal(next::abandon);
        cancelled.cancelWait();
        cancelled.cancelWait();
        eq(false, allowed(cancelled));
        illegal(cancelled::abandon);
        var cleanup = new CountDownLatch(1);
        Thread server = Thread.startVirtualThread(() -> await(cleanup));
        try {
            active.bind(server);
            active.cancelWait();
            illegal(active::abandon);
            illegal(() -> active.bind(server));
            illegal(() -> next.bind(server));
            pending(next);
            pending(last);
        } finally {
            cleanup.countDown();
        }
        eq(true, allowed(next));
        eq(false, server.isAlive());
        pending(last);
        next.bind(server); // Even a server that died before publication must release its slot.
        eq(true, allowed(last));
        last.abandon();
        illegal(last::abandon);
    }

    private static void raceCancellation() throws Exception {
        var lane = new ServerLane();
        var owner = lane.request();
        var candidate = lane.request();
        var tail = lane.request();
        var gate = new CountDownLatch(1);
        var cancel = Thread.startVirtualThread(() -> {
            await(gate);
            candidate.cancelWait();
        });
        gate.countDown();
        owner.abandon();
        if (!cancel.join(java.time.Duration.ofSeconds(5))) throw new AssertionError("cancel blocked");
        if (allowed(candidate)) {
            pending(tail);
            candidate.abandon();
        } else {
            illegal(candidate::abandon);
        }
        eq(true, allowed(tail));
        tail.abandon();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
    }

    private static boolean allowed(ServerLane.Lease lease) throws Exception {
        return lease.permission().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    private static void pending(ServerLane.Lease lease) {
        eq(false, lease.permission().toCompletableFuture().isDone());
    }

    private static void illegal(Runnable action) {
        try {
            action.run();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("Expected lease operation to fail");
    }

    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
