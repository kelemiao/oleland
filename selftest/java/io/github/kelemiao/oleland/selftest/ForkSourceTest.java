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
    private enum Step{OPEN,CANCEL,REFUSE,FAILED,CONFIRM,INJECT,JOIN,ACTIVE,RETURN,READ,DONE}
    private Step step=Step.OPEN;
    private final SelfTestRun.Stage after;
    private final BlockPos marker;
    private IntegratedServer server;private ClientLevel level;private ClientPacketListener source;private LocalPlayer player;

    private int port,originalSlot;private long pausedTime;
    private CompletableFuture<Long> query;
    private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    ForkSourceTest(SelfTestRun.Stage after,BlockPos marker){this.after=after;this.marker=marker;}
    public String name(){return "fabricfork-source/"+step;}
    public long timeoutMillis(){return 240000L;}
    private static Field field(String s)throws ReflectiveOperationException{var f=PreservedFabricFork.class.getDeclaredField(s);f.setAccessible(true);return f;}
    private static void confirm(Minecraft mc,boolean yes,SelfTestRun r){
        var label=Component.translatable(yes?"gui.yes":"gui.no").getString();
        var b=mc.screen.children().stream().filter(x->x instanceof Button but&&label.equals(but.getMessage().getString())).findFirst().orElseThrow();
        ((Button)b).onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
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
                    Files.writeString(lab.resolve("join.txt"),port+" "+marker.getX()+" "+marker.getY()+" "+marker.getZ(),StandardOpenOption.CREATE_NEW);
                    query=sourceTime();step=Step.ACTIVE;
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