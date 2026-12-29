import io.github.kelemiao.oleland.kernel.NativeOutboundDriver;
import io.github.kelemiao.oleland.kernel.NativeOutboundDriver.*;
import io.github.kelemiao.oleland.kernel.EntryOutbox;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

public final class NativeOutboundDriverTest {
    static int checks;
    enum Phase { NATIVE, PREPARE, HOLD, REFRESH, LIVE, RETURN, REPLACED, PROTOCOL_REPLACED, LOCAL_RETIRED }
    static State state(Phase phase,boolean persistent,boolean scoped,boolean scopedAvailable,boolean available,boolean body,boolean after){
        return new State(phase!=Phase.NATIVE,phase!=Phase.PROTOCOL_REPLACED,phase!=Phase.REPLACED,phase==Phase.LOCAL_RETIRED,
                phase==Phase.RETURN,phase==Phase.LIVE||phase==Phase.REFRESH,
                phase==Phase.HOLD,phase==Phase.REFRESH,persistent,scoped,scopedAvailable,available,after,body,false);
    }
    static State state(Phase phase){return state(phase,false,false,false,true,false,false);}
    static State detached(boolean physicalSource,boolean display,boolean returning,boolean active,boolean refreshing,
                          boolean available,boolean body,boolean scoped,boolean scopeAvailable){
        return new State(true,physicalSource,display,false,returning,active,false,refreshing,false,
                scoped,scopeAvailable,available,false,body,true);
    }
    static State body(Phase phase){return state(phase,false,false,false,true,true,false);}
    static State persistent(Phase phase){return state(phase,true,false,false,true,false,false);}
    static void ok(boolean value){if(!value)throw new AssertionError("outbound check "+checks);checks++;}
    static void route(State s,Kind k,Permit p,Route expected){Route result=NativeOutboundDriver.decide(s,k,p,true);if(result!=expected)throw new AssertionError(s+" "+k+" "+p+" expected "+expected+" got "+result);checks++;}
    static void route(Phase phase,Kind k,Route expected){route(state(phase),k,Permit.NONE,expected);}
    static void waitFor(CountDownLatch l){try{if(!l.await(5,TimeUnit.SECONDS))throw new AssertionError("native outbound fixture blocked");}catch(InterruptedException e){throw new AssertionError(e);}}
    static Object val(){return new String("equal but not identical");}
    public static void main(String[] args)throws Exception{
        for(Kind k:Kind.values())route(Phase.NATIVE,k,Route.WIRE);
        for(Phase phase:Phase.values()) {
            route(phase,Kind.OPAQUE_WIRE,Route.WIRE);
            route(phase,Kind.PROTOCOL,Route.WIRE);
        }
        route(Phase.PREPARE,Kind.MOVE,Route.WIRE);route(Phase.PREPARE,Kind.INPUT,Route.WIRE);
        route(persistent(Phase.PREPARE),Kind.RAW_COMMAND,Permit.NONE,Route.COMMAND);
        route(Phase.HOLD,Kind.MOVE,Route.DROP);route(Phase.HOLD,Kind.TELEPORT_ACK,Route.WIRE);
        route(Phase.HOLD,Kind.SUGGESTION,Route.WIRE);route(Phase.HOLD,Kind.SERVUX_QUERY,Route.WIRE);
        route(Phase.HOLD,Kind.INPUT,Route.BUFFER);route(persistent(Phase.HOLD),Kind.SUGGESTION,Permit.NONE,Route.BUFFER);
        route(Phase.REFRESH,Kind.MOVE,Route.DROP);route(Phase.REFRESH,Kind.TELEPORT_ACK,Route.DROP);route(Phase.REFRESH,Kind.INPUT,Route.BUFFER);
        route(Phase.REFRESH,Kind.SUGGESTION,Route.WIRE);
        route(Phase.LIVE,Kind.MOVE,Route.LOCAL);route(Phase.LIVE,Kind.INPUT,Route.LOCAL);
        route(body(Phase.LIVE),Kind.MOVE,Permit.NONE,Route.WIRE);
        route(Phase.LIVE,Kind.OTHER_PLAYER,Route.OTHER_PLAYER);route(Phase.LIVE,Kind.UNCERTAIN_INTERACT,Route.DROP);
        route(state(Phase.LIVE,false,false,false,false,false,false),Kind.INPUT,Permit.NONE,Route.DROP);
        route(state(Phase.NATIVE,false,true,true,true,false,false),Kind.INPUT,Permit.NONE,Route.LOCAL_SCOPED);
        route(state(Phase.LIVE,false,true,true,true,false,false),Kind.PROTOCOL,Permit.NONE,Route.LOCAL_SCOPED);
        route(state(Phase.LIVE,false,true,false,false,false,false),Kind.INPUT,Permit.NONE,Route.DROP);
        route(state(Phase.LIVE,false,true,false,false,false,false),Kind.OPAQUE_WIRE,Permit.NONE,Route.WIRE);
        route(state(Phase.LIVE,false,true,true,true,false,false),Kind.INPUT,Permit.SOURCE_CALLBACK,Route.WIRE);
        route(state(Phase.LIVE),Kind.MOVE,Permit.SOURCE_CALLBACK,Route.DROP);
        route(body(Phase.LIVE),Kind.MOVE,Permit.SOURCE_CALLBACK,Route.WIRE);
        route(persistent(Phase.LIVE),Kind.RAW_COMMAND,Permit.SOURCE_CALLBACK,Route.COMMAND);
        for(Phase lost:List.of(Phase.REPLACED,Phase.PROTOCOL_REPLACED,Phase.LOCAL_RETIRED)){
            route(lost,Kind.INPUT,Route.DROP);route(lost,Kind.RAW_COMMAND,Route.DROP);
        }
        route(state(Phase.PROTOCOL_REPLACED),Kind.INPUT,Permit.SOURCE_CALLBACK,Route.DROP);
        route(Phase.RETURN,Kind.INPUT,Route.DROP);route(Phase.RETURN,Kind.RAW_COMMAND,Route.DROP);
        route(Phase.RETURN,Kind.MOVE,Route.DROP_RETURN_MOVE);route(Phase.RETURN,Kind.TELEPORT_ACK,Route.DROP);
        route(state(Phase.RETURN),Kind.TELEPORT_ACK,Permit.SOURCE_CALLBACK,Route.DROP);
        route(state(Phase.RETURN),Kind.TELEPORT_ACK,Permit.RETURN_TELEPORT,Route.WIRE);
        route(state(Phase.RETURN),Kind.MOVE,Permit.RETURN_TELEPORT,Route.WIRE);
        route(state(Phase.RETURN),Kind.MOVE,Permit.SOURCE_CALLBACK,Route.DROP_RETURN_MOVE);
        route(state(Phase.RETURN),Kind.INPUT,Permit.CANCELLED_REMOTE_INPUT,Route.WIRE);
        route(persistent(Phase.RETURN),Kind.INPUT,Permit.CANCELLED_REMOTE_INPUT,Route.DROP);
        ok(NativeOutboundDriver.decide(state(Phase.LIVE),Kind.MOVE,Permit.NONE,false)==Route.DROP_INVALID_MOVE);
        ok(NativeOutboundDriver.decide(state(Phase.NATIVE,false,false,false,false,false,true),Kind.MOVE,Permit.NONE,false)==Route.DROP_INVALID_MOVE);
        ok(NativeOutboundDriver.decide(state(Phase.NATIVE),Kind.MOVE,Permit.NONE,false)==Route.WIRE);

        Object wire=val(),listener=val(),other=val();var driver=new NativeOutboundDriver<>(wire,listener);
        ok(driver.permit(wire,listener)==Permit.NONE);
        ok(!driver.run(other,listener,Permit.SOURCE_CALLBACK,()->{throw new AssertionError();}));
        ok(!driver.run(wire,other,Permit.SOURCE_CALLBACK,()->{throw new AssertionError();}));
        var entered=new CountDownLatch(1);var concurrent=new CountDownLatch(1);var observed=new AtomicReference<Route>();
        Thread io=new Thread(()->{waitFor(entered);observed.set(NativeOutboundDriver.decide(state(Phase.LIVE),Kind.INPUT,driver.permit(wire,listener),true));concurrent.countDown();});
        io.start();
        ok(driver.run(wire,listener,Permit.SOURCE_CALLBACK,()->{
            ok(driver.permit(wire,listener)==Permit.SOURCE_CALLBACK);
            entered.countDown();waitFor(concurrent);
            ok(observed.get()==Route.LOCAL);
            route(state(Phase.LIVE),Kind.INPUT,driver.permit(wire,listener),Route.WIRE);
            ok(new NativeOutboundDriver<>(wire,listener).permit(wire,listener)==Permit.NONE);
            ok(driver.permit(wire,other)==Permit.NONE);
            try{driver.run(wire,listener,Permit.RETURN_TELEPORT,()->{
                route(state(Phase.RETURN),Kind.MOVE,driver.permit(wire,listener),Route.WIRE);
                route(state(Phase.RETURN),Kind.TELEPORT_ACK,driver.permit(wire,listener),Route.WIRE);
                throw new IllegalStateException("real source callback reentered return");
            });throw new AssertionError();}catch(IllegalStateException expected){ok(driver.permit(wire,listener)==Permit.SOURCE_CALLBACK);}
        }));
        io.join(5000);ok(!io.isAlive()&&driver.permit(wire,listener)==Permit.NONE);
        route(Phase.RETURN,Kind.TELEPORT_ACK,Route.DROP);
        // Real source kick after native commit: normal input and command completion
        // must use the exact secondary wire, never source acknowledgements or stale permits.
        var lost=detached(false,true,false,true,false,true,false,false,false);
        for(var k:List.of(Kind.MOVE,Kind.INPUT,Kind.SUGGESTION,Kind.TELEPORT_ACK))
            route(lost,k,Permit.NONE,Route.LOCAL);
        route(lost,Kind.RAW_COMMAND,Permit.NONE,Route.COMMAND);
        route(lost,Kind.OTHER_PLAYER,Permit.NONE,Route.OTHER_PLAYER);
        for(var k:List.of(Kind.PROTOCOL,Kind.OPAQUE_WIRE,Kind.SERVUX_QUERY,Kind.UNCERTAIN_INTERACT))
            route(lost,k,Permit.NONE,Route.DROP);
        for(var permit:List.of(Permit.SOURCE_CALLBACK,Permit.RETURN_TELEPORT,Permit.CANCELLED_REMOTE_INPUT))
            route(lost,Kind.INPUT,permit,Route.DROP);
        route(detached(false,true,false,true,false,true,true,false,false),Kind.MOVE,Permit.NONE,Route.DROP);
        route(detached(false,true,false,true,false,true,false,true,true),Kind.INPUT,Permit.NONE,Route.LOCAL_SCOPED);
        route(detached(false,true,false,true,false,true,false,true,false),Kind.INPUT,Permit.NONE,Route.DROP);
        for(var bad:List.of(detached(true,true,false,true,false,true,false,false,false),
                detached(false,false,false,true,false,true,false,false,false),
                detached(false,true,true,true,false,true,false,false,false),
                detached(false,true,false,false,false,true,false,false,false),
                detached(false,true,false,true,true,true,false,false,false),
                detached(false,true,false,true,false,false,false,false,false)))
            route(bad,Kind.INPUT,Permit.NONE,Route.DROP);
        route(Phase.PROTOCOL_REPLACED,Kind.INPUT,Route.DROP);
        ok(NativeOutboundDriver.decide(lost,Kind.MOVE,Permit.NONE,false)==Route.DROP_INVALID_MOVE);
        // Native sends may reenter the session, and another producer may run while this
        // callback is blocked. The outbox has already consumed its contents and lock.
        var outbox=new EntryOutbox<String>(false);outbox.packet("interaction");outbox.text(true,"words");
        var seen=new ArrayList<String>();var late=new CountDownLatch(1);
        int resolved=outbox.resolve(true,p->{
            seen.add(p);Thread producer=new Thread(()->{outbox.packet("too late");outbox.text(false,"also late");late.countDown();});
            producer.start();waitFor(late);
            ok(outbox.resolve(false,x->{throw new AssertionError();},x->{throw new AssertionError();})==0);
            ok(outbox.pending()==0);
        },t->seen.add(t.words()));
        ok(resolved==2&&seen.equals(List.of("interaction","words"))&&outbox.pending()==0);
        var integrated=new EntryOutbox<String>(true);integrated.packet("private edit");integrated.text(true,"private command");
        ok(integrated.resolve(false,x->{throw new AssertionError();},x->{throw new AssertionError();})==2&&integrated.pending()==0);
        System.out.println("Native outbound owner "+checks+" checks PASS");
    }
}