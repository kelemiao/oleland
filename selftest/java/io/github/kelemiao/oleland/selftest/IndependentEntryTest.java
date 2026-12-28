package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import io.github.kelemiao.oleland.ui.IndependentSignalScreen;
import io.github.kelemiao.oleland.ui.IndependentLibraryScreen;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.effect.MobEffects;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.Screenshot;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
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
    private enum Part{READY,NEGATIVE_CONFIRM,NEGATIVE_WAIT,CONFIRM,CONNECTING,CLOCK_FROZEN,SIGNAL_ONE,SIGNAL_TWO,SIGNAL_UI,CLOCK_STEP,SIGNAL_READ,SIGNAL_EXPORT,PLACE,CHECKPOINT,EXIT,TITLE_LIBRARY,LIBRARY,REOPEN_CONFIRM,REOPEN,SECOND_EXIT}
    private Part part=Part.READY;
    private int ticks;
    private ClientPacketListener source;
    private FrozenSession archive;
    private static final String ARCHIVE=System.getProperty("oleland.test.archiveName","native-fixture");
    private long frozenTime;
    private String csvName;
    private IndependentSignalScreen signalUi;
    private boolean sawHistory,sawWaveform,captureRequested;
    private int checkpointSelected;
    private static final String CHECKPOINT=ARCHIVE+"-checkpoint";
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
    private void injectFixture()throws Exception{injectFixture("");}
    private void injectFixture(String suffix)throws Exception{
        Path receiver=Path.of(System.getProperty("oleland.test.receiver"+suffix));
        int port=Integer.parseInt(System.getProperty("oleland.test.receiverPort"+suffix));
        Path java=Path.of(System.getProperty("java.home"),"bin","java.exe");
        var backend=FabricProcessBackend.sessionInstrumented(java,receiver,line->{},archive.player().id(),archive);
        var constructor=Class.forName(IndependentExperiment.class.getName()+"$Plan").getDeclaredConstructor(
                ExecutionBackend.class,FrozenSession.class,int.class,ServerInstallation.Kind.class,String.class);
        constructor.setAccessible(true);
        Object plan=constructor.newInstance(backend,archive,port,ServerInstallation.Kind.FABRIC,"d".repeat(64));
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
    private static void capture(Minecraft mc,String name){
        var path=mc.gameDirectory.toPath().resolve("field-captures").resolve(name+".png");
        Screenshot.takeScreenshot(mc.getMainRenderTarget(),image->{
            try(image){Files.createDirectories(path.getParent());image.writeToFile(path);}
            catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        });
    }
    private boolean nativePlayerMatches(Minecraft mc)throws Exception{
        var player=mc.player;
        var root=NbtIo.read(new DataInputStream(new ByteArrayInputStream(archive.player().inventory())),NbtAccounter.create(4L<<20));
        var state=root.getCompoundOrEmpty(NativePlayerData.STATE);
        return player.experienceLevel==state.getIntOr("XpLevel",-1)
                &&Math.abs(player.experienceProgress-state.getFloatOr("XpProgress",-1))<.00001f
                &&player.hasEffect(MobEffects.NIGHT_VISION)
                &&Math.abs(player.getHealth()-state.getFloatOr("Health",-1))<=1f
                &&state.getListOrEmpty("EnderItems").size()==1;
    }
    private static int observerCount(Minecraft mc){
        int count=0;
        for(int i=0;i<mc.player.getInventory().getContainerSize();i++){
            var item=mc.player.getInventory().getItem(i);
            if(item.is(Items.OBSERVER))count+=item.getCount();
        }
        return count;
    }
    private static void selectHotbar(Minecraft mc,int slot){
        mc.player.getInventory().setSelectedSlot(slot);
        mc.player.connection.send(new ServerboundSetCarriedItemPacket(slot));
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
                        run.check("independent-visible-import",observer&&mc.level.getBlockState(new BlockPos(-4,-57,-10)).getBlock()==net.minecraft.world.level.block.Blocks.CHEST&&mc.level.getBlockState(new BlockPos(-3,-57,-10)).is(net.minecraft.world.level.block.Blocks.REDSTONE_BLOCK),
                                "actual client sees restored chest and observers");
                        run.check("independent-native-player-packets",nativePlayerMatches(mc),"actual native client experience, effect, health and server tagged ender frame");
                        run.check("independent-no-nested-sandbox",!SandboxManager.enter(),"embedded key refused while independent experiment active");
                        mc.player.connection.sendCommand("oleland independent pause");go(Part.CLOCK_FROZEN);
                    }else if(ticks>900)run.check("independent-native-login",false,IndependentExperiment.status());
                }
                case CLOCK_FROZEN -> {
                    var state=clock();
                    if(state!=null&&state.frozen()&&!state.stepping()){
                        frozenTime=state.gameTime();run.check("independent-native-pause",true,"GT="+frozenTime);
                        mc.player.connection.sendCommand("oleland independent signal toggle -3 -57 -10");go(Part.SIGNAL_ONE);
                    }else if(ticks>150)run.check("independent-native-pause",false,"native pause not acknowledged");
                }
                case SIGNAL_ONE -> {
                    var trace=IndependentExperiment.signalTrace();
                    if(trace!=null&&trace.points().size()==1){
                        run.check("independent-native-signal-initial",trace.frames().size()==1
                                &&trace.frames().getFirst().gameTime()==frozenTime
                                &&trace.frames().getFirst().samples().getFirst().power()==15
                                &&trace.frames().getFirst().samples().getFirst().block().equals("minecraft:redstone_block"),
                                "source native redstone at frozen GT "+frozenTime);
                        mc.player.connection.sendCommand("oleland independent signal toggle 100000 64 100000");go(Part.SIGNAL_TWO);
                    }else if(ticks>100)run.check("independent-native-signal-initial",false,"no negotiated bridge frame");
                }
                case SIGNAL_TWO -> {
                    var trace=IndependentExperiment.signalTrace();
                    if(trace!=null&&trace.points().size()==2){
                        run.check("independent-native-signal-unloaded",trace.frames().size()==1
                                &&trace.frames().getFirst().samples().get(1).equals(SignalTrace.Sample.UNLOADED),
                                "unloaded coordinate not forced or reported zero");
                        mc.player.connection.sendCommand("oleland independent signal ui");go(Part.SIGNAL_UI);
                    }else if(ticks>100)run.check("independent-native-signal-unloaded",false,"no second point");
                }
                case SIGNAL_UI -> {
                    if(mc.screen instanceof IndependentSignalScreen ui&&ticks>=12){
                        signalUi=ui;
                        run.check("independent-native-signal-ui",true,"actual Field Cut panel opened");
                        run.check("independent-native-ui-step-key",ui.keyPressed(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_J,0,0)),
                                "actual panel step key");
                        go(Part.CLOCK_STEP);
                    }else if(ticks>80)run.check("independent-native-signal-ui",false,"panel not shown");
                }
                case CLOCK_STEP -> {
                    var state=clock();
                    if(state!=null&&state.frozen()&&!state.stepping()&&state.gameTime()==frozenTime+10){
                        run.check("independent-native-step",true,"GT="+frozenTime+" -> "+state.gameTime());
                        go(Part.SIGNAL_READ);
                    }else if(ticks>150)run.check("independent-native-step",false,"native step not acknowledged");
                }
                case SIGNAL_READ -> {
                    var trace=IndependentExperiment.signalTrace();
                    if(trace!=null&&trace.frames().size()==11&&trace.frames().getLast().gameTime()==frozenTime+10){
                        if(!sawWaveform)for(int i=0;i<11;i++){
                            var sample=trace.frames().get(i);
                            run.check("independent-native-waveform#"+i,sample.gameTime()==frozenTime+i
                                    &&sample.samples().get(0).power()==15&&sample.samples().get(1).equals(SignalTrace.Sample.UNLOADED),
                                    "native GT="+sample.gameTime());
                        }
                        sawWaveform=true;
                        if(!sawHistory){
                            run.check("independent-native-history-key",signalUi.keyPressed(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT,0,0))
                                    &&signalUi.selectedFrame()==9,"history cursor stays separate from native clock");
                            sawHistory=true;
                        }
                        var state=clock();
                        if(state==null)return this;
                        run.check("independent-native-history-no-mutation",state.gameTime()==frozenTime+10&&state.frozen(),"native clock unchanged");
                        if(!captureRequested){capture(mc,ARCHIVE+"-signal");captureRequested=true;}
                        mc.setScreen(null);
                        csvName=ARCHIVE+"-trace";
                        mc.player.connection.sendCommand("oleland independent signal export "+csvName);
                        go(Part.SIGNAL_EXPORT);
                    }else if(ticks>150)run.check("independent-native-waveform",false,"wrong native waveform size "+(trace==null?0:trace.frames().size()));
                }
                case SIGNAL_EXPORT -> {
                    var path=mc.gameDirectory.toPath().resolve("oleland/independent/traces/"+csvName+".csv");
                    if(Files.isRegularFile(path)){
                        var lines=Files.readAllLines(path);
                        if(lines.size()==23){
                            run.check("independent-native-signal-csv",lines.get(1).equals(frozenTime+",1,-3,-57,-10,minecraft:redstone_block,true,true,15")
                                    &&lines.getLast().equals((frozenTime+10)+",2,100000,64,100000,,false,false,"),"23 real native records/header, no unknown-as-zero");
                            int slot=-1;
                            for(int i=0;i<9;i++)if(mc.player.getInventory().getItem(i).is(Items.OBSERVER)){slot=i;break;}
                            run.check("independent-native-checkpoint-hotbar",slot>=0,"actual transferred observer available");
                            selectHotbar(mc,slot);
                            checkpointSelected=(slot+3)%9;
                            BlockPos support=new BlockPos(-3,-57,-10);
                            var action=mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,
                                    new BlockHitResult(Vec3.atCenterOf(support).add(0,.5,0),Direction.UP,support,false));
                            run.check("independent-native-place-action",action.consumesAction(),"actual native client block placement");
                            go(Part.PLACE);
                        }else if(ticks>100)run.check("independent-native-signal-csv",false,"incorrect CSV lines "+lines.size());
                    }else if(ticks>100)run.check("independent-native-signal-csv",false,"no actual CSV");
                }
                case PLACE -> {
                    if(mc.level.getBlockState(new BlockPos(-3,-56,-10)).is(net.minecraft.world.level.block.Blocks.OBSERVER)
                            &&observerCount(mc)==2&&ticks>=6){
                        run.check("independent-native-checkpoint-edited-world",true,"actual native placement consumed one observer");
                        selectHotbar(mc,checkpointSelected);
                        go(Part.CHECKPOINT);
                    }else if(ticks>100)run.check("independent-native-checkpoint-edited-world",false,"native block="+mc.level.getBlockState(new BlockPos(-3,-56,-10))+", observers="+observerCount(mc)+", mode="+mc.gameMode.getPlayerMode());
                }
                case CHECKPOINT -> {
                    if(ticks==5)mc.player.connection.sendCommand("oleland independent save "+CHECKPOINT+" 1");
                    var file=mc.gameDirectory.toPath().resolve("oleland/independent/"+CHECKPOINT+".oleland");
                    if(Files.isRegularFile(file)){
                        try{
                            var saved=SessionArchive.read(file,"d".repeat(64),archive.player().id());
                            run.check("independent-native-checkpoint-context",archive.context()!=null&&saved.context()!=null
                                            &&saved.context().gameTime()==frozenTime+10
                                            &&saved.context().rules().equals(archive.context().rules())
                                            &&saved.context().border().equals(archive.context().border()),
                                    "native checkpoint retained V2 world context after real step and edit");
                            run.check("independent-native-checkpoint",saved.positions().size()==9
                                            &&saved.player().gameTime()==frozenTime+10&&saved.player().selected()==checkpointSelected,
                                    "new native frame GT="+saved.player().gameTime()+", selected="+saved.player().selected());
                            archive=saved;
                            mc.player.connection.sendCommand("oleland independent exit");go(Part.EXIT);
                        }catch(java.io.IOException partial){
                            if(ticks>150)run.check("independent-native-checkpoint",false,partial.toString());
                        }
                    }else if(ticks>150)run.check("independent-native-checkpoint",false,"no actual frozen checkpoint saved");
                }
                case EXIT -> {
                    if(!IndependentExperiment.busy()&&mc.level==null&&mc.player==null){
                        run.check("independent-native-exit",true,"native client returned to title and child retired");
                        go(Part.TITLE_LIBRARY);
                    }else if(ticks>600)run.check("independent-native-exit",false,IndependentExperiment.status());
                }
                case TITLE_LIBRARY -> {
                    if(mc.screen instanceof TitleScreen&&ticks>=5){
                        Button button=null;
                        for(var child:mc.screen.children())if(child instanceof Button b
                                &&b.getMessage().getString().equals(Component.translatable("oleland.independent.library").getString())){button=b;break;}
                        run.check("independent-native-title-library-button",button!=null,"actual title screen archive shortcut");
                        button.onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
                        go(Part.LIBRARY);
                    }else if(ticks>100)run.check("independent-native-title-library-button",false,"no title screen");
                }
                case LIBRARY -> {
                    if(mc.screen instanceof IndependentLibraryScreen library&&library.archiveNames().contains(CHECKPOINT)&&ticks>=12){
                        run.check("independent-native-library-index",library.archiveNames().contains(ARCHIVE),"original and newly saved archive entries");
                        capture(mc,ARCHIVE+"-library");
                        int selected=library.archiveNames().indexOf(library.selectedArchive());
                        int wanted=library.archiveNames().indexOf(CHECKPOINT);
                        while(selected!=wanted){
                            int code=selected<wanted?org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN:org.lwjgl.glfw.GLFW.GLFW_KEY_UP;
                            library.keyPressed(new KeyEvent(code,0,0));selected+=selected<wanted?1:-1;
                        }
                        run.check("independent-native-library-select",CHECKPOINT.equals(library.selectedArchive()),"actual keyboard selection");
                        library.keyPressed(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
                        go(Part.REOPEN_CONFIRM);
                    }else if(ticks>100)run.check("independent-native-library-index",false,"checkpoint not in actual title library");
                }
                case REOPEN_CONFIRM -> {
                    if(mc.screen instanceof ConfirmScreen){yes(mc,run);injectFixture("2");go(Part.REOPEN);}
                    else if(ticks>100)run.check("independent-native-reopen-confirm",false,"no explicit title confirmation");
                }
                case REOPEN -> {
                    if("RUNNING".equals(IndependentExperiment.status())&&mc.level!=null&&mc.player!=null){
                        run.check("independent-native-reopened-checkpoint",mc.player.getUUID().equals(archive.player().id())
                                        &&observerCount(mc)==2&&mc.player.getInventory().getSelectedSlot()==checkpointSelected
                                        &&mc.level.getBlockState(new BlockPos(-3,-56,-10)).is(net.minecraft.world.level.block.Blocks.OBSERVER),
                                "second independent native process restores actual edited block and inventory/slot");
                        run.check("independent-native-reopen-player",nativePlayerMatches(mc),
                                "second real native connection restores current checkpoint gameplay fields");
                        var state=IndependentExperiment.signalClock();
                        run.check("independent-native-reopen-clock",state!=null&&state.gameTime()>=archive.player().gameTime()
                                        &&state.gameTime()<=archive.player().gameTime()+2,
                                "second native experiment resumes from saved GT="+archive.player().gameTime());
                        mc.player.connection.sendCommand("oleland independent exit");go(Part.SECOND_EXIT);
                    }else if(ticks>1100)run.check("independent-native-reopened-checkpoint",false,IndependentExperiment.status());
                }
                case SECOND_EXIT -> {
                    if(!IndependentExperiment.busy()&&mc.level==null&&mc.player==null){
                        run.check("independent-native-second-retired",true,"second child retired; original source was not rejoined");return null;
                    }else if(ticks>600)run.check("independent-native-second-retired",false,IndependentExperiment.status());
                }
            }
        }catch(Exception failure){throw new IllegalStateException("Independent entry test",failure);}
        return this;
    }
}
