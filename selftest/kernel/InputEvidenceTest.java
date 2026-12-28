import io.github.kelemiao.oleland.kernel.InputEvidence;
import static io.github.kelemiao.oleland.kernel.InputEvidence.Outcome.*;

public final class InputEvidenceTest {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Incorrect evidence transition");
    }

    public static void main(String[] args) throws Exception {
        var first = new InputEvidence("minecraft:overworld", 42, InputEvidence.Terrain.CLIENT, 9);
        var next = new InputEvidence("minecraft:the_nether", 42, InputEvidence.Terrain.CLIENT, 0);
        check(first.scope().capture() != next.scope().capture());
        check(first.scope().missingAtCapture() == 9 && first.scope().clientTick() == 42);
        var blocks = first.blocks();
        var entities = first.entities();
        check(!blocks.mayAccept(10L) && blocks.request(10L) && !blocks.request(10L));
        check(entities.request(10) && entities.request(11));
        blocks.reject(10L);
        check(blocks.status(10L) == REJECTED && blocks.mayAccept(10L));
        blocks.accept(10L, STORED);
        blocks.missing(10L);
        check(!blocks.mayAccept(10L) && blocks.status(10L) == STORED);
        blocks.replay(10L, APPLIED);
        blocks.replay(10L, REJECTED);
        check(blocks.status(10L) == APPLIED && entities.status(10) == PENDING);
        entities.buffer(10);
        check(entities.status(10) == BUFFERED);
        entities.abandonPending();
        check(entities.status(10) == BUFFERED && entities.status(11) == MISSING);
        entities.accept(11, APPLIED);
        entities.accept(11, UNCHANGED);
        check(entities.status(11) == APPLIED);
        entities.reject(10);
        entities.accept(10, APPLIED);
        check(entities.summary().applied() == 2);
        check(entities.request(12) && entities.request(13));
        entities.noData(12);
        entities.removed(13);
        check(entities.summary().unresolved() == 2 && entities.summary().rejected() == 0);
        check(entities.status(12) == NO_DATA && entities.status(13) == REMOVED);
        entities.accept(12, APPLIED);
        entities.noData(12);
        check(entities.status(12) == APPLIED && entities.summary().unresolved() == 1);
        blocks.request(12L);
        blocks.accept(12L, STORED);
        blocks.replay(12L, REJECTED);
        check(blocks.status(12L) == REPLAY_FAILED && !blocks.mayAccept(12L));
        // A timeout can race the sandbox thread. An accepted reply must always win.
        for (int i = 0; i < 500; i++) {
            long pos = i + 20;
            check(blocks.request(pos));
            Thread timeout = Thread.startVirtualThread(() -> blocks.missing(pos));
            blocks.accept(pos, UNCHANGED);
            timeout.join();
            check(blocks.status(pos) == UNCHANGED);
        }
        check(blocks.summary().unchanged() == 500 && blocks.summary().replayFailed() == 1);
        check(next.blocks().status(10L) == null && next.entities().status(10) == null);
        first.close();
        blocks.accept(10L, APPLIED);
        check(blocks.status(10L) == null && !blocks.request(13L) && !entities.request(10));
        check(next.blocks().request(10L) && next.blocks().status(10L) == PENDING);
        System.out.println("PASS input evidence: identity, late and duplicate replies, deferred replay, 500 races, teardown");
    }
}
