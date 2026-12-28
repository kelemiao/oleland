import io.github.kelemiao.oleland.kernel.EntryHandoff;
import io.github.kelemiao.oleland.kernel.EntryOutbox;
import static io.github.kelemiao.oleland.kernel.EntryHandoff.ChargePhase.*;
import static io.github.kelemiao.oleland.kernel.EntryHandoff.Gate.*;

public final class EntryHandoffTest {
    private static final long MS = 1_000_000L;
    private static void require(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void rejected(Runnable action) {
        try { action.run(); }
        catch (IllegalStateException expected) { return; }
        throw new AssertionError("Unexpected transition");
    }

    private static EntryHandoff armed() {
        var entry = new EntryHandoff();
        entry.begin(0, 10 * MS);
        entry.acknowledge(1, 11 * MS);
        require(!entry.readyToCheck(12 * MS));
        require(!entry.announce() && entry.tryLanding() && entry.announce());
        require(!entry.announce() && !entry.tryLanding());
        entry.acknowledge(5, 20 * MS);
        entry.acknowledge(6, 25 * MS);
        require(entry.waited(7) == 2);
        return entry;
    }

    private static boolean skipped() { throw new AssertionError("Unexpected piston scan"); }

    public static void main(String[] args) throws InterruptedException {
        for (boolean integrated : new boolean[]{false,true}) {
            for (boolean commit : new boolean[]{false,true}) {
                var outbox = new EntryOutbox<String>(integrated);
                require(!outbox.allowMapping(false) && outbox.allowMapping(true) != integrated);
                outbox.packet("click");
                outbox.text(true, "setblock");
                var seen = new StringBuilder();
                require(outbox.resolve(commit, seen::append, text -> seen.append(text.words())) == 2);
                require(seen.toString().equals(!commit && integrated ? "" : "clicksetblock"));
                outbox.packet("late");
                require(outbox.resolve(false, ignored -> skipped(), ignored -> skipped()) == 0);
            }
        }
        var failed = new EntryOutbox<String>(false);
        failed.packet("click");
        failed.text(true,"command");
        rejected(() -> failed.resolve(true, p -> { throw new IllegalStateException(); }, ignored -> skipped()));
        require(failed.resolve(false, ignored -> skipped(), ignored -> skipped()) == 0);
        var entry = armed();
        require(entry.check(6, 50*MS, NONE, false, 30*MS+1, 9, EntryHandoffTest::skipped) == PACKETS);
        require(entry.check(7, 100*MS, NONE, false, 80*MS, 9, () -> false) == PISTON);
        require(entry.check(8, 150*MS, NONE, false, 80*MS, 9, () -> true) == COMMIT);
        require(entry.holding() && !entry.readyToCheck(151*MS));
        entry.release();
        var timing = entry.timing(155*MS);
        require(!entry.holding() && timing.total() == 155*MS && timing.packets() == 50*MS
                && timing.piston() == 50*MS && timing.nextTick() == 30*MS);
        rejected(entry::release);
        rejected(() -> entry.begin(0, 1));
        require(armed().check(17, 600*MS, NONE, false, 0, 20, EntryHandoffTest::skipped) == COMMIT);
        require(armed().check(20, 750*MS, NONE, false, 749*MS, 23, EntryHandoffTest::skipped) == PACKETS);
        require(armed().check(21, 800*MS, NONE, false, 799*MS, 23, EntryHandoffTest::skipped) == COMMIT);

        var charge = armed();
        require(charge.check(6, 50*MS, SETTLED, true, 0, 0, EntryHandoffTest::skipped) == CHARGE);
        require(charge.check(7, 100*MS, MOVING, false, 0, 0, EntryHandoffTest::skipped) == CHARGE);
        require(charge.check(9, 200*MS, NONE, false, 0, 0, EntryHandoffTest::skipped) == CHARGE);
        require(charge.check(10, 250*MS, SETTLED, false, 249*MS, 11, EntryHandoffTest::skipped) == COMMIT);
        charge.release();
        require(charge.timing(260*MS).charge() == 200*MS);
        rejected(() -> armed().check(85, 4000*MS, MOVING, false, 0, 0, EntryHandoffTest::skipped));
        rejected(() -> armed().readyToCheck(20_010*MS));

        var pending = new EntryHandoff();
        pending.begin(0, MS);
        require(pending.accelerate(450*MS) && !pending.accelerate(451*MS));
        for (int i = 0; i < 12; i++) require(pending.tryLanding());
        require(!pending.accelerate(200*MS));
        pending.failed(new IllegalArgumentException());
        rejected(() -> pending.readyToCheck(450*MS));
        for (int i = 0; i < 128; i++) {
            var cancelled = new EntryHandoff();
            cancelled.begin(0, 0);
            var server = Thread.startVirtualThread(() -> {
                if (cancelled.tryLanding()) cancelled.announce();
            });
            cancelled.abort();
            server.join();
            cancelled.acknowledge(1, 2);
            require(!cancelled.holding() && !cancelled.readyToCheck(3));
            rejected(cancelled::release);
        }
        System.out.println("PASS entry handoff");
    }
}
