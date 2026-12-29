import io.github.kelemiao.oleland.kernel.NativeWorkLane;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class NativeWorkLaneTest {
    static final AtomicInteger checks=new AtomicInteger();
    static void ok(boolean test){if(!test)throw new AssertionError("native work "+checks);checks.incrementAndGet();}
    static void await(CountDownLatch latch){try{if(!latch.await(5,TimeUnit.SECONDS))throw new AssertionError("native work stalled");}catch(InterruptedException e){throw new AssertionError(e);}}
    static void join(Thread t)throws Exception{t.join(5000);ok(!t.isAlive());}
    static Object value(){return new String("same name");}
    public static void main(String[] args)throws Exception{
        Object host=value(),other=value();
        var queue=new ArrayList<Runnable>();var marks=new ArrayList<String>();
        Thread owner=Thread.currentThread();
        var lane=new NativeWorkLane<Object>((h,r)->{ok(h==host);queue.add(r);},h->h==host && Thread.currentThread()==owner);
        ok(!lane.submit(host,()->{throw new AssertionError();}));lane.bind(host);
        try{lane.bind(host);throw new AssertionError();}catch(IllegalStateException e){ok(true);}
        ok(!lane.submit(other,()->{throw new AssertionError();}));ok(!lane.submit(null,()->{throw new AssertionError();}));
        for(String what:List.of("initial-entity","late-entity","relationship","clock","weather")){
            ok(lane.submit(host,()->marks.add(what)));
        }
        ok(lane.stats().pending()==5 && marks.isEmpty());
        queue.get(0).run();queue.get(0).run();queue.get(1).run();
        ok(marks.equals(List.of("initial-entity","late-entity")));ok(lane.stats().pending()==3 && lane.stats().started()==2);
        lane.retire();lane.retire();ok(lane.stats().retired()&&!lane.stats().attached() && lane.stats().pending()==0 && lane.stats().cancelled()==3);
        queue.forEach(Runnable::run);ok(marks.size()==2);
        ok(!lane.submit(host,()->marks.add("retired")));try{lane.bind(other);throw new AssertionError();}catch(IllegalStateException e){ok(true);}
        var sync=new NativeWorkLane<Object>((h,r)->r.run(),h->true);sync.bind(host);
        try{sync.submit(host,()->{throw new IllegalArgumentException();});throw new AssertionError();}catch(IllegalArgumentException e){ok(sync.stats().started()==1 && sync.stats().cancelled()==0);}
        var refused=new NativeWorkLane<Object>((h,r)->{throw new RejectedExecutionException();},h->true);refused.bind(host);
        try{refused.submit(host,()->{throw new AssertionError();});throw new AssertionError();}catch(RejectedExecutionException e){ok(refused.stats().pending()==0 && refused.stats().cancelled()==1);}
        var denied=new NativeWorkLane<Object>((h,r)->r.run(),h->false);denied.bind(host);
        try{denied.submit(host,()->{throw new AssertionError();});throw new AssertionError();}catch(IllegalStateException e){ok(denied.stats().started()==0 && denied.stats().cancelled()==1);}
        for(int i=0;i<20;i++) {
            var checked=new CountDownLatch(1);var release=new CountDownLatch(1);var ref=new AtomicReference<Runnable>();
            var count=new AtomicInteger();var err=new AtomicReference<Throwable>();
            var racing=new NativeWorkLane<Object>((h,r)->ref.set(r),h->{checked.countDown();await(release);return true;});
            racing.bind(host);ok(racing.submit(host,count::incrementAndGet));
            var exec=new Thread(()->{try{ref.get().run();}catch(Throwable failure){err.set(failure);}});
            exec.start();await(checked);racing.retire();release.countDown();join(exec);
            ok(err.get()==null && count.get()==0 && racing.stats().cancelled()==1 && racing.stats().started()==0);
        }
        var started=new CountDownLatch(1);var finish=new CountDownLatch(1);var ref=new AtomicReference<Runnable>();
        var active=new NativeWorkLane<Object>((h,r)->ref.set(r),h->true);active.bind(host);
        var count=new AtomicInteger();active.submit(host,()->{started.countDown();await(finish);count.incrementAndGet();});
        var thread=new Thread(ref.get());thread.start();await(started);active.retire();ok(!active.submit(host,()->{throw new AssertionError();}));
        finish.countDown();join(thread);ok(count.get()==1 && active.stats().started()==1 && active.stats().cancelled()==0);
        System.out.println("Native work ownership: "+checks+" checks PASS; 20 deterministic retire/dispatch races; no native side effect crossed hosts");
    }
}