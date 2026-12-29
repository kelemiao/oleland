import io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.*;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class NativePhaseWireTest {
    static int count;
    static void rejects(Runnable r){try{r.run();throw new AssertionError("invalid report accepted");}catch(IllegalArgumentException ok){count++;}}
    static Reply ok(long nonce){return new Reply(nonce,Status.OK,19L,"minecraft:overworld",-5,7,0,0,19,25,14,"0".repeat(64));}
    public static void main(String...args){
        var a=ok(7);
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try{
            Reply.CODEC.encode(b,a);var got=Reply.CODEC.decode(b);if(!got.equals(a)||b.isReadable())throw new AssertionError("wire round trip");count++;
            Request.CODEC.encode(b,new Request(0x1f00ab));if(!Request.CODEC.decode(b).equals(new Request(0x1f00ab))||b.isReadable())throw new AssertionError("request wire");count++;
            for(var status:Status.values())if(status!=Status.OK){var x=Reply.denied(42,status);Reply.CODEC.encode(b,x);if(!x.equals(Reply.CODEC.decode(b))||b.isReadable())throw new AssertionError("denial wire");count++;}
        }finally{b.release();}
        rejects(()->new Reply(1,Status.OK,1,"overworld",0,0,1,0,1,0,0,"a".repeat(64)));
        rejects(()->new Reply(1,Status.OK,1,"overworld",0,0,0,0,4096,1,0,"a".repeat(64)));
        rejects(()->new Reply(1,Status.OK,1,"overworld",0,0,0,0,0,0,0,"not-hex"));
        rejects(()->new Reply(1,Status.OK,-1,"overworld",0,0,0,0,0,0,0,"a".repeat(64)));
        rejects(()->new Reply(1,Status.NOT_ALLOWED,-1,"",0,0,0,0,1,0,0,""));
        rejects(()->new Reply(1,Status.NOT_ALLOWED,12,"overworld",0,0,0,0,0,0,0,""));
        rejects(()->new Reply(1,Status.UNAVAILABLE,1,"overworld",0,0,0,0,0,0,0,"a".repeat(64)));
        rejects(()->new Reply(1,Status.UNAVAILABLE,1,"overworld",0,0,4,6,0,0,0,""));
        rejects(()->new Reply(1,Status.OK,1,"x".repeat(129),0,0,0,0,0,0,0,"a".repeat(64)));
        rejects(()->new Reply(1,Status.OK,1,"overworld",Integer.MIN_VALUE,0,0,0,0,0,0,"a".repeat(64)));
        System.out.println("PASS "+count+" native phase wire request/response, absence, bounded and denial checks");
    }
}
