import io.github.kelemiao.oleland.kernel.execution.*;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual installed official platform launch. Requires the reviewed installation digest. */
public final class PlatformProcessTest {
    private static <T>T get(CompletionStage<T> task) throws Exception {
        return task.toCompletableFuture().get(12,TimeUnit.SECONDS);
    }
    static void check(boolean valid,String message) { if(!valid)throw new AssertionError(message); }

    static long step(PlatformProcessBackend.Link link,long time,int count) throws Exception {
        check(get(link.apply(TickCommand.step(count))).accepted(),"step rejected");
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(16);
        while(System.nanoTime()<deadline) {
            var clock=get(link.readClock());
            if(clock.gameTime()==time+count && clock.frozen() && !clock.stepping()) return clock.gameTime();
            Thread.sleep(80);
        }
        throw new AssertionError("step did not settle at " + (time+count)+" "+get(link.readClock()));
    }

    public static void main(String[] args) throws Exception {
        if(args.length!=4 && args.length!=6)throw new IllegalArgumentException("(inspect|run) PAPER|FOLIA TEMPLATE BRIDGE [DIGEST RUN_PARENT]");
        var kind=ServerInstallation.Kind.valueOf(args[1]);
        check(kind==ServerInstallation.Kind.PAPER||kind==ServerInstallation.Kind.FOLIA,"not a platform");
        var java=Path.of(ProcessHandle.current().info().command().orElseThrow());
        var reviewed=ServerInstallation.inspect(kind,java,Path.of(args[2]),Path.of(args[3]),2048);
        reviewed.fileDigests().forEach((p,h)->System.out.println(h+"  "+p));
        System.out.println("sha256="+reviewed.summary().digest());
        if(args[0].equals("inspect")) return;
        check(args[0].equals("run") && args.length==6,"invalid test operation");
        var stage=reviewed.stage(Path.of(args[5]),args[4]);
        System.out.println("stage="+stage.directory());
        var fixtureReady=new AtomicBoolean();
        var ownershipSeparation=new AtomicBoolean();
        var backend=new PlatformProcessBackend(stage,line->{
            System.out.println(line);
            if(line.contains("OLELAND PLATFORM FIXTURE ready"))fixtureReady.set(true);
            if(line.contains("OLELAND PLATFORM FIXTURE point=") && line.contains("ownsOther=false"))ownershipSeparation.set(true);
        });
        boolean paper=kind==ServerInstallation.Kind.PAPER;
        check(backend.profile().capabilities().contains(ExecutionBackend.Capability.GLOBAL_CLOCK)==paper,"false capability");
        check(backend.profile().scheduling()==(paper?ExecutionBackend.Scheduling.SINGLE:ExecutionBackend.Scheduling.REGIONS),"wrong scheduler");
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.REGION_OBSERVATION);
            PlatformProcessBackend.Link link;
            try(run){
                link=run.host();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(125);
                while(!link.readyForLogin()||!fixtureReady.get()) {
                    if(run.isRetired()||link.failure()!=null||System.nanoTime()>=deadline)
                        throw new AssertionError("Platform failed to boot/seed", link.failure());
                    Thread.sleep(50);
                }
                var first=new SignalTrace.Point(1,64,1);
                var second=new SignalTrace.Point(1025,64,1);
                var a=get(link.observe(first));
                var b=get(link.observe(second));
                check(a.owned()&&a.sample().block().equals("minecraft:redstone_block")&&a.sample().power()==15,"first probe "+a);
                check(b.owned()&&b.sample().block().equals("minecraft:redstone_lamp")&&b.sample().power()==0,"second probe "+b);
                var unloaded=get(link.observe(new SignalTrace.Point(10_000_000,64,-10_000_000)));
                check(!unloaded.sample().loaded()&&unloaded.observedGameTime()==-1,"unloaded probe "+unloaded);
                System.out.println("PASS "+kind+" two actual owned block reads + unloaded reading; "+a+"; "+b);
                if(paper){
                    var clock=get(link.apply(TickCommand.PAUSE));
                    check(clock.frozen(),"Paper clock did not freeze");
                    Thread.sleep(700);
                    var afterFreeze=get(link.readClock());
                    check(afterFreeze.gameTime()==clock.gameTime(),"Paper clock drift while frozen: before="+clock+" after="+afterFreeze);
                    long time=clock.gameTime();
                    for(int n:new int[]{1,10,100})time=step(link,time,n);
                    check(get(link.apply(TickCommand.rate(10))).rate()==10,"Paper rate");
                    check(get(link.apply(TickCommand.rate(20))).rate()==20,"Paper rate restore");
                    check(!get(link.apply(TickCommand.RESUME)).frozen(),"Paper resume");
                    Thread.sleep(400);
                    check(get(link.readClock()).gameTime()>time,"Paper not advancing");
                    System.out.println("PASS Paper native tick manager exact 1/10/100, freeze/rate/resume");
                } else {
                    check(ownershipSeparation.get(),"Folia fixture did not demonstrate separate region ownership");
                    check(!link.control(TickCommand.PAUSE),"Folia accepted global clock");
                    try { link.apply(TickCommand.step(1)); throw new AssertionError("Folia global step admitted"); }
                    catch(UnsupportedOperationException expected){}
                    try { link.readClock(); throw new AssertionError("Folia global clock read admitted"); }
                    catch(UnsupportedOperationException expected){}
                    System.out.println("PASS Folia distinct region ownership, global freeze/step/read refused");
                }
            }finally{check(run.awaitRetired(30000),"Platform process not retired");}
            try{get(link.observe(new SignalTrace.Point(1,64,1)));throw new AssertionError("stale regional request admitted");}
            catch(ExecutionException expected){check(expected.getCause() instanceof RejectedExecutionException,"unexpected late response");}
            check(get(link.termination()) instanceof Process child && child.exitValue()==0,"unclean platform exit");
            System.out.println("PASS "+kind+" process reaped, stale observation rejected");
        }
    }
}
