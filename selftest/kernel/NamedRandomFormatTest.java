import java.io.IOException;
import java.util.Arrays;
import net.minecraft.nbt.*;
import net.minecraft.world.RandomSequence;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeNamedRandomPhase;

/** Native codec shape and exact synthetic core roundtrip, not actual world acceptance. */
public final class NamedRandomFormatTest {
    static int checks;
    static void check(boolean b,String detail){if(!b)throw new AssertionError(detail);checks++;}
    static void rejects(Checked action)throws Exception{
        try{action.run();throw new AssertionError("invalid RNG metadata admitted");}catch(IOException expected){checks++;}
    }
    interface Checked{void run()throws Exception;}
    public static void main(String...args)throws Exception{
        // Synthetic codec test, production never derives or guesses an unavailable named state.
        var original=new RandomSequence(71351923L,NativeNamedRandomPhase.ID);
        for(int n=0;n<37;n++)original.random().nextFloat();
        var nativeTag=(CompoundTag)RandomSequence.CODEC.encodeStart(NbtOps.INSTANCE,original).getOrThrow();
        var wrapper=new CompoundTag();
        var expected=new NativeNamedRandomPhase.State("a".repeat(64),nativeTag);
        NativeNamedRandomPhase.attach(wrapper,expected);
        var state=NativeNamedRandomPhase.read(wrapper);
        check(state.equals(expected),"native typed metadata roundtrip");
        var loaded=RandomSequence.CODEC.parse(NbtOps.INSTANCE,state.sequence()).getOrThrow();
        for(int n=0;n<100;n++)check(Float.floatToIntBits(original.random().nextFloat())==Float.floatToIntBits(loaded.random().nextFloat()),"native codec float parity "+n);
        var absent=new CompoundTag();
        check(NativeNamedRandomPhase.read(absent)==null,"absent native metadata not recreated");
        var plan=new NativeNamedRandomPhase.Plan();plan.add(wrapper);plan.add(wrapper.copy());
        rejects(()->plan.add(absent));
        var p2=new NativeNamedRandomPhase.Plan();p2.add(absent);rejects(()->p2.add(wrapper));
        var broken=wrapper.copy();broken.getCompoundOrEmpty(NativeNamedRandomPhase.KEY).getCompoundOrEmpty("sequence").putLongArray("source",new long[]{0,0});
        rejects(()->NativeNamedRandomPhase.read(broken));
        var wrong=wrapper.copy();wrong.getCompoundOrEmpty(NativeNamedRandomPhase.KEY).putString("id","minecraft:blocks/stone");
        rejects(()->NativeNamedRandomPhase.read(wrong));
        var extra=wrapper.copy();extra.getCompoundOrEmpty(NativeNamedRandomPhase.KEY).putInt("arbitrary",1);rejects(()->NativeNamedRandomPhase.read(extra));
        var copy=wrapper.copy();NativeNamedRandomPhase.discardForNonRandomScope(copy);check(!copy.contains(NativeNamedRandomPhase.KEY),"known nonrandom scope discarded explicitly");
        rejects(()->NativeNamedRandomPhase.discardForNonRandomScope(broken));
        System.out.println("PASS "+checks+" actual native named-sequence codec/format checks; nextFloat exact, not Gaussian/world RNG");
    }
}
