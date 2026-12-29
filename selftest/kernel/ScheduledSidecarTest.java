import io.github.kelemiao.oleland.kernel.nativeplay.NativeScheduledPhase;
import java.io.IOException;
import net.minecraft.nbt.*;
/** File-format guard, independent of the native process differential. */
public final class ScheduledSidecarTest {
    static CompoundTag sample(int n){
        var t=new CompoundTag();t.putInt("xPos",0);t.putInt("zPos",0);
        var entries=new ListTag();var ranks=new long[n];
        for(int i=0;i<n;i++){
            var row=new CompoundTag();row.putString("i","minecraft:observer");row.putInt("x",i);row.putInt("y",64);row.putInt("z",5);
            row.putInt("p",0);row.putInt("t",4);entries.add(row);ranks[i]=10L+i;
        }
        t.put("block_ticks",entries);t.put("fluid_ticks",new ListTag());
        var m=new CompoundTag();m.putLongArray("block_ticks",ranks);m.putLongArray("fluid_ticks",new long[0]);t.put(NativeScheduledPhase.KEY,m);return t;
    }
    static int cases;
    static void accepts(CompoundTag t,boolean stat)throws IOException{
        var before=t.copy();before.remove(NativeScheduledPhase.KEY);
        NativeScheduledPhase.prepareSingleNativeSave(t,stat);if(!before.equals(t))throw new AssertionError("changed native data");cases++;
    }
    static void refuses(CompoundTag t, boolean stat)throws IOException{
        var before=t.copy();
        try{NativeScheduledPhase.prepareSingleNativeSave(t,stat);throw new AssertionError("invalid format accepted");}
        catch(IOException expected){if(!before.equals(t))throw new AssertionError("mutated before refusal");cases++;}
    }
    public static void main(String...args)throws Exception{
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
        accepts(sample(0),true);accepts(sample(2),false);refuses(sample(1),true);
        var t=sample(2);t.getCompoundOrEmpty(NativeScheduledPhase.KEY).putLongArray("block_ticks",new long[]{9,4});refuses(t,false);
        t=sample(2);t.getCompoundOrEmpty(NativeScheduledPhase.KEY).putLongArray("block_ticks",new long[]{4,4});refuses(t,false);
        t=sample(0);t.getCompoundOrEmpty(NativeScheduledPhase.KEY).putInt("unknown",0);refuses(t,true);
        t=sample(0);t.getCompoundOrEmpty(NativeScheduledPhase.KEY).putLongArray("fluid_ticks",new long[]{1});refuses(t,true);
        t=sample(2);t.remove(NativeScheduledPhase.KEY);refuses(t,false);
        t=sample(1);t.remove(NativeScheduledPhase.KEY);accepts(t,false);
        System.out.println("PASS "+cases+" strict Paper native-save/static/legacy sidecar checks");
    }
}
