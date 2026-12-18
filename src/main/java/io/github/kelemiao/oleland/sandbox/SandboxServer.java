package io.github.kelemiao.oleland.sandbox;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.mixin.session.MinecraftServerAccessor;
import io.github.kelemiao.oleland.mixin.session.OptionsAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.snapshot.SnapshotChunkGenerator;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.CrashReport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.ReportType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.WorldStem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.progress.LoggingLevelLoadListener;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.commands.DeOpCommands;
import net.minecraft.server.commands.OpCommand;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.Util;
import net.minecraft.util.debugchart.LocalSampleLogger;
import net.minecraft.util.debugchart.TpsDebugDimensions;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.level.storage.WorldData;
import net.minecraft.world.level.validation.DirectoryValidator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * A normal integrated server whose world is disposable: it is created around a snapshot, lives in a
 * temporary directory, is never saved to, and is deleted when its thread has ended after the player
 * left it.
 *
 * <p>Derived from Simulatica's {@code WorkshopServer} (MIT, Copyright (c) 2026 Ryan100C); see
 * {@code THIRD_PARTY_NOTICES.md}. The difference is where the content comes from: here the snapshot is
 * placed by the chunk generator, so heightmaps and lighting are the vanilla pipeline's work.
 *
 * <p>Its world has three dimensions. The snapshot is placed in one, see {@link #sandboxLevel}. In
 * another the server's player waits until they are taken into the snapshot: a floor of bedrock and
 * nothing above it, of which next to nothing has to be loaded. The third is void. Until then the
 * server is logged into and running, which is what makes taking the player in a thing of a tick.
 *
 * <p>Its world comes up in the background while the player goes on playing, see {@link Pending}: loading
 * the data of the world's packs takes longer than a frame, and it is not the client's to wait for.
 */
public final class SandboxServer extends IntegratedServer {
    private static final String WORLD_NAME = "Oleland sandbox";
    private static final String DIRECTORY_PREFIX = "sandbox-";
    /**
     * How the loaded data of a sandbox world becomes its stem. It is an object of its own, so that a
     * sandbox's world being loaded can be told from any other, see {@code WorldLoaderMixin}.
     */
    private static final WorldLoader.ResultFactory<WorldData, WorldStem> STEM_FACTORY =
            WorldStem::new;
    /**
     * How far around the player, in chunks, this server loads before placing them; vanilla loads three.
     * Everything else is generated once the player is placed and their chunks are asked for.
     */
    public static final int SPAWN_CHUNK_RADIUS = 1;
    /**
     * How far around its player this server has chunks loaded and simulated while the player waits to be
     * taken in. How far the real server let the player see is set when they are taken in, see
     * {@code SandboxSession.takeThePlayerIn}.
     */
    public static final int PARKED_DISTANCE = 2;

    /**
     * An integrated server writes its tick times into the client's one tick-time logger, which is
     * also what the debug screen's chart reads. A sandbox server runs beside the real integrated
     * server, so writing there too would put two server threads into the same logger — and
     * anything that keeps state per sample fell over on the mixed stream (TweakMore's rich MSPT
     * statistic, whose per-tick table holds one sample, crashed the sandbox on its first tick).
     * The sandbox keeps a logger of its own and logs no tick times at all.
     */
    private final LocalSampleLogger tickTimeLogger = new LocalSampleLogger(TpsDebugDimensions.values().length);

    @Override
    protected LocalSampleLogger getTickTimeLogger() {
        return tickTimeLogger;
    }

    @Override
    public boolean isTickTimeLoggingEnabled() {
        return false;
    }

    /** Loads the data of sandbox worlds, one at a time, and never on the client's thread. */
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Oleland sandbox world");
        thread.setDaemon(true);
        return thread;
    });
    /**
     * Where the last step of loading a sandbox world's data is done: its recipes, advancements and
     * commands are made from what was read. Vanilla has the client's thread do that, for a world the
     * client is about to be in; a sandbox's is made while the client goes on playing, see
     * {@link #loadWorld}.
     */
    private static final ExecutorService APPLIER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Oleland sandbox data");
        thread.setDaemon(true);
        return thread;
    });

    /** The dimension of the sandbox world the snapshot is placed in: the one the client is in. */
    private final ResourceKey<Level> dimension;
    private final Path directory;
    private final SnapshotChunkGenerator generator;
    /** How far the real server let the player see, and how far it simulated: what this server does from {@link #takenIn} on. */
    private final int viewDistance;
    private final int simulationDistance;
    /**
     * Set on this server's thread once its player is taken from where they waited into the snapshot, see
     * {@link #takeIn()}. Until then there is nothing around them but the floor they stand on, and the server
     * sees and simulates {@link #PARKED_DISTANCE}, however far the real server let the player see.
     */
    private volatile boolean takenIn;
    /** Set once the server's world is loaded, see {@link #initServer()}. */
    private volatile boolean initialized;

    private SandboxServer(Thread thread, LevelStorageSource.LevelStorageAccess storage, PackRepository packs,
                          WorldStem stem, ResourceKey<Level> dimension, Path directory, SnapshotChunkGenerator generator,
                          int viewDistance, int simulationDistance) {
        super(thread, Minecraft.getInstance(), storage, packs, stem, Minecraft.getInstance().services(),
                LoggingLevelLoadListener.forSingleplayer());
        this.dimension = dimension;
        this.directory = directory;
        this.generator = generator;
        this.viewDistance = viewDistance;
        this.simulationDistance = simulationDistance;
    }

    /** How far around the player this server sends chunks: {@link #PARKED_DISTANCE} while they wait, and what the real server sent once they are taken in. */
    public int viewDistance() {
        return takenIn ? viewDistance : PARKED_DISTANCE;
    }

    /** How far around the player this server simulates: {@link #PARKED_DISTANCE} while they wait, and what the real server simulated once they are taken in. */
    public int simulationDistance() {
        return takenIn ? simulationDistance : PARKED_DISTANCE;
    }

    /**
     * On this server's thread: its player is taken from where they waited into the snapshot. From now the
     * sandbox reaches as far as the real server let the player see and be simulated. Vanilla makes an
     * integrated server take the client's own settings every tick; this server is asked for these two
     * instead, see {@code IntegratedServerMixin}, and says the distances of here.
     */
    public void takeIn() {
        takenIn = true;
        getPlayerList().setViewDistance(viewDistance);
        getPlayerList().setSimulationDistance(simulationDistance);
    }

    /** The generator that places the snapshot; it is told the snapshot once it is taken, see {@link SnapshotChunkGenerator#retarget}. */
    public SnapshotChunkGenerator generator() {
        return generator;
    }

    /**
     * Before anyone logs in, the server sees and simulates no more than {@link #PARKED_DISTANCE} around
     * its player. Vanilla would have an integrated server take the client's options, see {@code IntegratedServerMixin}.
     */
    @Override
    public boolean initServer() {
        boolean ready = super.initServer();
        if (ready) {
            getPlayerList().setViewDistance(PARKED_DISTANCE);
            getPlayerList().setSimulationDistance(PARKED_DISTANCE);
            opThePlayer();
            allowTheCommandsOfARunningServer();
            CarpetCompat.registerSandboxCommands(this);
            initialized = true;
        }
        return ready;
    }

    /**
     * The sandbox's player is its operator: the world is theirs to do anything in, and its op list lives
     * only in the temporary world. Done before the player logs in, so the level is sent with the login;
     * the name and id are the ones {@link SandboxSession} says hello with.
     */
    private void opThePlayer() {
        User user = Minecraft.getInstance().getUser();
        if (user == null || user.getProfileId() == null || user.getName() == null || user.getName().isEmpty()) {
            OlelandClient.LOGGER.warn("Sandbox: no player is known to be made its operator");
            return;
        }
        getPlayerList().op(new NameAndId(user.getProfileId(), user.getName()));
        OlelandClient.LOGGER.info("Sandbox: its player, {}, is its operator", user.getName());
    }

    /**
     * The sandbox is a world of its own, not a singleplayer one: every command of a running server is
     * the player's, {@code /op} and {@code /deop} among them. A singleplayer world's command selection
     * leaves those two out, so its command tree has no {@code /op} to type and the client refuses it as
     * an unknown command before it is ever sent (run 383).
     */
    private void allowTheCommandsOfARunningServer() {
        OpCommand.register(getCommands().getDispatcher());
        DeOpCommands.register(getCommands().getDispatcher());
        OlelandClient.LOGGER.info("Sandbox: its commands include /op and /deop");
    }

    /**
     * Whether the server's world is loaded and the server is on its own, so a player may be logged in.
     * Vanilla's {@code isReady} is true earlier: already while the server still waits for the chunks
     * around its spawn point to be loaded.
     */
    public boolean isInitialized() {
        return initialized;
    }

    /** The directory all sandbox worlds are created in: {@code <game directory>/oleland/sandboxes}. */
    public static Path root() {
        return Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize()
                .resolve("oleland").resolve("sandboxes");
    }

    /** The factory a sandbox's world is loaded with; the last step of the load can be told by it. */
    public static WorldLoader.ResultFactory<WorldData, WorldStem> stemFactory() {
        return STEM_FACTORY;
    }

    /**
     * A sandbox world on its way: its data loading in the background, and its server started there once
     * they are, and once the servers of the sandboxes before it have ended where that is waited for, see
     * {@link #startOnlyWhere}. Nothing of it is done on the client's thread, which asks {@link #isDone()}
     * and then takes the server: starting one there held a frame back each time a sandbox was prepared
     * (8 to 19 ms).
     */
    static final class Pending {
        private final ResourceKey<Level> dimension;
        private final int viewDistance;
        private final int simulationDistance;
        /** The dimension type of the real world on the screen, where it had one; the sandbox's own is used unless it is taller or lower. */
        private final DimensionType dimensionType;
        /** The client's registries at the time, that the dimension type may be written in the terms of. */
        private final RegistryAccess clientRegistries;
        private final AtomicReference<SnapshotChunkGenerator> generator = new AtomicReference<>();
        private final CompletableFuture<WorldStem> stem;
        /** The server of the world, started on the loading thread once its data is there, see {@link #launch}. */
        private final CompletableFuture<SandboxServer> launched;
        /** Set on the loading thread, before {@link #stem} is done. */
        private volatile Path directory;
        private volatile LevelStorageSource.LevelStorageAccess storage;
        private volatile PackRepository packs;
        /** Set on the loading thread once it has started the server: how long that took. */
        private volatile long launchNanos;
        /** Whether the sandbox was given up before anyone took the server: then none is started, or it is stopped at once. */
        private volatile boolean givenUp;
        /** Whether the world is done away with already, by the loading thread; there is nothing left for {@link #discard} then. */
        private volatile boolean removed;
        /**
         * Whether no server of another sandbox is running; set on the client's thread with
         * {@link #startOnlyWhere} where no server is to run beside another, and asked on the loading
         * thread before the server is started, see {@link #launch}. Until the way is clear the data of the
         * world is loaded as ever; only its server waits.
         */
        private volatile BooleanSupplier theWayIsClear;

        private Pending(ResourceKey<Level> dimension, int viewDistance, int simulationDistance, Path root,
                        DimensionType dimensionType, RegistryAccess clientRegistries) {
            this.dimension = dimension;
            this.viewDistance = viewDistance;
            this.simulationDistance = simulationDistance;
            this.dimensionType = dimensionType;
            this.clientRegistries = clientRegistries;
            this.stem = CompletableFuture.supplyAsync(() -> loadWorld(this, root), LOADER);
            this.launched = this.stem.thenApplyAsync(loaded -> launch(this, loaded), LOADER);
        }

        /** Whether the world is loaded and its server started, or it could not be. */
        boolean isDone() {
            return launched.isDone();
        }

        /**
         * Waits up to the given time for the loading thread to be done with this world: the world
         * loaded and its server started, or the world cleared away after it was given up. Used when
         * the game closes so that a load still in flight is not reported as a world left behind.
         */
        boolean awaitDone(long millis) {
            try {
                launched.get(millis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException ignored) {
                // The failure, or the world left behind, is looked at by the caller.
            }
            return isDone();
        }

        /** The server, once it is started; {@code null} until then, and if none was. */
        SandboxServer started() {
            return launched.isDone() && !launched.isCompletedExceptionally() ? launched.join() : null;
        }

        /** How long starting the server took, on the loading thread; read once {@link #isDone()}. */
        long launchNanos() {
            return launchNanos;
        }

        /**
         * The server of the world. Call on the client thread once {@link #isDone()}.
         *
         * @throws IllegalStateException if the world's data could not be loaded or its server started, or
         *                               the sandbox was given up first; nothing is left behind then
         */
        SandboxServer take() {
            SandboxServer server;
            try {
                server = launched.join();
            } catch (CompletionException failure) {
                throw new IllegalStateException("The sandbox world's data could not be loaded, or its server could not be started",
                        failure.getCause());
            }
            if (server == null) {
                throw new IllegalStateException("The sandbox was given up before its server was started");
            }
            return server;
        }

        /** Says that nobody will take the server: none is started for it any more, or the one started is stopped. */
        void giveUp() {
            givenUp = true;
        }

        /**
         * The server of this world is started only while {@code clear} says that no server of another sandbox
         * is running: where the mods of this installation do not take two servers at once, see
         * {@code SandboxSession.oneServerAtATime}. Call on the client's thread, right after the loading
         * began.
         */
        void startOnlyWhere(BooleanSupplier clear) {
            theWayIsClear = clear;
        }

        /**
         * On the loading thread: waits, if it was told to, until no server of another sandbox is running,
         * see {@link #startOnlyWhere}. The waiting has no end of its own: a sandbox may be in charge for as
         * long as the player likes, and that is no fault to wait out. A server that was told to stop and
         * does not end is left out of what stands in the way by {@code SandboxSession.noServerBeside}.
         *
         * @return whether the server is to be started after all: not if the sandbox was given up meanwhile
         */
        private boolean awaitTheWayIsClear() {
            BooleanSupplier clear = theWayIsClear;
            if (clear == null || clear.getAsBoolean()) {
                return !givenUp;
            }
            while (!clear.getAsBoolean()) {
                if (givenUp) {
                    return false;
                }
                try {
                    Thread.sleep(25);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return true;
                }
            }
            return !givenUp;
        }
    }

    /**
     * Starts loading a world for a sandbox, in the background, and its server once the world is loaded.
     * Nothing of the client waits for it: the client thread asks {@link Pending#isDone()} and then takes
     * the server, see {@link Pending#take}.
     *
     * @param dimension the dimension the client is in, and so the one of the sandbox world the snapshot
     *                  is placed in. Where the player is started is the waiting dimension, see the class
     */
    static Pending startLoading(ResourceKey<Level> dimension) {
        Minecraft mc = Minecraft.getInstance();
        // The world on the screen, as the real server has it: its height may not be the sandbox's own.
        DimensionType dimensionType = mc.level == null ? null : mc.level.dimensionType();
        RegistryAccess registries = mc.level == null ? null : mc.level.registryAccess();
        // What the real server said when the client logged in to it.
        int realViewDistance = ((OptionsAccessor) mc.options).oleland$serverRenderDistance();
        int realSimulationDistance = mc.getConnection() instanceof ClientPacketListenerAccessor listener
                ? listener.oleland$serverSimulationDistance() : 0;
        int viewDistance = realViewDistance > 0 ? realViewDistance : mc.options.renderDistance().get();
        int simulationDistance = realSimulationDistance > 0 ? realSimulationDistance : mc.options.simulationDistance().get();
        return new Pending(dimension, viewDistance, simulationDistance, root(), dimensionType, registries);
    }

    /**
     * On the loading thread: creates the world's directory and loads the data of the world's packs into
     * it. Only what was read is made into recipes and the like elsewhere, on {@link #APPLIER}, since that
     * is what vanilla gives the client's thread to do; nothing of it is the client's.
     */
    private static WorldStem loadWorld(Pending pending, Path root) {
        Path directory;
        LevelStorageSource.LevelStorageAccess storage;
        try {
            Files.createDirectories(root);
            directory = Files.createTempDirectory(root, DIRECTORY_PREFIX);
            storage = LevelStorageSource.createDefault(root).createAccess(directory.getFileName().toString());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        pending.directory = directory;
        pending.storage = storage;
        // Before the packs are read: a world of another height than the sandbox's own is one the snapshot's
        // chunks do not fit, and every chunk generation fails on it (run 1243, the user's server).
        ResourceKey<DimensionType> typeKey = builtinTypeOf(stemOf(pending.dimension));
        writeTheDimensionsType(pending, directory, typeKey);
        // Custom enchantments, trial spawner configurations, trim materials and the other data-driven
        // registries belong to the real server. A fresh vanilla pack repository has only vanilla's
        // copies, which makes every server-only entry look unknown inside the sandbox.
        Path registryPacks = RealRegistriesPack.prepare(pending.clientRegistries, root);
        PackRepository packs;
        if (registryPacks == null) {
            packs = ServerPacksSource.createPackRepository(storage);
        } else {
            DirectoryValidator validator = storage.parent().getWorldDirValidator();
            packs = new PackRepository(
                    new ServerPacksSource(validator),
                    new FolderRepositorySource(registryPacks, PackType.SERVER_DATA, PackSource.WORLD, validator),
                    new FolderRepositorySource(storage.getLevelPath(LevelResource.DATAPACK_DIR),
                            PackType.SERVER_DATA, PackSource.WORLD, validator));
        }
        pending.packs = packs;
        WorldLoader.InitConfig initConfig = new WorldLoader.InitConfig(
                new WorldLoader.PackConfig(packs, WorldDataConfiguration.DEFAULT, false, false),
                Commands.CommandSelection.INTEGRATED, LevelBasedPermissionSet.OWNER);

        // The snapshot's dimension gets the generator that places the snapshot; another is where the
        // player waits; the third stays void.
        ResourceKey<LevelStem> sourceStem = stemOf(pending.dimension);
        ResourceKey<LevelStem> waitingStem = waitingStemOf(sourceStem);
        return WorldLoader.load(initConfig, context -> {
            HolderGetter<DimensionType> types = context.datapackWorldgen().lookupOrThrow(Registries.DIMENSION_TYPE);
            Holder<Biome> voidBiome = context.datapackWorldgen().lookupOrThrow(Registries.BIOME)
                    .getOrThrow(Biomes.THE_VOID);

            Map<ResourceKey<LevelStem>, LevelStem> stems = new LinkedHashMap<>();
            for (ResourceKey<LevelStem> key : List.of(LevelStem.OVERWORLD, LevelStem.NETHER, LevelStem.END)) {
                // Flat without layers is void; the waiting place gets a floor of bedrock to stand on.
                FlatLevelGeneratorSettings layers = new FlatLevelGeneratorSettings(Optional.of(HolderSet.direct()), voidBiome, List.of());
                if (key == waitingStem) {
                    layers = layers.withBiomeAndLayers(List.of(new FlatLayerInfo(1, Blocks.BEDROCK)), Optional.of(HolderSet.direct()), voidBiome);
                }
                layers.updateLayers();
                ChunkGenerator generator = new FlatLevelSource(layers);
                if (key == sourceStem) {
                    generator = new SnapshotChunkGenerator(layers);
                    pending.generator.set((SnapshotChunkGenerator) generator);
                }
                stems.put(key, new LevelStem(types.getOrThrow(builtinTypeOf(key)), generator));
            }
            WorldDimensions.Complete dimensions = new WorldDimensions(stems)
                    .bake(context.datapackDimensions().lookupOrThrow(Registries.LEVEL_STEM));

            GameRules rules = new GameRules(context.dataConfiguration().enabledFeatures());
            rules.set(GameRules.RESPAWN_RADIUS, 0, null);
            // The sandbox's player is taken in where the body stands, a teleport as far as the server
            // need know. Vanilla would take a start that is far from where it last saw them for moving
            // too quickly, and move them back.
            rules.set(GameRules.PLAYER_MOVEMENT_CHECK, false, null);
            // The world on the screen is the real server's, and nothing in it is to appear that the real
            // server never put there: animals would otherwise be spawned on the surface, by the biomes
            // of the snapshot, as in any world.
            rules.set(GameRules.SPAWN_MOBS, false, null);
            // The weather of the sandbox's world does not change on its own: it is given the real world's
            // as the player is taken in, and changes only when asked for in the sandbox. Left to its own
            // cycle, rain would come to the screen from the sandbox and not from the real server.
            rules.set(GameRules.ADVANCE_WEATHER, false, null);
            LevelSettings settings = new LevelSettings(WORLD_NAME, GameType.CREATIVE, false,
                    Difficulty.PEACEFUL, true, rules, context.dataConfiguration());
            PrimaryLevelData data = new PrimaryLevelData(settings, new WorldOptions(0, false, false),
                    dimensions.specialWorldProperty(), dimensions.lifecycle());
            // The world's spawn point is in the waiting dimension, on its floor. A player the server
            // makes for one who logs in starts there, in whichever dimension it names.
            data.setSpawn(new LevelData.RespawnData(GlobalPos.of(ResourceKey.<Level>create(Registries.DIMENSION, waitingStem.identifier()),
                    new BlockPos(0, types.getOrThrow(builtinTypeOf(waitingStem)).value().minY(), 0)), 0.0F, 0.0F));
            // Marked as initialized so that vanilla keeps this spawn point instead of searching for one
            // of its own.
            data.setInitialized(true);
            return new WorldLoader.DataLoadOutput<>(data, dimensions.dimensionsRegistryAccess());
        }, STEM_FACTORY, Util.backgroundExecutor(), APPLIER).join();
    }

    /**
     * On the loading thread, once the world's data is loaded: the snapshot's generator is told of the
     * world's registries, the world's data tag is written, and the server is started. It is all done
     * there, and not on the client's thread, so that a frame on its way to the screen is not held back.
     *
     * @return the server, which is starting; wait for {@link #isReady()}; or {@code null} if the sandbox
     *         was given up while the world loaded or while it waited for the servers before it, in which
     *         case the world is done away with here
     * @throws IllegalStateException if the world has no generator for the snapshot, or its server could
     *                               not be started; nothing is left behind then
     */
    private static SandboxServer launch(Pending pending, WorldStem loaded) {
        if (pending.givenUp || !pending.awaitTheWayIsClear()) {
            // Given up while the world loaded or while it waited for the servers before it: none is started for it.
            discard(pending, loaded, null);
            return null;
        }
        SnapshotChunkGenerator generator = pending.generator.get();
        if (generator == null) {
            IllegalStateException failure = new IllegalStateException("The sandbox world has no generator for the snapshot");
            discard(pending, loaded, failure);
            throw failure;
        }
        long launchStarted = System.nanoTime();
        try {
            generator.bind(loaded.registries().compositeAccess());
            pending.storage.saveDataTag(loaded.registries().compositeAccess(), loaded.worldData());
            SandboxServer server = MinecraftServer.spin(thread -> new SandboxServer(thread, pending.storage, pending.packs, loaded,
                    pending.dimension, pending.directory, generator, pending.viewDistance, pending.simulationDistance));
            pending.launchNanos = System.nanoTime() - launchStarted;
            if (pending.givenUp) {
                // Given up in the very moment of starting. Whoever did finds the server on their next tick and
                // sees to it there, see SandboxSession.finishStopping; should nobody come, as the game closes,
                // it stops by itself, and its world is swept up at the next start.
                server.stopTicking();
            }
            return server;
        } catch (RuntimeException | Error failure) {
            discard(pending, loaded, failure);
            throw failure;
        }
    }

    /**
     * Does away with the world of a sandbox that was given up, or could not get its server, before any
     * server ran in it: closes its files and deletes its directory. Call on the loading thread.
     *
     * @param failure what came of it, to be told of what goes wrong here; {@code null} if the sandbox was
     *                only given up
     */
    private static void discard(Pending pending, WorldStem loaded, Throwable failure) {
        try {
            loaded.close();
        } catch (Throwable cleanupFailure) {
            if (failure != null) {
                failure.addSuppressed(cleanupFailure);
            } else {
                OlelandClient.LOGGER.error("Could not close the world of a sandbox that was given up", cleanupFailure);
            }
        }
        remove(pending.storage, pending.directory);
        pending.removed = true;
    }

    /**
     * Removes what is left of the world of a sandbox that was given up before its server started. There
     * is nothing to do once the loading thread has done with it, see {@link #launch}; what is left is a
     * world whose data could not be loaded. Call on the client thread.
     */
    static void discard(Pending pending) {
        if (pending.removed) {
            return;
        }
        try {
            if (!pending.stem.isCompletedExceptionally()) {
                pending.stem.join().close();
            }
            remove(pending.storage, pending.directory);
        } catch (RuntimeException | Error failure) {
            OlelandClient.LOGGER.error("Could not remove the world of a sandbox at {}", pending.directory, failure);
        }
    }

    /** Closes the world's files and deletes its directory, if there are any. */
    private static void remove(LevelStorageSource.LevelStorageAccess storage, Path directory) {
        try {
            if (storage != null) {
                try {
                    storage.close();
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
            if (directory != null && Files.exists(directory)) {
                // Gone already when the world was given up twice, which loading may have done itself.
                deleteDirectory(directory);
            }
        } catch (RuntimeException | Error failure) {
            OlelandClient.LOGGER.error("Could not remove the world of a sandbox at {}", directory, failure);
        }
    }

    /**
     * Writes the real world's dimension type into a datapack of the sandbox world, where it is not the
     * sandbox's own: without it the world is made of the sandbox's height, and the snapshot's chunks, taken
     * from the real world, do not fit into it. The client's type is written in its own terms, with the
     * registries the client has, so that the sandbox's packs read it back as they read any datapack's.
     * A type the sandbox's packs cannot read is left out: the world is then the sandbox's own, as before.
     */
    private static void writeTheDimensionsType(Pending pending, Path directory, ResourceKey<DimensionType> key) {
        DimensionType type = pending.dimensionType;
        if (type == null || pending.clientRegistries == null) {
            return;
        }
        int[] own = builtinBoundsOf(key);
        if (type.minY() == own[0] && type.height() == own[1]) {
            return;
        }
        JsonElement json;
        try {
            json = DimensionType.DIRECT_CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE, pending.clientRegistries), type)
                    .getOrThrow(message -> new IllegalStateException(message));
        } catch (RuntimeException failure) {
            OlelandClient.LOGGER.warn("Sandbox: the dimension type of the real world could not be written; the sandbox's own is used, "
                    + "and its height may not be the real world's", failure);
            return;
        }
        Path pack = directory.resolve("datapacks").resolve("oleland-dimension-type");
        Path file = pack.resolve("data").resolve(key.identifier().getNamespace())
                .resolve("dimension_type").resolve(key.identifier().getPath() + ".json");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, json.toString(), StandardCharsets.UTF_8);
            Files.writeString(pack.resolve("pack.mcmeta"),
                    "{\"pack\": {\"description\": \"The real world's dimension type, for the sandbox\", \"min_format\": 94, \"max_format\": 94}}",
                    StandardCharsets.UTF_8);
            OlelandClient.LOGGER.info("Sandbox: its world is made as tall as the real one: min_y {} and height {}, instead of {} and {}",
                    type.minY(), type.height(), own[0], own[1]);
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Sandbox: the dimension type of the real world could not be written; the sandbox's own is used", failure);
        }
    }

    /** The bounds of the sandbox's own dimension type for one of the three vanilla stems: its min_y and its height. */
    private static int[] builtinBoundsOf(ResourceKey<DimensionType> key) {
        if (key == BuiltinDimensionTypes.OVERWORLD) {
            return new int[] { -64, 384 };
        }
        return new int[] { 0, 256 };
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

    /** The vanilla dimension type of one of the three vanilla stems. */
    private static ResourceKey<DimensionType> builtinTypeOf(ResourceKey<LevelStem> stem) {
        if (stem == LevelStem.NETHER) {
            return BuiltinDimensionTypes.NETHER;
        }
        return stem == LevelStem.END ? BuiltinDimensionTypes.END : BuiltinDimensionTypes.OVERWORLD;
    }

    /**
     * The dimension the sandbox's player waits in: another one than the snapshot's. Never the End's
     * type over the snapshot's, for the End has a dragon in it and no floor to stand on; and the
     * waiting place is made of a floor.
     */
    static ResourceKey<LevelStem> waitingStemOf(ResourceKey<LevelStem> source) {
        return source == LevelStem.NETHER ? LevelStem.OVERWORLD : LevelStem.NETHER;
    }

    /**
     * Removes the worlds of sandboxes that an earlier run of the game left in {@link #root()}, because
     * it crashed or was killed while one was there. Call once when the game starts, before any sandbox
     * is made. A world that another run of the game is using cannot be told from one that nobody uses,
     * only by its files being locked; such a one is left alone.
     *
     * @return how many were removed
     */
    public static int removeLeftovers() {
        Path root = root();
        if (!Files.isDirectory(root)) {
            return 0;
        }
        int removed = 0;
        try (var paths = Files.list(root)) {
            for (Path path : paths.toList()) {
                if (!Files.isDirectory(path) || !path.getFileName().toString().startsWith(DIRECTORY_PREFIX)) {
                    continue;
                }
                try {
                    deleteDirectory(path);
                    removed++;
                } catch (RuntimeException failure) {
                    OlelandClient.LOGGER.warn("Could not remove the world of a sandbox left behind at {}", path, failure);
                }
            }
        } catch (IOException failure) {
            OlelandClient.LOGGER.error("Could not look for worlds of sandboxes left behind in {}", root, failure);
        }
        return removed;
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
        CarpetCompat.serverStopping(this);
        saidToTheMods(() -> ServerLifecycleEvents.SERVER_STOPPING.invoker().onServerStopping(this), "stopping");
        packetProcessor().close();
        if (isRecordingMetrics()) {
            cancelRecordingMetrics();
        }
        OlelandClient.LOGGER.info("Stopping the sandbox's server");
        getConnection().stop();
        PlayerList players = getPlayerList();
        if (players != null) {
            players.removeAll();
            for (ServerPlayer player : List.copyOf(players.getPlayers())) {
                players.remove(player);
            }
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
        saidToTheMods(() -> ServerLifecycleEvents.SERVER_STOPPED.invoker().onServerStopped(this), "stopped");
        CarpetCompat.serverStopped(this);
    }

    /**
     * Fabric's {@code SERVER_STOPPING} and {@code SERVER_STOPPED} are injected into
     * {@code MinecraftServer.stopServer}, at its head and its tail, and {@link #stopServer()} replaces that
     * method without calling it. Said here instead, where vanilla's would have been: what a mod made for
     * this server as it started, at {@code SERVER_STARTING}, is unmade as it ends. A handler that fails
     * must not keep the server from being stopped: its world could not be done away with then.
     *
     * @param event the saying of it
     * @param what "stopping" or "stopped", for the log
     */
    private static void saidToTheMods(Runnable event, String what) {
        try {
            event.run();
        } catch (RuntimeException | Error failure) {
            OlelandClient.LOGGER.warn("A mod failed as it was told that the sandbox's server is {}; the server is stopped all the same",
                    what, failure);
        }
    }

    /** Everyone in the sandbox may use every command; nothing in it can reach the real server. */
    @Override
    public LevelBasedPermissionSet getProfilePermissions(NameAndId player) {
        return LevelBasedPermissionSet.OWNER;
    }

    /**
     * Vanilla hands the report to the client, which then crashes. A crash of the disposable world must
     * not take the game and the connection to the real server down with it. The report is written into
     * the log here, and not into the game's {@code crash-reports} folder, which a launcher reads as a
     * crash of the game, see {@code MinecraftServerMixin}.
     * <p>
     * With the player in the sandbox its connection closes, and they go back to the real world, where
     * the reason is told, see {@code SandboxSession.localConnectionFailed}; with nobody in it, as with one
     * made ready in the background, nothing is seen of it.
     */
    @Override
    public void onServerCrash(CrashReport report) {
        SandboxSession session = SandboxSession.ofServer(this);
        boolean inIt = session != null && session.inCharge();
        if (inIt) {
            session.serverCrashed();
        }
        String said = (inIt
                ? "The sandbox server crashed while the player was in it. The game goes on; the player goes back to the real world."
                : "The server of a sandbox that nobody was in crashed. The game goes on as it was.")
                + " Its crash report is not written into the game's crash-reports folder, where a launcher would take it for a crash of the game; it is in this log below.";
        if (inIt) {
            OlelandClient.LOGGER.error(said, report.getFriendlyReport(ReportType.CRASH));
        } else {
            // Nobody asked for that sandbox, and nobody is disturbed: a warning, as with any other that came to nothing.
            OlelandClient.LOGGER.warn(said, report.getFriendlyReport(ReportType.CRASH));
        }
    }

    /** The directory of this server's world. It exists only as long as the server does. */
    public Path directory() {
        return directory;
    }

    /** The level the snapshot is placed in: the one the client is in. */
    public ServerLevel sandboxLevel() {
        return getLevel(dimension);
    }
}
