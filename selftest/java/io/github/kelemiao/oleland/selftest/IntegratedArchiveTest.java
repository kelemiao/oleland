package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.SessionArchive;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.ticks.TickPriority;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** A newly created no-cheat local singleplayer source, not a sandbox or
 * an existing player save. Read a true original owner-thread state and
 * verify continued normal simulation and persistence after closing/reopening. */
final class IntegratedArchiveTest implements SelfTestRun.Stage {
    private enum Part{TITLE,LOAD,SETUP,FILE,VERIFY,CLOSE,RELOAD,VERIFY_RELOAD,DONE}
    private Part part=Part.TITLE;
    private final boolean fork,savedFork,here,vanilla;
    IntegratedArchiveTest(){this(false);}
    IntegratedArchiveTest(boolean fork){this(fork,false);}
    IntegratedArchiveTest(boolean fork,boolean savedFork){this(fork,savedFork,false);}
    IntegratedArchiveTest(boolean fork,boolean savedFork,boolean here){this(fork,savedFork,here,false);}
    IntegratedArchiveTest(boolean fork,boolean savedFork,boolean here,boolean vanilla){this.fork=fork;this.savedFork=savedFork;this.here=here;this.vanilla=vanilla;}
    private int ticks;
    private final String id=UUID.randomUUID().toString().replace("-","");
    private final String world="oleland-integrated-"+id;
    private final String name="integrated-"+id;
    private final String review="e".repeat(64);
    private IntegratedServer source;
    private UUID profile;
    private BlockPos barrel,scheduled,marker;
    private record Source(long gameTime,boolean intact,boolean frozen){}
    private CompletableFuture<Source> query;
    private long archiveTime,setupTime;
    private boolean failedOpen;
    @Override public String name(){return "integratedarchive/"+part;}
    @Override public long timeoutMillis(){return 180000;}
    private void go(Part next){part=next;ticks=0;}
    private Source nativeRead(){
        var level=source.overworld();var player=source.getPlayerList().getPlayer(profile);
        boolean intact=player!=null&&player.getInventory().getItem(8).is(Items.BRICK)
                &&player.getInventory().getItem(8).getCount()==7
                &&player.getEnderChestInventory().getItem(2).is(Items.EMERALD)
                &&player.getEnderChestInventory().getItem(2).getCount()==11
                &&level.getDayTime()==12345 && level.getGameRules().get(GameRules.RANDOM_TICK_SPEED)==7
                &&source.getWorldData().isDifficultyLocked() && level.getWorldBorder().getSize()==4096
                &&level.getBlockState(marker).is(Blocks.REDSTONE_BLOCK)
                &&level.getBlockTicks().hasScheduledTick(scheduled,Blocks.GLASS)
                &&level.getBlockEntity(barrel) instanceof BarrelBlockEntity box
                &&box.getItem(5).is(Items.COPPER_INGOT)&&box.getItem(5).getCount()==9;
        return new Source(level.getGameTime(),intact,source.tickRateManager().isFrozen());
    }
    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        try{
            switch(part){
                case TITLE -> {
                    if(mc.level!=null||mc.player!=null||mc.getOverlay()!=null||mc.screen==null)break;
                    mc.options.renderDistance().set(6);mc.options.simulationDistance().set(5);
                    var settings=new LevelSettings(world,GameType.SURVIVAL,false,Difficulty.PEACEFUL,false,
                            new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()),WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(998877L,false,false),
                            WorldPresets::createFlatWorldDimensions,null);
                    go(Part.LOAD);
                }
                case LOAD -> {
                    if(mc.getSingleplayerServer()==null||mc.level==null||mc.player==null||mc.getOverlay()!=null||mc.screen!=null||ticks<30)break;
                    source=mc.getSingleplayerServer();profile=mc.player.getUUID();
                    run.check("direct-integrated-no-cheats",mc.player.connection.getCommands().getRoot().getChild("give")==null,
                            "actual fresh native survival no-cheat world");
                    barrel=mc.player.blockPosition().offset(2,3,0);scheduled=barrel.west();marker=barrel.east();
                    query=source.submit(()->{
                        var level=source.overworld();
                        level.getGameRules().set(GameRules.SPAWN_MOBS,false,source);
                        level.getGameRules().set(GameRules.ADVANCE_TIME,false,source);
                        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED,7,source);
                        level.setDayTime(12345);
                        source.setDifficultyLocked(true);
                        level.getWorldBorder().setSize(4096);
                        level.getWorldBorder().setWarningBlocks(9);
                        // The test owns this disposable fresh world. Remove only
                        // fixture-generated nonplayers before building the exact case.
                        var fixtures=new ArrayList<net.minecraft.world.entity.Entity>();
                        for(var entity:level.getAllEntities())if(!(entity instanceof net.minecraft.world.entity.player.Player))fixtures.add(entity);
                        fixtures.forEach(net.minecraft.world.entity.Entity::discard);
                        level.setBlockAndUpdate(barrel,Blocks.BARREL.defaultBlockState());
                        ((BarrelBlockEntity)level.getBlockEntity(barrel)).setItem(5,new ItemStack(Items.COPPER_INGOT,9));
                        level.setBlockAndUpdate(marker,Blocks.REDSTONE_BLOCK.defaultBlockState());
                        level.setBlockAndUpdate(scheduled,Blocks.GLASS.defaultBlockState());
                        level.scheduleTick(scheduled,Blocks.GLASS,12000,TickPriority.HIGH);
                        var player=source.getPlayerList().getPlayer(profile);
                        player.getInventory().setItem(8,new ItemStack(Items.BRICK,7));
                        player.getEnderChestInventory().setItem(2,new ItemStack(Items.EMERALD,11));
                        return nativeRead();
                    });go(Part.SETUP);
                }
                case SETUP -> {
                    if(!query.isDone()||ticks<20)break;
                    var prepared=query.join();setupTime=prepared.gameTime();
                    run.check("direct-integrated-source-prepared",prepared.intact()&&!prepared.frozen(),
                            "actual native source already running, marker/container/player/pending tick");
                    run.check("direct-integrated-not-embedded",SandboxSession.current()==null&&SandboxManager.state()==SandboxManager.State.IDLE,
                            "no embedded world selected");
                    mc.player.connection.sendCommand("oleland independent export-integrated "+name+" "+review+" 1");
                    go(Part.FILE);
                }
                case FILE -> {
                    var file=mc.gameDirectory.toPath().resolve("oleland/independent/"+name+".oleland");
                    if(Files.isRegularFile(file)){
                        try{
                            var frame=SessionArchive.read(file,review,profile);
                            archiveTime=frame.player().gameTime();
                            boolean chest=false,tick=false,main=false,ender=false;
                            for(var chunk:frame.chunks().frames()){
                                var root=NbtIo.read(new DataInputStream(new ByteArrayInputStream(chunk.nbt())),NbtAccounter.create(16L<<20));
                                for(var row:root.getListOrEmpty("block_entities")){
                                    var b=(CompoundTag)row;
                                    if("minecraft:barrel".equals(b.getStringOr("id",""))
                                            &&b.getIntOr("x",999)==barrel.getX()&&b.getIntOr("y",999)==barrel.getY()
                                            &&b.getIntOr("z",999)==barrel.getZ()){
                                        for(var item:b.getListOrEmpty("Items")){
                                            var t=(CompoundTag)item;
                                            if("minecraft:copper_ingot".equals(t.getStringOr("id",""))&&t.getIntOr("count",0)==9)chest=true;
                                        }
                                    }
                                }
                                for(var row:root.getListOrEmpty("block_ticks")){
                                    var t=(CompoundTag)row;
                                    if("minecraft:glass".equals(t.getStringOr("i",""))
                                            &&t.getIntOr("x",999)==scheduled.getX()
                                            &&t.getIntOr("y",999)==scheduled.getY()
                                            &&t.getIntOr("z",999)==scheduled.getZ()
                                            &&t.getIntOr("t",0)>0)tick=true;
                                }
                            }
                            var player=NbtIo.read(new DataInputStream(new ByteArrayInputStream(frame.player().inventory())),NbtAccounter.create(4L<<20));
                            for(var row:player.getListOrEmpty("Inventory")){
                                var item=(CompoundTag)row;
                                if("minecraft:brick".equals(item.getStringOr("id",""))&&item.getIntOr("count",0)==7)main=true;
                            }
                            for(var row:player.getCompoundOrEmpty(NativePlayerData.STATE).getListOrEmpty("EnderItems")){
                                var item=(CompoundTag)row;
                                if("minecraft:emerald".equals(item.getStringOr("id",""))&&item.getIntOr("count",0)==11)ender=true;
                            }
                            var context=frame.context();
                            run.check("direct-integrated-world-context",context!=null&&context.gameTime()==archiveTime
                                    &&context.dayTime()==12345&&context.difficultyLocked()&&context.difficulty()==0
                                    &&context.border().size()==4096&&context.border().warningBlocks()==9
                                    &&context.rules().stream().anyMatch(r->r.id().equals("minecraft:random_tick_speed")&&r.value()==7),
                                    "native time/difficulty/world border/rule from actual original singleplayer");
                            run.check("direct-integrated-native-frame",archiveTime>=setupTime&&frame.positions().size()==9&&chest&&tick&&main&&ender,
                                    "source GT="+archiveTime+" barrel="+chest+" pending="+tick+" inventory="+main+" ender="+ender);
                            go(Part.VERIFY);
                        }catch(IOException partial){if(ticks>180)run.check("direct-integrated-native-frame",false,partial.toString());}
                    }else if(ticks>180)run.check("direct-integrated-native-frame",false,"actual local command produced no archive");
                }
                case VERIFY -> {
                    if(ticks==15)query=source.submit(this::nativeRead);
                    if(ticks>15&&query.isDone()){
                        var after=query.join();
                        run.check("direct-integrated-source-continues-unchanged",after.intact()&&!after.frozen()&&after.gameTime()>archiveTime
                                        &&mc.getSingleplayerServer()==source&&mc.player!=null,
                                "original native GT "+archiveTime+" -> "+after.gameTime()+", no freeze or writeback");
                        go(Part.CLOSE);
                        if(vanilla)return new VanillaProductTest(true,this,marker);
                        if(savedFork)return new SavedForkTest(this,marker);
                        if(fork)return new ForkSourceTest(this,marker,here);
                        mc.disconnectFromWorld(Component.literal("Isolated direct archive test complete"));
                    }
                }
                case CLOSE -> {
                    if(!source.isStopped()||mc.level!=null||mc.getOverlay()!=null||ticks<12)break;
                    mc.createWorldOpenFlows().openWorld(world,()->failedOpen=true);go(Part.RELOAD);
                }
                case RELOAD -> {
                    if(mc.getSingleplayerServer()==null||mc.level==null||mc.player==null||mc.getOverlay()!=null||mc.screen!=null||ticks<30)break;
                    source=mc.getSingleplayerServer();query=source.submit(this::nativeRead);go(Part.VERIFY_RELOAD);
                }
                case VERIFY_RELOAD -> {
                    if(!query.isDone())break;
                    var after=query.join();
                    run.check("direct-integrated-original-reopened",!failedOpen&&after.intact()&&!after.frozen(),
                            "same test save retains native marker/container/player/pending tick");
                    go(Part.DONE);mc.disconnectFromWorld(Component.literal("Isolated direct archive reload complete"));
                }
                case DONE -> {
                    if(source.isStopped()&&mc.level==null&&ticks>=8)return null;
                }
            }
        }catch(Exception e){throw new IllegalStateException("Direct integrated archive test",e);}
        if(ticks>900)run.check("direct-integrated-timeout",false,name());
        return this;
    }
}
