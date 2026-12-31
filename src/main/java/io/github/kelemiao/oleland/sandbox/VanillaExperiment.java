package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.ui.VanillaWaitScreen;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.*;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.game.*;

/** No mod/plugin bridge in original Vanilla. One reviewed child per session. All
 * mundane native console commands/links are restricted to this exact lease. */
public final class VanillaExperiment {
    private enum Phase { REVIEW, CAPTURE, COPY, CLOSED_COPY, STAGE, START, READY, LOGIN, ACTIVE, STOP }
    private static volatile VanillaExperiment active;
    private final Minecraft mc;
    private final Path game,dir;
    private final UUID id;
    private final String name;
    private final boolean saved,liveSource;
    private final String closedFolder;
    private final IntegratedServer sourceServer;
    private final ClientPacketListener source;
    private final ClientLevel sourceLevel;
    private final Connection sourceWire;
    private final Screen back;
    private final VanillaWaitScreen guard;
    private final ExecutorService tasks=Executors.newVirtualThreadPerTaskExecutor();
    private CompletableFuture<Review> review;
    private CompletableFuture<NativeSavedWorld.Barrier> barrier;
    private CompletableFuture<NativeSavedWorld.Capture> copied;
    private CompletableFuture<SavedWorldImage> closedCopy;
    private CompletableFuture<Boolean> held;
    private CompletableFuture<ServerInstallation.Stage> stage;
    private CompletableFuture<Void> cleanup;
    private volatile boolean cancelled;
    private BackendRun<VanillaProcessBackend.Link> run;
    private VanillaProcessBackend.Link host;
    private ClientPacketListener target;
    private Phase phase=Phase.REVIEW;
    private long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(4);
    private boolean keep,wrongWorld,clockPending,discardRequested;
    private String reason="";
    private record Review(ServerInstallation installation,String digest){}
    private VanillaExperiment(Minecraft mc,boolean saved,boolean liveSource,String closedFolder,Screen back){
        this.mc=mc;this.saved=saved;this.liveSource=liveSource;this.closedFolder=closedFolder;this.back=back;
        game=mc.gameDirectory.toPath();dir=IndependentExperiment.directory(mc);
        id=mc.getUser().getProfileId();name=mc.getUser().getName();
        sourceServer=liveSource?mc.getSingleplayerServer():null;source=liveSource?mc.getConnection():null;
        sourceLevel=liveSource?mc.level:null;sourceWire=source==null?null:source.getConnection();
        guard=new VanillaWaitScreen(saved,liveSource);
    }
    private static Path javaExe(){
        return Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")?"java.exe":"java");
    }
    private static Review inspect(Path game,Path template,int heap,String hash)throws IOException{
        if(hash==null||!hash.matches("[0-9a-f]{64}"))throw new IOException("Expected reviewed installation SHA-256");
        var local=game.toRealPath();var root=template.toRealPath();
        if(local.startsWith(root)||root.startsWith(local.resolve("saves")))throw new IOException("Choose a separate official server template, not your game or source save");
        var reviewed=ServerInstallation.inspect(ServerInstallation.Kind.VANILLA,javaExe(),root,null,heap);
        reviewed.requireOfficialVanilla();
        if(!hash.equals(reviewed.summary().digest()))throw new IOException("Reviewed vanilla installation digest changed");
        return new Review(reviewed,hash);
    }
    public static int configure(String directory,String noBridge,String hash,int heap){
        var mc=Minecraft.getInstance();var game=mc.gameDirectory.toPath();var pool=IndependentExperiment.directory(mc);
        if(!"-".equals(noBridge)){IndependentExperiment.message("原版核心不加载桥：bridge 请填写 -");return 0;}
        Thread.startVirtualThread(()->{
            try{
                var template=Path.of(directory);inspect(game,template,heap,hash);
                var cfg=new Properties();cfg.setProperty("template",template.toRealPath().toString());cfg.setProperty("sha256",hash);
                cfg.setProperty("heap",Integer.toString(heap));cfg.setProperty("kind","VANILLA");
                var root=SavedWorldImage.checkedDirectory(pool);
                try(var output=Files.newOutputStream(root.resolve("vanilla.properties"),StandardOpenOption.CREATE_NEW)){cfg.store(output,"Explicit official Vanilla runtime review; no bridge");}
                IndependentExperiment.message("官方原版1.21.11审核完成：无模组或插件桥。");
            }catch(Exception failure){IndependentExperiment.message("原版配置拒绝: "+failure.getMessage());}
        });return 1;
    }
    private Review review()throws IOException{
        var cfg=new Properties();var path=dir.resolve("vanilla.properties");
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Vanilla 缺少已审核设置");
        try(var input=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){cfg.load(input);}
        if(!"VANILLA".equals(cfg.getProperty("kind")))throw new IOException("审核配置核心不一致");
        return inspect(game,Path.of(cfg.getProperty("template")),Integer.parseInt(cfg.getProperty("heap")),cfg.getProperty("sha256"));
    }
    public static boolean busy(){return active!=null;}
    public static String status(){var f=active;return f==null?"IDLE":f.phase.name();}
    private static boolean title(Minecraft mc){return mc.getConnection()==null&&mc.level==null&&mc.player==null&&mc.getSingleplayerServer()==null;}
    private static boolean sourceEligible(Minecraft mc){
        var server=mc.getSingleplayerServer();var listener=mc.getConnection();
        return server!=null&&!server.isPublished()&&!server.isShutdown()&&mc.player!=null&&mc.level!=null&&listener!=null
                &&listener.getConnection().isConnected()&&listener.getConnection().isMemoryConnection()
                &&mc.player.getUUID().equals(mc.getUser().getProfileId());
    }
    public static int open(boolean saved){
        var mc=Minecraft.getInstance();
        if(IndependentExperiment.busy()||SandboxManager.isActive()||SandboxSession.current()!=null||(saved?!sourceEligible(mc):!title(mc))){
            IndependentExperiment.message(saved?"原版保存副本需要当前未共享单人档。":"先回标题菜单再创建全新原版独立世界，绝不自动断开当前世界。");
            return 0;
        }
        var back=mc.screen;var original=mc.getConnection();var level=mc.level;
        mc.setScreen(new ConfirmScreen(yes->{
            if(mc.getConnection()!=original||mc.level!=level)return;
            mc.setScreen(back);
            if(!yes||IndependentExperiment.busy()||(saved?!sourceEligible(mc):!title(mc)))return;
            var f=new VanillaExperiment(mc,saved,saved,null,back);active=f;mc.setScreen(f.guard);
            f.review=CompletableFuture.supplyAsync(()->{try{return f.review();}catch(Exception e){throw new CompletionException(e);}},f.tasks);
        },Component.literal(saved?"原版保存档独立副本":"全新官方原版独立世界"),
                Component.literal(saved?"原版保存当前原存档；核验支持的三维度持久内容和玩家存档，再复制到一台本机纯原版服务。原窗口暂停保护，需另一独立登录客户端。原版正常加载，不复制全部运行态或精确相位，不写回。":"只用审核的官方原版1.21.11创建本机独立新世界，通过正常在线身份认证登录。没有原生玩家输入接纳桥，不支持活态移植。")));
        return 1;
    }
    public static int chooseClosed(){
        var mc=Minecraft.getInstance();
        if(!title(mc)||IndependentExperiment.busy()||!IndependentExperiment.profileExists(mc,ServerInstallation.Kind.VANILLA)){
            IndependentExperiment.message("请从标题菜单选择已审核原版的关闭存档。");return 0;
        }
        mc.setScreen(new io.github.kelemiao.oleland.ui.VanillaClosedSaveScreen(mc.screen));return 1;
    }
    public static int openClosed(String folder){
        var mc=Minecraft.getInstance();
        if(!ClosedVanillaWorld.validFolder(folder)||!title(mc)||IndependentExperiment.busy()
                ||SandboxManager.isActive()||SandboxSession.current()!=null){
            IndependentExperiment.message("仅标题菜单、当前 saves 的一个明确目录名，禁止绝对路径、链接和打开中的存档。");return 0;
        }
        var back=mc.screen;
        mc.setScreen(new ConfirmScreen(yes->{
            if(!title(mc))return;
            mc.setScreen(back);
            if(!yes||IndependentExperiment.busy())return;
            var f=new VanillaExperiment(mc,true,false,folder,back);active=f;mc.setScreen(f.guard);
            f.review=CompletableFuture.supplyAsync(()->{try{return f.review();}catch(Exception e){throw new CompletionException(e);}},f.tasks);
        },Component.literal("复制已关闭的纯原版存档："+folder),
                Component.literal("只读锁定此游戏 saves 下指定的纯原版1.21.11存档，不启动、保存或改写源。验证当前持久玩家身份、三维资料、默认原版数据包和文件边界；有Fabric或其他附加包、他人玩家文件、超限或链接一律拒绝。独立目标只以正常在线认证登录，不写回源，也不会自动连接其他服务器。世界内容未匿名。")));
        return 1;
    }

    private boolean sourceSame(){
        return sourceEligible(mc)&&mc.getSingleplayerServer()==sourceServer&&mc.getConnection()==source&&mc.level==sourceLevel
                &&id.equals(mc.getUser().getProfileId())&&mc.screen==guard;
    }
    private boolean identity(){return id.equals(mc.getUser().getProfileId())&&name.equals(mc.getUser().getName());}
    public static boolean blocks(Connection connection,Packet<?> packet){
        var f=active;if(f==null||!f.liveSource||f.sourceWire!=connection||connection.getPacketListener()!=f.source)return false;
        return !(packet instanceof ServerboundKeepAlivePacket||packet instanceof ServerboundPongPacket||packet instanceof ServerboundClientTickEndPacket
                ||packet instanceof ServerboundChatAckPacket||packet instanceof ServerboundChunkBatchReceivedPacket
                ||packet instanceof ServerboundAcceptTeleportationPacket||packet instanceof ServerboundResourcePackPacket);
    }
    public static String address(){
        var f=active;return f!=null&&(f.phase==Phase.READY||f.liveSource&&f.phase==Phase.ACTIVE)?"127.0.0.1:"+f.stage.join().port():"";
    }
    public static boolean canKeep(){var f=active;return f!=null&&f.saved&&(f.phase==Phase.READY||f.phase==Phase.ACTIVE);}
    public static int keep(){var f=active;if(!canKeep())return 0;f.keep=true;f.stop("已保留独立原版副本");return 1;}
    public static int exit(){
        var f=active;if(f==null)return 0;
        if(f.saved&&(f.phase==Phase.READY||f.phase==Phase.ACTIVE)&&!f.clockPending&&f.identity()
                &&f.host!=null&&f.host.readyForLogin()&&f.host.failure()==null
                &&(f.liveSource?f.sourceSame():f.phase==Phase.READY?title(f.mc)&&f.mc.screen==f.guard:
                    f.onTarget()&&f.target==f.mc.getConnection()))f.discardRequested=true;
        f.stop("已结束");return 1;
    }
    private boolean canDiscardSaved(){
        return discardRequested&&!keep&&host!=null&&host.failure()==null&&run!=null&&run.canDiscardRetiredNativeData();
    }
    public static int join(){
        var f=active;if(f==null||f.liveSource||f.phase!=Phase.READY||f.clockPending||!title(f.mc)||f.mc.screen!=f.guard||!f.identity())return 0;
        var addr=address();f.phase=Phase.LOGIN;f.deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);
        ConnectScreen.startConnecting(new TitleScreen(),f.mc,ServerAddress.parseString(addr),new ServerData("Oleland Original Vanilla",addr,ServerData.Type.OTHER),false,null);
        return 1;
    }
    private boolean onTarget(){
        var listener=mc.getConnection();
        if(listener==null||!listener.getConnection().isConnected()||mc.getSingleplayerServer()!=null||mc.level==null||mc.player==null||!id.equals(mc.player.getUUID()))return false;
        var addr=listener.getConnection().getRemoteAddress();
        return addr instanceof InetSocketAddress ip&&ip.getAddress()!=null&&ip.getAddress().isLoopbackAddress()&&ip.getPort()==stage.join().port();
    }
    public static int clock(TickCommand command){
        var f=active;if(f==null||f.phase!=Phase.READY&&f.phase!=Phase.ACTIVE
                ||f.host==null||!f.host.readyForLogin()||f.clockPending||!f.identity()||f.liveSource&&!f.sourceSame()||(!f.liveSource&&(f.phase==Phase.READY?(!title(f.mc)||f.mc.screen!=f.guard):(!f.onTarget()||f.target!=f.mc.getConnection())))){
            IndependentExperiment.message("独立原版时钟尚未就绪或正处理另一请求。");return 0;
        }
        f.clockPending=true;
        f.host.apply(command).whenComplete((clock,error)->f.mc.execute(()->{
            if(active!=f)return;f.clockPending=false;
            if(error!=null){f.stop("原版时钟未核验: "+error.getMessage());return;}
            IndependentExperiment.message("原版确认: GT="+clock.gameTime()+", "+(clock.frozen()?"暂停":"运行")+", "+clock.rate()+" TPS（玩家输入不被原版时钟冻结）");
        }));return 1;
    }
    public static void tick(Minecraft ignored){
        var f=active;if(f==null)return;
        try{f.advance();}catch(Exception e){
            f.stop(diagnosticFailure(e).toString());
        }
    }
    /** Peel only asynchronous transport wrappers, not a native domain failure
     * whose cause explains why its operation was refused. */
    private static Exception diagnosticFailure(Exception failure){
        while((failure instanceof CompletionException||failure instanceof ExecutionException)
                &&failure.getCause() instanceof Exception nested)failure=nested;
        return failure;
    }
    private void prepareStage(NativeSavedWorld.Capture c){
        stage=CompletableFuture.supplyAsync(()->{
            try{
                var approved=review.join();var parent=SavedWorldImage.checkedDirectory(dir.resolve("runs"));
                if(c==null)return approved.installation().stageVanillaProfile(parent,approved.digest(),id,name);
                NativeSavedWorld.verify(c);
                NativeSavedWorld.requirePureVanillaData(c);
                return approved.installation().stageSavedVanilla(parent,approved.digest(),c.image(),name);
            }catch(Exception e){throw new CompletionException(e);}
            finally{if(c!=null)discard(c);}
        },tasks);phase=Phase.STAGE;
    }
    private void prepareClosedStage(SavedWorldImage image){
        stage=CompletableFuture.supplyAsync(()->{
            try{
                var approved=review.join();var pool=SavedWorldImage.checkedDirectory(dir.resolve("runs"));
                return approved.installation().stageSavedVanilla(pool,approved.digest(),image,name);
            }catch(Exception e){throw new CompletionException(e);}
            finally{discardImage(image);}
        },tasks);phase=Phase.STAGE;
    }
    private static void discardImage(SavedWorldImage image){
        try{image.discard();}catch(IOException e){OlelandClient.LOGGER.warn("Cannot remove temporary pure vanilla copy",e);}
    }
    private static void discard(NativeSavedWorld.Capture c){
        try{c.image().discard();}catch(IOException e){OlelandClient.LOGGER.warn("Cannot remove temporary vanilla copy",e);}
    }
    private void advance()throws IOException{
        if(phase!=Phase.STOP){
            if(!identity())throw new IOException("登录身份变化");
            if(liveSource&&!sourceSame())throw new IOException("原存档和暂停窗口已变化");
            if(!liveSource&&phase.ordinal()<Phase.LOGIN.ordinal()&&(!title(mc)||mc.screen!=guard))throw new IOException("启动窗口已变化");
            if(phase!=Phase.ACTIVE&&(!liveSource||phase!=Phase.READY)&&System.nanoTime()-deadline>=0)throw new IOException("等待超时");
            if(run!=null&&run.isRetired())throw new IOException("独立原版进程退出");
        }
        switch(phase){
            case REVIEW->{
                if(!review.isDone())return;review.join();
                if(liveSource)phase=Phase.CAPTURE;
                else if(closedFolder!=null){
                    closedCopy=CompletableFuture.supplyAsync(()->{
                        try{return ClosedVanillaWorld.capture(game,closedFolder,dir,id,()->cancelled);}
                        catch(IOException e){throw new CompletionException(e);}
                    },tasks);
                    phase=Phase.CLOSED_COPY;
                }else prepareStage(null);
            }
            case CLOSED_COPY->{if(!closedCopy.isDone())return;prepareClosedStage(closedCopy.join());}
            case CAPTURE->{
                if(barrier==null){
                    if(!mc.isPaused())return;
                    barrier=sourceServer.submit(()->{
                        if(cancelled||!sourceServer.isPaused())return null;
                        if(sourceServer.overworld().getGameTime()>Integer.MAX_VALUE-3600L)throw new CompletionException(new IOException("源世界原版控制台时钟超出可证明范围"));
                        try{return NativeSavedWorld.save(sourceServer,id);}catch(IOException e){throw new CompletionException(e);}
                    });
                }
                if(!barrier.isDone())return;var b=barrier.join();if(b==null){barrier=null;return;}
                copied=CompletableFuture.supplyAsync(()->{try{return NativeSavedWorld.copy(b,game,dir,()->cancelled);}catch(IOException e){throw new CompletionException(e);}},tasks);
                phase=Phase.COPY;
            }
            case COPY->{
                if(!copied.isDone())return;var c=copied.join();
                if(held==null)held=sourceServer.submit(()->NativeSavedWorld.held(sourceServer,c.player()));
                if(!held.isDone())return;if(!held.join())throw new IOException("原生源档复制期间已变化");
                prepareStage(c);
            }
            case STAGE->{
                if(!stage.isDone())return;var value=stage.join();
                if(cancelled)return;
                run=BackendRun.allocate(new VanillaProcessBackend(value,line->OlelandClient.LOGGER.debug("Independent Vanilla: {}",line)),tasks,ExecutionBackend.Capability.GLOBAL_CLOCK);
                run.begin();
                phase=Phase.START;deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
            }
            case START->{
                if(!run.isDone())return;host=run.host();
                if(host.failure()!=null)throw new IOException("原版握手失败",host.failure());
                if(!host.readyForLogin())return;phase=Phase.READY;deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(5);
                IndependentExperiment.message("官方原版独立服已验证实际世界时钟，正常在线登录仅本机地址。");
            }
            case READY->{}
            case LOGIN->{
                if(onTarget()){target=mc.getConnection();phase=Phase.ACTIVE;IndependentExperiment.message("已正常登录官方原版。使用独立 pause/step/resume/exit。");}
                else if(mc.getConnection()!=null||mc.getSingleplayerServer()!=null){wrongWorld=true;throw new IOException("非本次独立目标");}
                else if(mc.screen instanceof TitleScreen||mc.screen instanceof DisconnectedScreen)throw new IOException("独立原版登录取消或失败");
            }
            case ACTIVE->{if(!liveSource&&(!onTarget()||target!=mc.getConnection())){
                wrongWorld=mc.getConnection()!=null&&mc.getConnection()!=target||mc.getSingleplayerServer()!=null;throw new IOException("目标原连接已退出或改变");
            }}
            case STOP->{
                if(review!=null&&!review.isDone()||barrier!=null&&!barrier.isDone()||copied!=null&&!copied.isDone()
                        ||closedCopy!=null&&!closedCopy.isDone()||stage!=null&&!stage.isDone()||run!=null&&!run.isRetired())return;
                if(cleanup==null){
                    if(saved&&!keep&&stage!=null&&!stage.isCompletedExceptionally()&&!canDiscardSaved())
                        reason+="; 独立目录保留供审核: "+stage.join().directory();
                    cleanup=CompletableFuture.runAsync(()->{
                    if(stage==null&&copied!=null&&!copied.isCompletedExceptionally())discard(copied.join());
                    if(stage==null&&closedCopy!=null&&!closedCopy.isCompletedExceptionally())discardImage(closedCopy.join());
                    if(stage!=null&&!stage.isCompletedExceptionally())try{
                        if(canDiscardSaved())stage.join().discardSavedForkData();
                        else if(run==null||saved&&!keep)retainUnlaunchedStage(stage.join());
                    }catch(IOException e){throw new CompletionException(e);}
                    },tasks);
                }
                if(!cleanup.isDone())return;
                try{cleanup.join();}catch(CompletionException e){reason+="; 独立副本清理失败: "+e.getCause();}
                if(keep&&stage!=null&&!stage.isCompletedExceptionally())reason+="; "+stage.join().directory().resolve("world");
                if(liveSource){if(mc.screen==guard)mc.setScreen(back);}
                else if(mc.screen==guard)mc.setScreen(back);
                else if(!wrongWorld&&target!=null&&onTarget()&&mc.getConnection()==target)mc.disconnectFromWorld(Component.literal("Original Vanilla experiment ended"));
                active=null;tasks.shutdown();
                IndependentExperiment.message("原版实验结束: "+reason+"；不写回来源存档。");
            }
        }
    }
    private void stop(String why){
        if(phase==Phase.STOP)return;
        reason=why;cancelled=true;phase=Phase.STOP;if(run!=null)run.close();
    }
    private static void retainUnlaunchedStage(ServerInstallation.Stage value){
        OlelandClient.LOGGER.info("Unstarted or failed Vanilla stage retained for review: {}",value.directory());
    }
    public static void shutdown(){
        var f=active;if(f==null)return;
        f.stop("客户端退出");
        try{
            if(f.run!=null){
                if(!f.run.awaitRetired(DedicatedBackend.SHUTDOWN_WAIT_MILLIS))OlelandClient.LOGGER.warn("Vanilla process retirement pending");
            }else if(f.stage!=null){
                if(f.cleanup==null)f.cleanup=f.stage.thenAcceptAsync(VanillaExperiment::retainUnlaunchedStage,f.tasks);
                f.cleanup.get(DedicatedBackend.SHUTDOWN_WAIT_MILLIS,TimeUnit.MILLISECONDS);
            }
            if(f.saved&&f.cleanup==null){
                if(f.stage==null&&f.copied!=null)f.copied.thenAccept(VanillaExperiment::discard);
                else if(f.stage==null&&f.closedCopy!=null)f.closedCopy.thenAccept(VanillaExperiment::discardImage);
                else if(f.stage!=null&&f.canDiscardSaved())
                    f.stage.thenAccept(staged->{try{staged.discardSavedForkData();}catch(IOException e){OlelandClient.LOGGER.warn("Cannot remove Vanilla experiment world",e);}});
                else if(f.stage!=null&&!f.keep)
                    f.stage.thenAccept(VanillaExperiment::retainUnlaunchedStage);
            }
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        catch(Exception e){OlelandClient.LOGGER.warn("Vanilla process cleanup pending or retained",e);}
        finally{
            if(f.cleanup!=null)f.cleanup.whenComplete((unused,error)->f.tasks.shutdown());
            else f.tasks.shutdown();
            active=null;
        }
    }
}
