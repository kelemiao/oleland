import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeStaticTerrain;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual Fabric archive to independent official Paper and Folia terrain-only import. */
public final class PlatformTerrainTest {
    private static final UUID SYNTHETIC=UUID.fromString("001b8ef6-daa3-3fb1-9553-fbabe7f0e75d");
    private static final StaticTerrainPlan.Scope SCOPE=StaticTerrainPlan.Scope.TERRAIN_ONLY_DISCARD_PLAYER_AND_WORLD_PHASE;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static <T>T get(CompletionStage<T> stage)throws Exception{return stage.toCompletableFuture().get(20,TimeUnit.SECONDS);}
    private static void assertRecipe(ServerInstallation.Stage stage)throws Exception{
        var file=stage.directory().resolve("server.properties");var p=new Properties();
        try(var input=Files.newInputStream(file)){p.load(input);}
        check("true".equals(p.getProperty("online-mode"))&&"127.0.0.1".equals(p.getProperty("server-ip"))
                &&"true".equals(p.getProperty("white-list"))&&"true".equals(p.getProperty("enforce-whitelist")),
                "Unexpected network/login settings");
        check(Files.readString(stage.directory().resolve("whitelist.json")).equals("[]"),"Default terrain scope allowed login");
        check(!Files.exists(stage.directory().resolve("world/level.dat"))&&!Files.exists(stage.directory().resolve("world/playerdata"))
                &&!Files.exists(stage.directory().resolve("world/entities"))&&!stage.terrain().isEmpty(),"Not a fresh static region stage");
    }
    private static void checkTarget(ServerInstallation installation,Path pool,StaticTerrainPlan plan)throws Exception{
        var digest=installation.summary().digest();
        check(!digest.equals(plan.sourceReview()),"Source/target review conflated");
        // Source review cannot authorize a different target installation.
        try{installation.stageStaticTerrain(pool,plan.sourceReview(),plan);throw new AssertionError("Source digest admitted target");}
        catch(IOException expected){}
        var tampered=installation.stageStaticTerrain(pool,digest,plan);
        assertRecipe(tampered);
        Path region=Files.list(tampered.directory().resolve("world/region")).findFirst().orElseThrow();
        Files.write(region,new byte[]{1},StandardOpenOption.APPEND);
        var bad=new PlatformProcessBackend(tampered,System.out::println);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(bad,executor,ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT);
            try(run){try{run.host();throw new AssertionError("Tampered region launched");}
                catch(CompletionException expected){check(expected.getCause()!=null,"No launch failure");}}
            finally{check(run.awaitRetired(30000),"Tampered stage did not retire");}
        }
        check(!Files.exists(tampered.directory().resolve("world/level.dat")),"Tampered stage created a world");
        System.out.println("PASS pinned region tamper refused before launch "+installation.summary().kind());
        var stage=installation.stageStaticTerrain(pool,digest,plan);
        assertRecipe(stage);System.out.println("stage="+stage.directory()+" targetReview="+digest);
        var backend=new PlatformProcessBackend(stage,System.out::println);
        check(backend.profile().capabilities().contains(ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT),"Missing static terrain capability");
        check(backend.profile().capabilities().contains(ExecutionBackend.Capability.GLOBAL_CLOCK)==(installation.summary().kind()==ServerInstallation.Kind.PAPER),
                "False global clock capability");
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT);
            PlatformProcessBackend.Link link;
            try(run){
                link=run.host();long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
                while(!link.readyForLogin()){
                    if(link.failure()!=null||run.isRetired()||System.nanoTime()>until)
                        throw new AssertionError("Native static terrain proof/boot failed",link.failure());
                    Thread.sleep(50);
                }
                var a=get(link.observe(new SignalTrace.Point(-524,64,676)));
                var b=get(link.observe(new SignalTrace.Point(500,64,676)));
                check(a.owned()&&a.sample().block().equals("minecraft:gold_block")&&b.owned()
                        &&b.sample().block().equals("minecraft:redstone_block")&&b.sample().power()==15,"Actual imported marker missing "+a+" "+b);
                System.out.println("PASS "+installation.summary().kind()+" exact native section/biome/container proof and actual marker observations "+a+" "+b);
                if(installation.summary().kind()==ServerInstallation.Kind.FOLIA){
                    check(!link.control(TickCommand.PAUSE),"Folia global clock admitted");
                    try{link.readClock();throw new AssertionError("Folia global clock read admitted");}catch(UnsupportedOperationException expected){}
                }
            }finally{check(run.awaitRetired(30000),"Static platform process not retired");}
            check(get(link.termination()) instanceof Process process&&!process.isAlive()&&process.exitValue()==0,"Static platform exit");
            System.out.println("PASS "+installation.summary().kind()+" terrain-only child retired, no native login");
        }
    }
    public static void main(String[]args)throws Exception{
        if(args.length!=11&&args.length!=12&&args.length!=13)throw new IllegalArgumentException("JAVA SOURCE PORT SOURCE_TEMPLATE SOURCE_BRIDGE PAPER_TEMPLATE FOLIA_TEMPLATE PLATFORM_BRIDGE WORK ACTIVE_ARCHIVE ACTIVE_REVIEW");
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
        var java=Path.of(args[0]);var source=Path.of(args[1]);int port=Integer.parseInt(args[2]);
        var review=ServerInstallation.inspect(ServerInstallation.Kind.FABRIC,java,Path.of(args[3]),Path.of(args[4]),2048).summary().digest();
        var work=Path.of(args[8]);var scratch=Files.createDirectories(work.resolve("regions-scratch"));
        var captured=PlayerProcessTest.staticTerrain(java,source,port);
        var archive=work.resolve("actual-static-native.oleland");
        SessionArchive.writeNew(archive,review,captured.frame());
        System.out.println("Actual native source archive review="+review+" path="+archive);
        try{NativeStaticTerrain.prepareArchive(archive,"0".repeat(64),SYNTHETIC,captured.registries(),scratch,SCOPE);
            throw new AssertionError("Incorrect source review accepted");}
        catch(IOException expected){System.out.println("PASS wrong source archive review rejected");}
        boolean purpur=args.length==13;
        boolean gameplay=args.length>=12&&(args[11].equals("gameplay")||args[11].equals("all-player")||args[11].equals("purpur-state")||args[11].equals("purpur-all"));
        boolean all=gameplay&&(args[11].equals("all-player")||args[11].equals("purpur-all"));
        if(purpur&&!gameplay)throw new IllegalArgumentException("Purpur requires reviewed explicit gameplay mode");
        if(purpur){
            try{ServerInstallation.inspect(ServerInstallation.Kind.PAPER,java,Path.of(args[12]),Path.of(args[7]),2048);
                throw new AssertionError("Purpur disguised as Paper");}catch(IOException expected){}
            try{ServerInstallation.inspect(ServerInstallation.Kind.PURPUR,java,Path.of(args[5]),Path.of(args[7]),2048);
                throw new AssertionError("Paper disguised as Purpur");}catch(IOException expected){}
            System.out.println("PASS opposite native platform launcher identity refused before stage");
        }
        boolean bag=gameplay||args.length==12&&args[11].equals("backpack");
        var mode=gameplay?StaticTerrainPlan.Scope.TERRAIN_WITH_GAMEPLAY_DISCARD_WORLD_PHASE:StaticTerrainPlan.Scope.TERRAIN_WITH_BACKPACK_DISCARD_OTHER_PLAYER_AND_WORLD_PHASE;
        if(!bag)try{NativeStaticTerrain.prepareArchive(Path.of(args[9]),args[10],SYNTHETIC,captured.registries(),scratch,SCOPE);
            throw new AssertionError("Active actual terrain archive accepted");}
        catch(IOException expected){System.out.println("PASS actual prior active machine archive refused: "+expected.getMessage());}
        var landing=new StaticTerrainPlan.Landing(-520,-60,680);
        try{NativeStaticTerrain.prepareArchive(archive,review,SYNTHETIC,captured.registries(),scratch,SCOPE,new StaticTerrainPlan.Landing(-520,65,680));
            throw new AssertionError("Unsafe native landing accepted");}
        catch(IOException expected){System.out.println("PASS missing source floor rejected");}
        var plan=NativeStaticTerrain.prepareArchive(archive,review,SYNTHETIC,captured.registries(),scratch,SCOPE,landing);
        check(landing.equals(plan.landing()),"Lost explicit landing");
        check(plan.chunks().size()==2&&plan.sourceHadContext(),"Missing static plan");
        System.out.println("TERRAIN-ONLY source player/world phase explicitly not imported, chunk proofs="+plan.chunks());
        if(bag){
            var full=NativeStaticTerrain.prepareArchive(archive,review,SYNTHETIC,captured.registries(),scratch,
                    mode,landing);
            if(gameplay){
                var g=full.gameplay();check(g!=null&&g.held()==6&&g.profile().equals(SYNTHETIC)
                        &&Arrays.equals(g.payload(),captured.frame().player().inventory()),"Native gameplay payload changed");
                var nativeTag=io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.verify(g,captured.registries()).canonical();
                var reordered=new net.minecraft.nbt.CompoundTag();
                var keys=new ArrayList<>(nativeTag.keySet());keys.sort(Comparator.reverseOrder());
                for(var key:keys)reordered.put(key,nativeTag.get(key).copy());
                check(g.proof().equals(io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.proof(g.profile(),g.held(),reordered)),
                        "Native proof depends on implementation-specific compound ordering");
                check(!g.proof().equals(io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.proof(g.profile(),(g.held()+1)%9,reordered)),
                        "Native proof lost selected slot");
                var fields=reordered.getCompoundOrEmpty(io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.STATE);
                fields.putInt("XpTotal",134);
                check(!g.proof().equals(io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.proof(g.profile(),g.held(),reordered)),
                        "Native proof lost gameplay value");
                try{io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.verify(new PlatformGameplay(g.profile(),g.held(),g.payload(),"a".repeat(64)),captured.registries());
                    throw new AssertionError("Forged canonical source proof accepted");}catch(IOException expected){}
                System.out.println("PASS canonical native proof stable under compound key order but identity/selected/typed values bound");
            }else check(full.backpack().slots().size()==5&&full.backpack().held()==6&&full.backpack().profile().equals(SYNTHETIC),"Original native backpack lost");
            try{NativeStaticTerrain.prepareArchive(archive,review,UUID.randomUUID(),captured.registries(),scratch,
                    mode,landing);
                throw new AssertionError("Different source identity accepted");}catch(IOException expected){}
            var nativeFrame=captured.frame();var p=nativeFrame.player();
            var raw=new java.io.DataInputStream(new java.io.ByteArrayInputStream(p.inventory()));
            var tag=net.minecraft.nbt.NbtIo.read(raw,net.minecraft.nbt.NbtAccounter.create(4L<<20));
            var inv=tag.getListOrEmpty("Inventory");var first=(net.minecraft.nbt.CompoundTag)inv.get(0);
            first.putString("id","minecraft:command_block");
            var badPlayer=new PlayerSnapshot(p.id(),p.gameTime(),p.x(),p.y(),p.z(),p.yaw(),p.pitch(),p.selected(),
                    io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.bytes(tag));
            var invalid=FrozenSession.capture(badPlayer,nativeFrame.context(),nativeFrame.positions(),(x,z)->nativeFrame.chunks().frames().stream()
                    .filter(c->c.x()==x&&c.z()==z).findFirst().orElseThrow());
            var badArchive=work.resolve("unrepresentable.oleland");SessionArchive.writeNew(badArchive,review,invalid);
            try{NativeStaticTerrain.prepareArchive(badArchive,review,SYNTHETIC,captured.registries(),scratch,
                    mode,landing);
                throw new AssertionError("Unsupported component/item silently imported");}catch(IOException expected){}
            if(gameplay){
                byte[] changed=Files.readAllBytes(archive);changed[changed.length-1]^=1;
                var tampered=work.resolve("changed-payload.oleland");Files.write(tampered,changed,StandardOpenOption.CREATE_NEW);
                try{NativeStaticTerrain.prepareArchive(tampered,review,SYNTHETIC,captured.registries(),scratch,mode,landing);
                    throw new AssertionError("Tampered native archive accepted");}catch(IOException expected){}
                var old=io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.decode(p.inventory(),captured.registries()).canonical().copy();
                old.remove(io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.STATE);
                try{io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.decode(new PlatformGameplay(SYNTHETIC,6,
                        io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.bytes(old)),captured.registries());throw new AssertionError("Legacy downgrade");}catch(IOException expected){}
                var extra=io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.decode(p.inventory(),captured.registries()).canonical().copy();
                extra.getCompoundOrEmpty(io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.STATE).putInt("permissionLevel",4);
                try{io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.decode(new PlatformGameplay(SYNTHETIC,6,
                        io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.bytes(extra)),captured.registries());throw new AssertionError("Unknown authority field");}catch(IOException expected){}
                var decorated=io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.decode(p.inventory(),captured.registries()).canonical().copy();
                var componentData=new net.minecraft.nbt.CompoundTag();componentData.put("minecraft:custom_data",new net.minecraft.nbt.CompoundTag());
                ((net.minecraft.nbt.CompoundTag)decorated.getListOrEmpty("Inventory").get(0)).put("components",componentData);
                try{io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.decode(new PlatformGameplay(SYNTHETIC,6,
                        io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.bytes(decorated)),captured.registries());throw new AssertionError("Nested item data admitted");}catch(IOException expected){}
                var nested=io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.decode(p.inventory(),captured.registries()).canonical().copy();
                var effect=(net.minecraft.nbt.CompoundTag)nested.getCompoundOrEmpty(io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.STATE)
                        .getListOrEmpty("Effects").get(0);
                for(int depth=0;depth<9;depth++){
                    var inner=new net.minecraft.nbt.CompoundTag();inner.putInt("duration",1200);effect.put("hidden_effect",inner);effect=inner;
                }
                try{io.github.kelemiao.oleland.kernel.nativeplay.NativePlatformGameplay.decode(new PlatformGameplay(SYNTHETIC,6,
                        io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData.bytes(nested)),captured.registries());throw new AssertionError("Unbounded hidden effect chains admitted");}catch(IOException expected){}
                System.out.println("PASS native gameplay archive tamper, legacy downgrade, unknown authority, nested components, hidden effect depth and unsupported item refused");
            }
            byte[] original=MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive));var oldLanding=plan;plan=full;
            for(var kind:purpur?List.of(ServerInstallation.Kind.PURPUR):List.of(ServerInstallation.Kind.PAPER,ServerInstallation.Kind.FOLIA)){
                var install=ServerInstallation.inspect(kind,java,Path.of(kind==ServerInstallation.Kind.PURPUR?args[12]:kind==ServerInstallation.Kind.PAPER?args[5]:args[6]),Path.of(args[7]),2048);
                try{install.stageStaticTerrain(work.resolve("wrong-profile"),install.summary().digest(),plan,UUID.randomUUID(),"OlelandProbe");
                    throw new AssertionError("Mismatched target identity accepted");}catch(IOException expected){}
                if(gameplay){
                    var tamperedStage=install.stageStaticTerrain(work.resolve(kind.name()+"-tampered-profile"),install.summary().digest(),plan,SYNTHETIC,"OlelandProbe");
                    Files.writeString(tamperedStage.directory().resolve("whitelist.json"),"[]",StandardOpenOption.TRUNCATE_EXISTING);
                    try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
                        var trial=BackendRun.start(new PlatformProcessBackend(tamperedStage,System.out::println),executor,ExecutionBackend.Capability.VERIFIED_GAMEPLAY);
                        try(trial){try{trial.host();throw new AssertionError("Tampered native authority stage launched");}catch(CompletionException expected){}}
                        finally{check(trial.awaitRetired(30000),"Tampered stage not retired");}
                    }
                    check(!Files.exists(tamperedStage.directory().resolve("world/level.dat")),"Tampered stage started native world");
                    System.out.println(kind+" PASS tampered production whitelist refused before actual native launch");
                }
                PlatformOfflineLandingTest.run(install,work.resolve(kind.name()),plan,java.toString());
                if(all){
                    var oldBag=NativeStaticTerrain.prepareArchive(archive,review,SYNTHETIC,captured.registries(),scratch,
                            StaticTerrainPlan.Scope.TERRAIN_WITH_BACKPACK_DISCARD_OTHER_PLAYER_AND_WORLD_PHASE,landing);
                    PlatformOfflineLandingTest.run(install,work.resolve(kind.name()+"-legacy-backpack"),oldBag,java.toString());
                    PlatformOfflineLandingTest.run(install,work.resolve(kind.name()+"-legacy-landing"),oldLanding,java.toString());
                    if(purpur)PlatformOfflineLandingTest.run(install,work.resolve("PURPUR-fresh"),null,java.toString());
                }
                if(purpur){
                    var reviewedAgain=ServerInstallation.inspect(ServerInstallation.Kind.PURPUR,java,Path.of(args[12]),Path.of(args[7]),2048);
                    check(install.summary().equals(reviewedAgain.summary())&&install.fileDigests().equals(reviewedAgain.fileDigests()),
                            "Purpur original template or files changed");
                    System.out.println("PASS exact reviewed Purpur original template/files intact with no world created");
                }
            }
            check(MessageDigest.isEqual(original,MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive))),"Source archive changed");
            System.out.println("PASS source archive unchanged; exact identities, separate layouts, source and "+(purpur?"reviewed Purpur":"two targets")+" retired");return;
        }
        var bridge=Path.of(args[7]);
        for(var kind:List.of(ServerInstallation.Kind.PAPER,ServerInstallation.Kind.FOLIA)){
            var template=Path.of(kind==ServerInstallation.Kind.PAPER?args[5]:args[6]);
            var reviewed=ServerInstallation.inspect(kind,java,template,bridge,2048);
            System.out.println("Reviewed target "+kind+" "+reviewed.summary().digest()+" files "+reviewed.fileDigests());
            checkTarget(reviewed,work.resolve(kind.name()),plan);
            if(args.length==12&&args[11].equals("offline-synthetic"))
                PlatformOfflineLandingTest.run(reviewed,work.resolve(kind.name()+"-offline-controls"),plan,java.toString());
        }
        System.out.println("PASS actual Fabric static archive to two official independent platforms (not player/world-phase continuation)");
    }
}
