package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.*;
import io.github.kelemiao.oleland.ui.PreservedForkScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual production online stage; NO offline-settings mutation and NO real-account login.
 * A disposable server console proves all dimensions. A separate real native world reopening
 * can check the persisted synthetic player without transmitting a credential. */
final class SavedForkTest implements SelfTestRun.Stage {
    static final BlockPos FAR=new BlockPos(1063,110,-535),NETHER=new BlockPos(46,109,53),END=new BlockPos(-52,92,38);
    private enum Step{SETUP,CONFIG,CONFIRM,START,PROOF,MUTATED,CANCEL,RETURN,REOPEN,VERIFY,DONE}
    private Step step=Step.SETUP;private final SelfTestRun.Stage after;
    private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    private CompletableFuture<?> pending;private Path stage,log;private int ticks;
    private net.minecraft.client.multiplayer.ClientPacketListener source;private net.minecraft.client.server.IntegratedServer server;
    private java.util.concurrent.BlockingQueue<String> commands;private int port;
    private final BlockPos localMarker;
    private State before;
    private record State(boolean ok,long gt){}
    SavedForkTest(SelfTestRun.Stage after,BlockPos marker){this.after=after;this.localMarker=marker;}
    public String name(){return "fabricfork-saved/"+step;}
    public long timeoutMillis(){return 210000L;}
    private void go(Step s){step=s;ticks=0;}
    private static Object fld(Object object,String name)throws Exception{
        var owner=object instanceof Class<?> c?c:object.getClass();
        var field=owner.getDeclaredField(name);field.setAccessible(true);return field.get(object instanceof Class<?>?null:object);
    }
    private static String xyz(BlockPos p){return p.getX()+" "+p.getY()+" "+p.getZ();}
    private void press(Minecraft mc,String key){
        var label=Component.translatable(key).getString();
        var b=mc.screen.children().stream().filter(x->x instanceof Button v&&v.getMessage().getString().equals(label)).findFirst().orElseThrow();
        ((Button)b).onPress(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0));
    }
    private State nativeState(){
        var n=server.getLevel(Level.NETHER);var e=server.getLevel(Level.END);var w=server.overworld();
        var player=server.getPlayerList().getPlayers().getFirst();
        boolean ok=w.getBlockState(FAR).is(Blocks.DIAMOND_BLOCK)&&n.getBlockState(NETHER).is(Blocks.EMERALD_BLOCK)
                &&e.getBlockState(END).is(Blocks.GOLD_BLOCK)&&player.getInventory().getItem(8).getCount()==7;
        return new State(ok,w.getGameTime());
    }
    private void command(String s){if(!commands.offer(s))throw new AssertionError("test-owned console full");}
    private void load(String dim,BlockPos p){command("execute in "+dim+" run forceload add "+p.getX()+" "+p.getZ());}
    private void prove(String dim,BlockPos p,String block,String label){command("execute in "+dim+" if block "+xyz(p)+" "+block+" run say FK_"+label);}
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun r){
        try{ticks++;switch(step){
            case SETUP->{
                server=mc.getSingleplayerServer();source=mc.getConnection();
                var template=Path.of(Files.readString(lab.resolve("fixture-template")).trim());var bridge=Path.of(Files.readString(lab.resolve("fixture-bridge")).trim());
                var java=Path.of(System.getProperty("java.home"),"bin","java.exe");
                var markers=server.submit(()->{
                    server.overworld().setBlockAndUpdate(FAR,Blocks.DIAMOND_BLOCK.defaultBlockState());
                    server.getLevel(Level.NETHER).setBlockAndUpdate(NETHER,Blocks.EMERALD_BLOCK.defaultBlockState());
                    server.getLevel(Level.END).setBlockAndUpdate(END,Blocks.GOLD_BLOCK.defaultBlockState());
                    return nativeState();
                });
                pending=CompletableFuture.runAsync(()->{
                    try{
                        var approved=ServerInstallation.inspect(ServerInstallation.Kind.FABRIC,java,template,bridge,1024);
                        IndependentExperiment.configure(template.toString(),bridge.toString(),approved.summary().digest(),1024);
                    }catch(Exception e){throw new CompletionException(e);}
                }).thenCombine(markers,(a,b)->b);go(Step.CONFIG);
            }
            case CONFIG->{
                if(!pending.isDone())break;before=(State)pending.join();
                if(!IndependentExperiment.profileExists(mc,ServerInstallation.Kind.FABRIC))break;
                r.check("saved-real-source-three-dimensions",before.ok(),"native markers: distant overworld + Nether + End");
                source.sendCommand("oleland independent fork-saved");go(Step.CONFIRM);
            }
            case CONFIRM->{if(!(mc.screen instanceof ConfirmScreen))break;press(mc,"gui.yes");go(Step.START);}
            case START->{
                if(!PreservedFabricFork.busy())throw new AssertionError(IndependentExperiment.lastMessage());
                if(!"JOIN".equals(PreservedFabricFork.status()))break;
                var f=fld(PreservedFabricFork.class,"active");var prep=fld(f,"prepared");
                var backend=fld(prep,"backend");port=(int)fld(prep,"port");
                var dedicated=fld(backend,"process");
                stage=((ServerInstallation.Stage)fld(dedicated,"stage")).directory();log=stage.resolve("logs/latest.log");
                if(!stage.toRealPath().startsWith(mc.gameDirectory.toPath().toRealPath().resolve("oleland/independent/runs")))throw new AssertionError("not the owned test stage");
                if(Files.exists(lab.resolve("saved-admission"))){
                    var expected=(PlayerSnapshot)fld(fld(f,"cold"),"player");var values=new Properties();
                    values.setProperty("gt",Long.toString(expected.gameTime()));
                    values.setProperty("x",Double.toString(expected.x()));values.setProperty("y",Double.toString(expected.y()));values.setProperty("z",Double.toString(expected.z()));
                    values.setProperty("yaw",Float.toString(expected.yaw()));values.setProperty("pitch",Float.toString(expected.pitch()));
                    values.setProperty("slot",Integer.toString(expected.selected()));values.setProperty("inventory",Base64.getEncoder().encodeToString(expected.inventory()));
                    try(var output=Files.newOutputStream(lab.resolve("expected-player.properties"),StandardOpenOption.CREATE_NEW)){values.store(output,"Synthetic native owner source only");}
                }
                var config=Files.readString(stage.resolve("server.properties"));
                r.check("saved-actual-online-native-child",config.contains("online-mode=true")&&config.contains("white-list=true")&&config.contains("enforce-whitelist=true")
                        &&Files.readString(stage.resolve("whitelist.json")).contains(mc.getUser().getProfileId().toString())&&mc.screen instanceof PreservedForkScreen
                        &&mc.getConnection()==source&&source.getConnection().isConnected(),"genuine production review, vanilla online whitelist, source wire preserved");
                @SuppressWarnings("unchecked") var q=(BlockingQueue<String>)fld(fld(fld(f,"host"),"child"),"outbox");commands=q;
                load("minecraft:overworld",FAR);load("minecraft:the_nether",NETHER);load("minecraft:the_end",END);
                pending=server.submit(this::nativeState);go(Step.PROOF);
            }
            case PROOF->{
                if(!pending.isDone())break;before=(State)pending.join();if(!before.ok())throw new AssertionError("source changed");
                if(ticks%12==1){
                    prove("minecraft:overworld",FAR,"minecraft:diamond_block","FAR");prove("minecraft:the_nether",NETHER,"minecraft:emerald_block","NETHER");
                    prove("minecraft:the_end",END,"minecraft:gold_block","END");
                }
                var text=Files.readString(log);
                if(!text.contains("[Server] FK_FAR")||!text.contains("[Server] FK_NETHER")||!text.contains("[Server] FK_END"))break;
                r.check("saved-actual-target-all-three",true,"dedicated owner commands observed far overworld diamond, Nether emerald, End gold");
                command("execute in minecraft:the_end run setblock "+xyz(END)+" minecraft:lapis_block");go(Step.MUTATED);
            }
            case MUTATED->{
                if(ticks%9==1)prove("minecraft:the_end",END,"minecraft:lapis_block","EDIT");
                if(!Files.readString(log).contains("[Server] FK_EDIT"))break;
                pending=server.submit(this::nativeState);go(Step.CANCEL);
            }
            case CANCEL->{
                if(!pending.isDone())break;
                var current=(State)pending.join();
                r.check("saved-independent-edit-source-protection",current.equals(before)&&mc.getConnection()==source&&mc.isPaused(),"real dedicated End edit, original End gold and native GT "+current.gt());
                press(mc,"oleland.fork.keep");go(Step.RETURN);
            }
            case RETURN->{
                if(PreservedFabricFork.busy())break;
                r.check("saved-retired-without-login",mc.getConnection()==source&&source.getConnection().isConnected(),"original owner wire unchanged; no production account or credential used");
                Files.writeString(lab.resolve("tested-stage"),stage.toString(),StandardOpenOption.CREATE_NEW);
                UUID id=mc.player.getUUID();
                pending=CompletableFuture.supplyAsync(()->{try{return SavedWorldFixture.copyPersisted(lab,stage,id);}catch(Exception e){throw new CompletionException(e);}});
                go(Step.VERIFY);
            }
            case VERIFY->{
                if(!pending.isDone())break;
                r.check("saved-distinct-offline-test-image",(int)pending.join()>0,"only byte-verified game data copied; production server remains online-only");
                Files.writeString(lab.resolve("saved-marker"),xyz(localMarker),StandardOpenOption.CREATE_NEW);
                mc.disconnectFromWorld(Component.literal("Close test original and verify native saved-game reopening"));return after;
            }
            default->throw new AssertionError("unused fixture state");
        }}catch(Exception e){throw new IllegalStateException(name(),e);}return this;
    }
}