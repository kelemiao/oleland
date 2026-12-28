package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.resources.Identifier;

/** Real source with command synchronization enabled and a disposable native server.
 * A redirected advancement remains local; a redirected stop leaves safely. */
final class RouteProtectionTest implements SelfTestRun.Stage {
    private enum Part { READY, ENTER, ADVANCEMENT, CHAT, LEAVE, VERIFY }
    private Part part=Part.READY;
    private int ticks,mapped;
    private ClientPacketListener source;
    private SandboxSession session;
    private volatile boolean granted;
    private static final String MARKER="OLELAND-PROTECTED-PROGRESS-AND-LIVE";
    private void next(Part p){part=p;ticks=0;}
    public String name(){return "routeprotection/"+part;}
    public long timeoutMillis(){return 30_000L;}

    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        switch(part){
            case READY -> {
                var ready=SandboxSession.parked();
                if(ready==null||!ready.isReady())return this;
                source=mc.getConnection();
                OlelandConfig.setSyncServerCommands(true);
                run.check("routing-enabled",OlelandConfig.syncServerCommands(),"real command sync enabled");
                run.check("routing-enter",SandboxManager.enter()||SandboxSession.current()!=null,"native sandbox entry");
                next(Part.ENTER);
            }
            case ENTER -> {
                session=SandboxSession.current();
                if(session==null||!session.entryReady())return this;
                mapped=session.mappedRealCommands();
                mc.player.connection.sendCommand("execute as @s at @s run advancement grant @s only minecraft:end/kill_dragon");
                next(Part.ADVANCEMENT);
            }
            case ADVANCEMENT -> {
                if(ticks%4==0){
                    var server=session.server();
                    server.execute(()->{
                        var player=server.getPlayerList().getPlayers().getFirst();
                        var advancement=server.getAdvancements().get(Identifier.withDefaultNamespace("end/kill_dragon"));
                        granted=advancement!=null&&player.getAdvancements().getOrStartProgress(advancement).isDone();
                    });
                }
                if(!granted)return this;
                run.check("routing-native-advancement-local",session.mappedRealCommands()==mapped,
                        "native sandbox granted redirected advancement; original mapping unchanged");
                mc.player.connection.sendCommand("execute as @s at @s run say run stop");
                next(Part.CHAT);
            }
            case CHAT -> {
                if(ticks<10)return this;
                run.check("routing-chat-not-stop",SandboxSession.current()==session&&session.mappedRealCommands()==mapped+1,
                        "real native nested chat containing the words run stop does not leave");
                mapped++;
                mc.player.connection.sendCommand("execute as @s at @s run stop");
                next(Part.LEAVE);
            }
            case LEAVE -> {
                if(SandboxSession.current()!=null||mc.getConnection()!=source||mc.player==null)return this;
                run.check("routing-stop-leaves",session.mappedRealCommands()==mapped,
                        "nested stop left sandbox and was not mapped");
                mc.player.connection.sendCommand("execute if entity @s[advancements={minecraft:end/kill_dragon=false}] run tellraw @s {\"text\":\""+MARKER+"\"}");
                next(Part.VERIFY);
            }
            case VERIFY -> {
                var messages=((ChatComponentAccessor)(Object)mc.gui.getChat()).oleland$allMessages();
                if(messages.stream().noneMatch(m->MARKER.equals(m.content().getString())))return this;
                run.check("routing-original-alive-unmodified",mc.getConnection()==source&&source.getConnection().isConnected(),
                        "actual original server answered; original advancement remains ungranted");
                return null;
            }
        }
        return this;
    }
}
