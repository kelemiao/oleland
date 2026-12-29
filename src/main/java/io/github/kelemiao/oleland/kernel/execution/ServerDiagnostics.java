package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.UUID;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Optional JDK-only tool in the client jar. No game/client classes or user session are loaded. */
public final class ServerDiagnostics {
    private ServerDiagnostics() {}

    public static void main(String[] args) throws Exception {
        if(args.length>0&&args[0].equals("session-info")){
            if(args.length!=4)throw new IllegalArgumentException("session-info ARCHIVE APPROVED_SHA256 UUID");
            var frame=SessionArchive.read(Path.of(args[1]),args[2],UUID.fromString(args[3]));
            System.out.printf("game=1.21.11 profile=%s gameTime=%d chunks=%d bytes=%d%n",
                    frame.player().id(),frame.player().gameTime(),frame.positions().size(),frame.chunks().size());
            return;
        }
        if(args.length>0&&(args[0].equals("session-capture")||args[0].equals("session-restore"))){
            runSessionCommand(args);
            return;
        }
        if(args.length>0&&(args[0].equals("custom-inspect")||args[0].equals("custom-probe"))){
            boolean probeCustom=args[0].equals("custom-probe");
            if(args.length!=(probeCustom?4:2))throw new IllegalArgumentException("custom-inspect DESCRIPTOR | custom-probe DESCRIPTOR APPROVED_DESCRIPTOR_SHA256 RUN_PARENT");
            var reviewed=CustomCoreReview.inspect(Path.of(args[1]),Path.of(ProcessHandle.current().info().command().orElseThrow()));
            System.out.printf("custom=%s adapted=%s launch=%s scheduling=%s capabilities=%s review=%s%n",
                    reviewed.name(),reviewed.adapted(),reviewed.launch(),reviewed.scheduling(),reviewed.capabilities(),reviewed.digest());
            if(!probeCustom)return;
            var stage=reviewed.stage(Path.of(args[3]),args[2]);
            var backend=reviewed.backend(stage,System.out::println);
            try(var loader=Executors.newVirtualThreadPerTaskExecutor()){runPlatform(backend,loader);}
            System.out.println("PASS explicitly reviewed known custom adapter native readiness and retreat; no player connected");
            return;
        }
        boolean inspect = args.length == 5 && "inspect".equals(args[0]);
        boolean probe = args.length == 7 && "probe".equals(args[0]);
        boolean trace = args.length >= 9 && args.length <= 8 + SignalTrace.CHANNELS && "trace".equals(args[0]);
        if (!inspect && !probe && !trace) throw new IllegalArgumentException(
                "(inspect|probe) (vanilla|fabric|paper|folia|purpur|neoforge) TEMPLATE HEAP_MIB (BRIDGE_JAR|-) [APPROVED_SHA256 RUN_PARENT]\n"
                        + "trace fabric TEMPLATE HEAP_MIB BRIDGE_JAR APPROVED_SHA256 RUN_PARENT (1|10|100) X,Y,Z [X,Y,Z ...]\n"
                        + "custom-inspect DESCRIPTOR | custom-probe DESCRIPTOR APPROVED_DESCRIPTOR_SHA256 RUN_PARENT");
        var kind = ServerInstallation.Kind.valueOf(args[1].toUpperCase(Locale.ROOT));
        int ticks = 0;
        List<SignalTrace.Point> points = List.of();
        if (trace) {
            if (kind != ServerInstallation.Kind.FABRIC) throw new IllegalArgumentException("Trace requires Fabric");
            ticks = TickCommand.step(Integer.parseInt(args[7])).value();
            var parsed = new ArrayList<SignalTrace.Point>();
            for (int i=8;i<args.length;i++) {
                var xyz=args[i].split(",",-1);
                if (xyz.length!=3) throw new IllegalArgumentException("Expected X,Y,Z");
                parsed.add(new SignalTrace.Point(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2])));
            }
            points=SignalTrace.validatePoints(parsed);
        }
        var java = Path.of(ProcessHandle.current().info().command().orElseThrow());
        var profile = ServerInstallation.inspect(kind, java, Path.of(args[2]),
                "-".equals(args[4]) ? null : Path.of(args[4]), Integer.parseInt(args[3]));
        var summary = profile.summary();
        System.out.printf("game=%s kind=%s loader=%s java=%s heapMiB=%d files=%d bytes=%d%n",
                summary.game(), kind, summary.loader(), summary.executable(), summary.heapMiB(), summary.fileCount(), summary.bytes());
        if (inspect) profile.fileDigests().forEach((name, digest) ->
                System.out.println(digest + "  " + name.replaceAll("\\p{Cntrl}", "?")));
        System.out.println("sha256=" + summary.digest());
        if (inspect) return;
        var stage = profile.stage(Path.of(args[6]), args[5]);
        System.out.println("work=" + stage.directory());
        var lines = new ArrayBlockingQueue<String>(32);
        Consumer<String> log = line -> {
            String bounded = line.substring(0, Math.min(512, line.length()));
            if (!lines.offer(bounded)) {
                lines.poll();
                lines.offer(bounded);
            }
        };
        try (var loader = Executors.newVirtualThreadPerTaskExecutor()) {
            if (trace) runTrace(FabricProcessBackend.instrumented(stage, log), loader, ticks, points);
            else if (kind == ServerInstallation.Kind.FABRIC) run(new FabricProcessBackend(stage, log, null), loader);
            else if (kind.platform())
                runPlatform(new PlatformProcessBackend(stage, log), loader);
            else run(new DedicatedBackend(stage, log), loader);
        } catch (Exception failure) {
            lines.forEach(System.err::println);
            throw failure;
        }
        System.out.println("PASS process exited cleanly");
    }

    /** Explicit, disposable online-player diagnostic only. No automatic game connection,
     * no real world access, and no modification of a template or account. */
    private static void runSessionCommand(String[] args)throws Exception{
        boolean capture=args[0].equals("session-capture");
        if((capture&&(args.length<10||args.length>9+ChunkBatch.MAX_CHUNKS))||(!capture&&args.length!=10))
            throw new IllegalArgumentException("session-capture TEMPLATE HEAP_MIB BRIDGE_JAR APPROVED_SHA256 RUN_PARENT UUID WAIT_SECONDS ARCHIVE CHUNK_X,Z [...]\n"
                    +"session-restore TEMPLATE HEAP_MIB BRIDGE_JAR APPROVED_SHA256 RUN_PARENT UUID WAIT_SECONDS ARCHIVE (1|10|100)");
        UUID id=UUID.fromString(args[6]);
        int waitSeconds=Integer.parseInt(args[7]);
        if(waitSeconds<10||waitSeconds>300)throw new IllegalArgumentException("WAIT_SECONDS must be 10..300");
        Path archive=Path.of(args[8]);
        if(capture&&Files.exists(archive,LinkOption.NOFOLLOW_LINKS))throw new IOException("Archive already exists");
        var profile=ServerInstallation.inspect(ServerInstallation.Kind.FABRIC,
                Path.of(ProcessHandle.current().info().command().orElseThrow()),Path.of(args[1]),Path.of(args[3]),Integer.parseInt(args[2]));
        String approved=args[4];
        if(!profile.summary().digest().equals(approved))throw new IOException("Installation review mismatch");
        List<ChunkBatch.Position> positions;
        FrozenSession initial=null;
        int ticks=0;
        if(capture){
            var requested=new ArrayList<ChunkBatch.Position>();
            for(int i=9;i<args.length;i++){
                var xz=args[i].split(",",-1);
                if(xz.length!=2)throw new IllegalArgumentException("Expected CHUNK_X,Z");
                requested.add(new ChunkBatch.Position(Integer.parseInt(xz[0]),Integer.parseInt(xz[1])));
            }
            positions=ChunkBatch.validateRequest(requested);
        }else{
            initial=SessionArchive.read(archive,approved,id);
            positions=initial.positions();
            ticks=TickCommand.step(Integer.parseInt(args[9])).value();
        }
        var stage=profile.stage(Path.of(args[5]),approved);
        System.out.println("work="+stage.directory());
        var lines=new ArrayBlockingQueue<String>(32);
        Consumer<String> diagnostics=line->{
            String bounded=line.substring(0,Math.min(512,line.length()));
            if(!lines.offer(bounded)){lines.poll();lines.offer(bounded);}
        };
        var backend=FabricProcessBackend.sessionProbe(stage,diagnostics,id,initial);
        FrozenSession acquired;
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            acquired=runSession(backend,executor,id,waitSeconds,positions,ticks);
        }catch(Exception failure){
            // Only the local console receives the last bounded server log; neither
            // archives nor diagnostics are transmitted to any remote service.
            lines.forEach(System.err::println);
            throw failure;
        }
        if(capture){
            SessionArchive.writeNew(archive,approved,acquired);
            System.out.printf("PASS saved %d chunks and one profile at native GT %d to new local archive%n",
                    acquired.positions().size(),acquired.player().gameTime());
        }else System.out.printf("PASS restored verified session at native GT %d and stepped %d ticks%n",
                acquired.player().gameTime(),ticks);
        System.out.println("PASS process exited cleanly");
    }

    private static FrozenSession runSession(FabricProcessBackend backend,Executor executor,UUID profile,
                                             int waitSeconds,List<ChunkBatch.Position> positions,int ticks)throws Exception{
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.FROZEN_SESSION,
                ExecutionBackend.Capability.GLOBAL_CLOCK);
        FabricProcessBackend.Link host;
        FrozenSession result;
        try(run){
            host=run.host();
            long startBy=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!host.readyForLogin()){
                if(host.failure()!=null)throw new IOException("Player bridge startup failed",host.failure());
                if(run.isRetired()||System.nanoTime()>=startBy)throw new IOException("Player bridge did not become ready");
                Thread.sleep(50);
            }
            var clock=reply(host.readClock());
            if(!clock.frozen()||clock.stepping())throw new IOException("Player bridge not frozen");
            System.out.printf("Connect native online profile %s to 127.0.0.1:%d within %d seconds; disposable server only%n",
                    profile,host.playerPort(),waitSeconds);
            long loginBy=System.nanoTime()+TimeUnit.SECONDS.toNanos(waitSeconds);
            while(true){
                var observation=reply(host.observePlayer());
                if(observation.status()==PlayerSnapshot.Status.CAPTURED)break;
                if(observation.status()==PlayerSnapshot.Status.REJECTED||observation.status()==PlayerSnapshot.Status.DEPARTED
                        ||System.nanoTime()>=loginBy)throw new IOException("Player login/teleport not verified: "+observation.status());
                Thread.sleep(100);
            }
            result=reply(host.captureSession(positions)).orElseThrow(()->new IOException("Incomplete frozen player/chunk session"));
            if(!profile.equals(result.player().id())||result.player().gameTime()!=clock.gameTime())
                throw new IOException("Session changed before capture");
            if(ticks>0){
                if(!reply(host.apply(TickCommand.step(ticks))).accepted())throw new IOException("Restored session step refused");
                long stopAt=clock.gameTime()+ticks;
                long wait=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while(true){
                    var after=reply(host.readClock());
                    if(after.frozen()&&!after.stepping()&&after.gameTime()==stopAt)break;
                    if(after.gameTime()>stopAt||System.nanoTime()>=wait)throw new IOException("Restored native step did not settle");
                    Thread.sleep(50);
                }
            }
        }finally{
            if(!run.awaitRetired(30000))throw new IOException("Player process retirement timeout");
        }
        if(!(reply(host.termination()) instanceof Process child)||child.exitValue()!=0)
            throw new IOException("Unexpected player process exit");
        return result;
    }

    private static <T> T reply(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(12,TimeUnit.SECONDS);
    }

    /** Read-only native signals through the same reviewed installation and authenticated local bridge. */
    private static void runTrace(FabricProcessBackend backend, Executor executor, int ticks,
                                 List<SignalTrace.Point> points) throws Exception {
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.GLOBAL_CLOCK,
                ExecutionBackend.Capability.SIGNAL_RECORDER);
        FabricProcessBackend.Link host;
        SignalTrace measured;
        try (run) {
            host=run.host();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!host.readyForLogin()){
                if(host.failure()!=null)throw new IOException("Signal bridge startup failed",host.failure());
                if(run.isRetired() || System.nanoTime()>=deadline)throw new IOException("Signal bridge did not become ready");
                Thread.sleep(50);
            }
            var frozen=reply(host.apply(TickCommand.PAUSE));
            if(!frozen.accepted() || !frozen.frozen() || frozen.stepping())throw new IOException("Clock did not freeze");
            var initial=reply(host.configureSignals(points));
            if(!initial.points().equals(points) || initial.frames().size()!=1
                    || initial.frames().getFirst().gameTime()!=frozen.gameTime())throw new IOException("Invalid first signal sample");
            if(!reply(host.apply(TickCommand.step(ticks))).accepted())throw new IOException("Trace step refused");
            long stopAt=frozen.gameTime()+ticks;
            long wait=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(true){
                var clock=reply(host.readClock());
                if(clock.frozen()&&!clock.stepping()&&clock.gameTime()==stopAt)break;
                if(clock.gameTime()>stopAt||System.nanoTime()>=wait)throw new IOException("Trace step did not settle");
                Thread.sleep(50);
            }
            measured=reply(host.readSignals());
            if(measured.generation()!=initial.generation()||!measured.points().equals(points)
                    ||measured.frames().size()!=ticks+1)throw new IOException("Incomplete native signal trace");
            for(int i=0;i<measured.frames().size();i++)
                if(measured.frames().get(i).gameTime()!=frozen.gameTime()+i)
                    throw new IOException("Native signal trace has a gap");
        } finally {
            if(!run.awaitRetired(30000))throw new IOException("Signal process retirement timeout");
        }
        if(!(reply(host.termination()) instanceof Process child)||child.exitValue()!=0)
            throw new IOException("Unexpected signal process exit");
        // Publish only a complete trace after the disposable server has retired.
        System.out.println("gameTime,x,y,z,status,block,power");
        for(var frame:measured.frames())for(int k=0;k<points.size();k++){
            var point=points.get(k);var sample=frame.samples().get(k);
            System.out.printf("%d,%d,%d,%d,%s,%s,%s%n",frame.gameTime(),point.x(),point.y(),point.z(),
                    !sample.loaded()?"UNLOADED":sample.known()?"KNOWN":"UNKNOWN",sample.block(),
                    sample.known()?Integer.toString(sample.power()):"");
        }
        System.out.println("PASS "+measured.frames().size()+" native tick frames");
    }

    private static void runPlatform(PlatformProcessBackend backend, Executor executor) throws Exception {
        var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.REGION_OBSERVATION);
        PlatformProcessBackend.Link host;
        try (run) {
            host = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            while (!host.readyForLogin()) {
                if (host.failure() != null) throw new IOException("Platform bridge startup failed", host.failure());
                if (run.isRetired() || System.nanoTime() >= deadline) throw new IOException("Platform did not become ready");
                Thread.sleep(50);
            }
            if (backend.profile().scheduling() == ExecutionBackend.Scheduling.SINGLE) {
                var frozen=host.apply(TickCommand.PAUSE).toCompletableFuture().get(10,TimeUnit.SECONDS);
                if (!frozen.accepted() || !frozen.frozen()) throw new IOException("Paper freeze refused");
                var after=host.apply(TickCommand.step(1)).toCompletableFuture().get(10,TimeUnit.SECONDS);
                if(!after.accepted()) throw new IOException("Paper step refused");
                long timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while((after.stepping() || after.gameTime()==frozen.gameTime()) && System.nanoTime()<timeout){
                    Thread.sleep(50);
                    after=host.readClock().toCompletableFuture().get(10,TimeUnit.SECONDS);
                }
                if(after.gameTime()!=frozen.gameTime()+1 || !after.frozen() || after.stepping())
                    throw new IOException("Paper native clock step did not settle");
                System.out.println("PASS Paper scheduler/clock "+frozen.gameTime()+" -> "+after.gameTime());
            } else {
                if(host.control(TickCommand.PAUSE)) throw new IOException("Folia admitted global freeze");
                System.out.println("PASS Folia scheduler heartbeat; no global clock capability");
            }
            var reading=host.observe(new SignalTrace.Point(0,64,0)).toCompletableFuture().get(10,TimeUnit.SECONDS);
            System.out.println("Owned-point observation (may be unavailable): "+reading);
        } finally {
            if(!run.awaitRetired(30000)) throw new IOException("Platform retirement timeout");
        }
        if(!(host.termination().toCompletableFuture().get(5,TimeUnit.SECONDS) instanceof Process child)
                || child.exitValue()!=0) throw new IOException("Unexpected platform exit");
    }

    private static <H extends ExecutionBackend.Host> void run(ExecutionBackend<H> backend, Executor executor) throws Exception {
        var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.GLOBAL_CLOCK);
        H host;
        try (run) {
            host = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            while (!host.readyForLogin()) {
                if (host instanceof FabricProcessBackend.Link link && link.failure() != null)
                    throw new IOException("Bridge startup failed during " + link.phase(), link.failure());
                if (run.isRetired() || System.nanoTime() >= deadline) throw new IOException("Process never became ready");
                Thread.sleep(50);
            }
            if (host instanceof FabricProcessBackend.Link link) {
                var frozen = link.apply(TickCommand.PAUSE).toCompletableFuture().get(10, TimeUnit.SECONDS);
                if (!frozen.accepted() || !frozen.frozen()) throw new IOException("Clock did not freeze");
                var command = link.apply(TickCommand.step(1)).toCompletableFuture().get(10, TimeUnit.SECONDS);
                if (!command.accepted()) throw new IOException("Step refused");
                var after = command;
                long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while ((after.gameTime() == frozen.gameTime() || after.stepping()) && System.nanoTime() < timeout) {
                    Thread.sleep(50);
                    after = link.readClock().toCompletableFuture().get(10, TimeUnit.SECONDS);
                }
                if (!after.frozen() || after.stepping() || after.gameTime() != frozen.gameTime() + 1)
                    throw new IOException("Unexpected time after step");
                System.out.printf("PASS Fabric bridge, game time %d -> %d%n", frozen.gameTime(), after.gameTime());
            } else {
                System.out.println("PASS vanilla server ready");
            }
        } finally {
            if (!run.awaitRetired(30000)) throw new IOException("Process retirement timeout");
        }
        if (!(host.termination().toCompletableFuture().get(5, TimeUnit.SECONDS) instanceof Process process)
                || process.exitValue() != 0) throw new IOException("Unexpected server exit");
    }
}
