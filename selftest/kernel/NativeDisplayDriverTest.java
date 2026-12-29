import io.github.kelemiao.oleland.kernel.NativeDisplayDriver;
import static io.github.kelemiao.oleland.kernel.NativeDisplayDriver.Stage.*;
import static io.github.kelemiao.oleland.kernel.NativeDisplayDriver.Target.*;

public final class NativeDisplayDriverTest {
    static int checks;
    static void ok(boolean b){if(!b)throw new AssertionError("display check "+(checks+1));checks++;}
    static void refused(Runnable f){try{f.run();throw new AssertionError("unexpected display authority");}catch(IllegalStateException expected){checks++;}}
    static Object val(){return new String("equal but not identical");}
    public static void main(String[] args) {
        Object l=val(),w=val(),p=val(),m=val();
        var d=new NativeDisplayDriver<>(l,w,p,m);
        ok(d.stage()==WAITING && !d.visible());ok(d.target(l,w,p,m)==ORIGINAL);
        ok(d.target(l,w,p,val())==ORIGINAL_WORLD_ONLY);ok(d.target(l,w,val(),m)==ORIGINAL_WORLD_ONLY);
        ok(d.target(l,null,null,null)==DIFFERENT_WORLD);ok(d.target(val(),w,p,m)==DIFFERENT_WORLD);
        refused(()->d.publish(l,w,p,m));refused(()->d.capture(l,val(),p,m));ok(d.stage()==WAITING);
        d.capture(l,w,p,m);ok(d.stage()==CAPTURING && !d.visible());
        refused(()->d.capture(l,w,p,m));refused(()->d.publish(l,w,val(),m));ok(d.stage()==CAPTURING);
        d.publish(l,w,p,m);ok(d.visible());refused(()->d.publish(l,w,p,m));
        ok(d.returning(l,w,p,m)==ORIGINAL && d.stage()==RESTORING && d.visible());
        refused(()->d.returning(l,w,p,m));d.close();ok(!d.visible());refused(()->d.capture(l,w,p,m));
        for(int kind=0;kind<4;kind++) {
            var displaced=new NativeDisplayDriver<>(l,w,p,m);displaced.capture(l,w,p,m);displaced.publish(l,w,p,m);
            var target=displaced.returning(kind==0?val():l,kind==1?val():w,kind==2?val():p,kind==3?val():m);
            ok(target==(kind<2?DIFFERENT_WORLD:ORIGINAL_WORLD_ONLY));ok(displaced.stage()==CLOSED&&!displaced.visible());
            refused(()->displaced.publish(l,w,p,m));refused(()->displaced.returning(l,w,p,m));
        }
        for(int kind=0;kind<4;kind++) {
            Object[] view={l,w,p,m};
            var owned=new NativeDisplayDriver<>(l,w,p,m);
            refused(()->owned.restoration(()->ORIGINAL));
            owned.capture(l,w,p,m);owned.publish(l,w,p,m);
            owned.returning(l,w,p,m);
            var lease=owned.restoration(()->owned.target(view[0],view[1],view[2],view[3]));
            refused(()->owned.restoration(()->ORIGINAL));
            ok(lease.getAsBoolean());owned.close();ok(lease.getAsBoolean()); // transport closed before native replay
            int[] writes={0};if(lease.getAsBoolean()){writes[0]++;view[kind]=val();}
            ok(!lease.getAsBoolean());
            view[kind]=new Object[]{l,w,p,m}[kind]; // an observed loss cannot resurrect stale replay
            if(lease.getAsBoolean())writes[0]++;
            ok(writes[0]==1 && !lease.getAsBoolean());
        }
        System.out.println("Native display ownership: "+checks+" checks PASS");
    }
}
