package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.ui.PreservedForkScreen;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import java.net.InetSocketAddress;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.game.*;

/** One source-owned fork. Two actual game clients: the unshared integrated source keeps
 * its own wire and pause screen; the target uses an independent vanilla login. No
 * launcher/credentials, fake player, world copy, reconnect or source write-back. */
public final class PreservedFabricFork {
    private static final long START=TimeUnit.MINUTES.toNanos(3), JOIN=TimeUnit.MINUTES.toNanos(5),
            IO=TimeUnit.SECONDS.toNanos(30);
    private static volatile PreservedFabricFork active;
    private enum Phase { CAPTURE, PREPARE, START, JOIN, VERIFY, RESUME, ACTIVE, STOP }
    private final IntegratedServer server;
    private final ClientPacketListener source;
    private final Connection wire;
    private final ClientLevel level;
    private final UUID profile;
    private final String profileName;
    private final int radius;
    private final boolean saved;
    private volatile boolean aborting;
    private CompletableFuture<NativeSavedWorld.Barrier> barrier;
    private CompletableFuture<Boolean> held;
    private CompletableFuture<NativeSavedWorld.Capture> coldCapture;
    private NativeSavedWorld.Capture cold;
    private CompletableFuture<Void> cleaning,releaseWorld,releaseStage;
    private volatile ServerInstallation.Stage savedStage;
    private boolean keepSaved,discardRequested;
    private NativeSavedReturn.Ticket visit;
    private CompletableFuture<NativeSavedReturn.Ticket> departure;
    private ConfirmScreen visitPrompt;
    private ClientPacketListener targetWire;
    private boolean anotherWorld;
    private record Reviewed(ServerInstallation install,String sha){}
    private CompletableFuture<Reviewed> review;
    private final Path game,dir;
    private final PreservedForkScreen guard;
    private final ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor();
    private CompletableFuture<FrozenSession> capture;
    private CompletableFuture<Prepared> preparation;
    private BackendRun<FabricProcessBackend.Link> run;
    private FabricProcessBackend.Link host;
    private Prepared prepared;
    private FrozenSession frame;
    private CompletableFuture<PlayerSnapshot.Observation> observed;
    private CompletableFuture<Optional<FrozenSession>> verified;
    private CompletableFuture<ClockBridge.State> resumed;
    private Phase phase=Phase.CAPTURE;
    private long deadline=System.nanoTime()+START,poll,readDeadline;
    private String reason="";
    private record Prepared(FabricProcessBackend backend,int port,ServerInstallation.Stage stage){}
    private PreservedFabricFork(Minecraft mc,int radius,boolean saved){
        this.radius=radius;this.saved=saved;
        server=mc.getSingleplayerServer();source=mc.getConnection();wire=source.getConnection();level=mc.level;
        profile=mc.player.getUUID();profileName=mc.getUser().getName();game=mc.gameDirectory.toPath();dir=IndependentExperiment.directory(mc);
        guard=new PreservedForkScreen();
    }
    public static boolean busy(){return active!=null;}
    public static boolean canVisit(){
        var f=active;var mc=Minecraft.getInstance();
        return f!=null&&f.phase==Phase.JOIN&&f.visit==null&&f.visitPrompt==null&&f.departure==null&&f.sameSource(mc)
                &&mc.screen==f.guard&&!address().isEmpty();
    }
    /** Explicit alternative to preserving the original window. Vanilla closes/saves the
     * source and performs its own normal target login. Never exports launcher credentials. */
    public static int askHere(){
        var mc=Minecraft.getInstance();var f=active;if(!canVisit())return 0;
        f.visitPrompt=new ConfirmScreen(yes->{
            if(active!=f||mc.screen!=f.visitPrompt)return;
            f.visitPrompt=null;mc.setScreen(f.guard);
            if(!yes||!canVisit())return;
            f.departure=f.server.submit(()->{
                try{return NativeSavedReturn.capture(f.server,f.game,f.profile);}
                catch(IOException e){throw new CompletionException(e);}
            });
        },Component.translatable("oleland.here.title"),Component.translatable("oleland.here.body"));
        mc.setScreen(f.visitPrompt);return 1;
    }
    private void leaveSource(Minecraft mc)throws IOException{
        if(phase!=Phase.JOIN||!sameSource(mc)||mc.screen!=guard||!host.readyForLogin()||run.isRetired())
            throw new IOException("独立端或源身份已变化，拒绝切换");
        visit=departure.join();departure=null;NativeSavedReturn.remember(visit);
        mc.disconnectFromWorld(Component.translatable("oleland.here.title"));
        var addr="127.0.0.1:"+prepared.port();
        ConnectScreen.startConnecting(new TitleScreen(),mc,ServerAddress.parseString(addr),
                new ServerData("Oleland Independent Fabric",addr,ServerData.Type.OTHER),false,null);
    }
    private boolean atTarget(Minecraft mc){
        var c=mc.getConnection();
        if(c==null||c==source||mc.getSingleplayerServer()!=null||mc.level==null||mc.player==null
                ||!profile.equals(mc.player.getUUID())||!profile.equals(mc.getUser().getProfileId())||!c.getConnection().isConnected())return false;
        var a=c.getConnection().getRemoteAddress();return a instanceof InetSocketAddress ip&&ip.getAddress()!=null
                &&ip.getAddress().isLoopbackAddress()&&ip.getPort()==prepared.port();
    }
    private void watchVisit(Minecraft mc)throws IOException{
        if(!profile.equals(mc.getUser().getProfileId())){anotherWorld=true;throw new IOException("当前身份已变化");}
        var current=mc.getConnection();
        if(atTarget(mc)){
            if(targetWire==null)targetWire=current;
            if(targetWire!=current){anotherWorld=true;throw new IOException("目标连接已被替换");}
        }else if(current!=null&&current==targetWire&&!current.getConnection().isConnected()){
            throw new IOException("本窗目标连接已关闭");
        }else if(current!=null||mc.getSingleplayerServer()!=null){
            anotherWorld=true;throw new IOException("现有连接不属于本次实验");
        }else if(targetWire!=null||mc.screen instanceof TitleScreen||mc.screen instanceof DisconnectedScreen)
            throw new IOException("已离开目标或原版登录取消");
    }
    public static String status(){var f=active;return f==null?"IDLE":f.phase.name();}
    public static String address(){
        var f=active;
        return f!=null&&f.phase==Phase.JOIN&&f.host!=null&&f.host.readyForLogin()?"127.0.0.1:"+f.prepared.port():"";
    }
    private static boolean eligible(Minecraft mc){
        var server=mc.getSingleplayerServer();var cp=mc.getConnection();
        return server!=null&&!server.isPublished()&&!server.isShutdown()&&mc.level!=null&&mc.player!=null
                &&cp!=null&&cp.getConnection().isMemoryConnection()&&cp.getConnection().isConnected()
                &&mc.player.getUUID().equals(mc.getUser().getProfileId())
                &&!IndependentExperiment.busy()&&!SandboxManager.isActive()&&SandboxSession.current()==null;
    }
    private boolean sameSource(Minecraft mc){
        return mc.getSingleplayerServer()==server&&mc.level==level&&mc.getConnection()==source&&mc.player!=null
                &&mc.player.getUUID().equals(profile)&&mc.getUser().getProfileId().equals(profile)
                &&wire.isConnected()&&!server.isPublished()&&!server.isShutdown();
    }
    public static int open(int radius){return open(radius,false);}
    public static int openSaved(){return open(1,true);}
    private static int open(int radius,boolean saved){
        var mc=Minecraft.getInstance();
        if(radius<1||radius>3||!eligible(mc)){IndependentExperiment.message("仅支持未共享、当前身份一致的单人世界；不能与其他实验并用。");return 0;}
        var original=mc.getConnection();var level=mc.level;var server=mc.getSingleplayerServer();var back=mc.screen;
        mc.setScreen(new ConfirmScreen(accept->{
            boolean same=mc.getConnection()==original&&mc.level==level&&mc.getSingleplayerServer()==server;
            if(!same)return;
            mc.setScreen(back);
            if(!accept||!eligible(mc))return;
            var f=new PreservedFabricFork(mc,radius,saved);active=f;
            try{
                SandboxSession.giveUpTheReadyOne();
                mc.setScreen(f.guard);

            }catch(RuntimeException failure){f.stop(failure.toString());}
        },Component.translatable("oleland.fork.title"),
                saved?Component.translatable("oleland.fork.saved_confirm"):Component.translatable("oleland.fork.confirm",(radius*2+1)*(radius*2+1))));
        return 1;
    }
    /** Guard only the exact source wire, from confirmation through actual child retirement.
     * Keep native protocol liveness flowing; no moves, inventory, commands, mod actions etc. */
    public static boolean blocks(Connection connection,Packet<?> packet){
        var f=active;
        if(f==null||f.wire!=connection||SandboxSession.physicalListener(connection)!=f.source)return false;
        return !(packet instanceof ServerboundKeepAlivePacket||packet instanceof ServerboundPongPacket
                ||packet instanceof ServerboundClientTickEndPacket||packet instanceof ServerboundChatAckPacket
                ||packet instanceof ServerboundChunkBatchReceivedPacket||packet instanceof ServerboundAcceptTeleportationPacket
                ||packet instanceof ServerboundResourcePackPacket);
    }
    private Prepared prepare(FrozenSession snapshot){
        try{
            var kind=ServerInstallation.Kind.FABRIC;
            var cfg=IndependentExperiment.reviewedConfig(dir,kind);
            var install=IndependentExperiment.reviewedInstallation(kind,game,cfg);
            var stage=install.stageFabricFork(dir.resolve("runs"),cfg.getProperty("sha256"),profile,profileName);
            var backend=FabricProcessBackend.sessionInstrumented(stage,
                    line->OlelandClient.LOGGER.debug("Preserved independent: {}",line),profile,snapshot);
            return new Prepared(backend,stage.port(),stage);
        }catch(Exception e){throw new CompletionException(e);}
    }
    private Prepared prepareSaved(NativeSavedWorld.Capture c){
        try{
            var proof=NativeSavedWorld.verify(c);
            var approved=review.join();
            var stage=approved.install().stageSavedFabricFork(SavedWorldImage.checkedDirectory(dir.resolve("runs")),approved.sha(),c.image(),profileName);
            savedStage=stage;
            var backend=FabricProcessBackend.savedWorldProfile(stage,line->OlelandClient.LOGGER.debug("Saved fork: {}",line),profile);
            OlelandClient.LOGGER.info("Verified saved Fabric fork: files={}, terrain={}, entity records={}, poi={}, native regions={}",
                    c.image().entries().size(),proof.terrain(),proof.entities(),proof.poi(),proof.regions());
            return new Prepared(backend,stage.port(),stage);
        }catch(Exception e){throw new CompletionException(e);}
        finally{discard(c);}
    }
    private static void discard(NativeSavedWorld.Capture c){
        if(c==null)return;
        try{c.image().discard();}catch(IOException e){OlelandClient.LOGGER.warn("Cannot remove temporary saved-world image",e);}
    }
    private static boolean samePlayer(Minecraft mc,PlayerSnapshot p,PlayerSnapshot actual)throws IOException{
        if(!p.id().equals(actual.id())||p.gameTime()!=actual.gameTime()||p.selected()!=actual.selected()
                ||p.x()!=actual.x()||p.y()!=actual.y()||p.z()!=actual.z()||p.yaw()!=actual.yaw()||p.pitch()!=actual.pitch())return false;
        var expected=io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.decode(p.inventory(),mc.level.registryAccess());
        var tag=net.minecraft.nbt.NbtIo.read(new java.io.DataInputStream(new java.io.ByteArrayInputStream(actual.inventory())),net.minecraft.nbt.NbtAccounter.create(4L<<20));
        return io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.matches(expected,tag);
    }
    public static void tick(Minecraft mc){
        NativeSavedReturn.tick(mc);
        var f=active;if(f==null)return;
        try{f.advance(mc);}
        catch(Exception failure){Throwable e=failure;while(e instanceof CompletionException&&e.getCause()!=null)e=e.getCause();f.stop(e.toString());}
    }
    private void advance(Minecraft mc)throws IOException{
        if(phase!=Phase.STOP){
            if(visit==null){
                if(!sameSource(mc)||(mc.screen!=guard&&(visitPrompt==null||mc.screen!=visitPrompt)))
                    throw new IOException("原世界、连接或暂停界面已变化");
                if(departure!=null){
                    if(System.nanoTime()-deadline>=0||run.isRetired())throw new IOException("等待离开前独立端已过期");
                    if(departure.isDone())leaveSource(mc);return;
                }
            }else watchVisit(mc);
            if(phase!=Phase.ACTIVE&&System.nanoTime()-deadline>=0)throw new IOException("等待超时: "+phase);
            if(run!=null&&run.isRetired())throw new IOException("独立进程已退出");
        }
        switch(phase){
            case CAPTURE -> {
                if(saved){
                    if(review==null){
                        review=CompletableFuture.supplyAsync(()->{
                            try{
                                var cfg=IndependentExperiment.reviewedConfig(dir,ServerInstallation.Kind.FABRIC);
                                return new Reviewed(IndependentExperiment.reviewedInstallation(ServerInstallation.Kind.FABRIC,game,cfg),cfg.getProperty("sha256"));
                            }catch(Exception e){throw new CompletionException(e);}
                        },executor);
                    }
                    if(!review.isDone())return;review.join(); // do not issue a native save without the reviewed profile
                    if(barrier==null){
                        if(!mc.isPaused())return;
                        barrier=server.submit(()->{
                            if(aborting||!server.isPaused())return null;
                            long start=System.nanoTime();
                            try{return NativeSavedWorld.save(server,profile);}
                            catch(IOException e){throw new CompletionException(e);}
                            finally{OlelandClient.LOGGER.info("Saved fork original native save+flush {}ms",(System.nanoTime()-start)/1_000_000);}
                        });
                    }
                    if(!barrier.isDone())return;
                    var b=barrier.join();if(b==null){barrier=null;return;}
                    if(coldCapture==null){
                        coldCapture=CompletableFuture.supplyAsync(()->{
                            long start=System.nanoTime();
                            try{return NativeSavedWorld.copy(b,game,dir,()->aborting);}
                            catch(IOException e){throw new CompletionException(e);}
                            finally{OlelandClient.LOGGER.info("Saved fork background copy+double hash {}ms",(System.nanoTime()-start)/1_000_000);}
                        },executor);
                    }
                    if(!coldCapture.isDone())return;cold=coldCapture.join();
                    if(held==null)held=server.submit(()->NativeSavedWorld.held(server,b.player()));
                    if(!held.isDone())return;if(!held.join())throw new IOException("原世界在复制期间已变化");
                    final var original=cold;
                    preparation=CompletableFuture.supplyAsync(()->prepareSaved(original),executor);phase=Phase.PREPARE;return;
                }
                if(capture==null){
                    if(!mc.isPaused())return;
                    capture=server.submit(()->{
                        if(!server.isPaused())return null; // client and actual owner must agree on the pause
                        try{return EmbeddedSessionCapture.captureIntegrated(server,profile,radius);}
                        catch(IOException e){throw new CompletionException(e);}
                    });
                }
                if(!capture.isDone())return;
                frame=capture.join();
                if(frame==null){capture=null;return;}
                if(frame.context()==null)throw new IOException("缺少原生世界上下文");
                preparation=CompletableFuture.supplyAsync(()->prepare(frame),executor);phase=Phase.PREPARE;
            }
            case PREPARE -> {
                if(!preparation.isDone())return;prepared=preparation.join();
                run=saved?BackendRun.allocate(prepared.backend(),executor,ExecutionBackend.Capability.PLAYER_ADMISSION):
                        BackendRun.allocate(prepared.backend(),executor,ExecutionBackend.Capability.FROZEN_SESSION,ExecutionBackend.Capability.WORLD_CONTEXT);
                run.begin();
                phase=Phase.START;deadline=System.nanoTime()+START;
            }
            case START -> {
                if(!run.isDone())return;host=run.host();
                if(host.failure()!=null)throw new IOException("独立端握手失败",host.failure());
                if(!host.readyForLogin())return;phase=Phase.JOIN;deadline=System.nanoTime()+JOIN;
            }
            case JOIN,ACTIVE -> {
                if(observed==null){
                    if(System.nanoTime()-poll<0)return;
                    observed=host.observePlayer().toCompletableFuture();readDeadline=System.nanoTime()+IO;
                }
                if(!observed.isDone()){if(System.nanoTime()-readDeadline>=0)throw new IOException("目标玩家观测超时");return;}
                var o=observed.join();observed=null;poll=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(phase==Phase.ACTIVE?850:220);
                if(o.status()==PlayerSnapshot.Status.REJECTED||o.status()==PlayerSnapshot.Status.DEPARTED){
                    stop(o.status()==PlayerSnapshot.Status.DEPARTED?"目标玩家已离开":"目标端拒绝玩家或状态");return;
                }
                if(phase==Phase.JOIN&&o.status()==PlayerSnapshot.Status.CAPTURED){
                    if(!profile.equals(o.snapshot().id()))throw new IOException("登录身份不一致");
                    if(visit!=null&&targetWire==null)return; // exact native play listener for the explicitly chosen window
                    if(visitPrompt!=null){visitPrompt=null;mc.setScreen(guard);}
                    if(saved){
                        if(!samePlayer(mc,cold.player(),o.snapshot()))throw new IOException("原生加载的玩家或保存时刻与源不符，拒绝放行");
                        resumed=host.approveSavedPlayer(o.snapshot()).toCompletableFuture();phase=Phase.RESUME;deadline=System.nanoTime()+IO;
                        cold=null;coldCapture=null;return;
                    }
                    verified=host.captureSession(frame.positions()).toCompletableFuture();phase=Phase.VERIFY;deadline=System.nanoTime()+IO;
                }
            }
            case VERIFY -> {
                if(!verified.isDone())return;
                var actual=verified.join().orElseThrow(()->new IOException("原生目标联合复核失败"));
                // captureSession also checks the admission's exact native listener, initial gameplay
                // inventory, chunk data, transient native entities/events and context on the owner thread.
                if(!actual.player().id().equals(profile)||!frame.context().equals(actual.context())
                        ||actual.player().gameTime()!=frame.player().gameTime()||!actual.positions().equals(frame.positions()))
                    throw new IOException("目标原生冻结帧与来源不符");
                resumed=host.apply(TickCommand.RESUME).toCompletableFuture();phase=Phase.RESUME;deadline=System.nanoTime()+IO;
            }
            case RESUME -> {
                if(!resumed.isDone())return;
                var clock=resumed.join();if(!clock.accepted()||clock.frozen())throw new IOException("目标未恢复运行");
                frame=null;verified=null;capture=null;phase=Phase.ACTIVE;
                if(visit!=null)IndependentExperiment.message("独立 Fabric 玩家已核验。/oleland independent exit 结束实验，可确认原版重开原单人档。");
            }
            case STOP -> {
                if(barrier!=null&&!barrier.isDone()&&sameSource(mc))return;
                if(coldCapture!=null&&preparation==null){
                    if(!coldCapture.isDone())return;
                    if(!coldCapture.isCompletedExceptionally()){
                        var orphan=coldCapture.join();cleaning=CompletableFuture.runAsync(()->discard(orphan),executor);
                    }
                    coldCapture=null;
                }
                if((cleaning!=null&&!cleaning.isDone())||(review!=null&&!review.isDone()))return;
                if((capture!=null&&!capture.isDone())||(preparation!=null&&!preparation.isDone())||(run!=null&&!run.isRetired()))return;
                if(run==null&&preparation!=null&&!preparation.isCompletedExceptionally()){
                    if(releaseStage==null)releaseStage=preparation.thenAcceptAsync(PreservedFabricFork::retainUnlaunched,executor);
                    if(!releaseStage.isDone())return;
                    try{releaseStage.join();}catch(CompletionException failed){reason+="; 未启动实验目录已保留："+failed.getCause();}
                }
                if(releaseStage==null&&savedStage!=null&&!keepSaved&&!canDiscardSaved()){
                    reason+="；独立目录保留供审核: "+savedStage.directory();
                    OlelandClient.LOGGER.info("Saved fork retained ({}): {}",reason,savedStage.directory());
                    releaseStage=CompletableFuture.completedFuture(null);
                }
                if(releaseStage==null&&savedStage!=null&&canDiscardSaved()){
                    if(releaseWorld==null)releaseWorld=CompletableFuture.runAsync(()->{try{savedStage.discardSavedForkData();}catch(IOException e){throw new CompletionException(e);}},executor);
                    if(!releaseWorld.isDone())return;
                    try{releaseWorld.join();}catch(CompletionException failed){reason+="; 临时实验目录未能完全清理："+failed.getCause();}
                }
                if(keepSaved&&savedStage!=null)reason+="；独立世界保留在 "+savedStage.directory().resolve("world");
                if(run!=null)try{run.awaitRetired(0);}catch(RuntimeException e){reason+="; "+e.getMessage();}
                if(mc.screen==guard||(visitPrompt!=null&&mc.screen==visitPrompt))mc.setScreen(null);
                if(visit!=null){
                    if(mc.getSingleplayerServer()!=null||(mc.getConnection()!=null&&mc.getConnection()!=targetWire))anotherWorld=true;
                    if(!anotherWorld&&targetWire!=null&&atTarget(mc)&&mc.getConnection()==targetWire)
                        mc.disconnectFromWorld(Component.translatable("oleland.here.return_title"));
                    if(!anotherWorld&&mc.level==null&&mc.player==null&&mc.getConnection()==null&&mc.screen==null)mc.setScreen(new TitleScreen());
                    NativeSavedReturn.offer(visit,!anotherWorld);
                }
                executor.shutdown();active=null;
                IndependentExperiment.message("保源实验已结束："+reason+"。独立端更改不会写回原世界。");
            }
        }
    }
    private void stop(String why){
        if(phase==Phase.STOP)return;
        reason=why;aborting=true;phase=Phase.STOP;
        if(run!=null)run.close();
        // Do not cancel an in-flight staging copy: wait for its actual worker to finish.
        // Only START owns a process lease; a late stage cannot launch after STOP.
    }
    public static boolean canKeep(){
        var f=active;return f!=null&&f.savedStage!=null&&f.saved&&f.phase!=Phase.STOP&&f.host!=null&&f.host.readyForLogin();
    }
    public static int keepAndExit(){var f=active;if(!canKeep())return 0;f.keepSaved=true;f.stop("主动保留已创建的独立副本");return 1;}
    public static int exit(){
        var f=active;if(f==null)return 0;
        var mc=Minecraft.getInstance();
        if(f.saved&&f.phase==Phase.ACTIVE&&f.host!=null&&f.host.readyForLogin()&&f.host.failure()==null
                &&(f.visit==null?f.sameSource(mc):f.targetWire!=null&&f.atTarget(mc)&&mc.getConnection()==f.targetWire))
            f.discardRequested=true;
        f.stop("从原窗口结束");return 1;
    }
    private boolean canDiscardSaved(){
        return discardRequested&&!keepSaved&&host!=null&&host.failure()==null&&run!=null&&run.canDiscardRetiredNativeData();
    }
    private static void retainUnlaunched(Prepared value){
        OlelandClient.LOGGER.info("Unlaunched preserved fork stage retained for review: {}",value.stage().directory());
    }
    public static void shutdown(){
        var f=active;if(f==null)return;
        f.stop("原客户端关闭");
        if(f.coldCapture!=null&&f.preparation==null)f.coldCapture.thenAccept(PreservedFabricFork::discard);
        try{
            if(f.run!=null){
                if(!f.run.awaitRetired(DedicatedBackend.SHUTDOWN_WAIT_MILLIS))OlelandClient.LOGGER.warn("Preserved independent process retirement pending");
            }else if(f.preparation!=null){
                if(f.releaseStage==null)f.releaseStage=f.preparation.thenAcceptAsync(PreservedFabricFork::retainUnlaunched,f.executor);
                f.releaseStage.get(DedicatedBackend.SHUTDOWN_WAIT_MILLIS,TimeUnit.MILLISECONDS);
            }
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        catch(Exception failure){OlelandClient.LOGGER.warn("Preserved experiment retirement pending or retained",failure);}
        finally{
            if(f.releaseStage==null&&f.preparation!=null&&f.canDiscardSaved()&&f.releaseWorld==null)
                f.preparation.whenComplete((unused,error)->{if(f.savedStage!=null)try{f.savedStage.discardSavedForkData();}catch(IOException e){OlelandClient.LOGGER.warn("Cannot retire saved fork data",e);}});
            else if(f.savedStage!=null&&!f.keepSaved&&!f.canDiscardSaved())
                OlelandClient.LOGGER.info("Saved fork retained ({}): {}",f.reason,f.savedStage.directory());
            if(f.releaseStage!=null)f.releaseStage.whenComplete((unused,error)->f.executor.shutdown());
            else f.executor.shutdown();
            active=null;
        }
    }
}