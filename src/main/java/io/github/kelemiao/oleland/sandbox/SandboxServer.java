package io.github.kelemiao.oleland.sandbox;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import io.github.kelemiao.oleland.kernel.ServerLane;
import io.github.kelemiao.oleland.kernel.execution.BackendRun;
import io.github.kelemiao.oleland.kernel.execution.ExecutionBackend;
import io.github.kelemiao.oleland.kernel.execution.TickCommand;
import io.github.kelemiao.oleland.kernel.ServerLogicHost;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.mixin.session.MinecraftServerAccessor;
import io.github.kelemiao.oleland.mixin.session.OptionsAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.snapshot.SnapshotChunkGenerator;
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
import io.github.kelemiao.oleland.snapshot.SandboxFlatGenerator;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;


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
 * <p>Its world comes up in the background while the player goes on playing, see {@link VanillaBackend}: loading
 * the data of the world's packs takes longer than a frame, and it is not the client's to wait for.
 */
public final class SandboxServer extends IntegratedServer implements ExecutionBackend.Host {
    public final ViaBlocks viaBlocks = new ViaBlocks();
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
     * Set on this server's thread once its player is taken from where they waited into the snapshot.
     * The full view is not opened until the 3×3 around the landing point is tracked, see
     * {@link #settle()}: with a view distance of sixteen, opening it first makes a normal brief
     * takeover generate and track hundreds of non-simulated chunks before the player can move.
     */
    private volatile boolean takenIn;
    /** Set once the player is settled and the full remote view and simulation distance may be opened. */
    private volatile boolean settled;
    /** Set once the server's world is loaded, see {@link #initServer()}. */
    private volatile boolean initialized;
    private ServerLogicHost logic;

    public ServerLogicHost logic() { return logic; }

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

    /** How far around the player this server sends chunks: {@link #PARKED_DISTANCE} until settled, then the real server's distance. */
    public int viewDistance() {
        return settled ? viewDistance : PARKED_DISTANCE;
    }

    /** How far around the player this server simulates: {@link #PARKED_DISTANCE} until settled, then the real server's distance. */
    public int simulationDistance() {
        return settled ? simulationDistance : PARKED_DISTANCE;
    }

    /**
     * On this server's thread: its player is taken from where they waited into the snapshot. The
     * small landing view remains until {@link #settle()}, so hundreds of remote-view chunks do not
     * delay the player's own take-in. Vanilla makes an integrated server take the client's own
     * settings every tick; this server is asked for these two instead, see
     * {@code IntegratedServerMixin}.
     */
    public void takeIn() {
        takenIn = true;
    }

    /**
     * On this server's thread, after the player is settled around the landing point: opens the full
     * view and simulation distance reported by the real server. Chunk loading then proceeds in the
     * background without holding the player in the takeover wait.
     */
    public void settle() {
        if (!takenIn || settled) {
            return;
        }
        settled = true;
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
        logic = ServerLogicHost.resolve();
        boolean ready = super.initServer();
        if (ready) {
            getPlayerList().setViewDistance(PARKED_DISTANCE);
            getPlayerList().setSimulationDistance(PARKED_DISTANCE);
            opThePlayer();
            allowTheCommandsOfARunningServer();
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

    public static final ExecutionBackend.Profile PROFILE = new ExecutionBackend.Profile(
            "vanilla", ExecutionBackend.Deployment.EMBEDDED, ExecutionBackend.Scheduling.SINGLE,
            java.util.Set.of(ExecutionBackend.Capability.LOCAL_HANDOFF, ExecutionBackend.Capability.GLOBAL_CLOCK,
                    ExecutionBackend.Capability.SIGNAL_RECORDER));

    @Override public boolean readyForLogin() { return isInitialized() && !isShutdown(); }
    @Override public java.util.concurrent.CompletionStage<?> termination() {
        return ServerLane.threadExit(getRunningThread());
    }
    @Override public void requestStop() { stopTicking(); }

    /** Called on the simulation thread, including when a condition stops a multi-step run. */
    @Override public boolean control(TickCommand command) {
        if (!isSameThread() || isShutdown()) return false;
        var clock = tickRateManager();
        switch (command.kind()) {
            case PAUSE, RESUME -> {
                clock.stopStepping();
                clock.setFrozen(command.kind() == TickCommand.Kind.PAUSE);
            }
            case STEP -> {
                if (clock.isSteppingForward()) return false;
                clock.setFrozen(true);
                return clock.stepGameIfPaused(command.value());
            }
            case RATE -> clock.setTickRate(command.value());
        }
        return true;
    }

    /** Only this adapter constructs a local Minecraft world. Capture client objects before leaving the client thread. */
    private static final class VanillaBackend implements ExecutionBackend<SandboxServer> {
        private final ResourceKey<Level> dimension;
        private final int viewDistance;
        private final int simulationDistance;
        private final Path root;
        private final DimensionType dimensionType;
        private final RegistryAccess clientRegistries;
        private final AtomicReference<SnapshotChunkGenerator> generator = new AtomicReference<>();
        private Path directory;
        private LevelStorageSource.LevelStorageAccess storage;
        private PackRepository packs;
        private WorldStem loaded;
        private boolean transferred;

        VanillaBackend(ResourceKey<Level> dimension, int viewDistance, int simulationDistance, Path root,
                       DimensionType dimensionType, RegistryAccess clientRegistries) {
            this.dimension = dimension;
            this.viewDistance = viewDistance;
            this.simulationDistance = simulationDistance;
            this.root = root;
            this.dimensionType = dimensionType;
            this.clientRegistries = clientRegistries;
        }

        @Override public Profile profile() { return PROFILE; }

        @Override public void prepare() {
            loaded = loadWorld(this, root);
            if (generator.get() == null) throw new IllegalStateException("Missing sandbox generator");
            generator.get().bind(loaded.registries().compositeAccess());
            storage.saveDataTag(loaded.registries().compositeAccess(), loaded.worldData());
        }

        @Override public SandboxServer launch() {
            SandboxServer host = MinecraftServer.spin(thread -> new SandboxServer(thread, storage, packs,
                    loaded, dimension, directory, generator.get(), viewDistance, simulationDistance));
            transferred = true;
            return host;
        }

        @Override public void dispose() throws IOException {
            // Before spin the loader owns both handles. After spin Minecraft closes them at shutdown.
            try {
                if (!transferred && loaded != null) loaded.close();
            } finally {
                if (!transferred && storage != null) storage.close();
                if (directory != null && Files.exists(directory)) deleteDirectory(directory);
            }
        }
    }

    static BackendRun<SandboxServer> startLoading(ResourceKey<Level> dimension) {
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
        return BackendRun.start(new VanillaBackend(dimension, viewDistance, simulationDistance, root(), dimensionType, registries),
                LOADER, ExecutionBackend.Capability.LOCAL_HANDOFF);
    }

    /**
     * On the loading thread: creates the world's directory and loads the data of the world's packs into
     * it. Only what was read is made into recipes and the like elsewhere, on {@link #APPLIER}, since that
     * is what vanilla gives the client's thread to do; nothing of it is the client's.
     */
    private static WorldStem loadWorld(VanillaBackend pending, Path root) {
        Path directory;
        LevelStorageSource.LevelStorageAccess storage;
        try {
            Files.createDirectories(root);
            directory = Files.createTempDirectory(root, DIRECTORY_PREFIX);
            pending.directory = directory;
            storage = LevelStorageSource.createDefault(root).createAccess(directory.getFileName().toString());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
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
            RealRegistriesPack.alignIds(pending.clientRegistries, context.datapackWorldgen());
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
                ChunkGenerator generator = new SandboxFlatGenerator(layers);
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
            // 0.3.34: the sandbox's world spawns on its own, as any world does: animals on the surface
            // by the biomes of the snapshot, monsters by the difficulty the screen has (see WorldState).
            // The rule is left at vanilla's default, spawn_mobs = true.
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
     * Writes the real world's dimension type into a datapack of the sandbox world, where it is not the
     * sandbox's own: without it the world is made of the sandbox's height, and the snapshot's chunks, taken
     * from the real world, do not fit into it. The client's type is written in its own terms, with the
     * registries the client has, so that the sandbox's packs read it back as they read any datapack's.
     * A type the sandbox's packs cannot read is left out: the world is then the sandbox's own, as before.
     */
    private static void writeTheDimensionsType(VanillaBackend pending, Path directory, ResourceKey<DimensionType> key) {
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

    /** How long the one who asked this server to stop waits for its thread; nothing of the world is kept, see {@link #halt}. */
    private static final long STOPPING_WAIT_MILLIS = 10_000L;

    /**
     * Vanilla queues a task on the server thread first, and waits for it to run. Once that thread has
     * left its loop, for example while it is stopping in the background, the wait would never end. The
     * task only removes players who are not the host, which the sandbox never has, so it is left out.
     *
     * <p>The wait for the thread is bounded. Nothing of this world is kept, so the game that is closing
     * need not wait for its last writes: with C2ME the entity storage's last flush ran on its own storage
     * thread and sat in a file's {@code force} for minutes, and the game could not be closed (run 7).
     * What is left of a world that had not stopped is removed when the game next starts. Callers that
     * remove the world go by {@link #isShutdown()}, which stays false until the thread has ended.
     */
    @Override
    public void halt(boolean wait) {
        if (isShutdown()) {
            return;
        }
        stopTicking();
        if (wait) {
            Thread thread = getRunningThread();
            try {
                thread.join(STOPPING_WAIT_MILLIS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                OlelandClient.LOGGER.error("Interrupted while waiting for the sandbox's server to stop", interrupted);
            }
            if (thread.isAlive()) {
                // Said as a warning and not as an error: the game closes all the same, and what is left of the
                // world is removed when it next starts, see SandboxSession.shutdown.
                OlelandClient.LOGGER.warn("Sandbox: its server has not stopped {} s after it was asked to; the game does not wait for it any longer",
                        STOPPING_WAIT_MILLIS / 1000L);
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
            java.util.concurrent.locks.LockSupport.unpark(getRunningThread());
        }
    }

    /**
     * Nothing of this world is kept: it is deleted as soon as this server has stopped. Vanilla would
     * run every chunk through its save pipeline here, which was nearly all of the time leaving the
     * sandbox took. Everything else in {@code MinecraftServer.stopServer()} runs as in singleplayer,
     * including the mod mixins and Fabric's lifecycle/world-unload events, so installed server mods
     * (Carpet among them) see the same teardown they get when a singleplayer world closes.
     */
    @Override
    public boolean saveAllChunks(boolean suppressLogs, boolean flush, boolean force) {
        return true;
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

    // On the server thread, end the parked world's outstanding 50 ms idle interval.
    void beginEntryTicks() {
        var clock = (MinecraftServerAccessor) (MinecraftServer) this;
        long now = Util.getNanos();
        clock.oleland$nextTick(now);
        clock.oleland$delayedDeadline(now);
    }
}
