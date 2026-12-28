import io.github.kelemiao.oleland.kernel.InitialPlayback;
import io.github.kelemiao.oleland.kernel.EntryOutbox;
import java.util.*;

public final class InitialPlaybackTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[]args){
        var playback=new InitialPlayback<Integer>();var output=new ArrayList<Integer>();
        playback.begin(List.of(1,2,3));
        check(!playback.drain(2,Long.MAX_VALUE,output::add),"premature publication");
        playback.offer(4);playback.offer(5);
        check(playback.drain(10,Long.MAX_VALUE,v->{output.add(v);if(v==5)playback.offer(6);}),"did not finish");
        check(output.equals(List.of(1,2,3,4,5,6))&&playback.played()==6&&playback.peak()==3,"order or counts");
        try{playback.offer(7);throw new AssertionError();}catch(IllegalStateException expected){}
        var failed=new InitialPlayback<Integer>();failed.begin(List.of(7,8,9));
        try{failed.drain(3,Long.MAX_VALUE,v->{throw new IllegalStateException("native failure");});throw new AssertionError();}
        catch(IllegalStateException expected){}
        check(failed.state()==InitialPlayback.State.ABORTED&&failed.size()==0,"failure state leaked");
        var outbox=new EntryOutbox<String>(false);outbox.packet("sandbox edit");outbox.text(true,"sandbox command");
        outbox.discard();outbox.resolve(false,v->{throw new AssertionError("sent edit to remote");},v->{throw new AssertionError("sent command to remote");});
        System.out.println("PASS bounded initial playback, ordered late packets, cancellation, and sandbox-only input disposal");
    }
}
