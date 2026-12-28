import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePaperArchive;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual isolated Fabric archive -> exact approved Paper #133 active phase, with
 * native owner-thread per-tick source/target comparison. No target player login. */
public final class PaperActiveTest {
    private static final UUID SOURCE=UUID.fromString("001b8ef6-daa3-3fb1-9553-fbabe7f0e75d");
    private static final PaperActivePlan.Scope SCOPE=PaperActivePlan.Scope.FROZEN_SINGLE_CHUNK_BLOCK_PHASE_DISCARD_PLAYER;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static <T>T get(CompletionStage<T> stage)throws Exception{return stage.toCompletableFuture().get(20,TimeUnit.SECONDS);}
    private static void recipe(ServerInstallation.Stage stage)throws Exception{
        var props=new Properties();try(var in=Files.newInputStream(stage.directory().resolve("server.properties"))){props.load(in);}
        check("true".equals(props.getProperty("online-mode"))&&"127.0.0.1".equals(props.getProperty("server-ip"))
                &&"true".equals(props.getProperty("white-list"))&&"true".equals(props.getProperty("enforce-whitelist"))
                &&"-1".equals(props.getProperty("pause-when-empty-seconds")),"Unsafe native active recipe");
        check(Files.readString(stage.directory().resolve("whitelist.json")).equals("[]")
                &&!Files.exists(stage.directory().resolve("world/playerdata"))&&!Files.exists(stage.directory().resolve("world/level.dat")),
                "Active phase is not a clean no-player recipe");
    }
    private static void compareTarget(ServerInstallation target,Path pool,PaperActivePlan plan,List<PaperActivePlan.Reading> expected,int start)throws Exception{
        var digest=target.summary().digest();check(!digest.equals(plan.sourceReview()),"Conflated source/target approval");
        try{target.stageActivePaper(pool,plan.sourceReview(),plan);throw new AssertionError("Source review admitted target");}
        catch(IOException refused){}
        var stage=target.stageActivePaper(pool,digest,plan);recipe(stage);
        System.out.println("ACTIVE native Paper stage="+stage.directory()+" initial="+plan.initial().proof());
        var backend=new PlatformProcessBackend(stage,System.out::println);
        check(backend.profile().capabilities().contains(ExecutionBackend.Capability.ACTIVE_PAPER_PHASE)
                &&!backend.profile().capabilities().contains(ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT),"Wrong active capability");
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.ACTIVE_PAPER_PHASE);
            PlatformProcessBackend.Link link;
            try(run){
                link=run.host();long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
                while(!link.readyForNativePhase()){
                    if(link.failure()!=null||run.isRetired()||System.nanoTime()>deadline)throw new AssertionError("Native active Paper boot/proof failed",link.failure());
                    Thread.sleep(30);
                }
                check(!link.readyForLogin()&&!link.control(TickCommand.RESUME),"Active Paper player login or unbounded resume exposed");
                var clock=get(link.readClock());
                check(clock.frozen()&&!clock.stepping()&&clock.gameTime()==expected.get(start).proof().gameTime(),"Native Paper initial clock differs "+clock);
                for(int i=start;i<expected.size();i++){
                    var source=expected.get(i);
                    if(i!=start){
                        check(get(link.apply(TickCommand.step(1))).accepted(),"Native Paper actual step refused");
                        deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                        while(true){
                            var current=get(link.readClock());
                            if(current.frozen()&&!current.stepping()&&current.gameTime()==source.proof().gameTime())break;
                            if(current.gameTime()>source.proof().gameTime()||System.nanoTime()>deadline)
                                throw new AssertionError("Native Paper step time diverged "+current);
                            Thread.sleep(15);
                        }
                    }
                    var actual=get(link.readActivePhase());
                    check(source.equals(actual),"Native Paper active phase differs at tick "+i+" expected="+source+" actual="+actual);
                    System.out.println("PASS actual Paper/Fabric tick "+i+" exact context and native phase "+actual.proof());
                }
            }finally{check(run.awaitRetired(30000),"Actual Paper active child not retired");}
            check(get(link.termination()) instanceof Process p&&p.exitValue()==0,"Actual Paper active child nonzero exit");
        }
        System.out.println("PASS clean official Paper active phase from source tick "+start+", native no-player process retired");
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=11)throw new IllegalArgumentException("JAVA SOURCE PORT FABRIC_TEMPLATE FABRIC_BRIDGE PAPER_TEMPLATE FOLIA_TEMPLATE PLATFORM_BRIDGE WORK UNSUPPORTED_ARCHIVE UNSUPPORTED_REVIEW");
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
        var java=Path.of(args[0]);var source=Path.of(args[1]);int port=Integer.parseInt(args[2]);
        var fabricReview=ServerInstallation.inspect(ServerInstallation.Kind.FABRIC,java,Path.of(args[3]),Path.of(args[4]),2048).summary().digest();
        var work=Path.of(args[8]);var scratch=Files.createDirectories(work.resolve("scratch"));
        var captured=PlayerProcessTest.paperActive(java,source,port);
        var expected=new ArrayList<PaperActivePlan.Reading>();
        check(captured.frames().size()==13,"Missing actual negative native frames");
        for(var frame:captured.frames().subList(0,11)){
            var state=NativePaperArchive.readFrozenPhase(frame,captured.registries());expected.add(state);
            System.out.println("ACTUAL Fabric source phase "+state.proof());
        }
        check(expected.size()==11&&expected.getFirst().proof().ticks()>0&&expected.getFirst().proof().events()>0,
                "Actual source active event and scheduled tick absent");
        int moving=-1;for(int i=1;i<expected.size();i++)if(expected.get(i).proof().movingPistons()>0){moving=i;break;}
        check(moving>0,"Actual source moving piston phase never occurred");
        try{NativePaperArchive.prepareArchive(Path.of(args[9]),args[10],SOURCE,captured.registries(),scratch,SCOPE);throw new AssertionError("Unsupported actual broad active archive accepted");}
        catch(IOException refused){System.out.println("PASS unsupported actual broad archive refused "+refused.getMessage());}
        var initialArchive=work.resolve("native-active-initial.oleland");
        SessionArchive.writeNew(initialArchive,fabricReview,captured.frames().getFirst());
        try{NativePaperArchive.prepareArchive(initialArchive,"0".repeat(64),SOURCE,captured.registries(),scratch,SCOPE);throw new AssertionError("Wrong source review accepted");}
        catch(IOException refused){System.out.println("PASS wrong source Fabric review refused");}
        var plan=NativePaperArchive.prepareArchive(initialArchive,fabricReview,SOURCE,captured.registries(),scratch,SCOPE);
        var entityArchive=work.resolve("actual-unsupported-live-entity.oleland");
        SessionArchive.writeNew(entityArchive,fabricReview,captured.frames().get(11));
        try{NativePaperArchive.prepareArchive(entityArchive,fabricReview,SOURCE,captured.registries(),scratch,SCOPE);throw new AssertionError("Actual unsupported live entity admitted");}
        catch(IOException refused){check(refused.getMessage().contains("Non-player live entity"),"Unrelated entity refusal "+refused);System.out.println("PASS actual native live item entity refused explicitly");}
        var edgeArchive=work.resolve("actual-unsupported-cross-chunk.oleland");
        SessionArchive.writeNew(edgeArchive,fabricReview,captured.frames().get(12));
        try{NativePaperArchive.prepareArchive(edgeArchive,fabricReview,SOURCE,captured.registries(),scratch,SCOPE);throw new AssertionError("Actual cross-chunk piston phase admitted");}
        catch(IOException refused){check(refused.getMessage().contains("cross-chunk")||refused.getMessage().contains("bounded two-block"),"Unrelated cross-chunk refusal "+refused);System.out.println("PASS actual native cross-chunk piston chain refused explicitly");}
        var bridge=Path.of(args[7]);
        var paper=ServerInstallation.inspect(ServerInstallation.Kind.PAPER,java,Path.of(args[5]),bridge,2048);
        var folia=ServerInstallation.inspect(ServerInstallation.Kind.FOLIA,java,Path.of(args[6]),bridge,2048);
        try{folia.stageActivePaper(work.resolve("no-folia"),folia.summary().digest(),plan);throw new AssertionError("Folia global phase admitted");}
        catch(IOException refused){System.out.println("PASS Folia active phase refused before launch");}
        var bad=paper.stageActivePaper(work.resolve("tamper"),paper.summary().digest(),plan);
        var region=bad.directory().resolve("world/region").resolve(plan.region().name());
        Files.write(region,new byte[]{1},StandardOpenOption.APPEND);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(new PlatformProcessBackend(bad,System.out::println),executor,ExecutionBackend.Capability.ACTIVE_PAPER_PHASE);
            try(run){try{run.host();throw new AssertionError("Tampered active stage launched");}catch(CompletionException refused){}}
            finally{check(run.awaitRetired(30000),"Tampered active stage not retired");}
        }
        check(!Files.exists(bad.directory().resolve("world/level.dat")),"Tampered active target world created");
        System.out.println("PASS tampered native region refused before launch");
        compareTarget(paper,work.resolve("PAPER-initial"),plan,expected,0);
        var movingArchive=work.resolve("native-active-mid-piston.oleland");
        SessionArchive.writeNew(movingArchive,fabricReview,captured.frames().get(moving));
        var mid=NativePaperArchive.prepareArchive(movingArchive,fabricReview,SOURCE,captured.registries(),scratch,SCOPE);
        compareTarget(paper,work.resolve("PAPER-moving"),mid,expected,moving);
        System.out.println("PASS actual Fabric pending event/observer and mid-moving-piston archive -> official Paper, exact per-tick native phase");
    }
}