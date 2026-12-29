package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.kernel.execution.ClockBridge;
import io.github.kelemiao.oleland.kernel.execution.TickCommand;
import io.github.kelemiao.oleland.kernel.execution.WorldContext;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeWorldContext;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.world.level.ChunkPos;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Dormant outside the dedicated child launched with an Oleland bridge ticket. */
public final class FabricBridge implements DedicatedServerModInitializer {
    private ClockBridge.Peer peer;
    private FabricChunkIO.Imported imported;
    private FabricPlayerTransfer players;
    private WorldContext startupContext;
    private FabricSignals signals;
    private final FabricChunkIO.Capture capture = new FabricChunkIO.Capture();
    static boolean restoring;
    static boolean ready;
    static List<ChunkPos> awaited = List.of();
    private long deadline;
    static boolean rejected;

    @Override public void onInitializeServer() {
        String ticket = System.getenv(ClockBridge.ENV);
        if (ticket == null) { LivePhaseObserver.register(); return; }
        String version = FabricLoader.getInstance().getModContainer("minecraft").orElseThrow()
                .getMetadata().getVersion().getFriendlyString();
        if (!version.equals("1.21.11")) throw new IllegalStateException("Mismatched test server version");
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            // SERVER_STARTING precedes DedicatedServer.initServer, which fills in getLocalIp().
            if (!(server instanceof net.minecraft.server.dedicated.DedicatedServer dedicated)
                    || !"127.0.0.1".equals(dedicated.getProperties().serverIp)
                    || !"world".equals(dedicated.getProperties().levelName))
                throw new IllegalStateException("Expected disposable loopback server");
            try {
                peer = ClockBridge.connect(ticket);
                if (peer.signals()) signals = new FabricSignals();
                startupContext=peer.initialContext();
                if(startupContext!=null)NativeWorldContext.prepare(server,startupContext);
                if (peer.playerId() != null) {
                    var target = peer.initialPlayer();
                    players = new FabricPlayerTransfer(server, peer.playerId(), target, peer.combined(), peer.initial(),peer.worldContext(),startupContext,peer.playerAdmission());
                    if (target != null) awaited = List.of(new ChunkPos(net.minecraft.core.BlockPos.containing(
                            target.x(), target.y(), target.z())));
                }
                restoring = peer.initial() != null;
                if (restoring) {
                    awaited = peer.initial().frames().stream().map(f -> new ChunkPos(f.x(), f.z())).toList();
                    imported = FabricChunkIO.install(server, peer.initial(), peer.playerId());
                    // Before any chunk activates: vanilla rebases pending delays against this clock.
                    if (peer.combined()) server.getWorldData().overworldData().setGameTime(peer.initial().gameTime());
                }
            } catch (Exception failure) {
                reject(server, ClockBridge.Rejection.INSTALL, failure);
            }
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (rejected) return;
            try {
                if (!"127.0.0.1".equals(server.getLocalIp())) throw new IllegalStateException("Non-local server");
                if (players != null) server.tickRateManager().setFrozen(true);
                if(startupContext!=null)NativeWorldContext.restore(server,startupContext);
                if (awaited.isEmpty()) {
                    startClock(server);
                    return;
                }
                server.tickRateManager().setFrozen(true);
                for (var pos : awaited) server.overworld().setChunkForced(pos.x, pos.z, true);
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            } catch (Exception failure) {
                reject(server, ClockBridge.Rejection.WORLD_START, failure);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if(players!=null&&ready&&!rejected)players.expireAdmission();
            if (signals != null && ready && !rejected) signals.tick(server);
            if (deadline == 0) return;
            var world = server.overworld();
            // FULL alone is too early. The original engine rebases saved delays in startTickingChunk.
            for (var pos : awaited) {
                if (!world.getChunkSource().isPositionTicking(pos.toLong())
                        || !world.areEntitiesActuallyLoadedAndTicking(pos)) {
                    if (System.nanoTime() >= deadline) reject(server, ClockBridge.Rejection.TICKING_TIMEOUT,
                            new IllegalStateException("Chunk never became tickable " + pos));
                    return;
                }
            }
            deadline = 0;
            try {
                if (imported != null) {
                    for (var expected : imported.chunks()) FabricChunkIO.verify(server, expected);
                    imported.ticks().restore(world);
                    imported.rng().restore(world, sequence->{
                        var sequences=world.getRandomSequences();
                        var entries=((io.github.kelemiao.oleland.bridge.mixin.RandomSequencesAccessor)sequences).olelandBridge$namedSequences();
                        if(entries.putIfAbsent(io.github.kelemiao.oleland.kernel.nativeplay.NativeNamedRandomPhase.ID,sequence)!=null)
                            throw new java.io.IOException("Target named RNG already exists");
                        sequences.setDirty();
                    });
                    FabricActiveEntities.restore(world, awaited, imported.entities());
                    FabricBlockEvents.restore(world, awaited, imported.events());
                    if (players != null) players.expectWorld(imported);
                }
                if(startupContext!=null)NativeWorldContext.verify(world,startupContext);
                startupContext=null;
                imported = null;
                startClock(server);
            } catch (Exception failure) {
                reject(server, ClockBridge.Rejection.VERIFY, failure);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (server.overworld() != null) for (var pos : awaited)
                server.overworld().setChunkForced(pos.x, pos.z, false);
        });
    }

    private void startClock(MinecraftServer server) throws java.io.IOException {
        if (players == null) peer.acknowledge(true);
        else peer.acknowledgePlayer(server.getPort());
        ready = true;
        Thread.ofVirtual().name("Oleland test bridge").start(() -> {
            try (var socket = peer) {
                socket.serve(command -> server.submit(() -> onServer(server, command)).get(5, TimeUnit.SECONDS),
                        (x, z) -> FabricChunkIO.encode(x, z, server.submit(() ->
                                FabricChunkIO.capture(server, x, z, capture)).get(5, TimeUnit.SECONDS)),
                        players == null ? null : () -> server.submit(players::observe).get(5, TimeUnit.SECONDS),
                        !peer.combined() ? null : positions -> server.submit(() ->
                                players.capture(positions, capture)).get(5, TimeUnit.SECONDS),
                        signals == null ? null : new ClockBridge.SignalReader() {
                            public io.github.kelemiao.oleland.kernel.execution.SignalTrace configure(
                                    List<io.github.kelemiao.oleland.kernel.execution.SignalTrace.Point> positions) throws Exception {
                                return server.submit(() -> signals.configure(server, positions)).get(5, TimeUnit.SECONDS);
                            }
                            public io.github.kelemiao.oleland.kernel.execution.SignalTrace read() throws Exception {
                                return server.submit(() -> signals.read(server)).get(5, TimeUnit.SECONDS);
                            }
                        }, !peer.playerAdmission()?null:digest->server.submit(()->admitPlayer(server,digest)).get(5,TimeUnit.SECONDS));
            } catch (Exception closed) {
                if (server.isRunning()) server.halt(false);
            }
        });
    }

    private void reject(MinecraftServer server, ClockBridge.Rejection stage, Exception failure) {
        rejected = true;
        deadline = 0;
        imported = null;
        startupContext=null;
        if (peer != null) {
            try (var socket = peer) { socket.reject(stage); }
            catch (Exception cleanup) { failure.addSuppressed(cleanup); }
        }
        // Throwing from SERVER_STARTING makes vanilla save an uninitialised overworld.
        // Let init finish in the disposable directory, with no clock or game loop.
        server.halt(false);
        var log = com.mojang.logging.LogUtils.getLogger();
        if (peer == null && failure instanceof java.net.ConnectException)
            log.info("Bridge controller unavailable, stopping");
        else log.warn("Bridge startup rejected during " + stage, failure);
    }

    private ClockBridge.State admitPlayer(MinecraftServer server,byte[] receipt){
        if(!server.isSameThread())throw new IllegalStateException("Not the simulation thread");
        if(players==null||!players.approve(receipt)){
            var state=onServer(server,null);
            server.halt(false);
            return new ClockBridge.State(false,state.gameTime(),state.frozen(),state.stepping(),state.rate());
        }
        return onServer(server,TickCommand.RESUME);
    }

    private ClockBridge.State onServer(MinecraftServer server, TickCommand command) {
        if (!server.isSameThread()) throw new IllegalStateException("Not the simulation thread");
        var clock = server.tickRateManager();
        boolean accepted = true;
        if (command != null && players != null && !players.canAdvance()
                && (command.kind() == TickCommand.Kind.STEP || command.kind() == TickCommand.Kind.RESUME)) {
            accepted = false;
        } else if (command != null) {
            switch (command.kind()) {
                case PAUSE, RESUME -> {
                    clock.stopStepping();
                    clock.setFrozen(command.kind() == TickCommand.Kind.PAUSE);
                }
                case STEP -> {
                    if (clock.isSteppingForward()) accepted = false;
                    else {
                        clock.setFrozen(true);
                        accepted = clock.stepGameIfPaused(command.value());
                    }
                }
                case RATE -> clock.setTickRate(command.value());
            }
        }
        return new ClockBridge.State(accepted, server.overworld().getGameTime(),
                clock.isFrozen(), clock.isSteppingForward(), clock.tickrate());
    }
}
