package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.IndependentExperiment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import java.nio.file.*;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER;

/** Real command dispatch and real confirm-screen cancel on a fresh disposable
 * integrated world. Never approve native process launch or online login.
 * Actual selected NeoForge native admission is independently tested by
 * NeoForgeFreshTest using a separate authenticated loopback synthetic control. */
final class CustomCoreUiTest implements SelfTestRun.Stage{
    private enum Part{TITLE,LOAD,SETUP,KNOWN_REVIEW,WRONG_REVIEW,CONFIRM,CANCELLED,UNKNOWN_REVIEW,UNKNOWN_REFUSED,FINISH}
    private record Descriptor(Path path,String digest,Path unknown,String unknownDigest){}
    private Part part=Part.TITLE;private int ticks;private long beforeRuns;
    private IntegratedServer source;private ClientPacketListener connection;private UUID player;
    private CompletableFuture<Descriptor> descriptors;private CompletableFuture<Boolean> markerProof;
    private Descriptor choice;private BlockPos marker;private Path runs;
    @Override public String name(){return "customcoreui/"+part;}
    @Override public long timeoutMillis(){return 180000L;}
    private void next(Part part){this.part=part;ticks=0;}
    private boolean preserved(Minecraft mc){
        return mc.getSingleplayerServer()==source&&mc.getConnection()==connection&&connection.getConnection().isConnected()
                &&mc.level!=null&&mc.player!=null&&mc.player.getUUID().equals(player);
    }
    private static long count(Path directory)throws IOException{
        if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))return 0;
        try(var entries=Files.list(directory)){return entries.count();}
    }
    private static String argument(Path path){return "\""+path.toString().replace("\\","\\\\").replace("\"","\\\"")+"\"";}
    private static void send(Minecraft mc,String arguments){mc.player.connection.sendCommand("oleland independent custom "+arguments);}
    private static Path javaExe(){return Path.of(System.getProperty("java.home"),"bin","java.exe");}
    private static Descriptor create(Path game)throws Exception{
        var template=Path.of(System.getProperty("oleland.test.neoforgeTemplate")).toRealPath();
        var bridge=Path.of(System.getProperty("oleland.test.neoforgeBridge")).toRealPath();
        var installation=ServerInstallation.inspect(ServerInstallation.Kind.NEOFORGE,javaExe(),template,bridge,2048);
        var area=Files.createTempDirectory(Files.createDirectories(game.resolve("field-captures")),"custom-review-ui-");
        var desc=area.resolve("review.txt");
        Files.writeString(desc,"schema=1\nname=NativeSelectedUI\nadapter=NEOFORGE\ntemplate="+template+"\nbridge="+bridge
                +"\nheap=2048\ninstallation-sha256="+installation.summary().digest()+"\nlaunch=neoforge-21.11.48-fixed-argfile-v1"
                +"\ncapabilities=GLOBAL_CLOCK,REGION_OBSERVATION\n",StandardOpenOption.CREATE_NEW);
        var known=CustomCoreReview.inspect(desc,javaExe());known.requireIndependentOf(game);
        var unknown=area.resolve("unknown.txt");String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(bridge)));
        Files.writeString(unknown,"schema=1\nname=UnknownUI\nadapter=none\nartifact="+bridge+"\nartifact-sha256="+hash
                +"\nlaunch=diagnostic-only\ncapabilities=none\n",StandardOpenOption.CREATE_NEW);
        return new Descriptor(desc,known.digest(),unknown,CustomCoreReview.inspect(unknown,javaExe()).digest());
    }
    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        try{switch(part){
            case TITLE->{
                if(mc.level!=null||mc.player!=null||mc.getOverlay()!=null||mc.screen==null)break;
                String id="custom-review-"+UUID.randomUUID().toString().replace("-","");
                var settings=new LevelSettings(id,GameType.SURVIVAL,false,Difficulty.PEACEFUL,false,
                        new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()),WorldDataConfiguration.DEFAULT);
                mc.options.renderDistance().set(6);mc.options.simulationDistance().set(5);
                mc.createWorldOpenFlows().createFreshLevel(id,settings,new WorldOptions(196815L,false,false),WorldPresets::createFlatWorldDimensions,null);
                next(Part.LOAD);
            }
            case LOAD->{
                if(mc.getSingleplayerServer()==null||mc.getConnection()==null||mc.level==null||mc.player==null||mc.getOverlay()!=null||mc.screen!=null||ticks<30)break;
                source=mc.getSingleplayerServer();connection=mc.getConnection();player=mc.player.getUUID();
                run.check("custom-source-real",preserved(mc),"native integrated source connection");
                marker=mc.player.blockPosition().offset(3,2,0);
                markerProof=source.submit(()->source.overworld().setBlockAndUpdate(marker,Blocks.GOLD_BLOCK.defaultBlockState()));
                var game=mc.gameDirectory.toPath();runs=IndependentExperiment.directory(mc).resolve("runs");beforeRuns=count(runs);
                descriptors=CompletableFuture.supplyAsync(()->{
                    try{return create(game);}catch(Exception failure){throw new CompletionException(failure);}
                },Thread::startVirtualThread);
                next(Part.SETUP);
            }
            case SETUP->{
                if(!descriptors.isDone()||!markerProof.isDone())break;
                run.check("custom-source-marker",markerProof.join(),"actual source owner fixture marker");
                choice=descriptors.join();send(mc,"review "+argument(choice.path()));next(Part.KNOWN_REVIEW);
            }
            case KNOWN_REVIEW->{
                if(!IndependentExperiment.lastMessage().contains(choice.digest()))break;
                run.check("custom-review-command",preserved(mc)&&!IndependentExperiment.busy()&&count(runs)==beforeRuns
                        &&IndependentExperiment.lastMessage().contains("NativeSelectedUI"),"actual command read-only review, no staged world");
                send(mc,"fresh "+argument(choice.path())+" "+"0".repeat(64));next(Part.WRONG_REVIEW);
            }
            case WRONG_REVIEW->{
                if(!IndependentExperiment.lastMessage().contains("描述器摘要不匹配"))break;
                run.check("custom-wrong-review-refused",preserved(mc)&&!(mc.screen instanceof ConfirmScreen)&&count(runs)==beforeRuns&&!IndependentExperiment.busy(),"wrong descriptor digest never enters confirmation or launches");
                send(mc,"fresh "+argument(choice.path())+" "+choice.digest());next(Part.CONFIRM);
            }
            case CONFIRM->{
                if(!(mc.screen instanceof ConfirmScreen))break;
                run.check("custom-visible-confirm",mc.screen.getTitle().getString().contains("NativeSelectedUI")&&preserved(mc)
                        &&!IndependentExperiment.busy()&&count(runs)==beforeRuns,"actual named reviewed core user confirmation before launch");
                var no=Component.translatable("gui.no").getString();
                var button=mc.screen.children().stream().filter(child->child instanceof Button b&&b.getMessage().getString().equals(no)).map(child->(Button)child).findFirst().orElse(null);
                run.check("custom-visible-cancel",button!=null,"actual Cancel native button");
                button.onPress(new KeyEvent(GLFW_KEY_ENTER,0,0));next(Part.CANCELLED);
            }
            case CANCELLED->{
                if(ticks<10)break;
                run.check("custom-cancel-no-process",preserved(mc)&&mc.screen==null&&count(runs)==beforeRuns&&!IndependentExperiment.busy(),"cancel preserved source without creating target stage or disconnecting");
                send(mc,"review "+argument(choice.unknown()));next(Part.UNKNOWN_REVIEW);
            }
            case UNKNOWN_REVIEW->{
                if(!IndependentExperiment.lastMessage().contains(choice.unknownDigest()))break;
                run.check("custom-unadapted-static-review",IndependentExperiment.lastMessage().contains("仅静态摘要诊断")
                        &&preserved(mc)&&count(runs)==beforeRuns,"unknown chosen binary fingerprint only");
                send(mc,"fresh "+argument(choice.unknown())+" "+choice.unknownDigest());next(Part.UNKNOWN_REFUSED);
            }
            case UNKNOWN_REFUSED->{
                if(!IndependentExperiment.lastMessage().contains("没有已审核原生适配器"))break;
                run.check("custom-unadapted-refused",preserved(mc)&&mc.screen==null&&count(runs)==beforeRuns&&!IndependentExperiment.busy(),"unknown binary never starts or confirms");
                markerProof=source.submit(()->source.overworld().getBlockState(marker).is(Blocks.GOLD_BLOCK));next(Part.FINISH);
            }
            case FINISH->{
                if(!markerProof.isDone())break;
                run.check("custom-source-owner-preserved",markerProof.join()&&preserved(mc)&&count(runs)==beforeRuns,"original native world marker and connection unchanged, no child");
                return null;
            }
        }}catch(Exception failure){throw new IllegalStateException("Actual custom core review/cancel UI",failure);}
        return this;
    }
}
