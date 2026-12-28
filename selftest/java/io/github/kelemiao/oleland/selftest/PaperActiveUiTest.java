package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePaperArchive;
import io.github.kelemiao.oleland.sandbox.IndependentExperiment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.ticks.TickPriority;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER;

/** Actual user commands + native confirmation; real synthetic integrated capture, authenticated
 * clean official Paper no-login proof/step/read/retirement. Never uses a real player account. */
final class PaperActiveUiTest implements SelfTestRun.Stage {
    private enum Part{TITLE,LOAD,MOVE,CHUNK,CONFIG,CAPTURE,CONFIRM,READY,REFUSED,STEP,READ,RETIRE,FINISH}
    private Part part=Part.TITLE;
    private int ticks,confirmTicks,stepIndex;
    private boolean declined;
    private static final int[] STEPS={1,10,100};
    private final String id=UUID.randomUUID().toString().replace("-","");
    private final String archive="paper-phase-"+id;
    private IntegratedServer source;
    private ClientPacketListener original;
    private UUID profile;
    private Path directory;
    private String review;
    private CompletableFuture<?> setup;
    private CompletableFuture<List<ServerInstallation.Summary>> configurations;
    private PaperActivePlan.Reading initial,stepped;
    private CompletableFuture<?> retired;
    private int port;
    private final int cx=20,cz=20;
    private final BlockPos marker=new BlockPos(cx*16+10,-56,cz*16+10);
    private final BlockPos observer=new BlockPos(cx*16+5,-56,cz*16+5);
    @Override public String name(){return "paperactiveui/"+part;}
    @Override public long timeoutMillis(){return 240000L;}
    private void next(Part value){part=value;ticks=0;}
    private static Path property(String key){return Path.of(System.getProperty("oleland.test."+key));}
    private static Path java(){return Path.of(System.getProperty("java.home"),"bin","java.exe");}
    private static Object field(String name)throws Exception{
        var f=IndependentExperiment.class.getDeclaredField(name);f.setAccessible(true);return f.get(null);
    }
    private static void capture(Minecraft mc,String name){
        var path=mc.gameDirectory.toPath().resolve("field-captures").resolve(name+".png");
        Screenshot.takeScreenshot(mc.getMainRenderTarget(),image->{
            try(image){Files.createDirectories(path.getParent());image.writeToFile(path);}
            catch(IOException ex){throw new UncheckedIOException(ex);}
        });
    }
    private boolean sourceUnchanged(Minecraft mc){
        return mc.getConnection()==original&&mc.getSingleplayerServer()==source&&original.getConnection().isConnected()
                &&mc.level!=null&&mc.player!=null&&profile.equals(mc.player.getUUID());
    }
    private void command(Minecraft mc,String tail){mc.player.connection.sendCommand("oleland independent "+tail);}
    private static void answer(Minecraft mc,SelfTestRun run,boolean yes){
        String check=yes?"phase-native-accept":"phase-native-decline";
        run.check(check,mc.screen instanceof ConfirmScreen,"actual local native confirm screen");
        String label=Component.translatable(yes?"gui.yes":"gui.no").getString();
        Button button=null;
        for(var child:mc.screen.children())if(child instanceof Button candidate&&candidate.getMessage().getString().equals(label)){button=candidate;break;}
        run.check(check+"-button",button!=null,"actual native "+label+" button");
        if(yes)capture(mc,"paper-phase-confirm");
        button.onPress(new KeyEvent(GLFW_KEY_ENTER,0,0));
    }

    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        try{
            switch(part){
                case TITLE -> {
                    if(mc.level!=null||mc.player!=null||mc.getOverlay()!=null||mc.screen==null)break;
                    directory=IndependentExperiment.directory(mc);
                    for(String f:List.of("profile.properties","paper.properties"))
                        if(Files.exists(directory.resolve(f)))throw new IOException("Use a clean isolated client: "+f);
                    mc.options.renderDistance().set(6);mc.options.simulationDistance().set(5);
                    String world="oleland-paper-phase-ui-"+id;
                    var settings=new LevelSettings(world,GameType.SURVIVAL,false,Difficulty.PEACEFUL,false,
                            new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()),WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(1995544L,false,false),
                            WorldPresets::createFlatWorldDimensions,null);
                    next(Part.LOAD);
                }
                case LOAD -> {
                    if(mc.getSingleplayerServer()==null||mc.level==null||mc.player==null||mc.getOverlay()!=null||mc.screen!=null||ticks<30)break;
                    source=mc.getSingleplayerServer();original=mc.getConnection();profile=mc.player.getUUID();
                    run.check("phase-native-synthetic-profile",profile.equals(mc.getUser().getProfileId()),"actual integrated profile");
                    setup=source.submit(()->{
                        var level=source.overworld();
                        level.getGameRules().set(GameRules.SPAWN_MOBS,false,source);
                        level.getGameRules().set(GameRules.SPAWN_MONSTERS,false,source);
                        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED,0,source);
                        level.getGameRules().set(GameRules.ADVANCE_WEATHER,false,source);
                        level.setWeatherParameters(60000,0,false,false);
                        return source.getPlayerList().getPlayers().getFirst().teleportTo(level,cx*16+8.5,-60,cz*16+8.5,Set.of(),0,0,true);
                    });
                    configurations=CompletableFuture.supplyAsync(()->{
                        try{return List.of(
                                ServerInstallation.inspect(ServerInstallation.Kind.FABRIC,java(),property("fabricTemplate"),property("fabricBridge"),1024).summary(),
                                ServerInstallation.inspect(ServerInstallation.Kind.PAPER,java(),property("paperTemplate"),property("platformBridge"),1024).summary());}
                        catch(IOException problem){throw new CompletionException(problem);}
                    });
                    next(Part.MOVE);
                }
                case MOVE -> {
                    if(!setup.isDone()||mc.player.chunkPosition().x!=cx||mc.player.chunkPosition().z!=cz||ticks<30)break;
                    run.check("phase-source-native-remote",Boolean.TRUE.equals(setup.join()),"actual source player entered remote native chunk");
                    setup=null;next(Part.CHUNK);
                }
                case CHUNK -> {
                    if(setup==null){
                        if(ticks%10!=0)break;
                        setup=source.submit(()->{
                            var level=source.overworld();var owner=new ChunkPos(cx,cz);
                            if(level.getChunkSource().getChunkNow(cx,cz)==null||!level.areEntitiesActuallyLoadedAndTicking(owner)
                                    ||!level.getChunkSource().isPositionTicking(owner.toLong()))return false;
                            var discard=new ArrayList<net.minecraft.world.entity.Entity>();
                            for(var e:level.getAllEntities())if(!(e instanceof net.minecraft.world.entity.player.Player)&&owner.equals(e.chunkPosition()))discard.add(e);
                            discard.forEach(net.minecraft.world.entity.Entity::discard);
                            level.setBlockAndUpdate(marker,Blocks.GOLD_BLOCK.defaultBlockState());
                            level.setBlock(observer,Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING,Direction.EAST),Block.UPDATE_CLIENTS);
                            level.scheduleTick(observer,Blocks.OBSERVER,1000,TickPriority.NORMAL);
                            return level.getBlockState(marker).is(Blocks.GOLD_BLOCK)&&level.getBlockTicks().hasScheduledTick(observer,Blocks.OBSERVER);
                        });
                    }
                    if(!setup.isDone())break;
                    if(!Boolean.TRUE.equals(setup.join())){setup=null;break;}
                    run.check("phase-original-native-queue",true,"actual native observer scheduled tick in loaded current remote chunk");
                    next(Part.CONFIG);
                }
                case CONFIG -> {
                    if(!configurations.isDone())break;
                    var values=configurations.join();review=values.getFirst().digest();
                    run.check("phase-source-review",IndependentExperiment.configure(property("fabricTemplate").toString(),property("fabricBridge").toString(),review,1024)==1,
                            "actual reviewed isolated Fabric source config");
                    run.check("phase-target-review",IndependentExperiment.configurePlatform("paper",property("paperTemplate").toString(),property("platformBridge").toString(),values.getLast().digest(),1024)==1,
                            "independently reviewed official Paper target config");
                    next(Part.CAPTURE);
                }
                case CAPTURE -> {
                    var path=directory.resolve(archive+".oleland");
                    if(ticks%10==0&&!Files.exists(path)&&IndependentExperiment.profileExists(mc,ServerInstallation.Kind.FABRIC)
                            &&IndependentExperiment.profileExists(mc,ServerInstallation.Kind.PAPER)){
                        command(mc,"paperphase capture "+archive);next(Part.CONFIRM);break;
                    }
                }
                case CONFIRM -> {
                    var path=directory.resolve(archive+".oleland");
                    if(initial==null&&Files.isRegularFile(path)){
                        FrozenSession frame;
                        try{frame=SessionArchive.read(path,review,profile);}catch(IOException partial){break;}
                        initial=NativePaperArchive.readFrozenPhase(frame,mc.level.registryAccess());
                        run.check("phase-actual-user-archive",frame.positions().size()==1&&frame.context()!=null&&initial.proof().ticks()>0
                                &&initial.proof().x()==cx&&initial.proof().z()==cz,"actual current-profile native V2 block-phase archive");
                        run.check("phase-capture-keeps-source",sourceUnchanged(mc),"same original integrated native connection before startup");
                        command(mc,"paperphase start "+archive);
                    }
                    if(initial==null||!(mc.screen instanceof ConfirmScreen))break;
                    if(++confirmTicks<12)break;
                    if(!declined){
                        answer(mc,run,false);
                        run.check("phase-decline-no-start",!IndependentExperiment.busy()&&sourceUnchanged(mc),"declining does not start a target or disconnect the source");
                        declined=true;confirmTicks=0;command(mc,"paperphase start "+archive);break;
                    }
                    answer(mc,run,true);next(Part.READY);
                }
                case READY -> {
                    if(!IndependentExperiment.busy()&&ticks>30)run.check("phase-target-startup",false,IndependentExperiment.lastMessage());
                    if(!"RUNNING".equals(IndependentExperiment.status())||IndependentExperiment.paperPhaseReading()==null)break;
                    var host=(PlatformProcessBackend.Link)field("host");
                    var backend=(BackendRun<?>)field("run");
                    port=(Integer)field("port");retired=host.termination().toCompletableFuture();
                    run.check("phase-target-no-login",host.readyForNativePhase()&&!host.readyForLogin()
                            &&backend.profile().capabilities().contains(ExecutionBackend.Capability.ACTIVE_PAPER_PHASE),"actual authenticated native Paper owner; no login permitted");
                    run.check("phase-native-initial-equality",initial.equals(IndependentExperiment.paperPhaseReading()),"entire original native context and block/queue proof at target GT");
                    run.check("phase-source-connected",sourceUnchanged(mc),"original source was never disconnected");
                    command(mc,"resume");next(Part.REFUSED);
                }
                case REFUSED -> {
                    if(ticks<5)break;
                    run.check("phase-ui-refuses-resume",IndependentExperiment.lastMessage().contains("不允许恢复")
                            &&initial.equals(IndependentExperiment.paperPhaseReading()),"native phase cannot resume unbounded");
                    stepped=IndependentExperiment.paperPhaseReading();stepIndex=0;command(mc,"step "+STEPS[stepIndex]);next(Part.STEP);
                }
                case STEP -> {
                    if(!IndependentExperiment.busy())run.check("phase-native-step",false,IndependentExperiment.lastMessage());
                    var state=IndependentExperiment.paperPhaseReading();
                    if(state==null||state==stepped)break;
                    int count=STEPS[stepIndex];
                    run.check("phase-native-step-"+count,state.proof().gameTime()==stepped.proof().gameTime()+count,
                            "actual native GT "+state.proof().gameTime()+" after "+count+" steps; expected "+(stepped.proof().gameTime()+count));
                    run.check("phase-native-step-source-"+count,sourceUnchanged(mc),"source connection and integrated server still original");
                    stepped=state;
                    if(++stepIndex<STEPS.length){command(mc,"step "+STEPS[stepIndex]);break;}
                    command(mc,"paperphase read");next(Part.READ);
                }
                case READ -> {
                    if(ticks<15||IndependentExperiment.paperPhaseReading()==stepped||!IndependentExperiment.lastMessage().contains("SHA-256"))break;
                    run.check("phase-read-native-digest",stepped.equals(IndependentExperiment.paperPhaseReading())
                            &&IndependentExperiment.lastMessage().contains(IndependentExperiment.paperPhaseReading().proof().sha256()),
                            "actual native full block-phase digest displayed through user read command");
                    command(mc,"exit");next(Part.RETIRE);
                }
                case RETIRE -> {
                    if(IndependentExperiment.busy()||retired==null||!retired.isDone())break;
                    run.check("phase-process-retired",retired.join() instanceof Process p&&p.exitValue()==0,"actual native Paper process exit0");
                    try(var socket=new java.net.ServerSocket(port,1,java.net.InetAddress.getByName("127.0.0.1"))){
                        run.check("phase-port-closed",true,"target listener port reusable");
                    }
                    run.check("phase-exit-original",sourceUnchanged(mc),"source was never disconnected or relogged");
                    setup=source.submit(()->source.overworld().getBlockState(marker).is(Blocks.GOLD_BLOCK)
                            &&source.overworld().getGameTime()>=initial.proof().gameTime());
                    next(Part.FINISH);
                }
                case FINISH -> {
                    if(!setup.isDone())break;
                    run.check("phase-native-original-intact",Boolean.TRUE.equals(setup.join()),"actual source marker and advancing native clock");
                    return null;
                }
            }
        }catch(Exception problem){run.check("paperactiveui-"+part,false,problem.toString());}
        return this;
    }
}
