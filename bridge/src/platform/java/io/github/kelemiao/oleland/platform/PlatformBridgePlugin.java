package io.github.kelemiao.oleland.platform;

import io.github.kelemiao.oleland.kernel.execution.PlatformWire;
import io.github.kelemiao.oleland.kernel.execution.SignalTrace;
import io.github.kelemiao.oleland.kernel.execution.TickCommand;
import io.github.kelemiao.oleland.kernel.execution.StaticTerrainDigest;
import io.github.kelemiao.oleland.kernel.execution.StaticTerrainPlan;
import io.github.kelemiao.oleland.kernel.execution.PaperActivePlan;
import io.github.kelemiao.oleland.kernel.execution.WorldContext;
import org.bukkit.Chunk;
import org.bukkit.block.Container;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import java.io.IOException;
import java.util.ArrayList;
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
    private boolean terrainMode,landingMode,activeMode;
    private boolean backpackMode,gameplayMode;
    private volatile NativePlayerAdmission backpack;
    private PaperActiveAccess activeAccess;
    private int activeX,activeZ;
    private volatile boolean activePrepared,activeConfirmed;
    private volatile boolean terrainConfirmed;
    private volatile org.bukkit.Location confirmedLanding;
    private PlatformWire.Kind kind;
    private record ClockTask(TickCommand command, CompletableFuture<PlatformWire.Clock> result) {}
    private final ArrayBlockingQueue<ClockTask> clockTasks = new ArrayBlockingQueue<>(32);

    @Override public void onEnable() {
        ticket=System.getenv(PlatformWire.ENV);
        if(ticket==null) return;
        if(!"1.21.11".equals(getServer().getMinecraftVersion()) || !"127.0.0.1".equals(getServer().getIp()))
            throw new IllegalStateException("Expected Oleland 1.21.11 loopback server");
        String brand=getServer().getName();
        boolean regions=isFolia();
        kind=switch(brand){
            case "Paper" -> {if(regions)throw new IllegalStateException("Paper brand with Folia region scheduler");yield PlatformWire.Kind.PAPER;}
            case "Folia" -> {if(!regions)throw new IllegalStateException("Folia brand without region scheduler");yield PlatformWire.Kind.FOLIA;}
            case "Purpur" -> {if(regions)throw new IllegalStateException("Purpur brand with unknown region scheduler");yield PlatformWire.Kind.PURPUR;}
            default -> throw new IllegalStateException("Unsupported native platform brand: "+brand);
        };
        if(kind==PlatformWire.Kind.PURPUR)try{
            var code=getServer().getClass().getProtectionDomain().getCodeSource();
            if(code==null)throw new IOException("Missing native Purpur class origin");
            var runtime=java.nio.file.Path.of(code.getLocation().toURI());
            io.github.kelemiao.oleland.kernel.execution.PurpurRelease.verify(runtime,
                    io.github.kelemiao.oleland.kernel.execution.PurpurRelease.RUNTIME_SHA);
            try(var jar=new java.util.jar.JarFile(runtime.toFile())){
                var nativeManifest=jar.getManifest().getMainAttributes();
                if(!"Purpur".equals(nativeManifest.getValue("Brand-Name"))
                        ||nativeManifest.getValue("Build-Number")!=null&&!"2568".equals(nativeManifest.getValue("Build-Number")))
                    throw new IOException("Native Purpur brand/build manifest mismatch");
                getLogger().info("OLELAND native Purpur brand="+nativeManifest.getValue("Brand-Name")+" build="+nativeManifest.getValue("Build-Number")
                        +" implementation="+nativeManifest.getValue("Implementation-Version")+" classOriginSHA256="+io.github.kelemiao.oleland.kernel.execution.PurpurRelease.RUNTIME_SHA);
            }
            var telemetry=getDataFolder().toPath().getParent().resolve("bStats/config.yml");
            if(!java.nio.file.Files.isRegularFile(telemetry,java.nio.file.LinkOption.NOFOLLOW_LINKS)||java.nio.file.Files.size(telemetry)>4096)
                throw new IOException("Missing actual disabled telemetry configuration");
            var settings=org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(telemetry.toFile());
            if(!settings.isBoolean("enabled")||settings.getBoolean("enabled"))
                throw new IOException("Actual Purpur telemetry was not disabled");
            getLogger().info("OLELAND actual Purpur bStats disabled");
        }catch(Exception invalid){throw new IllegalStateException("Unreviewed native Purpur runtime",invalid);}
        activeMode=ticket.endsWith(":paperphase4");
        if(activeMode){
            if(kind!=PlatformWire.Kind.PAPER)throw new IllegalStateException("Native active phase is Paper-only");
            try{
                activeAccess=(PaperActiveAccess)Class.forName("io.github.kelemiao.oleland.platform.PaperActiveNativeBridge").getConstructor().newInstance();
            }catch(ReflectiveOperationException unavailable){throw new IllegalStateException("Exact reviewed native Paper adapter not installed",unavailable);}
        }
        gameplayMode=ticket.endsWith(":gameplay6");
        backpackMode=gameplayMode||ticket.endsWith(":backpack5");
        landingMode=backpackMode||ticket.endsWith(":terrain3");
        terrainMode=landingMode||ticket.endsWith(":terrain2");
        getServer().getPluginManager().registerEvents(this,this);
    }

    private boolean isFolia() {
        try { Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, getClass().getClassLoader()); return true; }
        catch(ClassNotFoundException missing) { return false; }
    }

    @EventHandler public void loaded(ServerLoadEvent event) {
        if(activeMode){
            getServer().getServerTickManager().stopStepping();
            getServer().getServerTickManager().setFrozen(true);
            getLogger().info("OLELAND active Paper native clock frozen at load boundary");
        }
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
                if(!stopping){ if(activeMode&&!activeConfirmed)getLogger().log(java.util.logging.Level.WARNING,"Native active Paper proof failed",closed); else if(terrainMode&&!terrainConfirmed)getLogger().log(java.util.logging.Level.WARNING,"Static terrain native proof failed",closed); else getLogger().warning("Oleland platform controller disconnected"); }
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
        if(!kind.singleClock()) throw new UnsupportedOperationException("Folia has no global simulation clock");
        if(activeMode&&(!activeConfirmed||(command!=null&&command.kind()!=TickCommand.Kind.PAUSE
                &&(command.kind()!=TickCommand.Kind.STEP||command.value()>100))))
            throw new UnsupportedOperationException("Active phase only supports bounded frozen stepping");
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
        if(!kind.singleClock() || stopping) return;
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
        if(kind.singleClock()) return global(()->readOwned(world,point));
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

    @EventHandler public void beforeLogin(AsyncPlayerPreLoginEvent event){
        if(activeMode){event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,net.kyori.adventure.text.Component.text("Bounded active Paper diagnostic has no player migration"));return;}
        if(backpackMode&&(backpack==null||!backpack.allowed(event.getUniqueId()))){
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,net.kyori.adventure.text.Component.text("No pending transfer for this identity"));return;
        }
        if(terrainMode&&!terrainConfirmed)
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,net.kyori.adventure.text.Component.text("Static terrain is not verified"));
    }

    private <T>T nativeGlobal(Callable<T> task)throws Exception{
        return global(()->{try{return task.call();}catch(Exception failed){throw new CompletionException(failed);}});
    }
    @Override public PaperActivePlan.Reading prepareActive(int x,int z,WorldContext context,java.util.List<PaperActivePlan.Event> events)throws Exception{
        if(!activeMode||activePrepared||activeConfirmed||stopping||activeAccess==null)throw new IOException("Active Paper not available");
        var world=global(()->getServer().getWorld("world"));
        if(world==null)throw new IOException("Missing disposable Paper world");
        nativeGlobal(()->{activeAccess.restoreBeforeLoad(world,x,z,context);return true;});
        var result=new CompletableFuture<Boolean>();
        global(()->{
            world.getChunkAtAsync(x,z,false,true).whenComplete((chunk,failure)->{
                if(failure!=null){result.completeExceptionally(failure);return;}
                if(chunk==null||chunk.getX()!=x||chunk.getZ()!=z){result.completeExceptionally(new IOException("Archived native chunk could not load without generation"));return;}
                Runnable pin=()->{
                    if(result.isDone()||stopping)return;
                    try{
                        if(!getServer().isOwnedByCurrentRegion(world,x,z))throw new IOException("Native Paper owner unavailable");
                        chunk.addPluginChunkTicket(this);world.setChunkForceLoaded(x,z,true);
                        result.complete(true);
                    }catch(Throwable bad){result.completeExceptionally(bad);}
                };
                if(getServer().isOwnedByCurrentRegion(world,x,z))pin.run();
                else getServer().getGlobalRegionScheduler().execute(this,pin);
            });return true;
        });
        try{if(!result.get(30,TimeUnit.SECONDS))throw new IOException("Native archived chunk not pinned");}
        catch(TimeoutException timeout){result.cancel(false);throw timeout;}
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        while(!nativeGlobal(()->activeAccess.ticking(world,x,z))){
            if(System.nanoTime()>until)throw new IOException("Actual Paper archived chunk not ticking");
            Thread.sleep(25);
        }
        var actual=nativeGlobal(()->activeAccess.restoreEvents(world,x,z,events));
        activeX=x;activeZ=z;activePrepared=true;return actual;
    }
    @Override public boolean confirmActive(){
        if(!activeMode||!activePrepared||activeConfirmed||stopping)return false;
        activeConfirmed=true;getLogger().info("OLELAND exact native frozen Paper active proof accepted; no player login");return true;
    }
    @Override public PaperActivePlan.Reading readActive()throws Exception{
        if(!activeMode||!activeConfirmed||stopping)throw new IOException("No verified active phase");
        return nativeGlobal(()->activeAccess.read(getServer().getWorld("world"),activeX,activeZ));
    }

    @Override public boolean configureLanding(StaticTerrainPlan.Landing landing)throws Exception{
        if(!terrainMode||!landingMode||terrainConfirmed||stopping)return false;
        World world=global(()->getServer().getWorld("world"));
        if(world==null)return false;
        int cx=landing.x()>>4,cz=landing.z()>>4;
        if(!global(()->world.isChunkLoaded(cx,cz)))return false;
        var verified=new CompletableFuture<Boolean>();
        Runnable check=()->{
            if(verified.isDone()||stopping)return;
            try{
                if(!getServer().isOwnedByCurrentRegion(world,cx,cz)||!world.isChunkLoaded(cx,cz)){verified.complete(false);return;}
                var snapshot=world.getChunkAt(cx,cz).getChunkSnapshot(false,false,false);
                int lx=landing.x()&15,lz=landing.z()&15,y=landing.y();
                for(int z=lz-1;z<=lz+1;z++)for(int x=lx-1;x<=lx+1;x++){
                    if(!StaticTerrainDigest.landingFloor(snapshot.getBlockType(x,y-1,z).getKey().toString())){verified.complete(false);return;}
                    for(int h=y;h<world.getMaxHeight();h++)
                        if(!StaticTerrainDigest.landingAir(snapshot.getBlockType(x,h,z).getKey().toString())){verified.complete(false);return;}
                }
                verified.complete(true);
            }catch(Throwable failure){verified.completeExceptionally(failure);}
        };
        if(kind.singleClock())getServer().getGlobalRegionScheduler().execute(this,check);
        else getServer().getRegionScheduler().run(this,world,cx,cz,scheduled->check.run());
        if(!verified.get(10,TimeUnit.SECONDS))return false;
        return global(()->{
            if(!world.setGameRule(org.bukkit.GameRule.SPAWN_RADIUS,0)
                    ||!world.setSpawnLocation(landing.x(),landing.y(),landing.z(),0f))return false;
            var nativeSpawn=world.getSpawnLocation();
            boolean exact=nativeSpawn.getBlockX()==landing.x()&&nativeSpawn.getBlockY()==landing.y()&&nativeSpawn.getBlockZ()==landing.z()
                    &&Integer.valueOf(0).equals(world.getGameRuleValue(org.bukkit.GameRule.SPAWN_RADIUS));
            if(exact){
                confirmedLanding=new org.bukkit.Location(world,landing.x()+0.5,landing.y(),landing.z()+0.5,0f,0f);
                getLogger().info("OLELAND fresh native spawn confirmed "+landing+" radius=0; no player data imported");
            }
            return exact;
        });
    }

    // Native configuration-phase selection, not a cross-region or live player teleport.
    @EventHandler public void freshLanding(io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent event){
        var location=confirmedLanding;
        if(terrainMode&&landingMode&&terrainConfirmed&&!stopping&&location!=null&&event.isNewPlayer()){
            if(backpackMode){
                var admission=backpack;var id=event.getConnection().getProfile().getId();
                if(admission==null||!admission.allowed(id))return;
                admission.selected(id,event.isNewPlayer());
            }
            event.setSpawnLocation(location.clone());
            getLogger().info("OLELAND explicit fresh native login landing supplied");
        }
    }

    @Override public boolean configureBackpack(io.github.kelemiao.oleland.kernel.execution.PlatformBackpack pack)throws Exception{
        if(!backpackMode||gameplayMode||stopping||terrainConfirmed||confirmedLanding==null||backpack!=null)return false;
        backpack=nativeGlobal(()->new NativeBackpackAdmission(pack));return true;
    }
    @Override public boolean configureGameplay(io.github.kelemiao.oleland.kernel.execution.PlatformGameplay value)throws Exception{
        if(!gameplayMode||stopping||terrainConfirmed||confirmedLanding==null||backpack!=null)return false;
        backpack=nativeGlobal(()->(NativePlayerAdmission)Class.forName("io.github.kelemiao.oleland.platform.NativeGameplayAdmission")
                .getConstructor(io.github.kelemiao.oleland.kernel.execution.PlatformGameplay.class,World.class)
                .newInstance(value,confirmedLanding.getWorld()));
        return true;
    }
    @Override public io.github.kelemiao.oleland.kernel.execution.PlatformGameplay.Receipt gameplayReceipt(){
        var value=backpack;if(!gameplayMode||value==null)return new io.github.kelemiao.oleland.kernel.execution.PlatformGameplay.Receipt(
                io.github.kelemiao.oleland.kernel.execution.PlatformBackpack.State.FAILED,"");
        return value.gameplayReceipt();
    }
    @Override public io.github.kelemiao.oleland.kernel.execution.PlatformBackpack.State backpackState(){
        var value=backpack;return value==null?io.github.kelemiao.oleland.kernel.execution.PlatformBackpack.State.FAILED:value.state();
    }
    @EventHandler public void nativeBackpackLogin(org.bukkit.event.player.PlayerJoinEvent event){
        if(!backpackMode)return;
        var player=event.getPlayer();var admission=backpack;
        if(!terrainConfirmed||stopping||admission==null){player.kick(net.kyori.adventure.text.Component.text("Transfer not prepared"));return;}
        boolean owner=getServer().isOwnedByCurrentRegion(player);
        admission.join(player,confirmedLanding,owner);
        getLogger().info("OLELAND native "+(gameplayMode?"gameplay":"backpack")+" admission "+admission.state()+" entityOwner="+owner+(admission.reason().isEmpty()?"":" reason="+admission.reason()));
        if(gameplayMode&&admission.state()==io.github.kelemiao.oleland.kernel.execution.PlatformBackpack.State.FAILED)
            getServer().getGlobalRegionScheduler().execute(this,getServer()::shutdown);
    }

    @Override public boolean confirmTerrain() {
        if(!terrainMode||stopping||terrainConfirmed||(backpackMode&&backpack==null))return false;
        terrainConfirmed=true;
        getLogger().info(gameplayMode?"OLELAND verified static terrain and preflighted one profile gameplay; no global phase":backpackMode?"OLELAND verified static terrain and preflighted one profile backpack; no global phase":"OLELAND STATIC TERRAIN native verification accepted; no player or world phase imported");
        return true;
    }

    @Override public PlatformWire.TerrainReading terrain(int x,int z)throws Exception{
        if(!terrainMode||terrainConfirmed||stopping)throw new IOException("Static terrain capability not available");
        World world=global(()->getServer().getWorld("world"));
        if(world==null)throw new IOException("Missing disposable terrain world");
        // The false generate flag is essential: only an already present archived
        // chunk may be read. Never substitute freshly generated target terrain.
        var result=new CompletableFuture<PlatformWire.TerrainReading>();
        global(()->{
            world.getChunkAtAsync(x,z,false,true).whenComplete((chunk,loadError)->{
                if(loadError!=null){result.completeExceptionally(loadError);return;}
                if(chunk==null||chunk.getX()!=x||chunk.getZ()!=z){
                    result.completeExceptionally(new IOException("Archived native chunk could not be loaded without generation"));return;
                }
                Runnable proof=()->{
                    if(result.isDone()||stopping)return;
                    try{result.complete(ownedTerrain(world,chunk));}catch(Throwable failure){result.completeExceptionally(failure);}
                };
                // Native chunk futures can complete on their owning tick thread. Pin and
                // read within that callback rather than losing the temporary load ticket.
                if(getServer().isOwnedByCurrentRegion(world,x,z))proof.run();
                else if(kind.singleClock())getServer().getGlobalRegionScheduler().execute(this,proof);
                else getServer().getRegionScheduler().run(this,world,x,z,scheduled->proof.run());
            });
            return true;
        });
        try{return result.get(40,TimeUnit.SECONDS);}
        catch(TimeoutException timeout){result.cancel(false);throw timeout;}
    }
    private PlatformWire.TerrainReading ownedTerrain(World world,Chunk chunk)throws IOException{
        int cx=chunk.getX(),cz=chunk.getZ();
        if(!getServer().isOwnedByCurrentRegion(world,cx,cz)
                ||world.getMinHeight()!=StaticTerrainDigest.MIN_Y||world.getMaxHeight()!=StaticTerrainDigest.MAX_Y)
            throw new IOException("Terrain ownership or height mismatch: owned="+getServer().isOwnedByCurrentRegion(world,cx,cz)+" min="+world.getMinHeight()+" max="+world.getMaxHeight());
        // Keep only the bounded verified imported chunks resident for this disposable experiment.
        chunk.addPluginChunkTicket(this);
        if(!world.isChunkLoaded(cx,cz))throw new IOException("Archived chunk not retained by native ticket");
        var snapshot=chunk.getChunkSnapshot(false,true,false);
        var builder=new StaticTerrainDigest.Builder(cx,cz);
        for(int y=world.getMinHeight();y<world.getMaxHeight();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            builder.block(snapshot.getBlockData(x,y,z).getAsString(false));
        for(int y=world.getMinHeight();y<world.getMaxHeight();y+=4)for(int z=0;z<16;z+=4)for(int x=0;x<16;x+=4)
            builder.biome(snapshot.getBiome(x,y,z).getKey().toString());
        var containers=new ArrayList<StaticTerrainDigest.Container>();
        for(var tile:chunk.getTileEntities(true)){
            if(!(tile instanceof Container container)||container.isLocked()||container.customName()!=null
                    ||!container.getPersistentDataContainer().isEmpty()
                    ||(container instanceof org.bukkit.loot.Lootable loot&&loot.hasLootTable()))
                throw new IOException("Unsupported actual platform block entity");
            var inventory=container.getSnapshotInventory();
            if(inventory.getSize()!=27)throw new IOException("Unsupported target container size");
            var slots=new ArrayList<StaticTerrainDigest.Slot>();
            for(int i=0;i<inventory.getSize();i++){
                var item=inventory.getItem(i);if(item==null||item.getType().isAir()||item.getAmount()==0)continue;
                if(item.hasItemMeta()||item.getAmount()>item.getMaxStackSize())throw new IOException("Unsupported target item data");
                slots.add(new StaticTerrainDigest.Slot(i,item.getType().getKey().toString(),item.getAmount()));
            }
            containers.add(new StaticTerrainDigest.Container(tile.getX(),tile.getY(),tile.getZ(),tile.getType().getKey().toString(),slots));
        }
        return new PlatformWire.TerrainReading(cx,cz,world.getGameTime(),true,builder.finish(containers));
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
