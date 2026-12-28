package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.kernel.execution.SessionArchive;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import net.minecraft.world.effect.MobEffects;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.Blocks;
import java.io.*;
import java.nio.file.*;
import java.util.UUID;

/** Invoke the same registered client command a player types, against a real embedded world. */
final class NativeArchiveTest implements SelfTestRun.Stage {
    private enum Part{READY,ENTER,SETUP,FREEZE,EXPORT,LEAVE}
    private Part part=Part.READY;
    private int ticks;
    private BlockPos marker;
    private volatile boolean checked,frozen;
    private volatile UUID profile;
    private volatile long nativeTime;
    private int mappedBefore,filteredBefore;
    private boolean priorSync;
    private static final String REVIEW="d".repeat(64);
    private static final String NAME=System.getProperty("oleland.test.archiveName","native-fixture");
    @Override public String name(){return "nativearchive/"+part;}
    @Override public long timeoutMillis(){return 180000L;}
    private void go(Part next){part=next;ticks=0;}
    private String xyz(){return marker.getX()+" "+marker.getY()+" "+marker.getZ();}
    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        switch(part){
            case READY -> {
                if(SandboxSession.parked()!=null&&SandboxSession.parked().isReady()){
                    marker=mc.player.blockPosition().offset(2,3,0);
                    run.check("native-source-real-marker-air",mc.level.getBlockState(marker).isAir()&&mc.level.getBlockState(marker.east()).isAir(),marker.toString());
                    run.check("native-source-enter",SandboxManager.enter(),"real embedded entry requested");
                    go(Part.ENTER);
                }else if(ticks>400)run.check("native-source-ready",false,"warm sandbox timed out");
            }
            case ENTER -> {
                var session=SandboxSession.current();
                if(session!=null&&session.entryReady()){
                    mc.player.connection.sendCommand("setblock "+xyz()+" minecraft:chest");
                    mc.player.connection.sendCommand("item replace block "+xyz()+" container.0 with minecraft:diamond 5");
                    mc.player.connection.sendCommand("give @s minecraft:observer 3");
                    mc.player.connection.sendCommand("gamemode survival @s");
                    mc.player.connection.sendCommand("setblock "+marker.east().getX()+" "+marker.getY()+" "+marker.getZ()+" minecraft:redstone_block");
                    mc.player.connection.sendCommand("experience add @s 7 levels");
                    mc.player.connection.sendCommand("experience add @s 5 points");
                    mc.player.connection.sendCommand("effect give @s minecraft:night_vision 300 0 true");
                    mc.player.connection.sendCommand("item replace entity @s enderchest.2 with minecraft:lapis_lazuli 17");
                    go(Part.SETUP);
                }else if(ticks>400)run.check("native-source-entered",false,String.valueOf(SandboxSession.lastFailure()));
            }
            case SETUP -> {
                if(ticks==15){
                    var session=SandboxSession.current();
                    session.server().execute(()->{
                        var level=session.server().sandboxLevel();
                        var source=session.server().getPlayerList().getPlayers().getFirst();
                        checked=level.getBlockEntity(marker) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity box
                                && box.getItem(0).getCount()==5&&level.getBlockState(marker.east()).is(Blocks.REDSTONE_BLOCK)
                                &&source.gameMode()==net.minecraft.world.level.GameType.SURVIVAL
                                &&source.experienceLevel==7&&source.hasEffect(MobEffects.NIGHT_VISION)
                                &&source.getEnderChestInventory().getItem(2).getCount()==17;
                        profile=source.getUUID();
                    });
                }
                if(checked){
                    run.check("native-source-chest",true,"actual native server chest has five diamonds");
                    mc.player.connection.sendCommand("tick freeze");
                    go(Part.FREEZE);
                }else if(ticks>100)run.check("native-source-chest",false,"native server command did not arrive");
            }
            case FREEZE -> {
                var session=SandboxSession.current();
                if(ticks%3==1)session.server().execute(()->{frozen=session.server().tickRateManager().isFrozen();nativeTime=session.server().sandboxLevel().getGameTime();});
                var status=session.kernelStatus();
                if(frozen&&status.heldMachineChunks()==0&&status.queuedWakeups()==0){
                    run.check("native-source-frozen",true,"native tick="+nativeTime);
                    // Validate client-only routing even under explicit multiplayer
                    // command synchronization (including malformed reserved commands).
                    priorSync=OlelandConfig.syncServerCommands();mappedBefore=session.mappedRealCommands();
                    filteredBefore=session.filteredAdminCommands();OlelandConfig.setSyncServerCommands(true);
                    mc.player.connection.sendCommand("oleland independent deliberately-invalid");
                    // The real typed command; no direct invocation of the capture function.
                    mc.player.connection.sendCommand("oleland independent export "+NAME+" "+REVIEW+" 1");
                    go(Part.EXPORT);
                }else if(ticks>150)run.check("native-source-frozen",false,"sandbox did not pause and settle");
            }
            case EXPORT -> {
                var file=mc.gameDirectory.toPath().resolve("oleland/independent/"+NAME+".oleland");
                if(Files.isRegularFile(file)){
                    try{
                        var frame=SessionArchive.read(file,REVIEW,profile);
                        boolean chest=false;
                        for(var saved:frame.chunks().frames()){
                            var tag=NbtIo.read(new DataInputStream(new ByteArrayInputStream(saved.nbt())),NbtAccounter.create(16L<<20));
                            for(var row:tag.getListOrEmpty("block_entities")){
                                var b=(CompoundTag)row;
                                if("minecraft:chest".equals(b.getStringOr("id",""))
                                        &&b.getIntOr("x",999)==marker.getX()&&b.getIntOr("y",999)==marker.getY()
                                        &&b.getIntOr("z",999)==marker.getZ()){
                                    for(var slot:b.getListOrEmpty("Items")){
                                        var item=(CompoundTag)slot;
                                        if("minecraft:diamond".equals(item.getStringOr("id",""))&&item.getIntOr("count",0)==5)chest=true;
                                    }
                                }
                            }
                        }
                        var player=NbtIo.read(new DataInputStream(new ByteArrayInputStream(frame.player().inventory())),NbtAccounter.create(4L<<20));
                        boolean observer=false;
                        for(var row:player.getListOrEmpty("Inventory")){
                            var item=(CompoundTag)row;
                            if("minecraft:observer".equals(item.getStringOr("id",""))&&item.getIntOr("count",0)==3)observer=true;
                        }
                        var state=player.getCompoundOrEmpty(NativePlayerData.STATE);
                        boolean ender=state.getListOrEmpty("EnderItems").stream().map(row->(CompoundTag)row)
                                .anyMatch(item->"minecraft:lapis_lazuli".equals(item.getStringOr("id",""))&&item.getIntOr("count",0)==17);
                        boolean effect=state.getListOrEmpty("Effects").stream().map(row->(CompoundTag)row)
                                .anyMatch(item->"minecraft:night_vision".equals(item.getStringOr("id","")));
                        run.check("native-command-player-state",state.getIntOr("XpLevel",-1)==7&&ender&&effect
                                        &&state.getFloatOr("Health",0)>0,
                                "actual sandbox command XP7, night vision and ender lapis captured in native tagged frame");
                        run.check("native-command-world-context",frame.context()!=null&&frame.context().gameTime()==nativeTime,
                                "actual paused embedded world supplied an explicit V2 native context");
                        run.check("native-command-archive",frame.positions().size()==9&&frame.player().gameTime()==nativeTime&&chest&&observer,
                                "actual 9 chunks, native GT="+frame.player().gameTime()+", chest="+chest+", observer inventory="+observer+", profile="+profile);
                        var session=SandboxSession.current();
                        run.check("native-command-client-only-routing",session.mappedRealCommands()==mappedBefore
                                        &&session.filteredAdminCommands()==filteredBefore,
                                "reserved invalid/export commands never enter the real-network mapping even with sync enabled");
                        OlelandConfig.setSyncServerCommands(priorSync);
                        SandboxManager.requestReturn();go(Part.LEAVE);
                    }catch(IOException partial){
                        if(ticks>200)run.check("native-command-archive",false,partial.toString());
                    }
                }else if(ticks>200)run.check("native-command-archive",false,"actual /oleland independent export produced no archive");
            }
            case LEAVE -> {
                if(SandboxManager.state()==SandboxManager.State.IDLE&&SandboxSession.current()==null){
                    run.check("native-export-original-unchanged",mc.level.getBlockState(marker).is(Blocks.AIR)&&mc.level.getBlockState(marker.east()).is(Blocks.AIR),"original block "+mc.level.getBlockState(marker));
                    return null;
                }else if(ticks>200)run.check("native-export-return",false,"could not leave native source");
            }
        }
        return this;
    }
}
