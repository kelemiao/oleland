package io.github.kelemiao.oleland.kernel;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Objects;
import java.util.function.Consumer;

/** Ordered, bounded initial receive backlog. Its adapter owns the client thread and
 * prevents reentrant child packets of a bundle from overtaking the parent.
 * A successor may be appended while draining; only a completely empty queue is
 * ready. On failure or cancellation no pending local state may be played again.
 */
public final class InitialPlayback<P> {
    private static final int LIMIT=65536;
    public enum State { NEW,DRAINING,COMPLETE,ABORTED }
    private final ArrayDeque<P> packets=new ArrayDeque<>();
    private State state=State.NEW;
    private int played, peak;
    public State state(){return state;}
    public int size(){return packets.size();}
    public int played(){return played;}
    public int peak(){return peak;}
    public boolean draining(){return state==State.DRAINING;}

    public void begin(Collection<P> initial) {
        if(state!=State.NEW || initial.isEmpty() || initial.size()>LIMIT)
            throw new IllegalStateException("Invalid initial playback");
        for(P packet:initial)packets.addLast(Objects.requireNonNull(packet));
        peak=packets.size();
        state=State.DRAINING;
    }
    public void offer(P packet) {
        if(!draining() || packets.size()>=LIMIT)throw new IllegalStateException("Initial playback overflow or retirement");
        packets.addLast(Objects.requireNonNull(packet));peak=Math.max(peak,packets.size());
    }
    public boolean drain(int maxPackets,long budgetNanos,Consumer<P> receive) {
        if(!draining()||maxPackets<1||budgetNanos<1)throw new IllegalStateException("Invalid playback batch");
        long start=System.nanoTime();
        try{
            for(int i=0;i<maxPackets&&!packets.isEmpty();i++){
                P packet=packets.removeFirst();
                receive.accept(packet);played++;
                if(System.nanoTime()-start>=budgetNanos)break;
            }
        }catch(RuntimeException|Error failure){abort();throw failure;}
        if(state==State.DRAINING&&packets.isEmpty())state=State.COMPLETE;
        return state==State.COMPLETE;
    }
    public void abort(){packets.clear();state=State.ABORTED;}
}
