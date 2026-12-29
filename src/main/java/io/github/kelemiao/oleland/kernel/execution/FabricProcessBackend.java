package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Independent Fabric diagnostic. Only a round trip to the simulation thread makes the host ready. */
public final class FabricProcessBackend implements ExecutionBackend<FabricProcessBackend.Link> {
    private static final Profile PROFILE = new Profile("fabric-bridge-probe", Deployment.PROCESS,
            Scheduling.SINGLE, Set.of(Capability.GLOBAL_CLOCK));
    private static final Profile SNAPSHOTS = new Profile("fabric-snapshot-probe", Deployment.PROCESS,
            Scheduling.SINGLE, Set.of(Capability.GLOBAL_CLOCK, Capability.CHUNK_SNAPSHOT));
    private static final Profile PLAYERS = new Profile("fabric-player-probe", Deployment.PROCESS,
            Scheduling.SINGLE, Set.of(Capability.GLOBAL_CLOCK, Capability.PLAYER_SNAPSHOT));
    private static final Profile SAVED_PLAYERS=new Profile("fabric-saved-player-admission",Deployment.PROCESS,Scheduling.SINGLE,
            Set.of(Capability.GLOBAL_CLOCK,Capability.PLAYER_SNAPSHOT,Capability.PLAYER_ADMISSION));
    private static final Profile SESSIONS = new Profile("fabric-session-probe", Deployment.PROCESS,
            Scheduling.SINGLE, Set.of(Capability.GLOBAL_CLOCK, Capability.PLAYER_SNAPSHOT, Capability.FROZEN_SESSION));
    private static final Profile SESSION_INSTRUMENTED = new Profile("fabric-session-instrumented",Deployment.PROCESS,
            Scheduling.SINGLE,Set.of(Capability.GLOBAL_CLOCK,Capability.PLAYER_SNAPSHOT,Capability.FROZEN_SESSION,Capability.SIGNAL_RECORDER));
    private static final Profile INSTRUMENTED = new Profile("fabric-signal-probe", Deployment.PROCESS,
            Scheduling.SINGLE, Set.of(Capability.GLOBAL_CLOCK, Capability.SIGNAL_RECORDER));
    private static final Profile CONTEXT_SESSION=new Profile("fabric-context-session",Deployment.PROCESS,Scheduling.SINGLE,
            Set.of(Capability.GLOBAL_CLOCK,Capability.PLAYER_SNAPSHOT,Capability.FROZEN_SESSION,Capability.WORLD_CONTEXT));
    private static final Profile CONTEXT_INSTRUMENTED=new Profile("fabric-context-session-instrumented",Deployment.PROCESS,Scheduling.SINGLE,
            Set.of(Capability.GLOBAL_CLOCK,Capability.PLAYER_SNAPSHOT,Capability.FROZEN_SESSION,Capability.WORLD_CONTEXT,Capability.SIGNAL_RECORDER));
    private final UUID player;
    private final boolean worldContext;
    private boolean savedAdmission;
    private WorldContext initialContext;
    private final boolean signals;
    private PlayerSnapshot initialPlayer;
    private final DedicatedBackend process;
    private final boolean snapshots;
    private ChunkBatch initial;
    private ServerSocket listener;
    private ClockBridge protocol;
    private Link link;

    public FabricProcessBackend(Path java, Path directory, Consumer<String> log) {
        this(java, directory, log, false, null);
    }

    /** Snapshot mode is explicit and cannot fall back to a clock-only server. */
    public static FabricProcessBackend snapshots(Path java, Path directory, Consumer<String> log, ChunkSnapshot initial) {
        return new FabricProcessBackend(java, directory, log, true,
                initial == null ? null : new ChunkBatch(List.of(initial)));
    }

    public static FabricProcessBackend restore(Path java, Path directory, Consumer<String> log, ChunkBatch batch) {
        return new FabricProcessBackend(java, directory, log, true, Objects.requireNonNull(batch));
    }

    private FabricProcessBackend(Path java, Path directory, Consumer<String> log, boolean snapshots, ChunkBatch initial) {
        this(new DedicatedBackend(java, directory, log), snapshots, initial);
    }

    public FabricProcessBackend(ServerInstallation.Stage stage, Consumer<String> log, ChunkBatch initial) {
        this(new DedicatedBackend(stage, log), true, initial);
        if (stage.profile().kind() != ServerInstallation.Kind.FABRIC)
            throw new IllegalArgumentException("Expected a Fabric installation");
    }

    /** One explicitly chosen profile in a disposable server. No switch of the live client connection. */
    public static FabricProcessBackend playerProbe(Path java, Path directory, Consumer<String> log,
                                                    UUID profile, PlayerSnapshot initial) {
        Objects.requireNonNull(profile);
        if (initial != null && !initial.id().equals(profile)) throw new IllegalArgumentException("Wrong player");
        return new FabricProcessBackend(new DedicatedBackend(java, directory, log), false, null, profile, initial);
    }

    /** Already-persisted player/world from vanilla storage, not a region import.
     * The bridge holds the real joining player and supplies the genuine owner-thread snapshot. */
    public static FabricProcessBackend savedWorldProfile(ServerInstallation.Stage stage,Consumer<String> log,UUID player){
        if(stage.profile().kind()!=ServerInstallation.Kind.FABRIC||!stage.savedWorld())throw new IllegalArgumentException("Require reviewed native saved Fabric stage");
        return strictSavedPlayer(new DedicatedBackend(stage,log),player);
    }

    /** Bounded development receiver: caller owns a separately prepared synthetic game directory. */
    public static FabricProcessBackend savedPlayerProbe(Path java,Path directory,Consumer<String> log,UUID player){
        return strictSavedPlayer(new DedicatedBackend(java,directory,log),player);
    }
    private static FabricProcessBackend strictSavedPlayer(DedicatedBackend process,UUID player){
        var backend=new FabricProcessBackend(process,false,null,Objects.requireNonNull(player),null);
        backend.savedAdmission=true;return backend;
    }

    /** Combined mode never accepts independently sampled player and chunk frames. */
    public static FabricProcessBackend sessionProbe(Path java, Path directory, Consumer<String> log,
                                                     UUID profile, FrozenSession initial) {
        Objects.requireNonNull(profile);
        if (initial != null && !initial.player().id().equals(profile)) throw new IllegalArgumentException("Wrong player");
        return new FabricProcessBackend(new DedicatedBackend(java, directory, log), true,
                initial == null ? null : initial.chunks(), profile, initial == null ? null : initial.player(),false,
                initial==null||initial.context()!=null,initial==null?null:initial.context());
    }

    /** Reviewed production installation. The staged server uses native online login; it
     * never changes a running world or allows an arbitrary offline profile. */
    public static FabricProcessBackend sessionProbe(ServerInstallation.Stage stage, Consumer<String> log,
                                                     UUID profile,FrozenSession initial){
        if(stage.profile().kind()!=ServerInstallation.Kind.FABRIC)throw new IllegalArgumentException("Expected Fabric");
        Objects.requireNonNull(profile);
        if(initial!=null&&!initial.player().id().equals(profile))throw new IllegalArgumentException("Wrong player");
        return new FabricProcessBackend(new DedicatedBackend(stage,log),true,
                initial==null?null:initial.chunks(),profile,initial==null?null:initial.player(),false,
                initial==null||initial.context()!=null,initial==null?null:initial.context());
    }

    /** Session recorder requires the independent combined wire capability; never
     * silently fall back to a connection that cannot sample its native ticks. */
    public static FabricProcessBackend sessionInstrumented(ServerInstallation.Stage stage,Consumer<String> log,
                                                          UUID profile,FrozenSession initial){
        if(stage.profile().kind()!=ServerInstallation.Kind.FABRIC)throw new IllegalArgumentException("Expected Fabric");
        return sessionInstrumented(new DedicatedBackend(stage,log),profile,initial);
    }

    /** Only for the explicitly isolated development receiver. */
    public static FabricProcessBackend sessionInstrumented(Path java,Path directory,Consumer<String> log,
                                                          UUID profile,FrozenSession initial){
        return sessionInstrumented(new DedicatedBackend(java,directory,log),profile,initial);
    }

    private static FabricProcessBackend sessionInstrumented(DedicatedBackend process,UUID profile,FrozenSession initial){
        Objects.requireNonNull(profile);
        if(initial!=null&&!initial.player().id().equals(profile))throw new IllegalArgumentException("Wrong player");
        return new FabricProcessBackend(process,true,initial==null?null:initial.chunks(),profile,
                initial==null?null:initial.player(),true,initial==null||initial.context()!=null,initial==null?null:initial.context());
    }

    private FabricProcessBackend(DedicatedBackend process, boolean snapshots, ChunkBatch initial) {
        this(process, snapshots, initial, null, null);
    }

    private FabricProcessBackend(DedicatedBackend process, boolean snapshots, ChunkBatch initial,
                                 UUID player, PlayerSnapshot initialPlayer) {
        this(process, snapshots, initial, player, initialPlayer, false);
    }

    private FabricProcessBackend(DedicatedBackend process, boolean snapshots, ChunkBatch initial,
                                 UUID player, PlayerSnapshot initialPlayer, boolean signals) {
        this(process,snapshots,initial,player,initialPlayer,signals,false,null);
    }

    private FabricProcessBackend(DedicatedBackend process,boolean snapshots,ChunkBatch initial,UUID player,
                                 PlayerSnapshot initialPlayer,boolean signals,boolean worldContext,WorldContext initialContext){
        this.signals=signals;
        this.worldContext=worldContext;
        this.initialContext=initialContext;
        this.player = player;
        this.initialPlayer = initialPlayer;
        this.process = process;
        this.snapshots = snapshots;
        this.initial = initial;
    }

    public static FabricProcessBackend instrumented(Path java, Path directory, Consumer<String> log) {
        return new FabricProcessBackend(new DedicatedBackend(java, directory, log), false, null, null, null, true);
    }

    public static FabricProcessBackend instrumented(ServerInstallation.Stage stage, Consumer<String> log) {
        if (stage.profile().kind() != ServerInstallation.Kind.FABRIC)
            throw new IllegalArgumentException("Expected a Fabric installation");
        return new FabricProcessBackend(new DedicatedBackend(stage, log), false, null, null, null, true);
    }

    @Override public Profile profile() {
        if(savedAdmission)return SAVED_PLAYERS;
        if(worldContext)return signals?CONTEXT_INSTRUMENTED:CONTEXT_SESSION;
        if (signals && player!=null && snapshots) return SESSION_INSTRUMENTED;
        if (signals) return INSTRUMENTED;
        if (player != null) return snapshots ? SESSIONS : PLAYERS;
        return snapshots ? SNAPSHOTS : PROFILE;
    }

    @Override public void prepare() throws IOException {
        process.prepare();
        if(savedAdmission)protocol=ClockBridge.forSavedPlayer(player);
        else if (signals && player!=null && snapshots) protocol=ClockBridge.forSessionSignals(player,worldContext);
        else if (signals) protocol = ClockBridge.forSignals();
        else if (player != null) protocol = snapshots ? ClockBridge.forSession(player,worldContext) : ClockBridge.forPlayer(player);
        else protocol = ClockBridge.fresh(snapshots, initial != null && initial.frames().size() > 1);
        listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        listener.setSoTimeout(120000);
    }

    @Override public Link launch() throws IOException { return launchOwned(new ProcessLaunchGate()); }
    @Override public Link launchOwned(ProcessLaunchGate gate) throws IOException {
        int expectedPort = player == null ? 0 : process.configuredPort();
        var child = process.launchOwned(protocol.ticket(listener.getLocalPort()),gate);
        try {
            link = new Link(child, listener, protocol, snapshots, initial, expectedPort, initialPlayer, signals,initialContext);
            initialPlayer = null;
            initialContext=null;
            initial = null;
            link.start();
            return link;
        } catch (RuntimeException | Error failure) {
            child.requestStop();
            try{child.termination().toCompletableFuture().join();}
            catch(CompletionException retirement){failure.addSuppressed(retirement);}
            throw failure;
        }
    }

    @Override public void dispose() throws IOException {
        if (link != null) link.requestStop();
        if (listener != null) listener.close();
        process.dispose();
    }

    public static final class Link implements Host {
        public enum Phase { CONNECT, HANDSHAKE, BOOTSTRAP, CLOCK, ACTIVE }

        @FunctionalInterface private interface Operation<T> {
            T exchange(DataInputStream in, DataOutputStream out) throws IOException;
        }
        private record Request<T>(Operation<T> operation, CompletableFuture<T> reply) {
            void execute(DataInputStream in, DataOutputStream out) throws IOException {
                reply.complete(operation.exchange(in, out));
            }
        }
        private final boolean snapshots, signals;
        private ChunkBatch initial;
        private final int playerPort;
        private PlayerSnapshot initialPlayer;
        private WorldContext initialContext;
        private final ArrayBlockingQueue<Request<?>> requests = new ArrayBlockingQueue<>(32);
        private final DedicatedBackend.ConsoleHost child;
        private final CompletionStage<?> exit;
        private final ServerSocket listener;
        private final ClockBridge protocol;
        private volatile Socket socket;
        private volatile Phase phase = Phase.CONNECT;
        private volatile boolean stopping;
        private volatile Throwable failure;

        private Link(DedicatedBackend.ConsoleHost child, ServerSocket listener, ClockBridge protocol,
                     boolean snapshots, ChunkBatch initial, int playerPort, PlayerSnapshot initialPlayer, boolean signals,WorldContext initialContext) {
            this.initialContext=initialContext;
            this.signals = signals;
            this.playerPort = playerPort;
            this.initialPlayer = initialPlayer;
            this.snapshots = snapshots;
            this.initial = initial;
            this.child = child;
            this.listener = listener;
            this.protocol = protocol;
            // Record unexpected exit before BackendRun can call dispose and turn it into cancellation.
            exit = child.termination().whenComplete((result, error) -> {
                if (error != null) stop(error);
                else if (result instanceof Process process)
                    stop(new IOException("Fabric process exited with code " + process.exitValue() + " during " + phase));
            });
        }

        private void start() {
            Thread.ofVirtual().name("Oleland Fabric clock").inheritInheritableThreadLocals(false).start(this::pump);
        }

        private void pump() {
            Request<?> current = null;
            try (Socket accepted = listener.accept()) {
                socket = accepted;
                listener.close();
                if (stopping) return;
                phase = Phase.HANDSHAKE;
                accepted.setTcpNoDelay(true);
                accepted.setSoTimeout(8000);
                var in = new DataInputStream(accepted.getInputStream());
                var out = new DataOutputStream(new BufferedOutputStream(accepted.getOutputStream()));
                protocol.accept(in, out);
                phase = Phase.BOOTSTRAP;
                accepted.setSoTimeout(120000);
                if (playerPort == 0) protocol.bootstrap(in, out, initial);
                else if (protocol.bootstrapPlayer(in, out, initialPlayer, initial,initialContext) != playerPort)
                    throw new IOException("Player port differs from the staged endpoint");
                initialPlayer = null;
                initial = null;
                phase = Phase.CLOCK;
                if (!protocol.exchange(in, out, null).accepted()) throw new IOException("World clock unavailable");
                accepted.setSoTimeout(8000);
                phase = Phase.ACTIVE;
                while (!stopping) {
                    current = requests.poll(1, TimeUnit.SECONDS);
                    if (stopping) break;
                    // Idle reads are heartbeats. No world mutation is retried after a lost reply.
                    if (current == null) protocol.exchange(in, out, null);
                    else current.execute(in, out);
                    current = null;
                }
            } catch (Exception error) {
                stop(error);
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            } finally {
                initialPlayer = null;
                initial = null;
                requestStop();
                Throwable reason = failure == null ? new CancellationException("Clock closed") : failure;
                if (current != null) current.reply().completeExceptionally(reason);
                for (Request<?> pending; (pending = requests.poll()) != null; )
                    pending.reply().completeExceptionally(reason);
            }
        }

        public Throwable failure() { return failure; }
        public Phase phase() { return phase; }
        @Override public boolean readyForLogin() { return phase == Phase.ACTIVE && !stopping; }
        @Override public CompletionStage<?> termination() { return exit; }

        @Override public void requestStop() { stop(null); }

        private void stop(Throwable cause) {
            synchronized (this) {
                if (stopping) return;
                failure = cause;
                stopping = true;
            }
            child.requestStop();
            try { listener.close(); } catch (IOException ignored) {}
            Socket active = socket;
            if (active != null) try { active.close(); } catch (IOException ignored) {}
        }

        private synchronized boolean enqueue(Request<?> request) {
            return readyForLogin() && requests.offer(request);
        }

        private Operation<ClockBridge.State> clock(TickCommand command) {
            return (in, out) -> protocol.exchange(in, out, command);
        }

        @Override public boolean control(TickCommand command) {
            return enqueue(new Request<>(clock(Objects.requireNonNull(command)), new CompletableFuture<>()));
        }

        private <T> CompletionStage<T> request(Operation<T> operation) {
            var pending = new Request<>(operation, new CompletableFuture<>());
            if (!enqueue(pending)) pending.reply().completeExceptionally(new RejectedExecutionException("Bridge busy or closed"));
            return pending.reply().minimalCompletionStage();
        }

        public int playerPort() {
            if (playerPort == 0 || !readyForLogin()) throw new IllegalStateException("Player endpoint unavailable");
            return playerPort;
        }

        public CompletionStage<PlayerSnapshot.Observation> observePlayer() {
            if (playerPort == 0) throw new UnsupportedOperationException("Player support was not requested");
            return request(protocol::observePlayer);
        }

        /** Approve exactly the native observed frame, and resume atomically on its owning thread. */
        public CompletionStage<ClockBridge.State> approveSavedPlayer(PlayerSnapshot observed){
            if(!protocol.playerAdmission())throw new UnsupportedOperationException("Strict saved-player admission not negotiated");
            var receipt=Objects.requireNonNull(observed).receipt();
            return request((in,out)->protocol.approvePlayer(in,out,receipt));
        }

        public CompletionStage<Optional<FrozenSession>> captureSession(List<ChunkBatch.Position> requested) {
            if (playerPort == 0 || !snapshots) throw new UnsupportedOperationException("Combined mode required");
            var positions = ChunkBatch.validateRequest(requested);
            return request((in, out) -> Optional.ofNullable(protocol.captureSession(in, out, positions)));
        }

        /** Configure up to four source-thread probes; an empty list disables and clears the recorder. */
        public CompletionStage<SignalTrace> configureSignals(List<SignalTrace.Point> requested) {
            if (!signals) throw new UnsupportedOperationException("Signal recorder not negotiated");
            var points = SignalTrace.validatePoints(requested);
            return request((in, out) -> protocol.configureSignals(in, out, points));
        }

        public CompletionStage<SignalTrace> readSignals() {
            if (!signals) throw new UnsupportedOperationException("Signal recorder not negotiated");
            return request(protocol::readSignals);
        }

        public CompletionStage<ClockBridge.State> readClock() { return request(clock(null)); }
        public CompletionStage<ClockBridge.State> apply(TickCommand command) {
            return request(clock(Objects.requireNonNull(command)));
        }

        /**
         * One ordered request owns the pump until every frozen frame arrives. A resume/step cannot
         * interleave. On a miss or a change of world time, publish no partial result.
         */
        public CompletionStage<Optional<ChunkBatch>> captureGroup(List<ChunkBatch.Position> requested) {
            if (!snapshots || playerPort != 0) throw new UnsupportedOperationException("Chunk-only mode required");
            var positions = ChunkBatch.validateRequest(requested);
            return request((in, out) -> {
                var result = new ArrayList<ChunkSnapshot>(positions.size());
                int remaining = ChunkBatch.MAX_BYTES;
                for (var position : positions) {
                    if (stopping) throw new EOFException("Snapshot cancelled");
                    var frame = protocol.capture(in, out, position.x(), position.z());
                    if (frame == null || (!result.isEmpty() && result.getFirst().gameTime() != frame.gameTime()))
                        return Optional.empty();
                    remaining -= frame.size();
                    if (remaining < 0) throw new IOException("Chunk group exceeds transfer budget");
                    result.add(frame);
                }
                return Optional.of(new ChunkBatch(result));
            });
        }

        /** Empty means not frozen or unavailable. Do not treat missing data as an air chunk. */
        public CompletionStage<Optional<ChunkSnapshot>> capture(int x, int z) {
            if (!snapshots || playerPort != 0) throw new UnsupportedOperationException("Chunk-only mode required");
            if (!ChunkSnapshot.valid(x, z)) throw new IllegalArgumentException("Chunk outside world bounds");
            return request((in, out) -> Optional.ofNullable(protocol.capture(in, out, x, z)));
        }
    }
}
