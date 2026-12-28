package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.item.Items;
import net.minecraft.core.BlockPos;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.concurrent.*;

/** Actual registered in-game launch/confirm/connect/clock/exit. A dev-only reflection
 * injection supplies an isolated offline receiver after the confirmation, so no user
 * account or production online-mode policy is weakened by the test.
 */
final class IndependentEntryTest implements SelfTestRun.Stage {
    private enum Part{READY,NEGATIVE_CONFIRM,NEGATIVE_WAIT,CONFIRM,CONNECTING,CLOCK_FROZEN,CLOCK_STEP,EXIT}
    private Part part=Part.READY;
    private int ticks;
    private ClientPacketListener source;
    private FrozenSession archive;
    private static final String ARCHIVE=System.getProperty("oleland.test.archiveName","native-fixture");
    private long frozenTime;
    private CompletableFuture<ClockBridge.State> read;
    @Override public String name(){return "independententry/"+part;}
    @Override public long timeoutMillis(){return 180000L;}
    private void go(Part next){part=next;ticks=0;}
    private static Field field(String name)throws ReflectiveOperationException{
        var value=IndependentExperiment.class.getDeclaredField(name);value.setAccessible(true);return value;
    }
    private static void yes(Minecraft mc,SelfTestRun run){
        run.check("independent-confirm-screen",mc.screen instanceof ConfirmScreen,"explicit confirmation screen shown");
        Button yes=null;
        for(var child:mc.screen.children())
            if(child instanceof Button button&&button.getMessage().getString().equals(Component.translatable("gui.yes").getString())){yes=button;break;}
        run.check("independent-confirm-button",yes!=null,"native confirmation yes button");
        yes.onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
    }
    private void injectFixture()throws Exception{
        Path receiver=Path.of(System.getProperty("oleland.test.receiver"));
        int port=Integer.parseInt(System.getProperty("oleland.test.receiverPort"));
        Path java=Path.of(System.getProperty("java.home"),"bin","java.exe");
        var backend=FabricProcessBackend.sessionProbe(java,receiver,line->{},archive.player().id(),archive);
        var constructor=Class.forName(IndependentExperiment.class.getName()+"$Plan").getDeclaredConstructor(
                ExecutionBackend.class,FrozenSession.class,int.class,ServerInstallation.Kind.class);
        constructor.setAccessible(true);
        Object plan=constructor.newInstance(backend,archive,port,ServerInstallation.Kind.FABRIC);
        // Only this dev fixture injects an already-isolated offline receiver.
        // Normal launch still requires the fully reviewed online-mode plan.
        var pending=field("preparation");
        if(pending.get(null) instanceof CompletableFuture<?> old)old.cancel(true);
        pending.set(null,CompletableFuture.completedFuture(plan));
    }
    private ClockBridge.State clock()throws Exception{
        if(read==null){
            Object host=field("host").get(null);
            if(!(host instanceof FabricProcessBackend.Link link))throw new IllegalStateException("No native host");
            read=link.readClock().toCompletableFuture();
            return null;
        }
        if(!read.isDone())return null;
        var state=read.join();read=null;return state;
    }
    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        try{
            switch(part){
                case READY -> {
                    if(ticks<15)return this;
                    source=mc.getConnection();
                    archive=SessionArchive.read(mc.gameDirectory.toPath().resolve("oleland/independent/"+ARCHIVE+".oleland"),
                            "d".repeat(64),mc.player.getUUID());
                    mc.player.connection.sendCommand("oleland independent launch "+ARCHIVE);
                    go(Part.NEGATIVE_CONFIRM);
                }
                case NEGATIVE_CONFIRM -> {
                    if(mc.screen instanceof ConfirmScreen){yes(mc,run);go(Part.NEGATIVE_WAIT);}
                    else if(ticks>40)run.check("independent-confirm-screen",false,"no confirmation");
                }
                case NEGATIVE_WAIT -> {
                    if(!IndependentExperiment.busy()&&ticks>=5){
                        run.check("independent-invalid-profile-preserves-original",mc.getConnection()==source&&mc.player!=null&&mc.level!=null,
                                "profile refusal did not disconnect original");
                        mc.player.connection.sendCommand("oleland independent launch "+ARCHIVE);
                        go(Part.CONFIRM);
                    }else if(ticks>120)run.check("independent-invalid-profile",false,"missing profile did not retire");
                }
                case CONFIRM -> {
                    if(mc.screen instanceof ConfirmScreen){yes(mc,run);injectFixture();go(Part.CONNECTING);}
                    else if(ticks>40)run.check("independent-confirm-screen",false,"no second confirmation");
                }
                case CONNECTING -> {
                    if("RUNNING".equals(IndependentExperiment.status())&&mc.player!=null&&mc.level!=null){
                        run.check("independent-real-native-connection",mc.getConnection()!=source&&!source.getConnection().isConnected()&&mc.player.getUUID().equals(archive.player().id()),
                                "actual native loopback player");
                        boolean observer=false;
                        for(int i=0;i<mc.player.getInventory().getContainerSize();i++)
                            if(mc.player.getInventory().getItem(i).is(Items.OBSERVER)&&mc.player.getInventory().getItem(i).getCount()==3)observer=true;
                        run.check("independent-visible-import",observer&&mc.level.getBlockState(new BlockPos(-4,-57,-10)).getBlock()==net.minecraft.world.level.block.Blocks.CHEST,
                                "actual client sees restored chest and observers");
                        run.check("independent-no-nested-sandbox",!SandboxManager.enter(),"embedded key refused while independent experiment active");
                        mc.player.connection.sendCommand("oleland independent pause");go(Part.CLOCK_FROZEN);
                    }else if(ticks>900)run.check("independent-native-login",false,IndependentExperiment.status());
                }
                case CLOCK_FROZEN -> {
                    var state=clock();
                    if(state!=null&&state.frozen()&&!state.stepping()){
                        frozenTime=state.gameTime();run.check("independent-native-pause",true,"GT="+frozenTime);
                        mc.player.connection.sendCommand("oleland independent step 10");go(Part.CLOCK_STEP);
                    }else if(ticks>150)run.check("independent-native-pause",false,"native pause not acknowledged");
                }
                case CLOCK_STEP -> {
                    var state=clock();
                    if(state!=null&&state.frozen()&&!state.stepping()&&state.gameTime()==frozenTime+10){
                        run.check("independent-native-step",true,"GT="+frozenTime+" -> "+state.gameTime());
                        mc.player.connection.sendCommand("oleland independent exit");go(Part.EXIT);
                    }else if(ticks>150)run.check("independent-native-step",false,"native step not acknowledged");
                }
                case EXIT -> {
                    if(!IndependentExperiment.busy()&&mc.level==null&&mc.player==null){
                        run.check("independent-native-exit",true,"native client returned to title and child retired");return null;
                    }else if(ticks>600)run.check("independent-native-exit",false,IndependentExperiment.status());
                }
            }
        }catch(Exception failure){throw new IllegalStateException("Independent entry test",failure);}
        return this;
    }
}
