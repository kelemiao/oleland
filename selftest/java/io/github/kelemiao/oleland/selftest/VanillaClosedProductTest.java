package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.*;
import io.github.kelemiao.oleland.ui.VanillaClosedSaveScreen;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;

/** Product title entry on a closed original official-server-generated save,
 * not a Fabric-generated save relabelled or edited to look vanilla. */
final class VanillaClosedProductTest implements SelfTestRun.Stage{
    private enum Step{TITLE,CONFIG,LOCK_PICK,LOCK_CONFIRM,LOCK_WAIT,DECLINE,SELECT,CONFIRM,START,PROOF,EDIT,FREEZE,STEP,RESUME,RETURN,COPY,DONE}
    private Step step=Step.TITLE;
    private static final String FOLDER="pure-origin";
    private static final BlockPos FAR=new BlockPos(983,110,-611),NETHER=new BlockPos(33,98,51),END=new BlockPos(-49,99,40);
    private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    private Path source,stage,log;
    private FileChannel holdChannel;private FileLock holdLock;
    private CompletableFuture<?> pending;
    private VanillaProcessBackend.Link host;
    private BlockingQueue<String> console;
    private int ticks;private long gt;
    private Map<String,String> before;
    public String name(){return "vanilla-closed-product/"+step;}
    public long timeoutMillis(){return 240000;}
    private void go(Step s){step=s;ticks=0;}
    private static Object field(Object o,String name)throws Exception{
        var cls=o instanceof Class<?> c?c:o.getClass();var f=cls.getDeclaredField(name);f.setAccessible(true);return f.get(o instanceof Class<?>?null:o);
    }
    private static void press(Minecraft mc,String value){
        var b=mc.screen.children().stream().filter(v->v instanceof Button w&&w.getMessage().getString().equals(value)).findFirst().orElseThrow();
        ((Button)b).onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
    }
    private static void choose(Minecraft mc){
        var text=mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
        text.setValue(FOLDER);press(mc,"确认选中目录 / Review");
    }
    private static void confirm(Minecraft mc,boolean yes){press(mc,Component.translatable(yes?"gui.yes":"gui.no").getString());}
    private static String xyz(BlockPos p){return p.getX()+" "+p.getY()+" "+p.getZ();}
    private void cmd(String s){if(!console.offer(s))throw new AssertionError("test-owned official console full");}
    private void probe(String dim,BlockPos p,String block,String tag){cmd("execute in "+dim+" if block "+xyz(p)+" "+block+" run say "+tag);}
    private static Map<String,String> manifest(Path world)throws Exception{
        var result=new TreeMap<String,String>();
        try(var all=Files.walk(world)){
            for(var p:all.toList())if(Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)){
                var hash=MessageDigest.getInstance("SHA-256");
                try(var in=Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS);var digest=new DigestInputStream(in,hash)){digest.transferTo(OutputStream.nullOutputStream());}
                result.put(world.relativize(p).toString(),HexFormat.of().formatHex(hash.digest()));
            }
        }return result;
    }
    private void closeLock()throws IOException{if(holdLock!=null){holdLock.close();holdLock=null;}if(holdChannel!=null){holdChannel.close();holdChannel=null;}}
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun r){
        try{ticks++;switch(step){
            case TITLE->{
                if(mc.screen==null||mc.getOverlay()!=null||mc.level!=null)break;
                source=mc.gameDirectory.toPath().resolve("saves").resolve(FOLDER);
                if(!Files.isDirectory(source)||!Files.exists(lab.resolve("origin-native-retired")))throw new IOException("No closed official origin fixture");
                var template=Path.of(Files.readString(lab.resolve("fixture-template")).trim());
                pending=CompletableFuture.runAsync(()->{
                    try{
                        var review=ServerInstallation.inspect(ServerInstallation.Kind.VANILLA,Path.of(System.getProperty("java.home"),"bin","java.exe"),template,null,1024);
                        review.requireOfficialVanilla();
                        IndependentExperiment.configurePlatform("vanilla",template.toString(),"-",review.summary().digest(),1024);
                        before=manifest(source);
                    }catch(Exception e){throw new CompletionException(e);}
                });go(Step.CONFIG);
            }
            case CONFIG->{
                if(!pending.isDone())break;pending.join();
                if(!IndependentExperiment.profileExists(mc,ServerInstallation.Kind.VANILLA))break;
                r.check("closed-vanilla-direct-path-refused",VanillaExperiment.openClosed("../"+FOLDER)==0&&!VanillaExperiment.busy(),"reject path traversal before selection");
                holdChannel=FileChannel.open(source.resolve("session.lock"),StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                holdLock=holdChannel.tryLock();if(holdLock==null||holdLock.isShared())throw new IOException("Fixture exclusive lock unavailable");
                if(VanillaExperiment.chooseClosed()!=1)throw new AssertionError("Missing real title entry");go(Step.LOCK_PICK);
            }
            case LOCK_PICK->{if(!(mc.screen instanceof VanillaClosedSaveScreen))break;choose(mc);go(Step.LOCK_CONFIRM);}
            case LOCK_CONFIRM->{if(!(mc.screen instanceof ConfirmScreen))break;confirm(mc,true);go(Step.LOCK_WAIT);}
            case LOCK_WAIT->{
                if(VanillaExperiment.busy())break;
                r.check("closed-vanilla-existing-lock-refused",IndependentExperiment.lastMessage().contains("currently open")&&mc.level==null&&mc.getSingleplayerServer()==null,
                        "actual other exclusive native source lock refused, no source launch");
                closeLock();choose(mc);go(Step.DECLINE);
            }
            case DECLINE->{
                if(!(mc.screen instanceof ConfirmScreen))break;confirm(mc,false);
                r.check("closed-vanilla-confirm-decline",!VanillaExperiment.busy()&&mc.level==null,"decline neither source nor target starts");
                choose(mc);go(Step.CONFIRM);
            }
            case CONFIRM->{if(!(mc.screen instanceof ConfirmScreen))break;confirm(mc,true);go(Step.START);}
            case START->{
                if(!VanillaExperiment.busy())throw new IOException("Closed source refused: "+IndependentExperiment.lastMessage());
                if(!"READY".equals(VanillaExperiment.status()))break;
                var active=field(VanillaExperiment.class,"active");host=(VanillaProcessBackend.Link)field(active,"host");
                var install=(ServerInstallation.Stage)((CompletableFuture<?>)field(active,"stage")).join();stage=install.directory();log=stage.resolve("logs/latest.log");
                var properties=Files.readString(stage.resolve("server.properties"));
                r.check("closed-vanilla-official-online-target",install.savedWorld()&&install.profile().kind()==ServerInstallation.Kind.VANILLA
                        &&properties.contains("online-mode=true")&&properties.contains("white-list=true")&&properties.contains("enforce-whitelist=true")
                        &&Files.readString(stage.resolve("whitelist.json")).contains(mc.getUser().getProfileId().toString())
                        &&!Files.exists(stage.resolve("mods"))&&!Files.exists(stage.resolve("plugins"))&&mc.level==null,
                        "reviewed official target, source remains closed, no bridge and no real account attempt");
                @SuppressWarnings("unchecked") var q=(BlockingQueue<String>)field(field(host,"child"),"outbox");console=q;
                for(var e:Map.of("minecraft:overworld",FAR,"minecraft:the_nether",NETHER,"minecraft:the_end",END).entrySet())
                    cmd("execute in "+e.getKey()+" run forceload add "+e.getValue().getX()+" "+e.getValue().getZ());
                go(Step.PROOF);
            }
            case PROOF->{
                if(ticks%12==1){probe("minecraft:overworld",FAR,"minecraft:diamond_block","CV_FAR");probe("minecraft:the_nether",NETHER,"minecraft:emerald_block","CV_NETHER");probe("minecraft:the_end",END,"minecraft:gold_block","CV_END");}
                var text=Files.readString(log);
                if(!text.contains("[Server] CV_FAR")||!text.contains("[Server] CV_NETHER")||!text.contains("[Server] CV_END"))break;
                r.check("closed-vanilla-native-three-dimensions",true,"actual official target reads three persisted far native markers");
                cmd("execute in minecraft:the_end run setblock "+xyz(END)+" minecraft:lapis_block");go(Step.EDIT);
            }
            case EDIT->{
                if(ticks%10==1)probe("minecraft:the_end",END,"minecraft:lapis_block","CV_TARGET_EDIT");
                if(!Files.readString(log).contains("[Server] CV_TARGET_EDIT"))break;
                if(IndependentExperiment.clock(TickCommand.PAUSE)==1)go(Step.FREEZE);
            }
            case FREEZE->{if(host.working()||!host.last().frozen())break;gt=host.last().gameTime();if(IndependentExperiment.clock(TickCommand.step(10))==1)go(Step.STEP);}
            case STEP->{if(host.working()||host.last().gameTime()!=gt+10)break;if(IndependentExperiment.clock(TickCommand.RESUME)==1)go(Step.RESUME);}
            case RESUME->{
                if(host.working()||host.last().frozen())break;
                r.check("closed-vanilla-native-clock",host.last().gameTime()>gt+10,"native target confirmed pause, exact ten-tick step and resume");
                press(mc,"保留副本 / Keep");go(Step.RETURN);
            }
            case RETURN->{
                if(VanillaExperiment.busy())break;
                var id=mc.getUser().getProfileId();
                pending=CompletableFuture.supplyAsync(()->{
                    try{
                        if(!before.equals(manifest(source)))throw new IOException("Any source file byte changed");
                        return SavedWorldFixture.copyPersisted(lab,stage,id);
                    }catch(Exception e){throw new CompletionException(e);}
                });go(Step.COPY);
            }
            case COPY->{
                if(!pending.isDone())break;pending.join();
                r.check("closed-vanilla-source-all-bytes-stable",true,"every source file including lock and prior data remains byte-identical; source never opened");
                Files.writeString(lab.resolve("saved-marker"),xyz(VanillaSeedPeerTest.LOCAL),StandardOpenOption.CREATE_NEW);
                Files.writeString(lab.resolve("tested-stage"),stage.toString(),StandardOpenOption.CREATE_NEW);
                go(Step.DONE);
            }
            case DONE->{return null;}
        }}catch(Exception e){try{closeLock();}catch(IOException cleanup){e.addSuppressed(cleanup);}VanillaExperiment.exit();e.printStackTrace(System.err);throw new IllegalStateException(name()+": "+e,e);}return this;
    }
}
