package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.ui.PreservedForkScreen;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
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
    private record Prepared(FabricProcessBackend backend,int port){}
    private PreservedFabricFork(Minecraft mc,int radius){
        this.radius=radius;
        server=mc.getSingleplayerServer();source=mc.getConnection();wire=source.getConnection();level=mc.level;
        profile=mc.player.getUUID();profileName=mc.getUser().getName();game=mc.gameDirectory.toPath();dir=IndependentExperiment.directory(mc);
        guard=new PreservedForkScreen();
    }
    public static boolean busy(){return active!=null;}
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
    public static int open(int radius){
        var mc=Minecraft.getInstance();
        if(radius<1||radius>3||!eligible(mc)){IndependentExperiment.message("仅支持未共享、当前身份一致的单人世界；不能与其他实验并用。");return 0;}
        var original=mc.getConnection();var level=mc.level;var server=mc.getSingleplayerServer();var back=mc.screen;
        mc.setScreen(new ConfirmScreen(accept->{
            boolean same=mc.getConnection()==original&&mc.level==level&&mc.getSingleplayerServer()==server;
            if(!same)return;
            mc.setScreen(back);
            if(!accept||!eligible(mc))return;
            var f=new PreservedFabricFork(mc,radius);active=f;
            try{
                SandboxSession.giveUpTheReadyOne();
                mc.setScreen(f.guard);

            }catch(RuntimeException failure){f.stop(failure.toString());}
        },Component.translatable("oleland.fork.title"),
                Component.translatable("oleland.fork.confirm",(radius*2+1)*(radius*2+1))));
        return 1;
    }
    /** Guard only the exact source wire, from confirmation through actual child retirement.
     * Keep native protocol liveness flowing; no moves, inventory, commands, mod actions etc. */
    public static boolean blocks(Connection connection,Packet<?> packet){
        var f=active;
        if(f==null||f.wire!=connection||connection.getPacketListener()!=f.source)return false;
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
            return new Prepared(backend,stage.port());
        }catch(Exception e){throw new CompletionException(e);}
    }
    public static void tick(Minecraft mc){
        var f=active;if(f==null)return;
        try{f.advance(mc);}
        catch(Exception failure){Throwable e=failure;while(e instanceof CompletionException&&e.getCause()!=null)e=e.getCause();f.stop(e.toString());}
    }
    private void advance(Minecraft mc)throws IOException{
        if(phase!=Phase.STOP){
            if(!sameSource(mc)||mc.screen!=guard)throw new IOException("原世界、连接或暂停界面已变化");
            if(phase!=Phase.ACTIVE&&System.nanoTime()-deadline>=0)throw new IOException("等待超时: "+phase);
            if(run!=null&&run.isRetired())throw new IOException("独立进程已退出");
        }
        switch(phase){
            case CAPTURE -> {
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
                run=BackendRun.start(prepared.backend(),executor,ExecutionBackend.Capability.FROZEN_SESSION,ExecutionBackend.Capability.WORLD_CONTEXT);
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
            }
            case STOP -> {
                if((capture!=null&&!capture.isDone())||(preparation!=null&&!preparation.isDone())||(run!=null&&!run.isRetired()))return;
                if(run!=null)try{run.awaitRetired(0);}catch(RuntimeException e){reason+="; "+e.getMessage();}
                if(mc.screen==guard)mc.setScreen(null);
                executor.shutdown();active=null;
                IndependentExperiment.message("保源实验已结束："+reason+"。独立端更改不会写回原世界。");
            }
        }
    }
    private void stop(String why){
        if(phase==Phase.STOP)return;
        reason=why;phase=Phase.STOP;
        if(run!=null)run.close();
        // Do not cancel an in-flight staging copy: wait for its actual worker to finish.
        // Only START owns a process lease; a late stage cannot launch after STOP.
    }
    public static int exit(){var f=active;if(f==null)return 0;f.stop("从原窗口结束");return 1;}
    public static void shutdown(){
        var f=active;if(f==null)return;
        f.stop("原客户端关闭");
        try{if(f.run!=null&&!f.run.awaitRetired(15000))OlelandClient.LOGGER.warn("Preserved independent process retirement pending");}
        finally{f.executor.shutdown();active=null;}
    }
}