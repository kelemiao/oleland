package io.github.kelemiao.oleland.platform;

import io.github.kelemiao.oleland.kernel.execution.PlatformWire;
import io.github.kelemiao.oleland.kernel.execution.SignalTrace;
import io.github.kelemiao.oleland.kernel.execution.TickCommand;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.Hopper;
import org.bukkit.block.data.type.Piston;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.concurrent.*;
import java.util.function.Supplier;

/** Active only for an authenticated Oleland-owned disposable loopback process. */
public final class PlatformBridgePlugin extends JavaPlugin implements Listener, PlatformWire.Handler {
    private volatile PlatformWire.Peer peer;
    private volatile boolean stopping;
    private String ticket;
    private PlatformWire.Kind kind;
    private record ClockTask(TickCommand command, CompletableFuture<PlatformWire.Clock> result) {}
    private final ArrayBlockingQueue<ClockTask> clockTasks = new ArrayBlockingQueue<>(32);

    @Override public void onEnable() {
        ticket=System.getenv(PlatformWire.ENV);
        if(ticket==null) return;
        if(!"1.21.11".equals(getServer().getMinecraftVersion()) || !"127.0.0.1".equals(getServer().getIp()))
            throw new IllegalStateException("Expected Oleland 1.21.11 loopback server");
        kind=isFolia()?PlatformWire.Kind.FOLIA:PlatformWire.Kind.PAPER;
        getServer().getPluginManager().registerEvents(this,this);
    }

    private boolean isFolia() {
        try { Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, getClass().getClassLoader()); return true; }
        catch(ClassNotFoundException missing) { return false; }
    }

    @EventHandler public void loaded(ServerLoadEvent event) {
        if(ticket==null || event.getType()!=ServerLoadEvent.LoadType.STARTUP) return;
        if(getServer().getWorld("world")==null) throw new IllegalStateException("Disposable world unavailable");
        var launchTicket=ticket;
        ticket=null;
        Thread.ofVirtual().name("Oleland platform peer").inheritInheritableThreadLocals(false).start(()->{
            try(var link=PlatformWire.connect(launchTicket,kind)) {
                peer=link;
                getLogger().info("OLELAND PLATFORM BRIDGE "+kind+" authenticated");
                if(!stopping) link.serve(this);
            } catch(Exception closed) {
                if(!stopping) getLogger().warning("Oleland platform controller disconnected");
            } finally {
                peer=null;
                if(!stopping && isEnabled()) {
                    try { getServer().getGlobalRegionScheduler().execute(this, getServer()::shutdown); }
                    catch(RuntimeException alreadyStopping) { /* Vanilla shutdown owns remaining tasks. */ }
                }
            }
        });
    }

    @Override public void onDisable() {
        stopping=true;
        for(ClockTask task; (task=clockTasks.poll())!=null;)
            task.result().completeExceptionally(new CancellationException("Platform bridge closed"));
        var active=peer;
        if(active!=null) try { active.close(); } catch(java.io.IOException ignored) {}
    }

    private <T> T global(Supplier<T> task) throws Exception {
        if(stopping) throw new CancellationException("Platform bridge closing");
        var value=new CompletableFuture<T>();
        getServer().getGlobalRegionScheduler().execute(this,()->{
            if(value.isDone() || stopping) return;
            try { value.complete(task.get()); }
            catch(Throwable failure) { value.completeExceptionally(failure); }
        });
        try { return value.get(5,TimeUnit.SECONDS); }
        catch(TimeoutException timeout) { value.cancel(false); throw timeout; }
    }

    @Override public boolean ready() throws Exception {
        return global(()->!stopping && getServer().getWorld("world")!=null);
    }

    @Override public PlatformWire.Clock clock(TickCommand command) throws Exception {
        if(kind!=PlatformWire.Kind.PAPER) throw new UnsupportedOperationException("Folia has no global simulation clock");
        var result=new CompletableFuture<PlatformWire.Clock>();
        if(stopping || !clockTasks.offer(new ClockTask(command,result)))
            throw new RejectedExecutionException("Paper clock busy or closing");
        try {return result.get(5,TimeUnit.SECONDS);}
        catch(TimeoutException timeout){result.cancel(false);throw timeout;}
    }

    /** The global scheduler may run before the world tick already in flight.
     * Confirm a tick-rate change after the native tick boundary instead of predicting it.
     */
    @EventHandler public void clockBoundary(ServerTickEndEvent event) {
        if(kind!=PlatformWire.Kind.PAPER || stopping) return;
        for(ClockTask task; (task=clockTasks.poll())!=null;) {
            if(task.result().isDone())continue;
            try{task.result().complete(onClockBoundary(task.command()));}
            catch(Throwable failure){task.result().completeExceptionally(failure);}
        }
    }

    private PlatformWire.Clock onClockBoundary(TickCommand command) {
            var manager=getServer().getServerTickManager();
            boolean accepted=true;
            if(command!=null) switch(command.kind()) {
                case PAUSE, RESUME -> { manager.stopStepping(); manager.setFrozen(command.kind()==TickCommand.Kind.PAUSE); }
                case STEP -> {
                    if(manager.isStepping()) accepted=false;
                    else { manager.setFrozen(true); accepted=manager.stepGameIfFrozen(command.value()); }
                }
                case RATE -> manager.setTickRate(command.value());
            }
            return new PlatformWire.Clock(accepted,getServer().getWorld("world").getGameTime(),
                    manager.isFrozen(),manager.isStepping(),manager.getTickRate());
    }

    @Override public PlatformWire.Reading observe(SignalTrace.Point point) throws Exception {
        World world=global(()->getServer().getWorld("world"));
        if(world==null) return PlatformWire.Reading.unavailable(point,false);
        if(kind==PlatformWire.Kind.PAPER) return global(()->readOwned(world,point));
        int cx=point.x()>>4,cz=point.z()>>4;
        // CraftWorld.isChunkLoaded is a no-load check. Recheck ownership and residency
        // on the receiving region before touching any block; never await from a region thread.
        if(!global(()->world.isChunkLoaded(cx,cz))) return PlatformWire.Reading.unavailable(point,false);
        if(stopping) return PlatformWire.Reading.unavailable(point,false);
        var result=new CompletableFuture<PlatformWire.Reading>();
        var task=getServer().getRegionScheduler().run(this,world,cx,cz,scheduled->{
            if(result.isDone() || stopping) return;
            try { result.complete(readOwned(world,point)); }
            catch(Throwable failure) { result.completeExceptionally(failure); }
        });
        try { return result.get(5,TimeUnit.SECONDS); }
        catch(TimeoutException retiredRegion) {
            result.cancel(false);task.cancel();
            return PlatformWire.Reading.unavailable(point,false);
        }
    }

    private PlatformWire.Reading readOwned(World world,SignalTrace.Point p) {
        boolean owned=getServer().isOwnedByCurrentRegion(world,p.x()>>4,p.z()>>4);
        if(!owned) return PlatformWire.Reading.unavailable(p,false);
        if(p.y()<world.getMinHeight() || p.y()>=world.getMaxHeight() || !world.isChunkLoaded(p.x()>>4,p.z()>>4))
            return PlatformWire.Reading.unavailable(p,true);
        var block=world.getBlockAt(p.x(),p.y(),p.z());
        var data=block.getBlockData();
        var type=block.getType();
        int power=-1;
        // Comparator output is not exposed by its Bukkit BlockData. Do not invent it
        // from a mere powered flag, and do not query neighbouring unloaded chunks.
        if(type==Material.REDSTONE_BLOCK) power=15;
        else if(type==Material.COMPARATOR) power=-1;
        else if(data instanceof AnaloguePowerable analog) power=analog.getPower();
        else if(data instanceof Powerable binary) power=binary.isPowered()?15:0;
        else if(data instanceof Lightable light) power=light.isLit()?15:0;
        else if(data instanceof Piston piston) power=piston.isExtended()?15:0;
        else if(data instanceof Hopper hopper) power=hopper.isEnabled()?0:15;
        var sample=new SignalTrace.Sample(type.getKey().toString(),power);
        // This is the world's reported time at one owned location, not an atomic
        // timestamp shared with another Folia region or a global stepping guarantee.
        return new PlatformWire.Reading(p,world.getGameTime(),sample,true);
    }
}
