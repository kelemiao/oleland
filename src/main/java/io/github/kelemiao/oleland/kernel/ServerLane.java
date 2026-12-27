package io.github.kelemiao.oleland.kernel;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * One local sandbox server per process. A lease covers the gap between spin() and
 * publication to the client as well as the last Fabric shutdown callback. A cancelled
 * waiter owns no thread. Its world can be disposed without waiting for the live game.
 */
public final class ServerLane {
    private final ArrayDeque<Lease> queue = new ArrayDeque<>();
    private Lease owner;

    public final class Lease {
        private final CompletableFuture<Boolean> admitted = new CompletableFuture<>();
        private boolean watching;

        private Lease() {}

        /** A false result means the loader still owns the unstarted world. */
        public CompletionStage<Boolean> permission() {
            return admitted.minimalCompletionStage();
        }

        public void cancelWait() {
            synchronized (ServerLane.this) {
                if (queue.remove(this)) admitted.complete(false);
            }
        }

        /** Launch failed, or cancellation won just before spin. */
        public void abandon() {
            synchronized (ServerLane.this) {
                if (owner != this || watching) throw new IllegalStateException("Not an unbound lease");
                release();
            }
        }

        /** The same exit barrier covers a server thread or a child process. */
        public CompletionStage<?> bind(CompletionStage<?> termination) {
            synchronized (ServerLane.this) {
                if (owner != this || watching) throw new IllegalStateException("Invalid sandbox lease");
                watching = true;
            }
            return termination.whenComplete((ignored, failure) -> {
                synchronized (ServerLane.this) { release(); }
            });
        }

        public void bind(Thread server) { bind(threadExit(server)); }
    }

    public static CompletionStage<Void> threadExit(Thread server) {
        if (server.getState() == Thread.State.NEW) throw new IllegalStateException("Unstarted server");
        var done = new CompletableFuture<Void>();
        Thread.ofVirtual().name("Oleland sandbox retirement").inheritInheritableThreadLocals(false).start(() -> {
            while (server.isAlive()) {
                try { server.join(); }
                catch (InterruptedException ignored) { /* Interrupts cannot end ownership. */ }
            }
            done.complete(null);
        });
        return done.minimalCompletionStage();
    }

    public synchronized Lease request() {
        Lease lease = new Lease();
        queue.addLast(lease);
        if (owner == null) release();
        return lease;
    }

    private void release() {
        owner = queue.pollFirst();
        if (owner != null) owner.admitted.complete(true);
    }
}
