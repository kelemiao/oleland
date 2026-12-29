package io.github.kelemiao.oleland.neoforge;

import io.github.kelemiao.oleland.kernel.execution.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.fml.ModList;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Server-only, opt-in NeoForge 21.11.48 native owned-thread adapter.
 * No network mod channels, no packets to an original server, no player NBT import.
 * The only admitted mode is a freshly staged native world, never an arbitrary modpack. */
@Mod(value="oleland_neoforge_bridge",dist=Dist.DEDICATED_SERVER)
public final class NeoForgeNativeBridge implements PlatformWire.Handler {
    private final String ticket=System.getenv(PlatformWire.ENV);
    private volatile MinecraftServer server;
    private volatile PlatformWire.Peer peer;
    private volatile boolean closing;
    private record ClockTask(TickCommand command,CompletableFuture<PlatformWire.Clock> reply){}
    private final ArrayBlockingQueue<ClockTask> clocks=new ArrayBlockingQueue<>(32);
    private static final System.Logger LOG=System.getLogger("OlelandNeoForgeBridge");

    public NeoForgeNativeBridge(){
        if(ticket==null)return;
        NeoForge.EVENT_BUS.addListener(this::started);
        NeoForge.EVENT_BUS.addListener(this::tickEnd);
        NeoForge.EVENT_BUS.addListener(this::stopping);
    }
    private void started(ServerStartedEvent event){
        var local=event.getServer();
        try{
            if(ticket.split(":",-1).length!=3||!(local instanceof DedicatedServer dedicated)||!"1.21.11".equals(SharedConstants.getCurrentVersion().name())
                    ||!"127.0.0.1".equals(local.getLocalIp())||!"world".equals(dedicated.getProperties().levelName))
                throw new IllegalStateException("Not an Oleland-owned dedicated 1.21.11 loopback world");
            var container=ModList.get().getModContainerById("neoforge").orElseThrow();
            if(!"21.11.48".equals(container.getModInfo().getVersion().toString())||!local.getServerModName().toLowerCase(java.util.Locale.ROOT).contains("neoforge"))
                throw new IllegalStateException("Unreviewed NeoForge loader version");
            var info=ModList.get().getModFileById("neoforge");
            if(info==null)throw new IllegalStateException("Missing actual NeoForge mod-file origin");
            var runtime=info.getFile().getFilePath();
            NeoForgeRelease.verify(runtime,NeoForgeRelease.UNIVERSAL_SHA);
            NeoForgeRelease.verifyServerClass(MinecraftServer.class);
            if(net.neoforged.fml.loading.FMLConfig.getBoolConfigValue(net.neoforged.fml.loading.FMLConfig.ConfigValue.VERSION_CHECK))
                throw new IllegalStateException("NeoForge global update check not disabled");
            LOG.log(System.Logger.Level.INFO,"OLELAND actual NeoForge version checker disabled; patched class SHA256="+NeoForgeRelease.SERVER_CLASS_SHA);
            LOG.log(System.Logger.Level.INFO,"OLELAND native NeoForge actual loaded mod=21.11.48 brand="+local.getServerModName()+" MC="+SharedConstants.getCurrentVersion().name()+" universalSHA256="+NeoForgeRelease.UNIVERSAL_SHA);
            server=local;
        }catch(Exception invalid){
            LOG.log(System.Logger.Level.ERROR,"Native NeoForge identity refused",invalid);local.halt(false);return;
        }
        Thread.ofVirtual().name("Oleland NeoForge platform peer").inheritInheritableThreadLocals(false).start(()->{
            try(var link=PlatformWire.connect(ticket,PlatformWire.Kind.NEOFORGE)){
                peer=link;
                LOG.log(System.Logger.Level.INFO,"OLELAND PLATFORM BRIDGE NEOFORGE authenticated");
                if(!closing)link.serve(this);
            }catch(Exception failed){
                if(!closing)LOG.log(System.Logger.Level.WARNING,"Oleland NeoForge controller closed",failed);
            }finally{
                peer=null;
                if(!closing)local.execute(()->local.halt(false));
            }
        });
    }
    private void stopping(ServerStoppingEvent event){
        if(event.getServer()!=server)return;
        closing=true;
        for(ClockTask task;(task=clocks.poll())!=null;)task.reply().completeExceptionally(new CancellationException("NeoForge owner retiring"));
        var active=peer;if(active!=null)try{active.close();}catch(java.io.IOException ignored){}
    }
    private void owner(MinecraftServer local){
        if(closing||local==null||local!=server||!local.isSameThread())
            throw new IllegalStateException("Missing actual NeoForge simulation owner");
    }
    private <T>T onOwner(Supplier<T> action)throws Exception{
        var local=server;if(closing||local==null)throw new CancellationException("NeoForge owner unavailable");
        var result=new CompletableFuture<T>();
        local.execute(()->{
            if(result.isDone()||closing)return;
            try{owner(local);result.complete(action.get());}catch(Throwable failure){result.completeExceptionally(failure);}
        });
        try{return result.get(5,TimeUnit.SECONDS);}catch(TimeoutException timeout){result.cancel(false);throw timeout;}
    }
    public boolean ready()throws Exception{return onOwner(()->server.overworld()!=null);}
    public PlatformWire.Clock clock(TickCommand command)throws Exception{
        var reply=new CompletableFuture<PlatformWire.Clock>();
        if(closing||!clocks.offer(new ClockTask(command,reply)))throw new RejectedExecutionException("NeoForge native clock busy or closing");
        try{return reply.get(5,TimeUnit.SECONDS);}catch(TimeoutException timeout){reply.cancel(false);throw timeout;}
    }
    private void tickEnd(ServerTickEvent.Post event){
        if(event.getServer()!=server||closing)return;
        owner(event.getServer());
        for(ClockTask task;(task=clocks.poll())!=null;){
            if(task.reply().isDone())continue;
            try{task.reply().complete(applyOnBoundary(event.getServer(),task.command()));}
            catch(Throwable failure){task.reply().completeExceptionally(failure);}
        }
    }
    private static PlatformWire.Clock applyOnBoundary(MinecraftServer server,TickCommand command){
        var manager=server.tickRateManager();boolean accepted=true;
        if(command!=null)switch(command.kind()){
            case PAUSE,RESUME->{manager.stopStepping();manager.setFrozen(command.kind()==TickCommand.Kind.PAUSE);}
            case STEP->{if(manager.isSteppingForward())accepted=false;else{manager.setFrozen(true);accepted=manager.stepGameIfPaused(command.value());}}
            case RATE->manager.setTickRate(command.value());
        }
        return new PlatformWire.Clock(accepted,server.overworld().getGameTime(),manager.isFrozen(),manager.isSteppingForward(),manager.tickrate());
    }
    public PlatformWire.Reading observe(SignalTrace.Point p)throws Exception{
        return onOwner(()->{
            var world=server.overworld();var pos=new BlockPos(p.x(),p.y(),p.z());
            var chunk=world.getChunkSource().getChunkNow(p.x()>>4,p.z()>>4);
            if(chunk==null||world.isOutsideBuildHeight(pos))return PlatformWire.Reading.unavailable(p,true);
            var state=chunk.getBlockState(pos);int power=-1;
            if(state.is(Blocks.REDSTONE_BLOCK))power=15;
            else if(state.is(Blocks.COMPARATOR)&&chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK) instanceof ComparatorBlockEntity cmp)power=cmp.getOutputSignal();
            else if(state.hasProperty(BlockStateProperties.POWER))power=state.getValue(BlockStateProperties.POWER);
            else if(state.hasProperty(BlockStateProperties.POWERED))power=state.getValue(BlockStateProperties.POWERED)?15:0;
            else if(state.hasProperty(BlockStateProperties.EXTENDED))power=state.getValue(BlockStateProperties.EXTENDED)?15:0;
            else if(state.hasProperty(BlockStateProperties.LIT))power=state.getValue(BlockStateProperties.LIT)?15:0;
            else if(state.hasProperty(BlockStateProperties.ENABLED))power=state.getValue(BlockStateProperties.ENABLED)?0:15;
            return new PlatformWire.Reading(p,world.getGameTime(),new SignalTrace.Sample(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),power),true);
        });
    }
}
