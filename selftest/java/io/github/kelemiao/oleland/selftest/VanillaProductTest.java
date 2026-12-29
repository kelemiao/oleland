package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/** Unmodified official online stage and actual native console proof. The second
 * genuine synthetic offline login uses a different, test-owned runtime. */
final class VanillaProductTest implements SelfTestRun.Stage{
    private enum Step{TITLE,CONFIG,CONFIRM,START,MARKERS,CHECK,EDIT,FREEZE,ONE,TEN,HUNDRED,RESUME,RETURN,COPY,DONE}
    private Step step=Step.TITLE;
    private final boolean saved;
    private final SelfTestRun.Stage after;
    private final BlockPos marker;
    private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    private IntegratedServer original;
    private ClientPacketListener source;
    private CompletableFuture<?> pending;
    private VanillaProcessBackend.Link host;
    private java.util.concurrent.BlockingQueue<String> console;
    private Path stage,log;
    private int ticks;
    private long paused,gt;
    private static final BlockPos FAR=new BlockPos(983,110,-611),NETHER=new BlockPos(33,98,51),END=new BlockPos(-49,99,40);
    VanillaProductTest(boolean saved,SelfTestRun.Stage after,BlockPos marker){this.saved=saved;this.after=after;this.marker=marker;}
    public String name(){return "vanilla-product/"+(saved?"saved/":"fresh/")+step;}
    public long timeoutMillis(){return 210000;}
    private void go(Step p){step=p;ticks=0;}
    private static Object field(Object o,String name)throws Exception{
        var c=o instanceof Class<?> k?k:o.getClass();var f=c.getDeclaredField(name);f.setAccessible(true);return f.get(o instanceof Class<?>?null:o);
    }
    private static void press(Minecraft mc,String text){
        var b=mc.screen.children().stream().filter(w->w instanceof Button v&&v.getMessage().getString().equals(text)).findFirst().orElseThrow();
        ((Button)b).onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
    }
    private static String xyz(BlockPos p){return p.getX()+" "+p.getY()+" "+p.getZ();}
    private void command(String s){if(!console.offer(s))throw new AssertionError("test-only own native console full");}
    private void probe(String dim,BlockPos p,String block,String tag){command("execute in "+dim+" if block "+xyz(p)+" "+block+" run say "+tag);}
    private long originalRead(){
        if(original==null)return -1;
        if(!original.overworld().getBlockState(FAR).is(Blocks.DIAMOND_BLOCK)||!original.getLevel(Level.NETHER).getBlockState(NETHER).is(Blocks.EMERALD_BLOCK)
                ||!original.getLevel(Level.END).getBlockState(END).is(Blocks.GOLD_BLOCK)||original.getPlayerList().getPlayers().getFirst().getInventory().getItem(8).getCount()!=7)
            throw new AssertionError("original native source changed");
        return original.overworld().getGameTime();
    }
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun r){
        try{ticks++;switch(step){
            case TITLE->{
                if(saved){
                    original=mc.getSingleplayerServer();source=mc.getConnection();
                    pending=original.submit(()->{
                        original.overworld().setBlockAndUpdate(FAR,Blocks.DIAMOND_BLOCK.defaultBlockState());
                        original.getLevel(Level.NETHER).setBlockAndUpdate(NETHER,Blocks.EMERALD_BLOCK.defaultBlockState());
                        original.getLevel(Level.END).setBlockAndUpdate(END,Blocks.GOLD_BLOCK.defaultBlockState());
                        return originalRead();
                    });
                }else{
                    if(mc.level!=null||mc.screen==null||mc.getOverlay()!=null)break;
                    var template=Path.of(Files.readString(lab.resolve("fixture-template")).trim());
                    pending=CompletableFuture.runAsync(()->{
                        try{
                            var profile=ServerInstallation.inspect(ServerInstallation.Kind.VANILLA,Path.of(System.getProperty("java.home"),"bin","java.exe"),template,null,1024);
                            profile.requireOfficialVanilla();
                            IndependentExperiment.configurePlatform("vanilla",template.toString(),"-",profile.summary().digest(),1024);
                        }catch(Exception e){throw new CompletionException(e);}
                    });
                }
                go(Step.CONFIG);
            }
            case CONFIG->{
                if(!pending.isDone())break;pending.join();
                if(!IndependentExperiment.profileExists(mc,ServerInstallation.Kind.VANILLA))break;
                if(saved)source.sendCommand("oleland independent vanilla-saved");else if(IndependentExperiment.fresh("vanilla")!=1)throw new AssertionError("missing title entry");
                go(Step.CONFIRM);
            }
            case CONFIRM->{if(!(mc.screen instanceof ConfirmScreen))break;press(mc,Component.translatable("gui.yes").getString());go(Step.START);}
            case START->{
                if(!VanillaExperiment.busy())throw new AssertionError("official native start failed: "+IndependentExperiment.lastMessage());
                if(!"READY".equals(VanillaExperiment.status()))break;
                var f=field(VanillaExperiment.class,"active");host=(VanillaProcessBackend.Link)field(f,"host");
                var installed=(ServerInstallation.Stage)((CompletableFuture<?>)field(f,"stage")).join();stage=installed.directory();log=stage.resolve("logs/latest.log");
                var settings=Files.readString(stage.resolve("server.properties"));var whitelist=Files.readString(stage.resolve("whitelist.json"));
                r.check((saved?"vanilla-saved":"vanilla-fresh")+"-real-official-online",
                        installed.profile().kind()==ServerInstallation.Kind.VANILLA&&!Files.exists(stage.resolve("mods"))&&!Files.exists(stage.resolve("plugins"))
                                &&settings.contains("online-mode=true")&&settings.contains("white-list=true")&&settings.contains("enforce-whitelist=true")
                                &&whitelist.contains(mc.getUser().getProfileId().toString())&&(saved?mc.getConnection()==source:mc.level==null),
                        "reviewed native console process; real online whitelist, no bridge, no account sign-in");
                @SuppressWarnings("unchecked") var q=(BlockingQueue<String>)field(field(host,"child"),"outbox");console=q;
                if(saved){
                    for(var e:Map.of("minecraft:overworld",FAR,"minecraft:the_nether",NETHER,"minecraft:the_end",END).entrySet())
                        command("execute in "+e.getKey()+" run forceload add "+e.getValue().getX()+" "+e.getValue().getZ());
                    pending=original.submit(this::originalRead);go(Step.MARKERS);
                }else if(IndependentExperiment.clock(TickCommand.PAUSE)==1)go(Step.FREEZE);
            }
            case MARKERS->{
                if(!pending.isDone())break;paused=(long)pending.join();go(Step.CHECK);
            }
            case CHECK->{
                if(ticks%12==1){probe("minecraft:overworld",FAR,"minecraft:diamond_block","VL_FAR");probe("minecraft:the_nether",NETHER,"minecraft:emerald_block","VL_NETHER");probe("minecraft:the_end",END,"minecraft:gold_block","VL_END");}
                var logs=Files.readString(log);if(!logs.contains("[Server] VL_FAR")||!logs.contains("[Server] VL_NETHER")||!logs.contains("[Server] VL_END"))break;
                r.check("vanilla-original-load-three-dims",true,"unmodified official engine reads three far persisted original markers");
                command("execute in minecraft:the_end run setblock "+xyz(END)+" minecraft:lapis_block");go(Step.EDIT);
            }
            case EDIT->{
                if(ticks%12==1)probe("minecraft:the_end",END,"minecraft:lapis_block","VL_EDIT");
                if(!Files.readString(log).contains("[Server] VL_EDIT"))break;
                if(IndependentExperiment.clock(TickCommand.PAUSE)==1)go(Step.FREEZE);
            }
            case FREEZE->{
                if(host.working()||!host.last().frozen())break;gt=host.last().gameTime();
                if(IndependentExperiment.clock(TickCommand.step(1))==1)go(Step.ONE);
            }
            case ONE->{if(host.working()||host.last().gameTime()!=gt+1)break;if(IndependentExperiment.clock(TickCommand.step(10))==1)go(Step.TEN);}
            case TEN->{if(host.working()||host.last().gameTime()!=gt+11)break;if(IndependentExperiment.clock(TickCommand.step(100))==1)go(Step.HUNDRED);}
            case HUNDRED->{
                if(host.working()||host.last().gameTime()!=gt+111)break;
                r.check((saved?"vanilla-saved":"vanilla-fresh")+"-exact-stepping",host.last().frozen(),"confirmed native paused GT "+gt+" → "+host.last().gameTime()+" by 1/10/100");
                if(IndependentExperiment.clock(TickCommand.RESUME)==1)go(Step.RESUME);
            }
            case RESUME->{
                if(host.working()||host.last().frozen())break;
                r.check((saved?"vanilla-saved":"vanilla-fresh")+"-native-resume",host.last().gameTime()>gt+111,"real native world time advanced");
                if(saved){pending=original.submit(this::originalRead);go(Step.RETURN);}
                else {IndependentExperiment.exit();go(Step.DONE);}
            }
            case RETURN->{
                if(!pending.isDone())break;
                r.check("vanilla-source-still-protected",(long)pending.join()==paused&&mc.getConnection()==source&&mc.isPaused(),
                        "original marker/player unchanged and old native wire paused while official target changed and stepped");
                press(mc,"保留副本 / Keep");go(Step.COPY);
            }
            case COPY->{
                if(VanillaExperiment.busy())break;var id=mc.getUser().getProfileId();
                pending=CompletableFuture.supplyAsync(()->{
                    try{return SavedWorldFixture.copyPersisted(lab,stage,id);}catch(Exception e){throw new CompletionException(e);}
                });
                go(Step.DONE);
            }
            case DONE->{
                if(VanillaExperiment.busy())break;
                if(saved){
                    if(!pending.isDone())break;pending.join();
                    Files.writeString(lab.resolve("saved-marker"),xyz(marker),StandardOpenOption.CREATE_NEW);
                    r.check("vanilla-target-retired-source-preserved",mc.getConnection()==source&&source.getConnection().isConnected(),"separate native saved game data, no account material");
                    mc.disconnectFromWorld(Component.literal("Reopen original synthetic source"));
                }else r.check("vanilla-fresh-retired-title",mc.level==null&&mc.getConnection()==null,"online native stage gone, no implicit connection");
                return after;
            }
        }}catch(Exception e){VanillaExperiment.exit();throw new IllegalStateException(name(),e);}return this;
    }
}
