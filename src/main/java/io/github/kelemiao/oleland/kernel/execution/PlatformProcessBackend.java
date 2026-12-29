package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.net.*;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Only an approved, disposable Paper or Folia installation may open this diagnostic backend. */
public final class PlatformProcessBackend implements ExecutionBackend<PlatformProcessBackend.Link> {
    private final DedicatedBackend process;
    private final PlatformWire.Kind kind;
    private final java.util.List<StaticTerrainPlan.ChunkProof> terrain;
    private final StaticTerrainPlan.Landing landing;
    private final PlatformGameplay gameplay;
    private final PlatformBackpack backpack;
    private final PaperActivePlan activePlan;
    private final Consumer<String> log;
    private ServerSocket listener;
    private PlatformWire wire;
    private Link link;

    public PlatformProcessBackend(ServerInstallation.Stage stage, Consumer<String> log) {
        kind=switch(stage.profile().kind()) {
            case PAPER -> PlatformWire.Kind.PAPER;
            case FOLIA -> PlatformWire.Kind.FOLIA;
            case PURPUR -> PlatformWire.Kind.PURPUR;
            case NEOFORGE -> PlatformWire.Kind.NEOFORGE;
            default -> throw new IllegalArgumentException("Reviewed native platform installation required");
        };
        process=DedicatedBackend.platformChild(stage, log);
        gameplay=stage.gameplay();backpack=stage.backpack();terrain=stage.terrain();landing=stage.landing();activePlan=stage.active();this.log=Objects.requireNonNull(log);
        if(kind==PlatformWire.Kind.NEOFORGE&&(gameplay!=null||backpack!=null||!terrain.isEmpty()||activePlan!=null))
            throw new IllegalArgumentException("NeoForge native fresh diagnostics do not support archive handoff");
    }

    public StaticTerrainPlan.Landing freshLanding(){return landing;}

    public java.util.List<StaticTerrainPlan.ChunkProof> terrainProofs(){return java.util.List.copyOf(terrain);}

    public Profile profile() {
        String stem=kind.name().toLowerCase(java.util.Locale.ROOT);
        if(gameplay!=null)return kind.singleClock()
                ?new Profile(stem+"-static-gameplay",Deployment.PROCESS,Scheduling.SINGLE,Set.of(Capability.STATIC_TERRAIN_IMPORT,Capability.VERIFIED_GAMEPLAY,Capability.GLOBAL_CLOCK,Capability.REGION_OBSERVATION))
                :new Profile("folia-static-gameplay",Deployment.PROCESS,Scheduling.REGIONS,Set.of(Capability.STATIC_TERRAIN_IMPORT,Capability.VERIFIED_GAMEPLAY,Capability.REGION_OBSERVATION));
        if(backpack!=null)return kind.singleClock()
                ?new Profile(stem+"-static-backpack",Deployment.PROCESS,Scheduling.SINGLE,Set.of(Capability.STATIC_TERRAIN_IMPORT,Capability.VERIFIED_BACKPACK,Capability.GLOBAL_CLOCK,Capability.REGION_OBSERVATION))
                :new Profile("folia-static-backpack",Deployment.PROCESS,Scheduling.REGIONS,Set.of(Capability.STATIC_TERRAIN_IMPORT,Capability.VERIFIED_BACKPACK,Capability.REGION_OBSERVATION));
        if(activePlan!=null)return new Profile("paper-bounded-active-phase",Deployment.PROCESS,Scheduling.SINGLE,
                Set.of(Capability.GLOBAL_CLOCK,Capability.REGION_OBSERVATION,Capability.ACTIVE_PAPER_PHASE));
        if(!terrain.isEmpty())return kind.singleClock()
                ?new Profile(stem+"-static-terrain",Deployment.PROCESS,Scheduling.SINGLE,Set.of(Capability.GLOBAL_CLOCK,Capability.REGION_OBSERVATION,Capability.STATIC_TERRAIN_IMPORT))
                :new Profile("folia-static-terrain",Deployment.PROCESS,Scheduling.REGIONS,Set.of(Capability.REGION_OBSERVATION,Capability.STATIC_TERRAIN_IMPORT));
        return kind.singleClock()
                ? new Profile(stem+"-platform-probe", Deployment.PROCESS, Scheduling.SINGLE,
                    Set.of(Capability.GLOBAL_CLOCK, Capability.REGION_OBSERVATION))
                : new Profile("folia-platform-probe", Deployment.PROCESS, Scheduling.REGIONS,
                    Set.of(Capability.REGION_OBSERVATION));
    }

    public void prepare() throws IOException {
        process.prepare(); wire=gameplay!=null?PlatformWire.freshGameplay(kind):backpack!=null?PlatformWire.freshBackpack(kind):activePlan==null?PlatformWire.fresh(kind,!terrain.isEmpty(),landing!=null):PlatformWire.freshActivePaper();
        listener=new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        listener.setSoTimeout(120000);
    }

    public Link launch() throws IOException { return launchOwned(new ProcessLaunchGate()); }
    @Override public Link launchOwned(ProcessLaunchGate gate) throws IOException {
        var child=process.launchOwned(PlatformWire.ENV,wire.ticket(listener.getLocalPort()),gate);
        try {
            link=new Link(child, listener, wire, kind,terrain,landing,backpack,gameplay,activePlan,log);
            link.start();
            return link;
        } catch (RuntimeException | Error failure) {
            child.requestStop();
            try{child.termination().toCompletableFuture().join();}
            catch(CompletionException retirement){failure.addSuppressed(retirement);}
            throw failure;
        }
    }

    public void dispose() throws IOException {
        if (link!=null) link.requestStop();
        if (listener!=null) listener.close();
        process.dispose();
    }

    public static final class Link implements Host {
        @FunctionalInterface private interface Operation<T> {
            T run(DataInputStream in, DataOutputStream out) throws IOException;
        }
        private record Request<T>(Operation<T> operation, CompletableFuture<T> reply) {
            void execute(DataInputStream in, DataOutputStream out) throws IOException {
                reply.complete(operation.run(in,out));
            }
        }
        private final DedicatedBackend.ConsoleHost child;
        private final CompletionStage<?> exit;
        private final ServerSocket listener;
        private final PlatformWire wire;
        private final PlatformWire.Kind kind;
        private final java.util.List<StaticTerrainPlan.ChunkProof> terrain;
        private final StaticTerrainPlan.Landing landing;
        private final PlatformGameplay gameplay;
    private final PlatformBackpack backpack;
    private final PaperActivePlan activePlan;
        private final Consumer<String> log;
        private final ArrayBlockingQueue<Request<?>> requests=new ArrayBlockingQueue<>(32);
        private volatile Socket socket;
        private volatile boolean ready, closing;
        private volatile Throwable failure;

        Link(DedicatedBackend.ConsoleHost child, ServerSocket listener, PlatformWire wire, PlatformWire.Kind kind,java.util.List<StaticTerrainPlan.ChunkProof> terrain,StaticTerrainPlan.Landing landing,PlatformBackpack backpack,PlatformGameplay gameplay,PaperActivePlan activePlan,Consumer<String> log) {
            this.backpack=backpack;this.gameplay=gameplay;this.terrain=terrain;this.landing=landing;this.activePlan=activePlan;this.log=log;
            this.child=child; this.listener=listener; this.wire=wire; this.kind=kind;
            exit=child.termination().whenComplete((value,error)->{
                if (!closing) stop(error!=null?error:new IOException("Platform server exited before retirement"));
            });
        }

        void start() { Thread.ofVirtual().name("Oleland platform bridge").inheritInheritableThreadLocals(false).start(this::pump); }

        private void pump() {
            Request<?> active=null;
            try (Socket accepted=listener.accept()) {
                socket=accepted;listener.close();
                if (closing) return;
                accepted.setSoTimeout(10000);accepted.setTcpNoDelay(true);
                var in=new DataInputStream(accepted.getInputStream());
                var out=new DataOutputStream(new BufferedOutputStream(accepted.getOutputStream()));
                wire.accept(in,out);
                if (!wire.heartbeat(in,out)) throw new IOException("Platform scheduler unavailable");
                if(!terrain.isEmpty()){
                    accepted.setSoTimeout(45000);
                    for(var proof:terrain){
                        var actual=wire.verifyTerrain(in,out,proof);
                        if(!actual.sha256().equals(proof.sha256()))throw new IOException("Native terrain proof mismatch "+proof.x()+","+proof.z()
                                +" expected="+proof.sha256()+" actual="+actual.sha256());
                        log.accept("VERIFIED owned static terrain "+proof.x()+","+proof.z()+" at native point time "+actual.gameTime()+" sha256="+actual.sha256());
                    }
                    if(landing!=null){
                        if(!wire.configureLanding(in,out,landing))throw new IOException("Native fresh landing refused");
                        log.accept("VERIFIED native fresh spawn with radius zero at "+landing+"; native player state not applied before login");
                    }
                    if(backpack!=null&&!wire.configureBackpack(in,out,backpack))throw new IOException("Target refused exact backpack before native login");
                    if(gameplay!=null&&!wire.configureGameplay(in,out,gameplay))throw new IOException("Target refused native gameplay before login");
                    if(!wire.confirmTerrain(in,out))throw new IOException("Platform static terrain admission refused");
                    accepted.setSoTimeout(10000);
                }
                if(activePlan!=null){
                    accepted.setSoTimeout(60000);
                    var actual=wire.prepareActive(in,out,activePlan);
                    if(!activePlan.initial().equals(actual))throw new IOException("Native active Paper proof mismatch expected="+activePlan.initial()+" actual="+actual);
                    if(!wire.confirmActive(in,out))throw new IOException("Native active Paper proof gate refused");
                    log.accept("VERIFIED frozen native Paper active phase "+actual.proof()+" exact context, player not imported");
                    accepted.setSoTimeout(10000);
                }
                ready=true;
                while (!closing) {
                    active=requests.poll(1,TimeUnit.SECONDS);
                    if (closing) break;
                    if (active==null) {
                        if (!wire.heartbeat(in,out)) throw new IOException("Platform heartbeat refused");
                    } else active.execute(in,out);
                    active=null;
                }
            } catch (Exception problem) {
                stop(problem);
                if (problem instanceof InterruptedException) Thread.currentThread().interrupt();
            } finally {
                requestStop();
                Throwable reason=failure==null?new CancellationException("Platform closed"):failure;
                if (active!=null) active.reply().completeExceptionally(reason);
                for (Request<?> next; (next=requests.poll())!=null;) next.reply().completeExceptionally(reason);
            }
        }

        private void stop(Throwable cause) {
            synchronized(this) {
                if (closing) return;
                closing=true; failure=cause; ready=false;
            }
            child.requestStop();
            try { listener.close(); } catch(IOException ignored) {}
            Socket active=socket;
            if (active!=null) try { active.close(); } catch(IOException ignored) {}
        }

        public Throwable failure() { return failure; }
        public boolean readyForLogin() { return activePlan==null&&ready&&!closing; }
        public boolean readyForNativePhase(){return activePlan!=null&&ready&&!closing;}
        public CompletionStage<?> termination() { return exit; }
        public void requestStop() { stop(null); }

        private synchronized <T> CompletionStage<T> submit(Operation<T> operation) {
            var request=new Request<>(operation,new CompletableFuture<>());
            if (!ready || closing || !requests.offer(request))
                request.reply().completeExceptionally(new RejectedExecutionException("Platform closed or busy"));
            return request.reply().minimalCompletionStage();
        }
        public boolean control(TickCommand command) {
            if (!kind.singleClock()) return false;
            Objects.requireNonNull(command);
            if(!allowed(command))return false;
            synchronized (this) {
                return ready&&!closing&&requests.offer(new Request<>((in,out)->wire.clock(in,out,Objects.requireNonNull(command)),
                        new CompletableFuture<>()));
            }
        }
        public CompletionStage<PlatformWire.Clock> readClock() {
            if (!kind.singleClock()) throw new UnsupportedOperationException("Region scheduler has no global simulation clock");
            return submit((in,out)->wire.clock(in,out,null));
        }
        public CompletionStage<PlatformWire.Clock> apply(TickCommand command) {
            if (!kind.singleClock()) throw new UnsupportedOperationException("Region scheduler has no global simulation clock");
            Objects.requireNonNull(command);
            if(!allowed(command))return CompletableFuture.failedFuture(new UnsupportedOperationException("Active phase permits only bounded frozen stepping"));
            return submit((in,out)->wire.clock(in,out,command));
        }
        private boolean allowed(TickCommand command){
            return activePlan==null||command.kind()==TickCommand.Kind.PAUSE
                    ||(command.kind()==TickCommand.Kind.STEP&&command.value()<=100);
        }
        public CompletionStage<PaperActivePlan.Reading> readActivePhase(){
            if(activePlan==null)throw new UnsupportedOperationException("No native active Paper phase");
            return submit((in,out)->wire.readActive(in,out));
        }
        public CompletionStage<PlatformBackpack.State> gameplayState(){
            if(gameplay==null)throw new UnsupportedOperationException("No explicit gameplay scope");
            return submit((in,out)->{
                var receipt=wire.gameplayReceipt(in,out);
                if(receipt.state()==PlatformBackpack.State.VERIFIED&&!receipt.digest().equals(gameplay.proof()))
                    throw new IOException("Native target gameplay SHA differs from approved source payload");
                return receipt.state();
            });
        }
        public CompletionStage<PlatformBackpack.State> backpackState(){
            if(backpack==null)throw new UnsupportedOperationException("No explicit backpack scope");
            return submit(wire::backpackState);
        }
        public CompletionStage<PlatformWire.Reading> observe(SignalTrace.Point point) {
            Objects.requireNonNull(point);
            return submit((in,out)->wire.observe(in,out,point));
        }
    }
}
