import io.github.kelemiao.oleland.kernel.PlayAddonOwnership;
import java.util.concurrent.atomic.AtomicInteger;

public final class PlayAddonOwnershipTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static PlayAddonOwnership.Endpoint<String> endpoint(String id,boolean live){return new PlayAddonOwnership.Endpoint<>(id,live);}
    public static void main(String[] args){
        var calls=new AtomicInteger();java.util.function.Function<String,String> lookup=id->{calls.incrementAndGet();return id+"-addon";};
        var source=endpoint("original",true);var active=endpoint("active",true);var warm=endpoint("warm",true);
        var choose=PlayAddonOwnership.choose(true,warm,true,active,source,true,lookup);
        check(choose.authoritative()&&"warm-addon".equals(choose.addon()));
        choose=PlayAddonOwnership.choose(true,endpoint("retired",false),true,active,source,false,lookup);
        check(choose.authoritative()&&choose.addon()==null&&calls.get()==1);
        choose=PlayAddonOwnership.choose(false,null,true,active,source,true,lookup);
        check(choose.authoritative()&&"active-addon".equals(choose.addon()));
        choose=PlayAddonOwnership.choose(false,null,true,null,source,false,lookup);
        check(choose.authoritative()&&choose.addon()==null);
        choose=PlayAddonOwnership.choose(false,null,false,warm,source,true,lookup);
        check(choose.authoritative()&&"original-addon".equals(choose.addon()));
        choose=PlayAddonOwnership.choose(false,null,false,warm,endpoint("stale",false),true,lookup);
        check(choose.authoritative()&&choose.addon()==null);
        choose=PlayAddonOwnership.choose(false,null,false,null,null,false,lookup);
        check(!choose.authoritative()&&choose.addon()==null&&calls.get()==3);
        check(PlayAddonOwnership.choose(false,null,false,null,source,false,id->null).authoritative());
        System.out.println("PASS explicit scoped/current/native play addon ownership, fail-closed stale or absent owner, ordinary Fabric login fallback");
    }
}
