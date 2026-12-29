import io.github.kelemiao.oleland.kernel.InboundAuthority;
import io.github.kelemiao.oleland.kernel.InboundAuthority.Route;
import io.github.kelemiao.oleland.kernel.SessionPool;
import java.util.concurrent.atomic.AtomicReference;

public final class InboundAuthorityTest {
    // Equal-by-value record identities intentionally differ.
    record Identity(String value) {}
    record Owner(Identity wire, Identity play, Identity sourceWire, Identity source, boolean eligible) {}
    static int checks;
    static final Identity sourceWire = new Identity("source-wire"), source = new Identity("source");
    static final Identity activeWire = new Identity("active-wire"), activePlay = new Identity("active-play");
    static final Identity warmWire = new Identity("warm-wire"), warmPlay = new Identity("warm-play");
    static final Identity config = new Identity("config"), alien = new Identity("alien");
    static final Owner active = new Owner(activeWire, activePlay, sourceWire, source, true);
    static final Owner warm = new Owner(warmWire, warmPlay, sourceWire, source, true);
    static final SessionPool.Snapshot<Owner> frame = new SessionPool.Snapshot<>(active, warm);
    public static void main(String[] args) throws Exception {
        expect(frame, activePlay, activeWire, true, true, Route.LOCAL_PLAY, active);
        expect(frame, warmPlay, warmWire, true, true, Route.LOCAL_PLAY, warm);
        expect(frame, config, activeWire, true, false, Route.LOCAL_CONFIG, active);
        expect(frame, config, warmWire, true, false, Route.LOCAL_CONFIG, warm);
        expect(frame, source, sourceWire, false, true, Route.REAL_SOURCE, active);
        expect(frame, alien, alien, false, true, Route.NATIVE, null);
        expect(frame, alien, null, false, false, Route.NATIVE, null);
        expect(frame, null, null, false, false, Route.DROP, null);
        expect(frame, activePlay, warmWire, true, true, Route.DROP, null);
        expect(frame, warmPlay, activeWire, true, true, Route.DROP, null);
        expect(frame, new Identity("active-play"), activeWire, true, true, Route.DROP, null);
        expect(frame, activePlay, new Identity("active-wire"), true, true, Route.DROP, null);
        expect(frame, source, new Identity("source-wire"), false, true, Route.DROP, null);
        expect(frame, source, null, false, true, Route.DROP, null);
        expect(frame, source, warmWire, true, true, Route.DROP, null);
        expect(frame, new Identity("source"), sourceWire, false, true, Route.NATIVE, null);
        expect(frame, warmPlay, null, true, true, Route.DROP, null);
        expect(frame, alien, new Identity("retired-wire"), true, true, Route.DROP, null);
        expect(new SessionPool.Snapshot<>(null,warm), activePlay, activeWire, true, true, Route.DROP, null);
        expect(new SessionPool.Snapshot<>(null,warm), source, sourceWire, false, true, Route.NATIVE, null);
        expect(new SessionPool.Snapshot<>(warm,null), warmPlay, warmWire, true, true, Route.LOCAL_PLAY, warm);
        expect(new SessionPool.Snapshot<>(new Owner(activeWire,activePlay,sourceWire,source,false),warm),
                activePlay,activeWire,true,true,Route.DROP,null);
        expect(new SessionPool.Snapshot<>(active,new Owner(activeWire,warmPlay,sourceWire,source,true)),
                activePlay,activeWire,true,true,Route.DROP,null);
        var selected = InboundAuthority.choose(frame,activePlay,activeWire,true,true,Owner::wire,Owner::play,
                Owner::sourceWire,Owner::source,Owner::eligible);
        expect(new SessionPool.Snapshot<>(warm,null), activePlay,activeWire,true,true,Route.DROP,null);
        check(selected.owner()==active && selected.route()==Route.LOCAL_PLAY,"published decision stays original");
        var addon = new Identity("addon");
        check(InboundAuthority.addon(source,source,sourceWire,sourceWire,addon,addon,true),"exact installed addon");
        check(!InboundAuthority.addon(source,source,sourceWire,sourceWire,addon,addon,false),"closed transport");
        check(!InboundAuthority.addon(source,new Identity("source"),sourceWire,sourceWire,addon,addon,true),"old protocol listener");
        check(!InboundAuthority.addon(source,source,new Identity("source-wire"),sourceWire,addon,addon,true),"wrong binding");
        check(!InboundAuthority.addon(source,source,null,sourceWire,addon,addon,true),"missing binding");
        check(!InboundAuthority.addon(source,source,sourceWire,sourceWire,new Identity("addon"),addon,true),"old addon object");
        check(!InboundAuthority.addon(source,source,sourceWire,sourceWire,addon,null,true),"missing addon");
        Identity proxy = new Identity("decoder"), another = new Identity("decoder");
        var unwrap = new InboundAuthority.Unwrap<>(source,sourceWire,proxy);
        check(InboundAuthority.installed(proxy,sourceWire,unwrap)==source,"actual outer source proxy");
        check(InboundAuthority.installed(proxy,warmWire,unwrap)==proxy,"cross-wire proxy must not inherit authority");
        check(InboundAuthority.installed(another,sourceWire,unwrap)==another,"equal but unrelated decoder");
        check(InboundAuthority.installed(activePlay,sourceWire,unwrap)==activePlay,"new protocol not overridden");
        check(InboundAuthority.installed(proxy,sourceWire,null)==proxy,"scope retired; proxy never permanent authority");
        var scope = new InboundAuthority.Scope<Identity>();
        check(scope.current()==null,"no scope outside callback");
        scope.run(activePlay,()->{
            check(scope.current()==activePlay,"first");
            scope.run(source,()-> check(scope.current()==source,"nested real"));
            check(scope.current()==activePlay,"restored");
            try {scope.run(warmPlay,()->{throw new IllegalStateException("fixture");});}
            catch(IllegalStateException expected){check(scope.current()==activePlay,"restored after throw");}
            AtomicReference<Identity> seen = new AtomicReference<>(alien);
            Thread child = new Thread(()->seen.set(scope.current()));
            child.start();
            try{child.join();}catch(InterruptedException failure){throw new AssertionError(failure);}
            check(seen.get()==null,"no cross-thread leakage");
        });
        check(scope.current()==null,"released after callback");
        // Reproduce the real lost aggregation boundary deterministically: a render decode
        // stays paused in its proxy scope while another actual Java thread receives the
        // next outer wrapper. No global field write: IO must queue that wrapper on source.
        var decodeScope=new InboundAuthority.Scope<InboundAuthority.Unwrap<Identity,Identity>>();
        var physical=new AtomicReference<>(source);
        var received=new java.util.concurrent.LinkedBlockingQueue<Integer>();
        var seenOnIo=new AtomicReference<Identity>();var queuedRoute=new AtomicReference<Route>();
        var enter=new java.util.concurrent.CountDownLatch(1);var arrived=new java.util.concurrent.CountDownLatch(1);
        Thread io=new Thread(()->{
            await(enter);
            var actual=InboundAuthority.decoderView(physical.get(),sourceWire,decodeScope.current());
            seenOnIo.set(actual);
            queuedRoute.set(InboundAuthority.choose(frame,actual,sourceWire,false,true,Owner::wire,Owner::play,
                    Owner::sourceWire,Owner::source,Owner::eligible).route());
            if(actual==source)received.add(82);
            arrived.countDown();
        },"native fixture IO");
        io.start();
        var sequence=new java.util.ArrayList<Integer>();sequence.add(81);
        decodeScope.run(unwrap,()->{
            check(InboundAuthority.decoderView(physical.get(),sourceWire,decodeScope.current())==proxy,"render native getter sees its local decoder");
            check(physical.get()==source,"real field never owns the proxy");
            check(InboundAuthority.decoderView(physical.get(),new Identity("source-wire"),decodeScope.current())==source,"equal but wrong wire not scoped");
            enter.countDown();await(arrived);
            check(seenOnIo.get()==source&&queuedRoute.get()==Route.REAL_SOURCE,"concurrent IO queued the real outer wrapper");
            check(InboundAuthority.decoderView(physical.get(),sourceWire,decodeScope.current())==proxy,"render kept its own scope");
        });
        try {io.join(5000);}catch(InterruptedException e){throw new AssertionError(e);}
        check(!io.isAlive()&&physical.get()==source&&decodeScope.current()==null,"no leaked physical replacement");
        sequence.add(received.remove());sequence.add(83);
        check(sequence.equals(java.util.List.of(81,82,83))&&received.isEmpty(),"outer stream in receipt order once; no gap and no replay");
        decodeScope.run(unwrap,()->{
            var nested=new InboundAuthority.Unwrap<>(source,sourceWire,another);
            decodeScope.run(nested,()->check(InboundAuthority.decoderView(physical.get(),sourceWire,decodeScope.current())==another,"nested exact decoder"));
            check(InboundAuthority.decoderView(physical.get(),sourceWire,decodeScope.current())==proxy,"nested scope returned original");
            physical.set(activePlay);
            check(InboundAuthority.decoderView(physical.get(),sourceWire,decodeScope.current())==activePlay,"native protocol successor not overridden");
        });
        check(physical.get()==activePlay&&decodeScope.current()==null,"leaving decoder cannot restore the predecessor over new native listener");
        System.out.println("PASS immutable ingress authority, exact native identity, stale/drop, nested/throw/thread scope: "+checks);
    }
    static void await(java.util.concurrent.CountDownLatch latch){
        try{if(!latch.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("fixture blocked");}
        catch(InterruptedException e){throw new AssertionError(e);}
    }
    static void expect(SessionPool.Snapshot<Owner> f,Identity listener,Identity wire,
                       boolean marked,boolean play,Route route,Owner owner){
        var got = InboundAuthority.choose(f,listener,wire,marked,play,Owner::wire,Owner::play,
                Owner::sourceWire,Owner::source,Owner::eligible);
        check(got.route()==route && got.owner()==owner && got.source()==(route==Route.REAL_SOURCE?owner:null),
                "unexpected ingress "+got+" wanted "+route);
    }
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
}