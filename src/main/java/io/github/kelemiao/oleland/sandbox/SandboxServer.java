package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.mixin.session.MinecraftServerAccessor;
import io.github.kelemiao.oleland.mixin.session.OptionsAccessor;
import io.github.kelemiao.oleland.snapshot.SnapshotChunkGenerator;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.CrashReport;
import net.minecraft.ReportType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.WorldStem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LoggingLevelLoadListener;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.Util;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PrimaryLevelData;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A normal integrated server whose world is disposable: it is created from a snapshot, lives in a
 * temporary directory, is never saved to, and is deleted when its thread has ended after the player
 * left it.
 *
 * <p>Derived from Simulatica's {@code WorkshopServer} (MIT, Copyright (c) 2026 Ryan100C); see
 * {@code THIRD_PARTY_NOTICES.md}. The difference is where the content comes from: here the snapshot is
 * placed by the chunk generator, so heightmaps and lighting are the vanilla pipeline's work.
 */
public final class SandboxServer extends IntegratedServer {
    private static final String WORLD_NAME = "Oleland sandbox";
    private static final String DIRECTORY_PREFIX = "sandbox-";
    private static final long LOAD_TIMEOUT_NANOS = 120_000_000_000L;
    /**
     * How far around the player, in chunks, this server loads before placing them; vanilla loads three.
     * Everything else is generated once the player is placed and their chunks are asked for.
     */
    public static final int SPAWN_CHUNK_RADIUS = 1;

    private final LevelData.RespawnData respawn;
    private final Path directory;
    private final int viewDistance;
    private final int simulationDistance;

    private SandboxServer(Thread thread, LevelStorageSource.LevelStorageAccess storage, PackRepository packs,
                          WorldStem stem, LevelData.RespawnData respawn, Path directory, int viewDistance,
                          int simulationDistance) {
        super(thread, Minecraft.getInstance(), storage, packs, stem, Minecraft.getInstance().services(),
                LoggingLevelLoadListener.forSingleplayer());
        this.respawn = respawn;
        this.directory = directory;
        this.viewDistance = viewDistance;
        this.simulationDistance = simulationDistance;
    }

    /** How far around the player this server sends chunks: what the real server sent. */
    public int viewDistance() {
        return viewDistance;
    }

    /** How far around the player this server simulates: what the real server simulated. */
    public int simulationDistance() {
        return simulationDistance;
    }

    /**
     * Says to the client how far the real server let it see, before anyone logs in. Vanilla makes an
     * integrated server take the client's options, see {@code IntegratedServerMixin}.
     */
    @Override
    public boolean initServer() {
        boolean ready = super.initServer();
        if (ready) {
            getPlayerList().setViewDistance(viewDistance);
            getPlayerList().setSimulationDistance(simulationDistance);
        }
        return ready;
    }

    /** The directory all sandbox worlds are created in: {@code <game directory>/oleland/sandboxes}. */
    public static Path root() {
        return Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize()
                .resolve("oleland").resolve("sandboxes");
    }

    /**
     * Creates a world from the snapshot and starts a server on it. Blocks the client thread until the
     * world data is loaded; the server itself keeps starting in the background.
     *
     * @param respawn where the player wakes up in the sandbox
     * @return the server, which is starting; wait for {@link #isReady()}
     * @throws Exception if the world could not be created; nothing is left behind then
     */
    static SandboxServer start(WorldSnapshot snapshot, LevelData.RespawnData respawn) throws Exception {
        Path root = root();
        Files.createDirectories(root);
        Path directory = Files.createTempDirectory(root, DIRECTORY_PREFIX);
        LevelStorageSource.LevelStorageAccess storage = LevelStorageSource.createDefault(root)
                .createAccess(directory.getFileName().toString());
        WorldStem stem = null;
        try {
            PackRepository packs = ServerPacksSource.createPackRepository(storage);
            WorldLoader.InitConfig initConfig = new WorldLoader.InitConfig(
                    new WorldLoader.PackConfig(packs, WorldDataConfiguration.DEFAULT, false, false),
                    Commands.CommandSelection.INTEGRATED, LevelBasedPermissionSet.OWNER);

            // Three dimensions, each flat without layers, which is void. The snapshot's dimension gets
            // the generator that places the snapshot.
            ResourceKey<LevelStem> sourceStem = stemOf(respawn.dimension());
            AtomicReference<SnapshotChunkGenerator> snapshotGenerator = new AtomicReference<>();
            Minecraft mc = Minecraft.getInstance();
            // What the real server said when the client logged in to it. This runs while the real session is
            // still the client's; without it the client's own options stand in.
            int realViewDistance = ((OptionsAccessor) mc.options).oleland$serverRenderDistance();
            int realSimulationDistance = mc.getConnection() instanceof ClientPacketListenerAccessor listener
                    ? listener.oleland$serverSimulationDistance() : 0;
            int viewDistance = realViewDistance > 0 ? realViewDistance : mc.options.renderDistance().get();
            int simulationDistance = realSimulationDistance > 0 ? realSimulationDistance : mc.options.simulationDistance().get();
            CompletableFuture<WorldStem> loading = WorldLoader.load(initConfig, context -> {
                HolderGetter<DimensionType> types = context.datapackWorldgen().lookupOrThrow(Registries.DIMENSION_TYPE);
                Holder<Biome> voidBiome = context.datapackWorldgen().lookupOrThrow(Registries.BIOME)
                        .getOrThrow(Biomes.THE_VOID);

                Map<ResourceKey<LevelStem>, LevelStem> stems = new LinkedHashMap<>();
                for (ResourceKey<LevelStem> key : List.of(LevelStem.OVERWORLD, LevelStem.NETHER, LevelStem.END)) {
                    ResourceKey<DimensionType> type = key == LevelStem.NETHER ? BuiltinDimensionTypes.NETHER
                            : key == LevelStem.END ? BuiltinDimensionTypes.END : BuiltinDimensionTypes.OVERWORLD;
                    FlatLevelGeneratorSettings layers = new FlatLevelGeneratorSettings(
                            Optional.of(HolderSet.direct()), voidBiome, List.of());
                    layers.updateLayers();
                    ChunkGenerator generator = new FlatLevelSource(layers);
                    if (key == sourceStem) {
                        generator = new SnapshotChunkGenerator(snapshot, layers);
                        snapshotGenerator.set((SnapshotChunkGenerator) generator);
                    }
                    stems.put(key, new LevelStem(types.getOrThrow(type), generator));
                }
                WorldDimensions.Complete dimensions = new WorldDimensions(stems)
                        .bake(context.datapackDimensions().lookupOrThrow(Registries.LEVEL_STEM));

                // The player wakes up exactly at the given position, not somewhere near it.
                GameRules rules = new GameRules(context.dataConfiguration().enabledFeatures());
                rules.set(GameRules.RESPAWN_RADIUS, 0, null);
                LevelSettings settings = new LevelSettings(WORLD_NAME, GameType.CREATIVE, false,
                        Difficulty.PEACEFUL, true, rules, context.dataConfiguration());
                PrimaryLevelData data = new PrimaryLevelData(settings, new WorldOptions(0, false, false),
                        dimensions.specialWorldProperty(), dimensions.lifecycle());
                // Marked as initialized so that vanilla keeps this spawn point instead of searching for one
                // of its own. A player without saved data starts at the world's spawn point.
                data.setSpawn(respawn);
                data.setInitialized(true);
                return new WorldLoader.DataLoadOutput<>(data, dimensions.dimensionsRegistryAccess());
            }, WorldStem::new, Util.backgroundExecutor(), mc);

            // Blocks the client thread: the window keeps being drawn and the real connection served.
            long deadline = System.nanoTime() + LOAD_TIMEOUT_NANOS;
            SandboxSession.waitFor(() -> loading.isDone() || System.nanoTime() >= deadline);
            if (!loading.isDone()) {
                // Without this the sandbox would never open, and nothing would say why.
                throw new IllegalStateException("The sandbox world's data did not load within "
                        + LOAD_TIMEOUT_NANOS / 1_000_000_000L + " s (" + mc.getPendingTasksCount() + " tasks waiting)");
            }
            WorldStem loaded = loading.get();
            stem = loaded;
            SnapshotChunkGenerator generator = snapshotGenerator.get();
            if (generator != null) {
                generator.bind(loaded.registries().compositeAccess());
            }
            storage.saveDataTag(loaded.registries().compositeAccess(), loaded.worldData());
            return MinecraftServer.spin(thread -> new SandboxServer(thread, storage, packs, loaded, respawn, directory,
                    viewDistance, simulationDistance));
        } catch (Throwable failure) {
            if (stem != null) {
                try {
                    stem.close();
                } catch (Throwable cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            try {
                storage.close();
                deleteDirectory(directory);
            } catch (Throwable cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
                OlelandClient.LOGGER.error("Could not remove the sandbox world at {}", directory, cleanupFailure);
            }
            throw failure;
        }
    }

    /** The vanilla stem of one of the three vanilla dimensions. */
    static ResourceKey<LevelStem> stemOf(ResourceKey<Level> dimension) {
        if (dimension == Level.NETHER) {
            return LevelStem.NETHER;
        }
        if (dimension == Level.END) {
            return LevelStem.END;
        }
        return LevelStem.OVERWORLD;
    }

    /** Deletes a sandbox world directory, and nothing else. */
    static void deleteDirectory(Path directory) {
        Path normalized = directory.toAbsolutePath().normalize();
        if (!normalized.startsWith(root()) || !normalized.getFileName().toString().startsWith(DIRECTORY_PREFIX)) {
            throw new IllegalArgumentException("refusing to delete a directory that is not a sandbox world: " + directory);
        }
        try (var paths = Files.walk(normalized)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * Vanilla queues a task on the server thread first, and waits for it to run. Once that thread has
     * left its loop, for example while it is stopping in the background, the wait would never end. The
     * task only removes players who are not the host, which the sandbox never has, so it is left out.
     */
    @Override
    public void halt(boolean wait) {
        if (isShutdown()) {
            return;
        }
        stopTicking();
        if (wait) {
            try {
                getRunningThread().join();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                OlelandClient.LOGGER.error("Interrupted while waiting for the sandbox's server to stop", interrupted);
            }
        }
    }

    /**
     * Tells the server thread to stop ticking. It stops the server on its own after that, see
     * {@link #stopServer()}; the one who asked does not wait for that, only for {@link #isStopped()},
     * which says the thread has left its loop and will not touch the world again.
     */
    void stopTicking() {
        if (!isShutdown()) {
            // The interface is added to the server by its mixin when the game starts.
            ((MinecraftServerAccessor) (MinecraftServer) this).oleland$running(false);
        }
    }

    /**
     * Vanilla saves every chunk of the world here, after running the chunk pipeline out tick by tick.
     * Nothing of this world is kept: it is deleted as soon as this server has stopped. Both are left
     * out, which was nearly all of the time leaving the sandbox took.
     */
    @Override
    public void stopServer() {
        packetProcessor().close();
        if (isRecordingMetrics()) {
            cancelRecordingMetrics();
        }
        OlelandClient.LOGGER.info("Stopping the sandbox's server");
        getConnection().stop();
        PlayerList players = getPlayerList();
        if (players != null) {
            players.removeAll();
        }
        for (ServerLevel level : getAllLevels()) {
            try {
                level.close();
            } catch (IOException failure) {
                OlelandClient.LOGGER.error("Could not close the sandbox's level {}", level.dimension(), failure);
            }
        }
        // What vanilla closes last is the resource manager the server's data packs were loaded through.
        ((CloseableResourceManager) getResourceManager()).close();
        try {
            storageSource.close();
        } catch (IOException failure) {
            OlelandClient.LOGGER.error("Could not unlock the sandbox world at {}", directory, failure);
        }
    }

    /** Everyone in the sandbox may use every command; nothing in it can reach the real server. */
    @Override
    public LevelBasedPermissionSet getProfilePermissions(NameAndId player) {
        return LevelBasedPermissionSet.OWNER;
    }

    /**
     * Vanilla hands the report to the client, which then crashes. A crash of the disposable world must
     * not take the game and the connection to the real server down with it.
     */
    @Override
    public void onServerCrash(CrashReport report) {
        OlelandClient.LOGGER.error("The sandbox server crashed. The game goes on; leave the sandbox to continue.",
                report.getFriendlyReport(ReportType.CRASH));
    }

    /** The directory of this server's world. It exists only as long as the server does. */
    public Path directory() {
        return directory;
    }

    /** The level the snapshot was placed in. */
    public ServerLevel sandboxLevel() {
        return getLevel(respawn.dimension());
    }
}
