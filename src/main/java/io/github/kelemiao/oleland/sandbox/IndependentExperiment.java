package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.execution.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeStaticTerrain;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePaperArchive;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

/**
 * Opt-in standalone Fabric experiment, reached through an actual native client
 * connection, not the ordinary sandbox key. Source sessions are never silently
 * disconnected; the user confirms a separate experiment and native online login.
 * The existing embedded engine remains the default and cannot nest in this host.
 */
public final class IndependentExperiment {
    private enum Phase { IDLE, PREPARING, STARTING, AWAITING_TERRAIN_LOGIN, CONNECTING, VERIFYING, RESUMING, RUNNING, STOPPING }
    private static Phase phase=Phase.IDLE;
    private static final long START_TIMEOUT=TimeUnit.SECONDS.toNanos(135);
    private static final long LOGIN_TIMEOUT=TimeUnit.SECONDS.toNanos(45);
    private static final long TERRAIN_REVIEW_TIMEOUT=TimeUnit.MINUTES.toNanos(3);
    private record Plan(ExecutionBackend<? extends ExecutionBackend.Host> backend,FrozenSession frame,int port,
                        ServerInstallation.Kind kind,String review,ServerInstallation.Stage stage){}
    private static ExecutorService worker;
    private static PhysicalPreparation<Plan> preparation;
    private static CompletableFuture<Void> preparationCleanup;
    private static BackendRun<? extends ExecutionBackend.Host> run;
    private static ExecutionBackend.Host host;
    private static Plan plan;
    private static CompletableFuture<?> request;
    private static long deadline,nextPoll;
    private static int port;
    private static ClientPacketListener departingConnection;
    private static ClientLevel departingLevel;
    private static Screen terrainPrompt,terrainBack;
    // All requests are scoped to the same native process host; late replies
    // from a retired process cannot publish into its successor's UI.
    private static volatile SignalTrace lastTrace;
    private static volatile ClockBridge.State lastClock;
    private static boolean readingSignals,readingSignalExplicit,readingClock;
    private static Runnable pendingSignal;
    private static boolean savingArchive;
    private static volatile PaperActivePlan.Reading lastPaperPhase;
    private static boolean paperPhaseRequest;
    private static volatile String lastMessage="";
    private static List<SignalTrace.Point> signalPoints=List.of();

    private IndependentExperiment(){}
    public static boolean busy(){return phase!=Phase.IDLE||PreservedFabricFork.busy()||VanillaExperiment.busy();}
    public static String status(){return VanillaExperiment.busy()?"VANILLA_"+VanillaExperiment.status():PreservedFabricFork.busy()?"FORK_"+PreservedFabricFork.status():phase.name();}
    public static Path directory(Minecraft mc){return mc.gameDirectory.toPath().resolve("oleland").resolve("independent");}
    private static String name(String name){
        if(name==null||!name.matches("[a-zA-Z0-9_-]{1,48}"))throw new IllegalArgumentException("Use 1-48 letters, digits, _ or -");
        return name;
    }
    private static void digest(String sha){
        if(sha==null||!sha.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Expected explicitly reviewed SHA-256");
    }
    private static Path javaExe(){
        String exe=System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")?"java.exe":"java";
        return Path.of(System.getProperty("java.home"),"bin",exe);
    }
    static void message(String text){
        Minecraft mc=Minecraft.getInstance();
        mc.execute(()->{
            lastMessage=text;
            OlelandClient.LOGGER.info("Independent experiment: {}",text);
            if(mc.gui!=null)mc.gui.getChat().addMessage(Component.literal("独立实验: "+text));
        });
    }

    public static String lastMessage(){return lastMessage;}
    public static boolean hasLibrary(Minecraft mc){
        return Files.isDirectory(directory(mc),LinkOption.NOFOLLOW_LINKS);
    }
    public static boolean profileExists(Minecraft mc,ServerInstallation.Kind kind){
        return Files.isRegularFile(directory(mc).resolve(configName(kind)),LinkOption.NOFOLLOW_LINKS);
    }
    public static int openLibrary(){
        Minecraft mc=Minecraft.getInstance();
        mc.setScreen(new io.github.kelemiao.oleland.ui.IndependentLibraryScreen(mc.screen));
        return 1;
    }

    /** Configuration is explicit and reviewed; a template cannot alias the running game's directory. */
    private static ServerInstallation inspect(ServerInstallation.Kind kind,Path game,Path template,Path bridge,int heap,String sha)throws IOException{
        digest(sha);
        var gamePath=game.toRealPath();
        var templatePath=template.toRealPath();
        if(templatePath.equals(gamePath)||gamePath.startsWith(templatePath)||templatePath.startsWith(gamePath.resolve("saves")))
            throw new IOException("Use a dedicated new server template, never a game directory or original save");
        var profile=ServerInstallation.inspect(kind,javaExe(),templatePath,bridge,heap);
        if(!profile.summary().digest().equals(sha))throw new IOException("Reviewed installation digest mismatch");
        return profile;
    }
    public static int configure(String template,String bridge,String sha,int heap){
        return configureKind(ServerInstallation.Kind.FABRIC,template,bridge,sha,heap);
    }
    public static int configurePlatform(String kind,String template,String bridge,String sha,int heap){
        if("vanilla".equalsIgnoreCase(kind))return VanillaExperiment.configure(template,bridge,sha,heap);
        try{return configureKind(platform(kind),template,bridge,sha,heap);}
        catch(IllegalArgumentException invalid){message(invalid.getMessage());return 0;}
    }
    private static ServerInstallation.Kind platform(String name){
        var kind=ServerInstallation.Kind.valueOf(name.toUpperCase(Locale.ROOT));
        if(!kind.platform())
            throw new IllegalArgumentException("Fresh platform experiment requires paper, folia, purpur or neoforge");
        return kind;
    }
    private static String configName(ServerInstallation.Kind kind){
        return kind==ServerInstallation.Kind.FABRIC?"profile.properties":kind.name().toLowerCase(Locale.ROOT)+".properties";
    }
    private static int configureKind(ServerInstallation.Kind kind,String template,String bridge,String sha,int heap){
        Minecraft mc=Minecraft.getInstance();
        Path dir=directory(mc),game=mc.gameDirectory.toPath();
        try{digest(sha);if(heap<512||heap>8192)throw new IllegalArgumentException("Heap MiB must be 512..8192");}
        catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        Thread.startVirtualThread(()->{
            try{
                inspect(kind,game,Path.of(template),Path.of(bridge),heap,sha);
                Files.createDirectories(dir);
                var config=new Properties();
                config.setProperty("template",Path.of(template).toAbsolutePath().normalize().toString());
                config.setProperty("bridge",Path.of(bridge).toAbsolutePath().normalize().toString());
                config.setProperty("heap",Integer.toString(heap));
                config.setProperty("sha256",sha);
                config.setProperty("kind",kind.name());
                try(var stream=Files.newOutputStream(dir.resolve(configName(kind)),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
                    config.store(stream,"Explicitly reviewed Oleland independent Fabric profile");
                }
                message("审核模板已保存。");
            }catch(FileAlreadyExistsException existing){message("配置已存在；不会覆盖。请在本地自行移除旧配置后再审核。");}
            catch(Exception failure){message("配置失败: "+failure.getMessage());}
        });
        return 1;
    }

    public static int exportArchive(String archive,String sha,int radius){
        Minecraft mc=Minecraft.getInstance();
        final Path file;
        try{digest(sha);file=directory(mc).resolve(name(archive)+".oleland");}
        catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        if(Files.exists(file,LinkOption.NOFOLLOW_LINKS)){message("档案已存在，不会覆盖");return 0;}
        var session=SandboxSession.current();
        if(session==null||!session.entryReady()||session.isSimulationFrozenForTakeIn()||session.server()==null){
            message("只能从已接管且完全就绪的内嵌实验导出");return 0;
        }
        var status=session.kernelStatus();
        if(status.heldMachineChunks()!=0||status.queuedWakeups()!=0){
            message("还有未恢复的机器区块；请先结束同步");return 0;
        }
        var server=session.server();
        // Capture only on the sandbox owner's native thread. The network and original
        // persistent world are untouched. The archive I/O uses immutable bytes later.
        server.execute(()->{
            try{
                if(SandboxSession.current()!=session||session.isReturning()||server.isShutdown())
                    throw new IOException("Experiment is no longer active");
                var frame=EmbeddedSessionCapture.capture(server,radius);
                Thread.startVirtualThread(()->{
                    try{
                        Files.createDirectories(file.getParent());
                        SessionArchive.writeNew(file,sha,frame);
                        message("已导出 "+frame.positions().size()+" 个原版区块及玩家限定状态 @GT "+frame.player().gameTime()+" : "+file.getFileName());
                    }catch(Exception failure){message("档案写入失败: "+failure.getMessage());}
                });
            }catch(Exception failure){message("不能完整导出: "+failure.getMessage());}
        });
        return 1;
    }

    /** Direct owner-thread sampling is possible only for this client's own
     * unshared integrated server, not an arbitrary multiplayer source. */
    public static int exportIntegrated(String requested,String sha,int radius){
        Minecraft mc=Minecraft.getInstance();
        var source=mc.getSingleplayerServer();
        final Path archive;
        try{
            digest(sha);
            if(radius<1||radius>3)throw new IllegalArgumentException("Radius must be 1..3");
            archive=directory(mc).resolve(name(requested)+".oleland");
        }catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        if(source==null||mc.player==null||mc.level==null||busy()||SandboxManager.isActive()||SandboxSession.current()!=null){
            message("只可由当前未进入沙盒的本地单人世界直接导出");return 0;
        }
        if(Files.exists(archive,LinkOption.NOFOLLOW_LINKS)){message("档案已存在，不覆盖");return 0;}
        UUID profile=mc.player.getUUID();
        source.execute(()->{
            try{
                var frame=EmbeddedSessionCapture.captureIntegrated(source,profile,radius);
                Thread.startVirtualThread(()->{
                    try{
                        Files.createDirectories(archive.getParent());SessionArchive.writeNew(archive,sha,frame);
                        message("已直接读取原版整合服 "+frame.positions().size()+" 个活跃区块 @GT "+frame.player().gameTime()
                                +"；未冻结、保存或写回原存档");
                    }catch(Exception failure){message("单人档案写入失败: "+failure.getMessage());}
                });
            }catch(Exception unavailable){message("原版单人读取拒绝: "+unavailable.getMessage());}
        });
        return 1;
    }

    /** Capture only the native current chunk of the user's own unshared singleplayer source.
     * The original continues ticking; no gamerule, clock, world or player change is made. */
    public static int capturePaperPhase(String requested){
        Minecraft mc=Minecraft.getInstance();
        var source=mc.getSingleplayerServer();
        final Path archive;
        try{archive=directory(mc).resolve(name(requested)+".oleland");}
        catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        if(source==null||!canReviewTerrain(mc)||!profileExists(mc,ServerInstallation.Kind.FABRIC)){
            message("仅当前未共享的原版单人世界及已审核 Fabric 源配置可捕获 Paper 活跃相位");return 0;
        }
        if(Files.exists(archive,LinkOption.NOFOLLOW_LINKS)){message("档案已存在，不覆盖");return 0;}
        var profile=mc.player.getUUID();var dir=directory(mc);var game=mc.gameDirectory.toPath();
        if(!profile.equals(mc.getUser().getProfileId())){message("当前原版玩家与审核档所属身份不一致");return 0;}
        final Properties reviewed;
        try{reviewed=reviewedConfig(dir,ServerInstallation.Kind.FABRIC);}
        catch(Exception invalid){message("Paper 相位源审核拒绝: "+invalid.getMessage());return 0;}
        var sourceConnection=mc.getConnection();var sourceLevel=mc.level;
        source.execute(()->{
            try{
                var frame=EmbeddedSessionCapture.captureIntegratedPaperPhase(source,profile);
                mc.execute(()->{
                    if(mc.getSingleplayerServer()!=source||mc.getConnection()!=sourceConnection||mc.level!=sourceLevel
                            ||mc.player==null||!profile.equals(mc.player.getUUID())||!profile.equals(mc.getUser().getProfileId())
                            ||busy()||SandboxManager.isActive()){
                        message("原版单人来源已变化，取消本次 Paper 相位档写入");return;
                    }
                    Thread.startVirtualThread(()->{
                        try{
                            // Never attach a later review to an earlier native snapshot.
                            if(!reviewed.equals(reviewedConfig(dir,ServerInstallation.Kind.FABRIC)))
                                throw new IOException("Fabric 源审核已变化");
                            reviewedInstallation(ServerInstallation.Kind.FABRIC,game,reviewed);
                            Files.createDirectories(archive.getParent());
                            SessionArchive.writeNew(archive,reviewed.getProperty("sha256"),frame);
                            message("当前远端单区块原生相位已导出 @GT "+frame.player().gameTime()+"；原存档未冻结或写回: "+archive.getFileName());
                        }catch(Exception failure){message("Paper 相位档写入拒绝: "+failure.getMessage());}
                    });
                });
            }catch(Exception failure){message("原生 Paper 相位捕获拒绝: "+failure.getMessage());}
        });
        return 1;
    }

    public static int launch(String archive){
        Minecraft mc=Minecraft.getInstance();
        final String valid;
        try{valid=name(archive);}
        catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        if(busy()||SandboxManager.isActive()||SandboxSession.current()!=null){message("请先离开当前沙盒或独立实验");return 0;}
        var before=mc.screen;
        mc.setScreen(new ConfirmScreen(accepted->{
            mc.setScreen(before);
            if(accepted)begin(mc,valid,ServerInstallation.Kind.FABRIC);
        },Component.translatable("oleland.independent.confirm.title"),
                Component.translatable(mc.level==null?"oleland.independent.confirm.from_title":"oleland.independent.confirm.body")));
        return 1;
    }

    public static int fresh(String kindName){
        if("vanilla".equalsIgnoreCase(kindName))return VanillaExperiment.open(false);
        final ServerInstallation.Kind kind;
        try{kind=platform(kindName);}
        catch(IllegalArgumentException invalid){message(invalid.getMessage());return 0;}
        Minecraft mc=Minecraft.getInstance();
        if(busy()||SandboxManager.isActive()){message("请先退出当前实验");return 0;}
        var prior=mc.screen;
        mc.setScreen(new ConfirmScreen(accepted->{
            mc.setScreen(prior);
            if(accepted)begin(mc,null,kind);
        },Component.translatable("oleland.independent.platform.title",kind.name()),
                Component.translatable("oleland.independent.platform.body")));
        return 1;
    }

    /** User-selected custom descriptor, first read-only review; no arbitrary code launch. */
    public static int customReview(String descriptor){
        var mc=Minecraft.getInstance();var game=mc.gameDirectory.toPath();
        Thread.startVirtualThread(()->{
            try{
                var review=CustomCoreReview.inspect(Path.of(descriptor),javaExe());review.requireIndependentOf(game);
                message("自定义核心 "+review.name()+"；"+(review.adapted()?review.launch()+" / "+review.capabilities():"仅静态摘要诊断，无原生适配器、不会运行")
                        +"；审核 SHA256="+review.digest());
            }catch(Exception failure){message("自定义核心审核拒绝: "+failure.getMessage());}
        });
        return 1;
    }

    /** Explicit approved descriptor digest, same real native login path after owner readiness. */
    public static int customFresh(String descriptor,String approved){
        var mc=Minecraft.getInstance();
        if(busy()||SandboxManager.isActive()){message("请先退出当前实验");return 0;}
        try{digest(approved);}catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        var prior=mc.screen;var source=mc.getConnection();var level=mc.level;var game=mc.gameDirectory.toPath();
        Thread.startVirtualThread(()->{
            try{
                var reviewed=CustomCoreReview.inspect(Path.of(descriptor),javaExe());reviewed.requireIndependentOf(game);
                if(!reviewed.adapted()||!reviewed.digest().equals(approved))throw new IOException("没有已审核原生适配器或描述器摘要不匹配");
                var nativeKind=reviewed.installation().summary().kind();
                mc.execute(()->{
                    boolean chatClosed=prior instanceof net.minecraft.client.gui.screens.ChatScreen&&mc.screen==null;
                    if(busy()||SandboxManager.isActive()||(!chatClosed&&mc.screen!=prior)||mc.getConnection()!=source||mc.level!=level){
                        message("原连接或界面已变化；没有启动自定义核心。");return;
                    }
                    var back=mc.screen;
                    mc.setScreen(new ConfirmScreen(accepted->{
                        mc.setScreen(back);
                        if(accepted&&mc.getConnection()==source&&mc.level==level)beginCustom(mc,descriptor,approved,nativeKind);
                    },Component.literal("新建独立自定义核心："+reviewed.name()+" · "+nativeKind),
                            Component.literal("仅使用已审核的原生适配器及固定启动参数。能力："+reviewed.capabilities()
                                    +"。不迁移当前世界/玩家；真实原生核心就绪后才会切换连接。")));
                });
            }catch(Exception failure){message("自定义核心拒绝: "+failure.getMessage());}
        });
        return 1;
    }
    private static void beginCustom(Minecraft mc,String descriptor,String approved,ServerInstallation.Kind kind){
        if(busy()||SandboxManager.isActive())return;
        var dir=directory(mc);var game=mc.gameDirectory.toPath();
        var player=mc.getUser().getProfileId();var playerName=mc.getUser().getName();
        departingConnection=mc.getConnection();departingLevel=mc.level;
        phase=Phase.PREPARING;deadline=System.nanoTime()+START_TIMEOUT;
        worker=Executors.newVirtualThreadPerTaskExecutor();SandboxSession.giveUpTheReadyOne();
        preparation=new PhysicalPreparation<>(worker,stop->{
            ServerInstallation.Stage stage=null;
            try{
                stop.check();
                var selected=CustomCoreReview.inspect(Path.of(descriptor),javaExe());selected.requireIndependentOf(game);
                var installed=selected.installation().summary();
                if(installed.kind()!=kind||!selected.digest().equals(approved))throw new IOException("已确认自定义核心在准备阶段变化");
                stop.check();
                stage=selected.stageForProfile(dir.resolve("runs"),approved,player,playerName);
                stop.check();
                var backend=selected.backend(stage,line->OlelandClient.LOGGER.debug("Independent custom local: {}",line));
                backend.profile().require(ExecutionBackend.Capability.REGION_OBSERVATION);
                return new Plan(backend,null,stage.port(),kind,installed.digest(),stage);
            }catch(Exception|Error failure){retireCancelledStage(stop,stage,failure);throw failure;}
        },value->retainUnusedStage(value.stage()));
        message("审核并启动已选独立自定义适配器；原连接尚未断开。");
    }

    /** Native static terrain is an explicitly narrower operation than restoring
     * a Fabric session. A live same-version registry is required for codec
     * validation; the source player, world phase and rules are never applied. */
    public static boolean canReviewTerrain(Minecraft mc){
        return mc.level!=null&&mc.player!=null&&!busy()&&!SandboxManager.isActive()&&SandboxSession.current()==null
                &&profileExists(mc,ServerInstallation.Kind.FABRIC);
    }

    public static int terrain(String requested,String kindName){return terrain(requested,kindName,null);}
    public static int terrainAt(String requested,String kindName,int x,int y,int z){
        try{return terrain(requested,kindName,new StaticTerrainPlan.Landing(x,y,z));}
        catch(IllegalArgumentException invalid){message(invalid.getMessage());return 0;}
    }
    public static int terrainBackpack(String requested,String kind,int x,int y,int z){
        try{return terrain(requested,kind,new StaticTerrainPlan.Landing(x,y,z),true);}
        catch(IllegalArgumentException invalid){message(invalid.getMessage());return 0;}
    }
    private static int terrain(String requested,String kindName,StaticTerrainPlan.Landing landing){return terrain(requested,kindName,landing,false);}
    public static int terrainGameplay(String requested,String kind,int x,int y,int z){
        try{return terrain(requested,kind,new StaticTerrainPlan.Landing(x,y,z),false,true);}
        catch(IllegalArgumentException invalid){message(invalid.getMessage());return 0;}
    }
    private static int terrain(String requested,String kindName,StaticTerrainPlan.Landing landing,boolean backpack){return terrain(requested,kindName,landing,backpack,false);}
    private static int terrain(String requested,String kindName,StaticTerrainPlan.Landing landing,boolean backpack,boolean gameplay){
        Minecraft mc=Minecraft.getInstance();
        final String archive;final ServerInstallation.Kind kind;
        try{archive=name(requested);kind=platform(kindName);}
        catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        if(kind==ServerInstallation.Kind.NEOFORGE){
            message("NeoForge 目前只支持全新原生独立实验、原生时钟和所有者点观测，不支持档案迁移");return 0;
        }
        if(!canReviewTerrain(mc)||!profileExists(mc,kind)){
            message("静态地形需要当前同版原版世界的注册表、已审核的源 Fabric 和目标核心，且未进入其他实验");return 0;
        }
        var prior=mc.screen;var source=mc.getConnection();var level=mc.level;
        mc.setScreen(new ConfirmScreen(accepted->{
            mc.setScreen(prior);
            if(accepted&&mc.getConnection()==source&&mc.level==level&&canReviewTerrain(mc))begin(mc,archive,kind,landing,false,backpack,gameplay);
        },Component.translatable("oleland.independent.terrain.title",kind.name()),
                gameplay?Component.translatable("oleland.independent.gameplay.body",archive,kind.name(),landing.x(),landing.y(),landing.z()):
                backpack?Component.translatable("oleland.independent.backpack.body",archive,kind.name(),landing.x(),landing.y(),landing.z()):
                landing==null?Component.translatable("oleland.independent.terrain.body",archive,kind.name()):
                        Component.translatable("oleland.independent.terrain.landing.body",archive,kind.name(),landing.x(),landing.y(),landing.z())));
        return 1;
    }

    /** Explicit confirmation for a native block-phase diagnostic; this path never initiates login. */
    public static int paperPhase(String requested){
        Minecraft mc=Minecraft.getInstance();
        final String archive;
        try{archive=name(requested);}catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        if(!canReviewTerrain(mc)||!profileExists(mc,ServerInstallation.Kind.PAPER)){
            message("需要当前同版世界注册表、已审核 Fabric 源和官方 Paper 目标配置，且未进入其他实验");return 0;
        }
        var prior=mc.screen;var source=mc.getConnection();var level=mc.level;
        mc.setScreen(new ConfirmScreen(accepted->{
            mc.setScreen(prior);
            if(accepted&&mc.getConnection()==source&&mc.level==level&&canReviewTerrain(mc))
                begin(mc,archive,ServerInstallation.Kind.PAPER,null,true);
        },Component.translatable("oleland.independent.paperphase.title"),
                Component.translatable("oleland.independent.paperphase.body",archive)));
        return 1;
    }

    static Properties reviewedConfig(Path dir,ServerInstallation.Kind kind)throws IOException{
        var file=dir.resolve(configName(kind));
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new IOException("缺少已审核 "+configName(kind));
        var cfg=new Properties();
        try(var in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){cfg.load(in);}
        digest(cfg.getProperty("sha256"));
        if(!kind.name().equals(cfg.getProperty("kind",ServerInstallation.Kind.FABRIC.name())))
            throw new IOException("审核模板核心不匹配");
        return cfg;
    }

    static ServerInstallation reviewedInstallation(ServerInstallation.Kind kind,Path game,Properties cfg)throws IOException{
        return inspect(kind,game,Path.of(cfg.getProperty("template")),Path.of(cfg.getProperty("bridge")),
                Integer.parseInt(cfg.getProperty("heap")),cfg.getProperty("sha256"));
    }

    private static boolean staticTerrain(){
        return plan!=null&&plan.backend().profile().capabilities().contains(ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT);
    }

    private static boolean activePaper(){
        return plan!=null&&plan.backend().profile().capabilities().contains(ExecutionBackend.Capability.ACTIVE_PAPER_PHASE);
    }

    private static void requireUnchangedSource(Minecraft mc)throws IOException{
        boolean fromWorld=departingLevel!=null||departingConnection!=null;
        if(mc.getConnection()!=departingConnection||mc.level!=departingLevel
                ||(fromWorld&&mc.player==null)||(!fromWorld&&mc.player!=null))
            throw new IOException("原连接已变化；不会断开新世界");
    }

    /** Second explicit decision only after actual owner-scheduler native proof.
     * Rejecting preserves the original connection and retires the child. */
    private static void confirmTerrainLogin(Minecraft mc)throws IOException{
        requireUnchangedSource(mc);
        phase=Phase.AWAITING_TERRAIN_LOGIN;
        deadline=System.nanoTime()+TERRAIN_REVIEW_TIMEOUT;
        terrainBack=mc.screen;
        Screen back=terrainBack;
        var owner=host;
        var platform=(PlatformProcessBackend)plan.backend();
        var proofs=platform.terrainProofs();var landing=platform.freshLanding();
        boolean backpack=run.profile().capabilities().contains(ExecutionBackend.Capability.VERIFIED_BACKPACK);
        boolean gameplay=run.profile().capabilities().contains(ExecutionBackend.Capability.VERIFIED_GAMEPLAY);
        long minX=proofs.stream().mapToLong(v->(long)v.x()*16).min().orElseThrow(),maxX=proofs.stream().mapToLong(v->(long)v.x()*16+15).max().orElseThrow();
        long minZ=proofs.stream().mapToLong(v->(long)v.z()*16).min().orElseThrow(),maxZ=proofs.stream().mapToLong(v->(long)v.z()*16+15).max().orElseThrow();
        var prompt=new ConfirmScreen(accepted->{
            if(phase!=Phase.AWAITING_TERRAIN_LOGIN||host!=owner)return;
            terrainPrompt=null;terrainBack=null;mc.setScreen(back);
            if(!accepted){message("静态地形原生核验完成；本次不登录，原连接保留。");stop(mc,false);return;}
            try{
                if(!owner.readyForLogin()||run.isRetired())throw new IOException("已核验服务不再就绪");
                connectPrepared(mc);
            }catch(Exception failure){message("实验未能完成: "+failure.getMessage());stop(mc,false);}
        },Component.translatable("oleland.independent.terrain.verified.title",plan.kind().name()),
                gameplay?Component.translatable("oleland.independent.gameplay.verified",landing.x(),landing.y(),landing.z()):
                backpack?Component.translatable("oleland.independent.backpack.verified",landing.x(),landing.y(),landing.z()):
                landing==null?Component.translatable("oleland.independent.terrain.verified.body",proofs.size(),minX,maxX,minZ,maxZ):
                        Component.translatable("oleland.independent.terrain.landing.verified",proofs.size(),landing.x(),landing.y(),landing.z()));
        terrainPrompt=prompt;mc.setScreen(prompt);
        message("目标核心已实际验证全部约定地形；尚未断开原连接或登录。");
    }

    private static void connectPrepared(Minecraft mc)throws IOException{
        requireUnchangedSource(mc);
        if(host==null||!host.readyForLogin()||run.isRetired())throw new IOException("独立核心不再就绪");
        boolean fromWorld=departingLevel!=null||departingConnection!=null;
        phase=Phase.CONNECTING;deadline=System.nanoTime()+LOGIN_TIMEOUT;nextPoll=0;
        var address="127.0.0.1:"+port;
        if(fromWorld)mc.disconnectFromWorld(Component.literal("Starting a separate Oleland experiment"));
        ConnectScreen.startConnecting(new TitleScreen(),mc,ServerAddress.parseString(address),
                new ServerData("Oleland Independent "+plan.kind(),address,ServerData.Type.OTHER),false,null);
    }

    private static void begin(Minecraft mc,String archive,ServerInstallation.Kind kind){begin(mc,archive,kind,null);}
    private static void begin(Minecraft mc,String archive,ServerInstallation.Kind kind,StaticTerrainPlan.Landing landing){
        begin(mc,archive,kind,landing,false);
    }
    private static void begin(Minecraft mc,String archive,ServerInstallation.Kind kind,StaticTerrainPlan.Landing landing,
                              boolean paperPhase){begin(mc,archive,kind,landing,paperPhase,false);}
    private static void begin(Minecraft mc,String archive,ServerInstallation.Kind kind,StaticTerrainPlan.Landing landing,
                              boolean paperPhase,boolean backpack){begin(mc,archive,kind,landing,paperPhase,backpack,false);}
    private static void begin(Minecraft mc,String archive,ServerInstallation.Kind kind,StaticTerrainPlan.Landing landing,
                              boolean paperPhase,boolean backpack,boolean gameplay){
        if(busy()||SandboxManager.isActive())return;
        boolean platformArchive=archive!=null&&kind!=ServerInstallation.Kind.FABRIC;
        boolean terrain=platformArchive&&!paperPhase;
        if((backpack||gameplay)&&(landing==null||!terrain)||platformArchive&&!canReviewTerrain(mc)||landing!=null&&!terrain
                ||paperPhase&&(!platformArchive||kind!=ServerInstallation.Kind.PAPER))return;
        var access=platformArchive?mc.level.registryAccess():null;
        var dir=directory(mc);var game=mc.gameDirectory.toPath();var player=mc.getUser().getProfileId();var playerName=mc.getUser().getName();
        // While preparing, retain the original connection. Only a confirmed ready
        // independent local endpoint may initiate a new vanilla client connection.
        departingConnection=mc.getConnection();departingLevel=mc.level;
        phase=Phase.PREPARING;
        deadline=System.nanoTime()+START_TIMEOUT;
        worker=Executors.newVirtualThreadPerTaskExecutor();
        SandboxSession.giveUpTheReadyOne();
        preparation=new PhysicalPreparation<>(worker,stop->{
            ServerInstallation.Stage stage=null;
            try{
                stop.check();
                var cfg=reviewedConfig(dir,kind);String sha=cfg.getProperty("sha256");
                FrozenSession frame=archive==null||platformArchive?null:SessionArchive.read(dir.resolve(archive+".oleland"),sha,player);
                var profile=reviewedInstallation(kind,game,cfg);
                stop.check();
                if(platformArchive){
                    var source=reviewedConfig(dir,ServerInstallation.Kind.FABRIC);
                    String sourceSha=source.getProperty("sha256");
                    // Check the original reviewed Fabric installation independently of the target.
                    reviewedInstallation(ServerInstallation.Kind.FABRIC,game,source);
                    var scratch=Files.createDirectories(dir.resolve(paperPhase?"paper-phase-preflight":"terrain-preflight"));
                    if(Files.isSymbolicLink(scratch))throw new IOException("校验临时目录不能为链接");
                    if(paperPhase){
                        var activePlan=NativePaperArchive.prepareArchive(dir.resolve(archive+".oleland"),sourceSha,player,access,scratch,
                                PaperActivePlan.Scope.FROZEN_SINGLE_CHUNK_BLOCK_PHASE_DISCARD_PLAYER);
                        stop.check();
                        stage=profile.stageActivePaper(dir.resolve("runs"),sha,activePlan);
                    }else{
                        var staticPlan=NativeStaticTerrain.prepareArchive(dir.resolve(archive+".oleland"),sourceSha,player,access,scratch,
                                gameplay?StaticTerrainPlan.Scope.TERRAIN_WITH_GAMEPLAY_DISCARD_WORLD_PHASE:backpack?StaticTerrainPlan.Scope.TERRAIN_WITH_BACKPACK_DISCARD_OTHER_PLAYER_AND_WORLD_PHASE:StaticTerrainPlan.Scope.TERRAIN_ONLY_DISCARD_PLAYER_AND_WORLD_PHASE,landing);
                        stop.check();
                        stage=profile.stageStaticTerrain(dir.resolve("runs"),sha,staticPlan,player,playerName);
                    }
                }else stage=frame==null?profile.stageForProfile(dir.resolve("runs"),sha,player,playerName):profile.stage(dir.resolve("runs"),sha);
                stop.check();
                java.util.function.Consumer<String> log=line->OlelandClient.LOGGER.debug("Independent local: {}",line);
                ExecutionBackend<? extends ExecutionBackend.Host> backend=frame!=null
                        ?FabricProcessBackend.sessionInstrumented(stage,log,frame.player().id(),frame)
                        :new PlatformProcessBackend(stage,log);
                if(frame!=null){
                    backend.profile().require(ExecutionBackend.Capability.FROZEN_SESSION);
                    backend.profile().require(ExecutionBackend.Capability.SIGNAL_RECORDER);
                    if(frame.context()!=null)backend.profile().require(ExecutionBackend.Capability.WORLD_CONTEXT);
                }
                else backend.profile().require(gameplay?ExecutionBackend.Capability.VERIFIED_GAMEPLAY:backpack?ExecutionBackend.Capability.VERIFIED_BACKPACK:paperPhase?ExecutionBackend.Capability.ACTIVE_PAPER_PHASE:
                        terrain?ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT:ExecutionBackend.Capability.REGION_OBSERVATION);
                return new Plan(backend,frame,stage.port(),kind,sha,stage);
            }catch(Exception|Error failure){retireCancelledStage(stop,stage,failure);throw failure;}
        },value->retainUnusedStage(value.stage()));
        message("正在审核独立实验；原连接尚未断开");
    }
    private static void retainUnusedStage(ServerInstallation.Stage stage){
        OlelandClient.LOGGER.info("Unlaunched independent stage retained for review: {}",stage.directory());
    }
    private static void retireCancelledStage(PhysicalPreparation.Stop stop,ServerInstallation.Stage stage,Throwable failure){
        if(stage!=null)OlelandClient.LOGGER.warn("Independent preparation failed/cancelled; stage retained: {}",stage.directory(),failure);
    }
    private static CompletableFuture<Void> retirePreparation(){
        if(preparationCleanup!=null)return preparationCleanup;
        if(preparation.transferred()){
            // A receiver may have had side effects before failing. Never dispose
            // its transferred value as if it were unused. The actual producer
            // is already done; allocated BackendRun ownership is published first.
            if(plan!=null)retainUnusedStage(plan.stage());
            return preparationCleanup=CompletableFuture.completedFuture(null);
        }
        return preparationCleanup=preparation.retireUnused().toCompletableFuture();
    }
    private static boolean connected(Minecraft mc){
        var listener=mc.getConnection();
        if(listener==null||!listener.getConnection().isConnected())return false;
        var address=listener.getConnection().getRemoteAddress();
        return address instanceof InetSocketAddress ip&&ip.getAddress()!=null&&ip.getAddress().isLoopbackAddress()&&ip.getPort()==port;
    }
    private static boolean expired(){return System.nanoTime()>=deadline;}
    public static void tick(Minecraft mc){
        PreservedFabricFork.tick(mc);
        VanillaExperiment.tick(mc);
        if(phase==Phase.IDLE)return;
        try{
            switch(phase){
                case PREPARING -> {
                    if(!preparation.isDone()){
                        if(expired())throw new IOException("审核超时");
                        return;
                    }
                    run=preparation.transfer(candidate->{
                        plan=candidate;
                        if(activePaper())requireUnchangedSource(mc);
                        var needed=plan.frame()!=null?ExecutionBackend.Capability.FROZEN_SESSION:
                                activePaper()?ExecutionBackend.Capability.ACTIVE_PAPER_PHASE:
                                staticTerrain()?ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT:ExecutionBackend.Capability.REGION_OBSERVATION;
                        run=BackendRun.allocate(plan.backend(),worker,needed);
                        run.begin(); // owner field is installed before any native launch work
                        return run;
                    });
                    phase=Phase.STARTING;deadline=System.nanoTime()+START_TIMEOUT;
                }
                case STARTING -> {
                    if(!run.isDone()){
                        if(expired())throw new IOException("独立服务等待超时");
                        return;
                    }
                    host=run.host();
                    boolean phaseOnly=activePaper();
                    if(phaseOnly&&host.readyForLogin())throw new IOException("Native phase must not permit player login");
                    boolean ready=phaseOnly?host instanceof PlatformProcessBackend.Link platform&&platform.readyForNativePhase():host.readyForLogin();
                    if(!ready){
                        Throwable failure=host instanceof FabricProcessBackend.Link fabric?fabric.failure()
                                :host instanceof PlatformProcessBackend.Link platform?platform.failure():null;
                        if(failure!=null)throw new IOException("独立桥接启动失败",failure);
                        if(expired()||run.isRetired())throw new IOException("独立桥接未就绪");
                        return;
                    }
                    port=plan.port();
                    if(host instanceof FabricProcessBackend.Link fabric&&fabric.playerPort()!=port)
                        throw new IOException("独立回环端点不匹配");
                    if(phaseOnly){
                        requireUnchangedSource(mc);
                        phase=Phase.RUNNING;
                        message("Paper 已实际核验冻结单区块活跃方块相位；原连接保留、不会登录。可用 step / paperphase read / exit。");
                        readPaperPhase();
                    }else if(staticTerrain())confirmTerrainLogin(mc);
                    else connectPrepared(mc);
                }
                case AWAITING_TERRAIN_LOGIN -> {
                    requireUnchangedSource(mc);
                    if(expired()||run.isRetired()||!host.readyForLogin()||mc.screen!=terrainPrompt)
                        throw new IOException("已核验静态地形的登录确认取消或失效");
                }
                case CONNECTING -> {
                    if(run.isRetired()||expired())throw new IOException("独立玩家登录未完成");
                    if(plan.frame()==null){
                        boolean gameplay=run.profile().capabilities().contains(ExecutionBackend.Capability.VERIFIED_GAMEPLAY);
                        if(gameplay||run.profile().capabilities().contains(ExecutionBackend.Capability.VERIFIED_BACKPACK)){
                                if(request==null&&System.nanoTime()>=nextPoll){
                                    request=(gameplay?((PlatformProcessBackend.Link)host).gameplayState():((PlatformProcessBackend.Link)host).backpackState()).toCompletableFuture();
                                    nextPoll=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(150);
                                }
                                if(request==null||!request.isDone())return;
                                var receipt=(PlatformBackpack.State)request.join();request=null;
                                if(receipt==PlatformBackpack.State.WAITING)return;
                                if(receipt!=PlatformBackpack.State.VERIFIED)throw new IOException("目标玩家所属区域拒绝玩家数据，未完成接管");
                                if(!connected(mc)||mc.level==null||mc.player==null)return;
                                phase=Phase.RUNNING;message(plan.kind()+(gameplay?" 已核对安全落点与原生限定玩家数据（背包、末影箱、状态效果、生命/饥饿/经验和标准能力）；世界相位未迁移。":" 已核对安全落点、全部背包槽位和选中热栏；未导入其他玩家状态或世界相位。"));return;
                        }
                        if(connected(mc)&&mc.level!=null&&mc.player!=null){
                            phase=Phase.RUNNING;
                            message(plan.kind()+(staticTerrain()?" 静态地形实验已连接；新玩家，无原世界相位。":" 新建原版实验已连接；不导入原世界。")+(plan.kind()==ServerInstallation.Kind.FOLIA?" Folia 不提供全局暂停/单步。":""));
                        }
                        return;
                    }
                    var fabric=(FabricProcessBackend.Link)host;
                    if(request==null&&System.nanoTime()>=nextPoll){
                        request=fabric.observePlayer().toCompletableFuture();
                        nextPoll=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(150);
                    }
                    if(request!=null&&request.isDone()){
                        var observation=(PlayerSnapshot.Observation)request.join();request=null;
                        if(observation.status()==PlayerSnapshot.Status.REJECTED||observation.status()==PlayerSnapshot.Status.DEPARTED)
                            throw new IOException("独立玩家身份或状态被拒绝");
                        if(observation.status()==PlayerSnapshot.Status.CAPTURED&&connected(mc)){
                            request=fabric.captureSession(plan.frame().positions()).toCompletableFuture();
                            phase=Phase.VERIFYING;
                        }
                    }
                }
                case VERIFYING -> {
                    if(expired()||!connected(mc))throw new IOException("独立连接在联合复核前丢失");
                    if(!request.isDone())return;
                    var captured=(Optional<?>)request.join();
                    if(captured.isEmpty()||!(captured.get() instanceof FrozenSession frame)
                            ||!frame.player().id().equals(plan.frame().player().id())||frame.player().gameTime()!=plan.frame().player().gameTime()
                            ||!frame.positions().equals(plan.frame().positions()))throw new IOException("完整冻结帧复核拒绝");
                    request=((FabricProcessBackend.Link)host).apply(TickCommand.RESUME).toCompletableFuture();phase=Phase.RESUMING;
                }
                case RESUMING -> {
                    if(expired()||!connected(mc))throw new IOException("独立连接在放行前丢失");
                    if(!request.isDone())return;
                    var clock=(ClockBridge.State)request.join();request=null;
                    if(!clock.accepted()||clock.frozen())throw new IOException("原版模拟放行拒绝");
                    lastClock=clock;
                    phase=Phase.RUNNING;
                    message("独立 Fabric 原版实验已就绪。/oleland independent exit 离开至标题；不会自动连接原服。");
                }
                case RUNNING -> {
                    if(activePaper()){
                        requireUnchangedSource(mc);
                        if(run.isRetired()||!(host instanceof PlatformProcessBackend.Link platform)
                                ||!platform.readyForNativePhase()||platform.readyForLogin()){
                            stop(mc,false);
                        }
                    }else if(!connected(mc)||run.isRetired())stop(mc,false);
                }
                case STOPPING -> {
                    if(run!=null?run.isRetired():preparation==null||preparationCleanup!=null&&preparationCleanup.isDone()){
                        if(preparationCleanup!=null)try{preparationCleanup.join();}
                        catch(CompletionException failure){message("未启动实验目录已保留: "+failure.getCause());}
                        if(worker!=null)worker.shutdown();
                        worker=null;preparation=null;preparationCleanup=null;run=null;host=null;plan=null;request=null;port=0;departingConnection=null;departingLevel=null;terrainPrompt=null;terrainBack=null;
                        lastTrace=null;lastClock=null;signalPoints=List.of();readingSignals=readingSignalExplicit=readingClock=false;pendingSignal=null;savingArchive=false;
                        lastPaperPhase=null;paperPhaseRequest=false;
                        phase=Phase.IDLE;
                    }
                }
                default -> {}
            }
        }catch(Exception failure){
            message("实验未能完成: "+failure.getMessage());
            stop(mc,!activePaper()&&connected(mc));
        }
    }

    public static PaperActivePlan.Reading paperPhaseReading(){return lastPaperPhase;}

    private static void reportPaperPhase(PaperActivePlan.Reading reading){
        lastPaperPhase=reading;
        var proof=reading.proof();
        message("Paper 原生 @GT "+proof.gameTime()+" 区块("+proof.x()+","+proof.z()+")：计划刻 "+proof.ticks()
                +"，事件 "+proof.events()+"，运动活塞 "+proof.movingPistons()+"，SHA-256 "+proof.sha256());
    }

    public static int readPaperPhase(){
        if(phase!=Phase.RUNNING||!activePaper()||!(host instanceof PlatformProcessBackend.Link platform)){
            message("没有运行中的冻结 Paper 活跃相位");return 0;
        }
        if(paperPhaseRequest){message("上一条原生相位请求仍在执行");return 0;}
        paperPhaseRequest=true;
        platform.readActivePhase().whenComplete((reading,error)->Minecraft.getInstance().execute(()->{
            if(phase!=Phase.RUNNING||host!=platform)return;
            paperPhaseRequest=false;
            try{requireUnchangedSource(Minecraft.getInstance());}
            catch(IOException changed){stop(Minecraft.getInstance(),false);return;}
            if(error==null)reportPaperPhase(reading);
            else{message("Paper 原生读取失败: "+error.getMessage());stop(Minecraft.getInstance(),false);}
        }));
        return 1;
    }

    private static int stepPaperPhase(TickCommand command){
        if(command.kind()!=TickCommand.Kind.STEP||command.value()<1||command.value()>100){
            message("此限定 Paper 相位只允许冻结单步 1–100 刻；不允许恢复或改变速率");return 0;
        }
        if(paperPhaseRequest){message("上一条原生相位请求仍在执行");return 0;}
        var platform=(PlatformProcessBackend.Link)host;
        paperPhaseRequest=true;
        CompletableFuture.supplyAsync(()->{
            try{
                var start=platform.readClock().toCompletableFuture().get(10,TimeUnit.SECONDS);
                if(!start.frozen()||start.stepping())throw new IOException("Paper phase already stepping or not frozen");
                long expected=Math.addExact(start.gameTime(),command.value());
                var accepted=platform.apply(command).toCompletableFuture().get(10,TimeUnit.SECONDS);
                if(!accepted.accepted())throw new IOException("Native Paper rejected bounded step");
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                while(true){
                    var actual=platform.readClock().toCompletableFuture().get(10,TimeUnit.SECONDS);
                    if(actual.frozen()&&!actual.stepping()&&actual.gameTime()==expected)break;
                    if(actual.gameTime()>expected||System.nanoTime()-until>=0)throw new IOException("Native Paper phase step diverged");
                    Thread.sleep(20);
                }
                var reading=platform.readActivePhase().toCompletableFuture().get(10,TimeUnit.SECONDS);
                if(reading.proof().gameTime()!=expected)throw new IOException("Native Paper proof time differs from step");
                return reading;
            }catch(Exception failure){throw new CompletionException(failure);}
        },worker).whenComplete((reading,error)->Minecraft.getInstance().execute(()->{
            if(phase!=Phase.RUNNING||host!=platform)return;
            paperPhaseRequest=false;
            try{requireUnchangedSource(Minecraft.getInstance());}
            catch(IOException changed){stop(Minecraft.getInstance(),false);return;}
            if(error==null)reportPaperPhase(reading);
            else{message("Paper 原生步进未完成: "+error.getMessage());stop(Minecraft.getInstance(),false);}
        }));
        return 1;
    }

    public static int clock(TickCommand command){
        if(VanillaExperiment.busy())return VanillaExperiment.clock(command);
        if(phase!=Phase.RUNNING||run==null){message("实验尚未就绪");return 0;}
        if(activePaper())return stepPaperPhase(command);
        if(!run.profile().capabilities().contains(ExecutionBackend.Capability.GLOBAL_CLOCK)){
            message("此核心有独立区域时钟，不支持全局暂停、步进或恢复");return 0;
        }
        CompletionStage<?> reply;
        if(host instanceof FabricProcessBackend.Link fabric)reply=fabric.apply(command);
        else if(host instanceof PlatformProcessBackend.Link platform)reply=platform.apply(command);
        else return 0;
        var owner=host;
        reply.whenComplete((state,error)->Minecraft.getInstance().execute(()->{
            if(phase!=Phase.RUNNING||owner!=host)return;
            if(error==null&&state instanceof ClockBridge.State clock)lastClock=clock;
            message(error==null?String.valueOf(state):"原版时钟请求失败: "+error.getMessage());
        }));
        return 1;
    }

    /** Persist the current native independent world, not the source embedded
     * archive. Capture is accepted only at one frozen owner-thread boundary. */
    public static int saveArchive(String requested,int radius){
        Minecraft mc=Minecraft.getInstance();
        if(phase!=Phase.RUNNING||!(host instanceof FabricProcessBackend.Link owner)||plan==null||plan.frame()==null
                ||!connected(mc)||mc.player==null||savingArchive){
            message("仅在已就绪且未保存中的独立 Fabric 实验内创建检查点");return 0;
        }
        final Path file;final String review=plan.review();
        try{
            if(radius<1||radius>3)throw new IllegalArgumentException("Radius must be 1..3");
            file=directory(mc).resolve(name(requested)+".oleland");digest(review);
        }catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        if(Files.exists(file,LinkOption.NOFOLLOW_LINKS)){message("检查点已存在，不覆盖");return 0;}
        var center=mc.player.chunkPosition();
        var positions=new ArrayList<ChunkBatch.Position>();
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++)
            positions.add(new ChunkBatch.Position(center.x+dx,center.z+dz));
        savingArchive=true;
        owner.readClock().thenCompose(clock->{
            if(!clock.frozen()||clock.stepping())return CompletableFuture.failedFuture(new IOException("先暂停原版世界"));
            return owner.captureSession(positions);
        }).whenComplete((result,error)->mc.execute(()->{
            if(host!=owner||phase!=Phase.RUNNING)return;
            if(error!=null||result==null||result.isEmpty()){
                savingArchive=false;message("检查点拒绝: "+(error==null?"原版冻结状态不完整":error.getMessage()));return;
            }
            var frozen=result.get();
            Thread.startVirtualThread(()->{
                try{
                    Files.createDirectories(file.getParent());SessionArchive.writeNew(file,review,frozen);
                    message("已保存当前独立世界 "+frozen.positions().size()+" 区块 @GT "+frozen.player().gameTime()+" : "+file.getFileName());
                }catch(Exception failure){message("检查点写入失败（不覆盖）: "+failure.getMessage());}
                finally{mc.execute(()->{if(host==owner)savingArchive=false;});}
            });
        }));
        return 1;
    }

    public static boolean recording(){
        return phase==Phase.RUNNING&&host instanceof FabricProcessBackend.Link&&run!=null
                &&run.profile().capabilities().contains(ExecutionBackend.Capability.SIGNAL_RECORDER);
    }

    public static SignalTrace signalTrace(){return lastTrace;}
    public static ClockBridge.State signalClock(){return lastClock;}

    public static int toggleSignal(int x,int y,int z){
        if(!recording()){message("当前独立核心未协商原版波形记录");return 0;}
        try{
            var point=new SignalTrace.Point(x,y,z);
            var points=new ArrayList<>(signalPoints);
            if(!points.remove(point))points.add(point);
            return configureSignals(SignalTrace.validatePoints(points));
        }catch(IllegalArgumentException invalid){message(invalid.getMessage());return 0;}
    }
    public static int clearSignals(){return configureSignals(List.of());}

    private static int configureSignals(List<SignalTrace.Point> points){
        return signalRequest(link->link.configureSignals(points),trace->{
            signalPoints=trace.points();
            message("原版信号采样 "+trace.points().size()+"/4；重新开始同刻记录");
        },true);
    }

    public static int readSignals(){
        return signalRequest(FabricProcessBackend.Link::readSignals,trace->{
            var frames=trace.frames();
            if(frames.isEmpty()){message("尚无真实信号记录");return;}
            var latest=frames.getLast();
            var line=new StringBuilder("GT ").append(latest.gameTime()).append(" / ").append(frames.size()).append(" frames");
            for(int i=0;i<trace.points().size();i++){
                var p=trace.points().get(i);var sample=latest.samples().get(i);
                line.append(" | ").append(i+1).append(" ").append(p.x()).append(",").append(p.y()).append(",").append(p.z())
                        .append("=").append(!sample.loaded()?"未加载":!sample.known()?"未知":sample.power());
            }
            message(line.toString());
        },true);
    }

    /** Lightweight UI polling. A slow bridge can never queue more than one trace
     * and one clock observation; neither loads terrain nor advances the world. */
    public static void pollSignals(){
        if(!recording())return;
        signalRequest(FabricProcessBackend.Link::readSignals,trace->{},false);
        if(readingClock)return;
        var owner=(FabricProcessBackend.Link)host;
        readingClock=true;
        owner.readClock().whenComplete((clock,error)->Minecraft.getInstance().execute(()->{
            if(owner!=host||phase!=Phase.RUNNING)return;
            readingClock=false;
            if(error==null)lastClock=clock;
        }));
    }

    private static int signalRequest(java.util.function.Function<FabricProcessBackend.Link,CompletionStage<SignalTrace>> operation,
                                     java.util.function.Consumer<SignalTrace> handled,boolean explain){
        if(!recording()){
            if(explain)message("原版信号桥未就绪");
            return 0;
        }
        if(readingSignals){
            // A click/command may wait behind the panel's read-only poll,
            // never behind another explicit reconfiguration computed from old points.
            if(explain&&!readingSignalExplicit&&pendingSignal==null){
                pendingSignal=()->signalRequest(operation,handled,true);return 1;
            }
            if(explain)message("信号桥正在处理另一个操作，请稍后重试");
            return 0;
        }
        var owner=(FabricProcessBackend.Link)host;
        readingSignals=true;readingSignalExplicit=explain;
        try{
            operation.apply(owner).whenComplete((trace,error)->Minecraft.getInstance().execute(()->{
                if(owner!=host||phase!=Phase.RUNNING)return;
                readingSignals=readingSignalExplicit=false;
                var next=pendingSignal;pendingSignal=null;
                try{
                    if(error!=null){if(explain)message("原版信号请求失败: "+error.getMessage());return;}
                    lastTrace=trace;signalPoints=trace.points();
                    handled.accept(trace);
                }finally{if(next!=null)next.run();}
            }));
        }catch(RuntimeException failed){
            readingSignals=readingSignalExplicit=false;if(explain)message("原版信号请求失败: "+failed.getMessage());return 0;
        }
        return 1;
    }

    public static int exportSignals(String requested){
        final Path file;
        try{file=directory(Minecraft.getInstance()).resolve("traces").resolve(name(requested)+".csv");}
        catch(RuntimeException invalid){message(invalid.getMessage());return 0;}
        return signalRequest(FabricProcessBackend.Link::readSignals,trace->{
            if(trace.frames().isEmpty()){message("没有可导出的实际游戏刻");return;}
            Thread.startVirtualThread(()->{
                try{
                    var csv=new StringBuilder("game_time,channel,x,y,z,block,loaded,known,power\n");
                    for(var frame:trace.frames())for(int i=0;i<trace.points().size();i++){
                        var point=trace.points().get(i);var sample=frame.samples().get(i);
                        csv.append(frame.gameTime()).append(',').append(i+1).append(',').append(point.x())
                                .append(',').append(point.y()).append(',').append(point.z()).append(',').append(sample.block())
                                .append(',').append(sample.loaded()).append(',').append(sample.known()).append(',');
                        if(sample.known())csv.append(sample.power());
                        csv.append('\n');
                    }
                    Files.createDirectories(file.getParent());
                    Files.writeString(file,csv,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
                    message("已导出 "+trace.frames().size()+" 个真实游戏刻: "+file.getFileName());
                }catch(IOException failure){message("信号导出失败（不会覆盖）: "+failure.getMessage());}
            });
        },true);
    }

    public static int openSignalUi(){
        if(!recording()){message("当前核心没有协商原版波形记录；Paper/Folia 请用区域 observe");return 0;}
        var mc=Minecraft.getInstance();
        mc.setScreen(new io.github.kelemiao.oleland.ui.IndependentSignalScreen(mc.screen));
        return 1;
    }

    public static int observe(int x,int y,int z){
        if(phase!=Phase.RUNNING||!(host instanceof PlatformProcessBackend.Link platform)
                ||!run.profile().capabilities().contains(ExecutionBackend.Capability.REGION_OBSERVATION)){
            message("这个实验未协商区域点观测");return 0;
        }
        if(activePaper()&&(paperPhaseRequest||lastPaperPhase==null||(x>>4)!=lastPaperPhase.proof().x()||(z>>4)!=lastPaperPhase.proof().z())){
            message("Paper 活跃相位只能观测已证明的单区块");return 0;
        }
        var owner=host;
        try{platform.observe(new SignalTrace.Point(x,y,z)).whenComplete((reading,error)->Minecraft.getInstance().execute(()->{
                if(phase!=Phase.RUNNING||host!=owner)return;

                message(error==null?String.valueOf(reading):"区域点观测失败: "+error.getMessage());
        }));return 1;}
        catch(IllegalArgumentException invalid){message(invalid.getMessage());return 0;}
    }

    public static int exit(){
        if(VanillaExperiment.busy())return VanillaExperiment.exit();
        if(PreservedFabricFork.busy())return PreservedFabricFork.exit();
        if(!busy()){message("没有运行中的独立实验");return 0;}
        stop(Minecraft.getInstance(),!activePaper()&&connected(Minecraft.getInstance()));return 1;
    }
    private static void stop(Minecraft mc,boolean disconnect){
        if(phase==Phase.IDLE||phase==Phase.STOPPING)return;
        if(terrainPrompt!=null){
            if(mc.screen==terrainPrompt)mc.setScreen(mc.level==departingLevel&&mc.getConnection()==departingConnection?terrainBack:null);
            terrainPrompt=null;terrainBack=null;
        }
        phase=Phase.STOPPING;
        if(run!=null)run.close();
        else if(preparation!=null)retirePreparation();
        if(disconnect&&connected(mc)){
            if(mc.level!=null)mc.level.disconnect(Component.literal("Leaving the independent Oleland experiment"));
            mc.disconnect(new TitleScreen(),false,false);
        }
    }
    public static void shutdown(){
        PreservedFabricFork.shutdown();
        VanillaExperiment.shutdown();
        if(run!=null){
            run.close();
            try{if(!run.awaitRetired(DedicatedBackend.SHUTDOWN_WAIT_MILLIS))OlelandClient.LOGGER.warn("Independent server retirement is still pending");}
            catch(Exception failure){OlelandClient.LOGGER.warn("Independent server cleanup failed",failure);}
        }else if(preparation!=null){
            var owner=worker;
            var cleanup=retirePreparation();
            // Do not shut the executor before its physical producer can schedule cleanup.
            cleanup.whenComplete((unused,failure)->{if(owner!=null)owner.shutdown();});
            try{cleanup.get(DedicatedBackend.SHUTDOWN_WAIT_MILLIS,TimeUnit.MILLISECONDS);}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            catch(Exception failure){OlelandClient.LOGGER.warn("Independent unlaunched preparation retirement pending or retained",failure);}
            return;
        }
        if(worker!=null)worker.shutdown();
    }
}
