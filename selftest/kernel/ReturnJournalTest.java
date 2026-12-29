import io.github.kelemiao.oleland.kernel.ReturnJournal;
import java.util.ArrayList;
import java.util.List;

public final class ReturnJournalTest {
    static void check(boolean v,String detail){if(!v)throw new AssertionError(detail);}
    public static void main(String[] args){
        var j=new ReturnJournal<String>();
        var motion=new ReturnJournal.Key("entity7","motion");
        var equipment=new ReturnJournal.Key("entity7","equipment");
        var effect=new ReturnJournal.Key("entity7","effect");
        var block=new ReturnJournal.Key("chunk-4","block-A");
        var maskA=new ReturnJournal.Key("chunk-4","light-mask-A");
        var maskB=new ReturnJournal.Key("chunk-4","light-mask-B");
        j.append("spawn");
        j.append(motion,"delta1");j.append(motion,"delta2");
        j.replace(effect,"slow");j.replace(equipment,"boots");
        j.replace(equipment,"helmet",(a,b)->a+"+"+b);
        j.append("other actor");
        j.forget(motion);j.replace(motion,"sync");j.append(motion,"relative-after-sync");
        j.replace(block,"chest");j.seal(block);j.append("NBTofChest");j.replace(block,"stone");
        j.replace(maskA,"light-old");j.replace(maskB,"light-B");j.replace(maskA,"light-new");
        var captured=new ArrayList<String>();j.drain(captured::add);
        check(captured.equals(List.of("spawn","slow","boots+helmet","other actor","sync","relative-after-sync",
                "chest","NBTofChest","stone","light-B","light-new")),captured.toString());
        j.drain(captured::add);
        check(captured.size()==11&&j.size()==0,"replay more than once");

        j.append(motion,"delta");j.replace(effect,"effect");j.replace(equipment,"helmet");
        j.replace(block,"glass");j.replace(maskA,"light");
        j.forgetScope("entity7");j.forgetScope("chunk-4");
        check(j.size()==0,"domain retirement left stale property");
        j.replace(block,"A");j.sealScope("chunk-4");j.append("native event");j.replace(block,"B");
        j.supersedeScope("chunk-4");j.replace(block,"full");
        var dependency=new ArrayList<String>();j.drain(dependency::add);
        check(dependency.equals(List.of("A","native event","full")),"later full discards prior dependency");
        j.replace(block,"A");j.sealScope("chunk-4");j.replace(block,"B");
        j.forgetScope("chunk-4");check(j.size()==0,"sealed state leaked");
        j.replace(motion,"old pose"); j.replace(block,"old sign"); j.appendBarrier("unclassified consumer");
        j.replace(block,"new sign"); j.append(motion,"later delta"); j.supersedeScope("entity7");
        var guarded=new ArrayList<String>(); j.drain(guarded::add);
        check(guarded.equals(List.of("old pose","old sign","unclassified consumer","new sign")),
                "opaque barrier lost order or protected unrelated later supersession: "+guarded);
        for(int n=0;n<20_000;n++){j.replace(block,"v"+n);j.appendBarrier("opaque");j.appendBarrier("again");}
        check(j.size()==60_000,"repeated barriers rescanned or lost retained prefixes");
        j.clear();
        for(int i=0;i<20_000;i++){j.replace(block,"serial-"+i);j.sealScope("chunk-4");}
        j.supersedeScope("chunk-4");check(j.size()==20_000,"sealed flood prerequisites discarded");
        j.forgetScope("chunk-4");check(j.size()==0,"sealed flood retirement failed");
        j.append("remove id1,id2");
        j.rewrite(s->s.replace("id1,",""));j.rewrite(s->s.startsWith("remove")?null:s);
        check(j.size()==0,"batch rewrite");
        for(int i=0;i<100_000;i++)j.replace(block,"v"+i);
        check(j.size()==1&&j.count("v99999"::equals)==1,"absolute flood not bounded");
        try{j.drain(x->{throw new IllegalStateException("handler failed");});throw new AssertionError();}
        catch(IllegalStateException expected){}
        check(j.size()==0,"failed replay was eligible for duplicate application");
        System.out.println("PASS ordered return journal: actual arrival, scoped invalidation, partial merge, sealed dependency, 100000 replacements, one-shot failure");
    }
}
