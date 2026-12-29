import io.github.kelemiao.oleland.kernel.NativeEntityBook;
import java.util.*;
import java.util.concurrent.*;

public final class NativeEntityBookTest {
    static int checks;static void ok(boolean value){if(!value)throw new AssertionError("native entity book check "+checks);checks++;}
    static Object val(){return new String("same by value");}
    static final class Host {
        Object level,type,registration=new Object();int id;UUID uuid;boolean removed;
        Host(Object level,int id,UUID uuid,Object type){this.level=level;this.id=id;this.uuid=uuid;this.type=type;}
    }
    static void await(CountDownLatch l){try{if(!l.await(5,TimeUnit.SECONDS))throw new AssertionError("entity fixture blocked");}catch(InterruptedException e){throw new AssertionError(e);}}
    public static void main(String[] args)throws Exception{
        Object sourceWorld=val(),target=val(),other=val(),type=val();
        var first=new NativeEntityBook.Source<>(val(),sourceWorld,17,UUID.randomUUID(),type);
        var second=new NativeEntityBook.Source<>(val(),sourceWorld,17,UUID.randomUUID(),type);
        var book=new NativeEntityBook<Object,Host,Object,Object>(sourceWorld,h->new NativeEntityBook.HostIdentity<>(h.level,h.id,h.uuid,h.type),h->h.registration);
        var actual=new HashMap<Integer,Host>();
        java.util.function.Predicate<Host> nativeOwner=h->h.level==target&&!h.removed&&actual.get(h.id)==h;
        ok(!book.capture(new NativeEntityBook.Source<>(first.entity(),other,17,first.uuid(),type)));
        ok(book.capture(first));ok(!book.capture(second));
        var old=new Host(target,17,first.uuid(),type);
        ok(!book.prepare(first,old,target,18,first.uuid(),type));ok(!book.prepare(first,old,target,17,second.uuid(),type));
        ok(!book.prepare(first,old,target,17,first.uuid(),val()));
        ok(book.prepare(first,old,target,17,first.uuid(),type));
        ok(book.claim(old,other)==null);var add=book.claim(old,target);ok(add!=null&&book.claim(old,target)==null);
        actual.put(old.id,old);ok(book.finish(add,true)&&book.bySource(first,target,nativeOwner)==old);
        ok(book.byId(17,other,nativeOwner)==null);
        var gone=book.revoke(first);ok(gone!=null&&!book.owns(first)&&book.bySource(first,target,nativeOwner)==null);
        ok(book.capture(second));var newer=new Host(target,17,second.uuid(),type);
        ok(!book.prepare(first,newer,target,17,first.uuid(),type));ok(book.prepare(second,newer,target,17,second.uuid(),type));
        var now=book.claim(newer,target);actual.put(17,newer);ok(book.finish(now,true));
        ok(!book.discard(gone,target,nativeOwner,h->{throw new AssertionError("wrong occupant discarded");}));
        ok(book.retirementStillRegistered(gone,target)); // ambiguous native indices: stop the session, don't erase other
        old.registration=null;ok(!book.retirementStillRegistered(gone,target));
        ok(actual.get(17)==newer&&book.byId(17,target,nativeOwner)==newer&&book.bySource(first,target,nativeOwner)==null);
        newer.uuid=UUID.randomUUID();ok(book.bySource(second,target,nativeOwner)==null);newer.uuid=second.uuid();
        Object oldRegistration=newer.registration;newer.registration=new Object();ok(book.bySource(second,target,nativeOwner)==null);newer.registration=oldRegistration;
        var retired=book.revoke(second);
        var otherBook=new NativeEntityBook<Object,Host,Object,Object>(sourceWorld,h->new NativeEntityBook.HostIdentity<>(h.level,h.id,h.uuid,h.type),h->h.registration);
        var otherKey=new NativeEntityBook.Source<>(val(),sourceWorld,99,UUID.randomUUID(),type);
        var otherHost=new Host(target,99,otherKey.uuid(),type);ok(otherBook.capture(otherKey)&&otherBook.prepare(otherKey,otherHost,target,99,otherKey.uuid(),type));
        ok(!otherBook.discard(retired,target,nativeOwner,h->{throw new AssertionError("foreign token consumed");}));
        ok(!book.discard(retired,other,nativeOwner,h->{throw new AssertionError();}));
        ok(book.discard(retired,target,nativeOwner,h->{ok(h==newer);h.removed=true;actual.remove(h.id);}));
        ok(!book.discard(retired,target,nativeOwner,h->{throw new AssertionError();}));
        // Native add has acquired its right to run, but the source disappears concurrently.
        var third=new NativeEntityBook.Source<>(val(),sourceWorld,17,UUID.randomUUID(),type);
        var last=new Host(target,17,third.uuid(),type);ok(book.capture(third)&&book.prepare(third,last,target,17,third.uuid(),type));
        var started=new CountDownLatch(1);var finish=new CountDownLatch(1);
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread server=new Thread(()->{try{var claim=book.claim(last,target);if(claim==null)throw new AssertionError();started.countDown();await(finish);
            actual.put(17,last);if(book.finish(claim,true))throw new AssertionError("revoked source resurrected");}catch(Throwable e){failure.set(e);}});
        server.start();await(started);var delayed=book.revoke(third);finish.countDown();server.join(5000);ok(!server.isAlive()&&failure.get()==null&&book.byId(17,target,nativeOwner)==null);
        ok(book.discard(delayed,target,nativeOwner,h->{h.removed=true;actual.remove(h.id);}));
        var foreignBook=new NativeEntityBook<Object,Host,Object,Object>(sourceWorld,h->new NativeEntityBook.HostIdentity<>(h.level,h.id,h.uuid,h.type),h->h.registration);
        ok(!foreignBook.discard(delayed,target,nativeOwner,h->{throw new AssertionError();}));
        System.out.println("Native entity incarnation ownership: "+checks+" checks PASS");
    }
}