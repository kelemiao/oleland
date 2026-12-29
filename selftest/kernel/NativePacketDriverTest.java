import io.github.kelemiao.oleland.kernel.NativePacketDriver;
import io.github.kelemiao.oleland.kernel.NativePacketDriver.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import static io.github.kelemiao.oleland.kernel.NativePacketDriver.Kind.*;

public class NativePacketDriverTest {
    static int checks;
    static void ok(boolean b){if(!b)throw new AssertionError("native packet check "+(checks+1));checks++;}
    static Local secondary(Kind k,boolean visible,boolean captured,boolean crossed,boolean bulk){
        return NativePacketDriver.secondary(k,false,visible,captured,crossed,bulk);
    }
    public static void main(String[] args)throws Exception {
        for(Kind k:Kind.values()){
            ok(NativePacketDriver.secondary(k,true,true,true,true,true)==Local.DROP);
            ok(NativePacketDriver.source(k,true,true,true)==Source.APPEND_REPLACEMENT);
            ok(NativePacketDriver.source(k,false,false,false)==Source.NATIVE);
            ok(NativePacketDriver.source(k,false,false,true)==Source.CAPTURE_AND_NATIVE);
        }
        ok(secondary(ORDINARY,false,false,false,false)==Local.DROP);
        ok(secondary(ORDINARY,false,true,false,false)==Local.HOLD);
        ok(secondary(MOD,false,false,false,false)==Local.DELIVER_PARKED_MOD);
        ok(secondary(CHUNK,false,true,false,false)==Local.OMIT_WAITING_CHUNK);
        ok(secondary(CHUNK,false,true,true,false)==Local.HOLD);
        ok(secondary(WORLD_PREAMBLE,false,true,true,false)==Local.DROP);
        ok(secondary(SETTLED,false,true,true,false)==Local.CONFIRM_LANDING);
        ok(secondary(POSITION,false,true,true,false)==Local.CONFIRM_POSITION);
        ok(secondary(RESPAWN,false,true,false,false)==Local.CROSSED);
        ok(secondary(RECONFIGURE,false,false,false,false)==Local.END_PROTOCOL);
        ok(secondary(LOGIN,false,false,false,false)==Local.NATIVE);
        ok(secondary(LOGIN,true,false,true,true)==Local.END_PROTOCOL);
        ok(secondary(RESPAWN,true,false,true,true)==Local.END_PROTOCOL);
        ok(secondary(RECONFIGURE,true,false,true,true)==Local.END_PROTOCOL);
        ok(secondary(FORBIDDEN_MOD,true,false,true,true)==Local.DROP);
        ok(secondary(SETTLED,true,false,true,true)==Local.NATIVE);
        ok(secondary(REFRESH,true,false,true,true)==Local.REFRESH_FENCE);
        ok(secondary(COMMANDS,true,false,true,true)==Local.READ_COMMANDS);
        ok(secondary(CHUNK_BATCH,true,false,true,true)==Local.COUNT_BATCH);
        ok(secondary(MOD,true,false,true,true)==Local.HOLD_BULK_MOD);
        ok(secondary(CHUNK,true,false,true,true)==Local.HOLD_BULK_WORLD);
        ok(secondary(CHUNK,true,false,true,false)==Local.DISPLAY);
        ok(secondary(WORLD_PREAMBLE,true,false,true,false)==Local.DISPLAY);
        for(Kind k:new Kind[]{SETTLED,REFRESH,PROTOCOL})ok(NativePacketDriver.source(k,false,true,false)==Source.NATIVE);
        for(Kind k:new Kind[]{LOGIN,RESPAWN,RECONFIGURE})ok(NativePacketDriver.source(k,false,true,false)==Source.BEGIN_REPLACEMENT);
        ok(NativePacketDriver.source(TRANSFER,false,true,false)==Source.DEFER_TRANSFER);
        ok(NativePacketDriver.source(ORDINARY,false,true,false)==Source.SOURCE_EFFECTS);
        Object w=new String("wire"),l=new String("listener"),p=new String("packet"); var fired=new AtomicInteger();
        for(int i=0;i<4;i++){
            var ticket=new Flight<>(Origin.SECONDARY,w,l,p,fired::incrementAndGet);
            ok(!ticket.deliver(i==0?Origin.SOURCE:Origin.SECONDARY,i==1?new String("wire"):w,
                    i==2?new String("listener"):l,i!=3,(packet,call)->{throw new AssertionError();}));
            ok(!ticket.deliver(Origin.SECONDARY,w,l,true,(packet,call)->{throw new AssertionError();}));
        }
        ok(fired.get()==0);
        var nested=new Flight<>(Origin.SOURCE,w,l,p,fired::incrementAndGet);
        ok(nested.deliver(Origin.SOURCE,w,l,true,(packet,call)->{
            ok(packet==p);ok(!nested.deliver(Origin.SOURCE,w,l,true,(x,y)->{throw new AssertionError();}));call.run();
        }));ok(fired.get()==1);
        var throwing=new Flight<>(Origin.SOURCE,w,l,p,()->{throw new IllegalArgumentException();});
        try{throwing.deliver(Origin.SOURCE,w,l,true,(x,y)->y.run());throw new AssertionError();}
        catch(IllegalArgumentException expected){ok(!throwing.deliver(Origin.SOURCE,w,l,true,(x,y)->y.run()));}
        var concurrent=new Flight<>(Origin.SECONDARY,w,l,p,fired::incrementAndGet);var distinct=new AtomicInteger();
        var start=new CountDownLatch(1);
        Runnable task=()->{try{start.await();}catch(Exception e){throw new AssertionError(e);}
            if(concurrent.deliver(Origin.SECONDARY,w,l,true,(x,y)->y.run()))distinct.incrementAndGet();};
        Thread a=new Thread(task),b=new Thread(task);a.start();b.start();start.countDown();a.join();b.join();
        ok(distinct.get()==1&&fired.get()==2);
        System.out.println("Native packet decisions and replay authority: "+checks+" checks PASS");
    }
}
