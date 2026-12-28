import io.github.kelemiao.oleland.kernel.RollbackJournal;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class RollbackJournalTest {
    static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        var journal=new RollbackJournal<Integer,String,Integer>();
        var reads=new AtomicInteger();
        journal.observe(4,()->{reads.incrementAndGet();return "old";});
        journal.observe(4,()->{throw new AssertionError("first-write snapshot lost");});
        journal.observe(2,()->null);
        journal.observe(2,()->{throw new AssertionError("missing was recaptured");});
        try {journal.observe(9,()->{throw new IllegalArgumentException("capture");});throw new AssertionError();}
        catch(IllegalArgumentException expected){}
        require(!journal.observed(9),"failed capture registered");
        journal.observe(9,()->"native");
        require(journal.own(42) && !journal.own(42) && journal.own(43),"duplicate ownership");
        require(journal.presentKeys().equals(List.of(4,9)) && journal.missingCount()==1
                && journal.ownedCount()==2 && reads.get()==1,"first observations");
        var applied=new ArrayList<Integer>();
        try {
            journal.restore((key, value)->{
                applied.add(key);
                if(key==4)throw new IllegalArgumentException("broken chunk");
                if(key==2)require(value.isEmpty(),"missing value invented");
                if(key==9)require(value.orElseThrow().equals("native"),"wrong second snapshot");
            },owned->{require(owned.equals(List.of(42,43)),"owned resource order");applied.addAll(owned);});
            throw new AssertionError("partial failure hidden");
        }catch(IllegalStateException expected){require(expected.getSuppressed().length==1,"missing failure");}
        require(applied.equals(List.of(4,2,9,42,43)),"failure suppressed unrelated restoration");
        require(journal.presentCount()==2 && journal.missingCount()==1 && journal.ownedCount()==2,"diagnostics lost");
        try {journal.restore((k,v)->{throw new AssertionError("replay");},e->{});throw new AssertionError();}
        catch(IllegalStateException expected){}
        try {journal.observe(99,()->"unsafe");throw new AssertionError();}
        catch(IllegalStateException expected){}
        System.out.println("PASS first observation, missing state, unique ownership, failure isolation, one-shot teardown");
    }
}
