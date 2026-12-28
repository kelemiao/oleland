import io.github.kelemiao.oleland.kernel.TerrainHandoff;
import static io.github.kelemiao.oleland.kernel.TerrainHandoff.Action.*;

public final class TerrainHandoffTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static TerrainHandoff state(){return new TerrainHandoff(32,150,150,50);}
    public static void main(String[] args){
        var ledger=state();
        check(!ledger.opened()&&ledger.admit(0,0,0)==null);
        var first=ledger.open(-11,24,100);
        check(ledger.admit(22,24,100)==null);
        check(ledger.admit(Integer.MAX_VALUE,24,100)==null);
        check(ledger.consider(first.serial(),101,true,false,true).action()==FOLLOW_READY);
        check(ledger.consider(first.serial(),102,true,true,true).action()==STALE);
        check(ledger.followedWhenReady()&&ledger.followDelayNanos()==0);
        check(ledger.owns(first.serial())&&ledger.activeWindow(251)==null&&ledger.opened());
        var second=ledger.open(-99,4,300);
        var permit=ledger.admit(-99,4,449);
        check(permit!=null);
        var separate=state();separate.open(-99,4,300);
        check(!separate.owns(permit));
        check(ledger.publish(permit,449));
        check(!ledger.publish(permit,499)&&ledger.count()==1);
        check(ledger.added(TerrainHandoff.key(-99,4))&&ledger.admit(-99,4,500)==null);
        check(ledger.activeWindow(599)!=null&&ledger.activeWindow(600)==null);
        check(ledger.consider(second.serial(),449,true,false,true).action()==WAIT_TERRAIN);
        check(ledger.consider(second.serial(),450,true,false,true).action()==FOLLOW_MISSING_TERRAIN);
        check(!ledger.followedWhenReady()&&ledger.followDelayNanos()==-1);
        var third=ledger.open(2,3,700);
        var stale=ledger.admit(2,3,701);
        var fourth=ledger.open(3,3,702);
        check(!ledger.owns(third.serial())&&!ledger.publish(stale,703));
        check(ledger.consider(third.serial(),703,true,true,true).action()==STALE);
        check(ledger.consider(fourth.serial(),710,true,false,false).action()==WAIT_DATA);
        check(ledger.consider(fourth.serial(),759,true,false,false).action()==WAIT_DATA);
        check(ledger.consider(fourth.serial(),760,true,false,false).action()==FOLLOW_MISSING_DATA);
        check(!ledger.followedWhenReady()&&ledger.followDelayNanos()==50);
        var fifth=ledger.open(0,0,1000);
        check(ledger.publish(ledger.admit(0,0,1000),1000));
        check(ledger.consider(fifth.serial(),1001,true,false,false).action()==WAIT_TERRAIN);
        check(ledger.consider(fifth.serial(),1002,true,true,false).action()==WAIT_DATA);
        var finalDecision=ledger.consider(fifth.serial(),1025,true,true,true);
        check(finalDecision.action()==FOLLOW_READY&&finalDecision.terrainWaitNanos()==2&&ledger.followDelayNanos()==23);
        var late=ledger.admit(1,0,1026);ledger.close();
        check(!ledger.owns(fifth.serial())&&!ledger.publish(late,1027)&&!ledger.opened()&&ledger.activeWindow(1027)==null);
        check(ledger.count()==2&&!ledger.added(TerrainHandoff.key(0,0)));
        try{ledger.open(0,0,1030);throw new AssertionError();}catch(IllegalStateException expected){}
        var wrap=state();var nearWrap=wrap.open(0,0,Long.MAX_VALUE-10);
        check(wrap.activeWindow(Long.MIN_VALUE+10)!=null);
        check(wrap.consider(nearWrap.serial(),Long.MIN_VALUE+10,true,true,true).action()==FOLLOW_READY);
        System.out.println("PASS independent terrain epoch, stale/cross-session permit, duplicate/expiry, native terrain/data waits, one-shot landing and retirement");
    }
}
