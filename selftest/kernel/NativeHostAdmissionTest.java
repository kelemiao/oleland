import io.github.kelemiao.oleland.kernel.NativeHostAdmission;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NativeHostAdmissionTest {
    private static int checks;
    private static void expect(boolean ok,String name){checks++;if(!ok)throw new AssertionError(name);}
    private static final UUID owner=new UUID(1,2), other=new UUID(3,4);
    static NativeHostAdmission<Object> gate(){return new NativeHostAdmission<>(new NativeHostAdmission.Profile(owner,"CapturedLocal"));}
    public static void main(String[] args)throws InterruptedException {
        var a=gate();var client=new Object();var server=new Object();var otherClient=new Object();var unknown=new Object();
        expect(a.grantsOwner(owner,"CapturedLocal"),"captured local owner during native init");
        expect(!a.grantsOwner(owner,"changed"),"same id different captured name");
        expect(!a.grantsOwner(other,"CapturedLocal"),"same name original source id");
        expect(!a.grantsOwner(null,null),"unknown not owner");
        expect(!a.admit(client,server,owner,"CapturedLocal",true,true),"before hello");
        expect(!a.hello(client,false),"source retired before hello");
        expect(!a.hello(null,true),"no actual wire");
        expect(a.hello(client,true),"first exact source hello");
        expect(!a.hello(otherClient,true),"no second hello from successor");
        expect(!a.hello(client,true),"no duplicate hello");
        expect(!a.admit(otherClient,server,owner,"CapturedLocal",true,true),"wrong client");
        expect(!a.admit(client,client,owner,"CapturedLocal",true,true),"self not peer");
        expect(!a.admit(client,server,owner,"CapturedLocal",false,true),"physical peer mismatch");
        expect(!a.admit(client,server,owner,"CapturedLocal",true,false),"source generation replaced");
        expect(!a.admit(client,unknown,other,"CapturedLocal",true,true),"first arrival not owner");
        expect(!a.admit(client,server,owner,"changed",true,true),"wrong captured name");
        expect(a.admittedServer()==null,"failed candidates cannot publish");
        expect(a.admit(client,server,owner,"CapturedLocal",true,true),"captured local actual peer admitted");
        expect(a.admittedServer()==server,"exact server wire stored");
        expect(!a.admit(client,server,owner,"CapturedLocal",true,true),"native admission single-use");
        expect(a.ownsHost(client,server,owner,"CapturedLocal",true,true,false,true),"same native profile and wire (respawn)");
        expect(!a.ownsHost(client,unknown,owner,"CapturedLocal",true,true,false,true),"same id on other object");
        expect(!a.ownsHost(client,server,other,"CapturedLocal",true,true,false,true),"other id doesn't steal owner");
        expect(!a.ownsHost(client,server,owner,"changed",true,true,false,true),"same wire but wrong name");
        expect(!a.ownsHost(client,server,owner,"CapturedLocal",true,false,false,true),"source revoked");
        expect(!a.detach(client,server,true,true),"warm admitted peer cannot detach before native commit");
        expect(!a.permissionsAllowed(client,server,true,false,true,true),"unfinished lost source has no local privilege");
        expect(!a.commit(otherClient,server,true,true),"wrong client cannot publish native fence");
        expect(!a.commit(client,unknown,true,true),"wrong server cannot publish native fence");
        expect(!a.commit(client,server,false,true),"nonphysical peer cannot publish");
        expect(!a.commit(client,server,true,false),"source lost or replaced before refresh cannot publish");
        expect(a.commit(client,server,true,true),"exact native refresh commits actual pair");
        expect(!a.commit(client,server,true,true),"refresh is single use");
        expect(a.permissionsAllowed(client,server,true,true,false,true),"live committed source grants local permission");
        expect(a.ownsHost(client,server,owner,"CapturedLocal",true,true,false,true),"same committed native peer");
        expect(!a.permissionsAllowed(client,server,true,false,true,true),"mere loss without exact callback cannot authorize");
        expect(!a.detach(otherClient,server,true,true),"wrong local client cannot detach");
        expect(!a.detach(client,unknown,true,true),"wrong local server cannot detach");
        expect(!a.detach(client,server,false,true),"lost local peer cannot detach");
        expect(!a.detach(client,server,true,false),"wrong source callback cannot detach");
        expect(a.detach(client,server,true,true),"actual old source kick after native fence");
        expect(!a.detach(client,server,true,true),"no second detach/new source grant");
        expect(a.permissionsAllowed(client,server,true,false,true,true),"actual surviving exact native local peer");
        expect(!a.permissionsAllowed(client,server,true,false,true,false),"replaced native display cannot retain detached owner");
        expect(!a.ownsHost(client,server,owner,"CapturedLocal",true,false,true,false),"same local pair cannot override a replacement display");
        expect(a.ownsHost(client,server,owner,"CapturedLocal",true,false,true,true),"committed host still owner after original disconnect");
        expect(!a.grantsOwner(other,"CapturedLocal"),"wrong UUID cannot gain detached OWNER");
        expect(!a.grantsOwner(owner,"changed"),"wrong name cannot gain detached OWNER");
        expect(!a.ownsHost(client,unknown,owner,"CapturedLocal",true,false,true,true),"detached same id on other wire refuses");
        expect(!a.ownsHost(otherClient,server,owner,"CapturedLocal",true,false,true,true),"detached client wire replaced");
        expect(!a.permissionsAllowed(client,server,false,false,true,true),"detached local peer retired");
        expect(!a.permissionsAllowed(client,server,true,false,false,true),"successor source listener or world cannot inherit detach");
        expect(!a.permissionsAllowed(client,server,true,true,false,true),"reopened source cannot inherit detach");
        a.retire();a.retire();
        expect(!a.permissionsAllowed(client,server,true,false,true,true),"retired detached permission not recoverable");
        expect(a.admittedServer()==null&&!a.grantsOwner(owner,"CapturedLocal"),"retirement revokes identity");
        expect(!a.ownsHost(client,server,owner,"CapturedLocal",true,true,false,true),"no late host");
        expect(!a.hello(client,true),"no reopening previous generation");
        expect(!a.admit(client,server,owner,"CapturedLocal",true,true),"no late native spawn");
        var race=gate();expect(race.hello(client,true),"hello before retirement");
        var gate=new CountDownLatch(1);var result=new AtomicBoolean(true);
        Thread nativeThread=new Thread(()->{
            try{gate.await();result.set(race.admit(client,server,owner,"CapturedLocal",true,true));}
            catch(InterruptedException e){throw new AssertionError(e);}
        });
        nativeThread.start();race.retire();gate.countDown();nativeThread.join(3000);
        expect(!nativeThread.isAlive()&&!result.get()&&race.admittedServer()==null,"retired before real native callback");
        System.out.println("Native host admission "+checks+" checks PASS");
    }
}
