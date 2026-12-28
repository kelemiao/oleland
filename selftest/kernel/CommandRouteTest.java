import io.github.kelemiao.oleland.kernel.CommandRoute;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static io.github.kelemiao.oleland.kernel.CommandRoute.Action.*;
public final class CommandRouteTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        var count=new AtomicInteger();
        java.util.function.BooleanSupplier source=()->{count.incrementAndGet();return true;};
        check(CommandRoute.resolve(true,"/oleland independent export x",List.of(),true,true,true,source)==CLIENT_ONLY);
        check(CommandRoute.resolve(true,"minecraft:stop",List.of(),true,true,true,source)==LEAVE);
        check(CommandRoute.resolve(true,"minecraft:execute run minecraft:stop",List.of("minecraft:execute","minecraft:stop"),true,true,true,source)==LEAVE);
        check(!CommandRoute.leaves("execute run say run stop",List.of("execute","say")));
        check(!CommandRoute.leaves("execute run tellraw @s {\"text\":\"run stop\"}",List.of()));
        check(CommandRoute.leaves("execute as @s run minecraft:stop",List.of()));
        check(CommandRoute.leaves("execute run minecraft:stop",List.of("execute","run")));
        check(!CommandRoute.leaves("execute run say run stop",List.of("execute","run","say")));
        check(CommandRoute.resolve(true,"advancement grant @s only minecraft:end/kill_dragon",List.of(),true,true,true,source)==LOCAL);
        check(CommandRoute.resolve(true,"minecraft:execute run minecraft:advancement",List.of("execute","minecraft:advancement"),true,true,true,source)==LOCAL);
        check(CommandRoute.resolve(true,"execute run player test spawn",List.of("execute","player"),true,true,true,source)==LOCAL);
        check(CommandRoute.resolve(true,"setblock 0 0 0 stone",List.of(),false,true,true,source)==LOCAL);
        check(count.get()==0);
        check(CommandRoute.resolve(true,"setblock 0 0 0 stone",List.of(),true,true,true,source)==REMOTE_AND_MIRROR);
        check(CommandRoute.resolve(true,"minecraft:tp @s 0 0 0",List.of(),true,true,true,source)==REMOTE_ONLY);
        check(CommandRoute.resolve(true,"minecraft:execute run minecraft:teleport",List.of("minecraft:execute","minecraft:teleport"),true,true,true,source)==REMOTE_ONLY);
        check(CommandRoute.resolve(true,"gamemode creative",List.of(),true,true,true,()->false)==FILTERED);
        check(CommandRoute.resolve(false,"hello",List.of(),false,true,false,source)==REMOTE_CHAT);
        check(CommandRoute.resolve(false,"hello",List.of(),true,false,false,source)==LOCAL);
        check(count.get()==3);
        System.out.println("PASS independent command ownership, native redirect roots, source permission, client-only/progress/stop and transfer isolation");
    }
}
