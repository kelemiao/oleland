package io.github.kelemiao.oleland.kernel;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/** Client-thread journal between deciding to enter and publishing the new connection.
 * Protocol responses are routed immediately by the transport and never journaled.
 * No rollback can replay input already consumed by a failed commit.
 */
public final class EntryOutbox<P> {
    public enum Destination { SANDBOX, REMOTE, DISCARD }
    public record Text(boolean command, String words) {}
    private final boolean integrated;
    private final ArrayDeque<P> packets = new ArrayDeque<>();
    private final ArrayDeque<Text> texts = new ArrayDeque<>();
    private boolean resolved;

    public EntryOutbox(boolean integrated) { this.integrated = integrated; }
    public boolean allowMapping(boolean enabled) { return enabled && !integrated; }

    public void packet(P packet) {
        if (!resolved) packets.addLast(packet);
    }

    public void text(boolean command, String words) {
        if (!resolved) texts.addLast(new Text(command, words));
    }

    public Destination destination(boolean commit) {
        if (resolved) return Destination.DISCARD;
        if (commit) return Destination.SANDBOX;
        // A failed local entry is never authorization to change a persistent world.
        return integrated ? Destination.DISCARD : Destination.REMOTE;
    }

    /** Routing already changed but the initial local view was cancelled. Do not
     * forward these sandbox-directed edits or commands to the persistent world. */
    public int pending(){return packets.size()+texts.size();}

    public void discard() { resolved=true;packets.clear();texts.clear(); }

    public int resolve(boolean commit, Consumer<P> send, Consumer<Text> say) {
        Destination target = destination(commit);
        resolved = true;
        int size = packets.size() + texts.size();
        try {
            if (target != Destination.DISCARD) {
                // Preserve transport order: the interaction batch, then unsigned input.
                while (!packets.isEmpty()) send.accept(packets.removeFirst());
                while (!texts.isEmpty()) say.accept(texts.removeFirst());
            }
        } finally {
            packets.clear();
            texts.clear();
        }
        return size;
    }
}
