import io.github.kelemiao.oleland.kernel.NativeConnectionDriver;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class NativeConnectionDriverTest {
    static final AtomicInteger checks=new AtomicInteger();
    static void ok(boolean b){if(!b)throw new AssertionError("native connection check "+(checks.get()+1));checks.incrementAndGet();}
    static void await(CountDownLatch l){try{if(!l.await(5,TimeUnit.SECONDS))throw new AssertionError("blocked native callback");}catch(InterruptedException e){throw new AssertionError(e);}}
    static void join(Thread t)throws Exception{t.join(5000);ok(!t.isAlive());}
    static Object val(){return new String("equal, not identical");}
    static final Consumer<Object> noop=c->{};
    static final Consumer<Object> forbidden=c->{throw new AssertionError("unexpected native send/close");};
    public static void main(String[] args)throws Exception {
        Object src=val(), real=val(), world=val(), local=val(), play=val(), impostor=val();
        var d=new NativeConnectionDriver<>(src,real,world);
        ok(d.source(src,real,world)); ok(!d.source(local,real,world));
        ok(!d.source(src,play,world)); ok(!d.source(src,real,val())); ok(!d.owns(null));
        var bind=new AtomicInteger();var messages=new AtomicInteger();
        d.open(()->local,c->{ok(c==local);ok(d.wire()==null);},c->{
            ok(d.owns(c)); ok(!d.install(src,play,play,w->bind.incrementAndGet()));
            ok(!d.install(c,play,impostor,w->bind.incrementAndGet()));messages.incrementAndGet();
        },c->{ok(messages.getAndIncrement()==1);ok(d.install(c,play,play,w->{ok(w==world);bind.incrementAndGet();}));
            ok(!d.ready()); ok(d.play()==play); ok(d.install(c,play,play,w->bind.incrementAndGet()));
            ok(!d.install(c,impostor,impostor,w->bind.incrementAndGet()));
            ok(!d.acceptLogin(c,play,impostor));ok(!d.acceptLogin(src,play,play));ok(!d.acceptLogin(c,impostor,impostor));
            ok(d.acceptLogin(c,play,play));},forbidden);
        ok(bind.get()==1 && messages.get()==2);ok(d.ready());ok(!d.acceptLogin(local,play,play));ok(d.retire(noop)==local);
        ok(d.retire(forbidden)==null);ok(d.play()==null && !d.owns(local) && !d.ready());
        ok(!d.install(local,play,play,w->{throw new AssertionError();}));ok(!d.acceptLogin(local,play,play));
        try{d.open(()->local,forbidden,forbidden,forbidden,forbidden);throw new AssertionError();}catch(IllegalStateException expected){ok(true);}
        var fail=new NativeConnectionDriver<>(src,real,world); var aborts=new AtomicInteger();
        try {fail.open(()->local,noop,c->{throw new IllegalArgumentException();},forbidden,c->{ok(c==local);aborts.incrementAndGet();});
             throw new AssertionError();}catch(IllegalArgumentException expected){ok(aborts.get()==1 && fail.retire(forbidden)==null);}
        var wrong=new NativeConnectionDriver<>(src,real,world);
        try {wrong.open(()->src,forbidden,forbidden,forbidden,forbidden);throw new AssertionError();}catch(IllegalStateException expected){ok(!wrong.owns(src));}
        var during=new NativeConnectionDriver<>(src,real,world); var allocated=new CountDownLatch(1);var finish=new CountDownLatch(1);
        var err=new AtomicReference<Throwable>(); var closed=new AtomicInteger();
        Thread t=new Thread(()->{
            try{during.open(()->{allocated.countDown();await(finish);return local;},noop,forbidden,forbidden,
                    c->{if(c!=local)throw new AssertionError();closed.incrementAndGet();});err.set(new AssertionError());}
            catch(IllegalStateException expected){}catch(Throwable e){err.set(e);}
        });
        t.start();await(allocated);ok(during.retire(forbidden)==null);finish.countDown();join(t);
        ok(err.get()==null && closed.get()==1 && during.retire(forbidden)==null);

        var before=new NativeConnectionDriver<>(src,real,world);
        ok(before.prepare(()->local,noop,forbidden)==local);ok(before.retire(noop)==local);
        ok(!before.write(local,forbidden)); // published, retired, not yet negotiated
        var inFlight=new NativeConnectionDriver<>(src,real,world);
        var entered=new CountDownLatch(1);var drain=new CountDownLatch(1);var sent=new AtomicInteger();var done=new AtomicInteger();
        Thread io=new Thread(()->{try{inFlight.open(()->local,noop,c->{entered.countDown();await(drain);sent.incrementAndGet();},
             forbidden,forbidden);}catch(Throwable e){err.set(e);}});
        io.start();await(entered);
        ok(inFlight.retire(c->{ok(c==local && sent.get()==1);done.incrementAndGet();})==local);
        ok(inFlight.retire(forbidden)==null && !inFlight.owns(local) && done.get()==0);
        ok(inFlight.snapshot().stage()==NativeConnectionDriver.Stage.DRAINING);
        ok(!inFlight.write(local,forbidden) && !inFlight.install(local,play,play,forbidden));
        drain.countDown();join(io);ok(err.get()==null && sent.get()==1 && done.get()==1);
        ok(inFlight.snapshot().stage()==NativeConnectionDriver.Stage.RETIRED);
        var reentrant=new NativeConnectionDriver<>(src,real,world);
        reentrant.open(()->local,noop,c->{ok(!reentrant.install(c,play,play,w->reentrant.retire(noop)));},forbidden,forbidden);
        ok(!reentrant.owns(local) && reentrant.play()==null && !reentrant.ready());
        // Two cold dials using different opaque server-created addresses. Both native wires
        // deliberately have an unpopulated channelActive/remote address throughout the login.
        record ColdWire(Object remoteAddress) {}
        for(int cold=0;cold<2;cold++) {
            var endpoint=val();
            var serverDials=new AtomicInteger();
            var step=new AtomicInteger();
            var coldWire=new ColdWire(null);
            var lane=new NativeConnectionDriver<Object,Object,Object>(src,real,world);
            lane.openAt(()->{ok(serverDials.getAndIncrement()==0);return endpoint;},
                    address->{ok(address==endpoint);return coldWire;},
                    wire->{ok(wire==coldWire && step.getAndIncrement()==0);},
                    (wire,address)->{ok(address==endpoint && wire==coldWire && lane.owns(wire)
                            && ((ColdWire)wire).remoteAddress()==null && step.getAndIncrement()==1);},
                    wire->{ok(wire==coldWire && step.getAndIncrement()==2);},forbidden);
            ok(step.get()==3 && lane.retire(noop)==coldWire);
            try {
                lane.openAt(()->{throw new AssertionError("retired lane must not listen");},
                        address->coldWire,forbidden,(wire,address)->{throw new AssertionError();},forbidden,forbidden);
                throw new AssertionError();
            } catch(IllegalStateException expected){ok(serverDials.get()==1);}
        }
        System.out.println("Native connection owner: "+checks.get()+" checks PASS");
    }
}
