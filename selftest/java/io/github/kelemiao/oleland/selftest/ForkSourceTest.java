package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.*;
import io.github.kelemiao.oleland.ui.PreservedForkScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.concurrent.*;

/** Source half of two independently launched, disposable native Minecraft clients.
 * Reflection supplies ONLY the already approved test-only offline server plan. */
final class ForkSourceTest implements SelfTestRun.Stage {
    private enum Step{OPEN,CANCEL,REFUSE,FAILED,CONFIRM,INJECT,JOIN,HERE_CANCEL,HERE_ACCEPT,HERE_PLAY,HERE_DROP,HERE_FLIGHT,HERE_PROMPT,HERE_RETRY,HERE_REOPEN,HERE_NATIVE,ACTIVE,RETURN,READ,DONE}
    private Step step=Step.OPEN;
    private final SelfTestRun.Stage after;
    private final BlockPos marker;
    private final boolean here;
    private ClientPacketListener target;
    private IntegratedServer server;private ClientLevel level;private ClientPacketListener source;private LocalPlayer player;

    private int port,originalSlot;private long pausedTime;
    private CompletableFuture<Long> query;
    private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    ForkSourceTest(SelfTestRun.Stage after,BlockPos marker,boolean here){this.after=after;this.marker=marker;this.here=here;}
    public String name(){return "fabricfork-source/"+step;}
    public long timeoutMillis(){return 240000L;}
    private static Field field(String s)throws ReflectiveOperationException{var f=PreservedFabricFork.class.getDeclaredField(s);f.setAccessible(true);return f;}
    private static void confirm(Minecraft mc,boolean yes,SelfTestRun r){
        var label=Component.translatable(yes?"gui.yes":"gui.no").getString();
        var b=mc.screen.children().stream().filter(x->x instanceof Button but&&label.equals(but.getMessage().getString())).findFirst().orElseThrow();
        ((Button)b).onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
    }
    private boolean clickHere(Minecraft mc){
        var label=Component.translatable("oleland.here.button").getString();
        var b=mc.screen.children().stream().filter(x->x instanceof Button but&&but.active&&label.equals(but.getMessage().getString())).findFirst();
        if(b.isEmpty())return false;
        ((Button)b.get()).onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));return true;
    }
    private boolean same(Minecraft mc){return mc.getSingleplayerServer()==server&&mc.level==level&&mc.player==player&&mc.getConnection()==source&&source.getConnection().isConnected();}
    private CompletableFuture<Long> sourceTime(){
        return server.submit(()->{
            var p=server.getPlayerList().getPlayer(player.getUUID());
            if(p==null||p.getInventory().getSelectedSlot()!=originalSlot||!p.getInventory().getItem(8).is(Items.BRICK)
                    ||p.getInventory().getItem(8).getCount()!=7||!server.overworld().getBlockState(marker).is(Blocks.REDSTONE_BLOCK))
                throw new AssertionError("Source state corrupted or target edit leaked");
            return server.overworld().getGameTime();
        });
    }
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun r){
        try{
            switch(step){
                case OPEN->{server=mc.getSingleplayerServer();source=mc.getConnection();level=mc.level;player=mc.player;
                    originalSlot=player.getInventory().getSelectedSlot();
                    source.sendCommand("oleland independent fork 1");step=Step.CANCEL;}
                case CANCEL->{if(!(mc.screen instanceof ConfirmScreen))break;confirm(mc,false,r);
                    r.check("fork-declined",!PreservedFabricFork.busy()&&same(mc),"no target, original native wire");
                    source.sendCommand("oleland independent fork 1");step=Step.REFUSE;}
                case REFUSE->{if(!(mc.screen instanceof ConfirmScreen))break;confirm(mc,true,r);step=Step.FAILED;}
                case FAILED->{if(PreservedFabricFork.busy())break;
                    r.check("fork-missing-production-review",same(mc)&&IndependentExperiment.lastMessage().contains("profile"),IndependentExperiment.lastMessage());
                    source.sendCommand("oleland independent fork 1");step=Step.CONFIRM;}
                case CONFIRM->{if(!(mc.screen instanceof ConfirmScreen))break;confirm(mc,true,r);step=Step.INJECT;}
                case INJECT->{
                    if(!PreservedFabricFork.status().equals("PREPARE"))break;
                    var f=field("active").get(null);
                    FrozenSession frame=(FrozenSession)field("frame").get(f);
                    r.check("fork-native-owner-capture",frame.player().id().equals(player.getUUID())&&frame.positions().size()==9&&frame.context()!=null,"9 chunks GT="+frame.player().gameTime());
                    var java=Path.of(System.getProperty("java.home"),"bin","java.exe");
                    port=Integer.parseInt(Files.readString(lab.resolve("port")).trim());
                    var backend=FabricProcessBackend.sessionInstrumented(java,lab.resolve("receiver"),s->{},frame.player().id(),frame);
                    var ctor=Class.forName(PreservedFabricFork.class.getName()+"$Prepared").getDeclaredConstructor(FabricProcessBackend.class,int.class);ctor.setAccessible(true);
                    field("preparation").set(f,CompletableFuture.completedFuture(ctor.newInstance(backend,port)));
                    step=Step.JOIN;
                }
                case JOIN->{
                    if(!"JOIN".equals(PreservedFabricFork.status()))break;
                    r.check("fork-source-still-online",same(mc)&&mc.isPaused()&&mc.screen instanceof PreservedForkScreen,"same native player/world/play listener and paused primary");
                    r.check("fork-loopback-only",PreservedFabricFork.address().equals("127.0.0.1:"+port),PreservedFabricFork.address());
                    source.send(new ServerboundSetCarriedItemPacket((originalSlot+1)%9));
                    if(here){if(clickHere(mc))step=Step.HERE_CANCEL;break;}
                    Files.writeString(lab.resolve("join.txt"),port+" "+marker.getX()+" "+marker.getY()+" "+marker.getZ(),StandardOpenOption.CREATE_NEW);
                    query=sourceTime();step=Step.ACTIVE;
                }
                case HERE_CANCEL->{
                    if(!(mc.screen instanceof ConfirmScreen))break;confirm(mc,false,r);
                    r.check("here-declined-keeps-source",same(mc)&&mc.screen instanceof PreservedForkScreen,"no departure; exact original wire and native player");
                    step=Step.HERE_ACCEPT;
                }
                case HERE_ACCEPT->{
                    if(mc.screen instanceof PreservedForkScreen){if(!clickHere(mc))break;}
                    if(!(mc.screen instanceof ConfirmScreen))break;
                    confirm(mc,true,r);step=Step.HERE_PLAY;
                }
                case HERE_PLAY->{
                    if(!PreservedFabricFork.busy())throw new AssertionError("one-window admission failed: "+IndependentExperiment.lastMessage());
                    if(!"ACTIVE".equals(PreservedFabricFork.status())||mc.player==null||mc.level==null||mc.screen!=null
                            ||!mc.level.getBlockState(marker).is(Blocks.REDSTONE_BLOCK)||!mc.player.getInventory().getItem(8).is(Items.BRICK))break;
                    target=mc.getConnection();var addr=(java.net.InetSocketAddress)target.getConnection().getRemoteAddress();
                    r.check("here-native-wire-replaced",target!=source&&server.isStopped()&&!source.getConnection().isConnected()&&mc.getSingleplayerServer()==null
                            &&addr.getAddress().isLoopbackAddress()&&addr.getPort()==port,"old native server stopped and old wire closed; same Minecraft now on actual target socket");
                    r.check("here-native-state",mc.player.getInventory().getItem(8).getCount()==7&&mc.player.getUUID().equals(player.getUUID()),"matching fixture identity, 7 native bricks and original marker");
                    mc.player.getInventory().setSelectedSlot(8);target.send(new ServerboundSetCarriedItemPacket(8));step=Step.HERE_DROP;
                }
                case HERE_DROP->{mc.player.drop(false);step=Step.HERE_FLIGHT;}
                case HERE_FLIGHT->{
                    boolean entity=!mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(mc.player.blockPosition()).inflate(7),e->e.getItem().is(Items.BRICK)).isEmpty();
                    if(!entity||mc.player.getInventory().getItem(8).getCount()!=6)break;
                    r.check("here-target-native-edit",true,"7 to 6 and real dropped item on dedicated server");
                    target.sendCommand("oleland independent exit");step=Step.HERE_PROMPT;
                }
                case HERE_PROMPT->{
                    if(!(mc.screen instanceof ConfirmScreen)||PreservedFabricFork.busy())break;
                    r.check("here-target-retired",mc.getConnection()==null&&mc.getSingleplayerServer()==null&&mc.level==null&&!target.getConnection().isConnected(),"target retired; no implicit original connection");
                    confirm(mc,false,r);step=Step.HERE_RETRY;
                }
                case HERE_RETRY->{
                    if(mc.level!=null||!NativeSavedReturn.available(mc))throw new AssertionError("Decline must not open another save");
                    r.check("here-return-decline-no-auto-reconnect",true,"title/manual retry only");
                    if(NativeSavedReturn.ask()!=1)throw new AssertionError("missing manual return");
                    confirm(mc,true,r);step=Step.HERE_REOPEN;
                }
                case HERE_REOPEN->{
                    if(mc.player==null||mc.level==null||mc.getSingleplayerServer()==null||mc.screen!=null)break;
                    var reopened=mc.getSingleplayerServer();var c=mc.getConnection();
                    r.check("here-real-original-reopened",reopened!=server&&c!=source&&c!=target&&c.getConnection().isMemoryConnection()
                            &&mc.player.getUUID().equals(player.getUUID()),"new native original integrated server/player/wire, not previous play listener");
                    query=reopened.submit(()->{
                        var owner=reopened.getPlayerList().getPlayer(player.getUUID());
                        if(!reopened.overworld().getBlockState(marker).is(Blocks.REDSTONE_BLOCK)||owner==null||owner.getInventory().getItem(8).getCount()!=7
                                ||owner.getEnderChestInventory().getItem(2).getCount()!=11)throw new AssertionError("target edit leaked into reopened original");
                        return reopened.overworld().getGameTime();
                    });step=Step.HERE_NATIVE;
                }
                case HERE_NATIVE->{
                    if(!query.isDone())break;r.check("here-original-native-isolated",query.join()>=0,"source 7 bricks, original Ender chest and redstone marker after target dropped one");
                    mc.disconnectFromWorld(Component.literal("Finished same-window isolation"));return after;
                }
                case ACTIVE->{
                    if(!"ACTIVE".equals(PreservedFabricFork.status())||!query.isDone())break;
                    pausedTime=query.join();
                    r.check("fork-both-native-wires",same(mc)&&mc.isPaused()&&mc.screen instanceof PreservedForkScreen,"native loopback target admitted and fixture UUID verified while original wire remains installed");
                    Files.writeString(lab.resolve("edit"),"go",StandardOpenOption.CREATE_NEW);step=Step.RETURN;
                }
                case RETURN->{
                    if(!Files.isRegularFile(lab.resolve("edited")))break;
                    if(!PreservedFabricFork.busy())throw new AssertionError("target retired prematurely");
                    query=sourceTime();step=Step.READ;
                }
                case READ->{
                    if(!query.isDone())break;
                    r.check("fork-source-guard-and-isolation",same(mc)&&mc.isPaused()&&query.join()==pausedTime,"source native clock="+pausedTime+"; attempted selected-slot input blocked; target edited, source unchanged");
                    Files.writeString(lab.resolve("leave"),"go",StandardOpenOption.CREATE_NEW);step=Step.DONE;
                }
                case DONE->{
                    if(PreservedFabricFork.busy())break;
                    r.check("fork-retired-back-to-identical-source",same(mc)&&mc.screen==null,"original wire still installed, no reconnect or writeback; "+IndependentExperiment.lastMessage());
                    if(!IndependentExperiment.lastMessage().contains("目标玩家已离开"))throw new AssertionError("not a genuine target departure");
                    mc.disconnectFromWorld(Component.literal("fresh test source, verify saved state"));return after;
                }
            }
        }catch(Exception e){throw new IllegalStateException(name(),e);}return this;
    }
}