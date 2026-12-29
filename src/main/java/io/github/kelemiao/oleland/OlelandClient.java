package io.github.kelemiao.oleland;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.kelemiao.oleland.compat.OlelandConfigScreen;
import io.github.kelemiao.oleland.compat.OlelandExitScreen;
import io.github.kelemiao.oleland.export.LitematicExport;
import io.github.kelemiao.oleland.gta.GtaAnimation;
import io.github.kelemiao.oleland.heaven.HeavenAnimation;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.timestop.TimeStopEffect;
import io.github.kelemiao.oleland.ui.FieldType;
import io.github.kelemiao.oleland.ui.ToolScreen;
import io.github.kelemiao.oleland.ui.SignalScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.api.ClientModInitializer;
import io.github.kelemiao.oleland.kernel.ServerLogicHost;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Client entrypoint of Oleland.
 */
public final class OlelandClient implements ClientModInitializer {

    public static final String MOD_ID = "oleland";
    public static final String VERSION = FabricLoader.getInstance().getModContainer(MOD_ID)
            .orElseThrow().getMetadata().getVersion().getFriendlyString();
    public static final String MINECRAFT_VERSION = /*$ minecraft*/"1.21.11";
    public static final Logger LOGGER = LoggerFactory.getLogger("Oleland");

    private static KeyMapping toggleSandbox;
    /** Whether the key was down at the end of the tick before: a key held down goes on being struck, and is one press. */
    private static boolean keyWasDown;
    private static boolean entryWarmPending = true;
    @Override
    public void onInitializeClient() {
        io.github.kelemiao.oleland.sandbox.PhaseProbeClient.init();
        LOGGER.info("Oleland {} for Minecraft {} initialising", VERSION, MINECRAFT_VERSION);
        OlelandConfig.load();
        FieldType.prepare();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { FieldType.release(); io.github.kelemiao.oleland.sandbox.IndependentExperiment.shutdown(); });
        // 时停音效（Ripples-of-the-Past 的 THE WORLD 音效与 DIO 台词）：assets/oleland/sounds/*.ogg
        for (Map.Entry<Identifier, SoundEvent> sound : TimeStopEffect.SOUNDS.entrySet()) {
            Registry.register(BuiltInRegistries.SOUND_EVENT, sound.getKey(), sound.getValue());
        }
        // 天堂制造的 BGM（Crucified 的 15 秒片段）：assets/oleland/sounds/heaven_crucified.ogg
        Registry.register(BuiltInRegistries.SOUND_EVENT, HeavenAnimation.MUSIC_ID, HeavenAnimation.MUSIC);
        // Worlds of sandboxes that an earlier run of the game left behind, because it crashed or was killed.
        int removed = SandboxServer.removeLeftovers();
        if (removed > 0) {
            LOGGER.info("Removed {} world(s) of sandboxes that an earlier run of the game left behind", removed);
        }
        // Unbound by default. Pressing it opens the sandbox, or leaves it again while it is open. Held down,
        // it is one press; while the sandbox is on its way in or out it is not answered.
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        toggleSandbox = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.oleland.enter_sandbox", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
        KeyMapping tools=KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.oleland.tools",InputConstants.Type.KEYSYM,InputConstants.UNKNOWN.getValue(),category));
        KeyMapping probe=KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.oleland.probe",InputConstants.Type.KEYSYM,InputConstants.UNKNOWN.getValue(),category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // CLIENT_STARTED precedes the asynchronous initial resource reload. Compiling a
            // post chain there can cache a missing shader and trigger Minecraft's recovery UI.
            if (entryWarmPending && client.getOverlay() == null
                    && (client.level != null || client.screen instanceof net.minecraft.client.gui.screens.TitleScreen)) {
                entryWarmPending = false;
                SandboxManager.warmEntry(client);
            }
            FieldType.tick();
            io.github.kelemiao.oleland.sandbox.IndependentExperiment.tick(client);
            handleKeyPress();
            while(tools.consumeClick())if(client.screen==null)openTools(false);
            while(probe.consumeClick())if(client.screen==null)SignalScreen.bindTarget(client);
            tick();
        });
        // Only an instance that actually has independent configuration or
        // archives gets a title shortcut. The ordinary title screen is unchanged.
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client,screen,width,height)->{
            if((screen instanceof net.minecraft.client.gui.screens.TitleScreen
                    ||screen instanceof net.minecraft.client.gui.screens.PauseScreen
                        &&!SandboxManager.isActive()&&!io.github.kelemiao.oleland.sandbox.IndependentExperiment.busy())
                    &&io.github.kelemiao.oleland.sandbox.IndependentExperiment.hasLibrary(client)){
                net.fabricmc.fabric.api.client.screen.v1.Screens.getButtons(screen).add(
                        net.minecraft.client.gui.components.Button.builder(
                                Component.translatable("oleland.independent.library"),
                                button->io.github.kelemiao.oleland.sandbox.IndependentExperiment.openLibrary())
                                .bounds(Math.max(4,width-118),8,110,20).build());
            }
        });
        // /oleland 打开设置界面（README「操作方式」）。
        registerOlelandCommands(LOCAL_COMMANDS);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher,buildContext)->registerOlelandCommands(dispatcher));
        // The sandbox's server says at the end of its tick when it has the player settled, see SandboxSession.
        ServerLogicHost.register();
        ServerTickEvents.START_SERVER_TICK.register(SandboxSession::serverStartingTick);
        ServerTickEvents.END_SERVER_TICK.register(SandboxSession::serverTicked);
        ServerChunkEvents.CHUNK_LOAD.register(SandboxSession::chunkLoaded);
    }

    private static final CommandDispatcher<FabricClientCommandSource> LOCAL_COMMANDS=new CommandDispatcher<>();

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> terrainCommand(){
        return ClientCommandManager.literal("terrain")
                .then(ClientCommandManager.argument("archive",com.mojang.brigadier.arguments.StringArgumentType.word())
                        .then(ClientCommandManager.argument("kind",com.mojang.brigadier.arguments.StringArgumentType.word())
                                .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.terrain(
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive"),
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"kind")))
                                .then(ClientCommandManager.literal("at")
                                        .then(ClientCommandManager.argument("x",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                .then(ClientCommandManager.argument("y",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                        .then(ClientCommandManager.argument("z",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                                .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.terrainAt(
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive"),
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"kind"),
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"x"),
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"y"),
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"z")))
                                                                .then(ClientCommandManager.literal("backpack")
                                                                        .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.terrainBackpack(
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive"),
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"kind"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"x"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"y"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"z"))))
                                                                .then(ClientCommandManager.literal("gameplay")
                                                                        .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.terrainGameplay(
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive"),
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"kind"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"x"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"y"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"z"))))))))));
    }
    private static void registerOlelandCommands(CommandDispatcher<FabricClientCommandSource> dispatcher){
        dispatcher.register(ClientCommandManager.literal("oleland")
                        .executes(context -> {
                            Minecraft.getInstance().execute(OlelandClient::openSettings);
                            return 1;
                        })
                        // Local documentation, not a claim to have detected a proxy, original type or colour.
                        .then(ClientCommandManager.literal("compat").executes(context -> {
                            for (String key : new String[]{"title","translation","display"})
                                context.getSource().sendFeedback(Component.translatable("oleland.compat.snapshot."+key));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("dimension-snapshot").executes(context ->
                                io.github.kelemiao.oleland.sandbox.SandboxManager.enterDimensionSnapshot()?1:0))
                        .then(ClientCommandManager.literal("independent")
                                .executes(context -> {
                                    context.getSource().sendFeedback(Component.literal("Independent Fabric: " + io.github.kelemiao.oleland.sandbox.IndependentExperiment.status()));
                                    return 1;
                                })
                                .then(ClientCommandManager.literal("configure")
                                        .then(ClientCommandManager.argument("template", com.mojang.brigadier.arguments.StringArgumentType.string())
                                                .then(ClientCommandManager.argument("bridge", com.mojang.brigadier.arguments.StringArgumentType.string())
                                                        .then(ClientCommandManager.argument("sha256", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                                .then(ClientCommandManager.argument("heap", com.mojang.brigadier.arguments.IntegerArgumentType.integer(512,8192))
                                                                        .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.configure(
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"template"),
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"bridge"),
                                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"sha256"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"heap"))))))))
                                .then(ClientCommandManager.literal("export")
                                        .then(ClientCommandManager.argument("archive", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .then(ClientCommandManager.argument("sha256", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                        .then(ClientCommandManager.argument("radius", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,3))
                                                                .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.exportArchive(
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive"),
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"sha256"),
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"radius")))))))
                                .then(ClientCommandManager.literal("fork-saved")
                                        .executes(c->io.github.kelemiao.oleland.sandbox.PreservedFabricFork.openSaved()))
                                .then(ClientCommandManager.literal("fork")
                                        .executes(c->io.github.kelemiao.oleland.sandbox.PreservedFabricFork.open(1))
                                        .then(ClientCommandManager.argument("radius",com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,3))
                                                .executes(c->io.github.kelemiao.oleland.sandbox.PreservedFabricFork.open(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"radius")))))
                                .then(ClientCommandManager.literal("export-integrated")
                                        .then(ClientCommandManager.argument("archive",com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .then(ClientCommandManager.argument("sha256",com.mojang.brigadier.arguments.StringArgumentType.word())
                                                        .then(ClientCommandManager.argument("radius",com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,3))
                                                                .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.exportIntegrated(
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive"),
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"sha256"),
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"radius")))))))
                                .then(ClientCommandManager.literal("launch")
                                        .then(ClientCommandManager.argument("archive", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.launch(
                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive")))))
                                .then(ClientCommandManager.literal("configure-platform")
                                        .then(ClientCommandManager.argument("kind", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .then(ClientCommandManager.argument("template", com.mojang.brigadier.arguments.StringArgumentType.string())
                                                        .then(ClientCommandManager.argument("bridge", com.mojang.brigadier.arguments.StringArgumentType.string())
                                                                .then(ClientCommandManager.argument("sha256", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                                        .then(ClientCommandManager.argument("heap", com.mojang.brigadier.arguments.IntegerArgumentType.integer(512,8192))
                                                                                .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.configurePlatform(
                                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"kind"),
                                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"template"),
                                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"bridge"),
                                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"sha256"),
                                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"heap")))))))))
                                .then(ClientCommandManager.literal("custom")
                                        .then(ClientCommandManager.literal("review")
                                                .then(ClientCommandManager.argument("descriptor",com.mojang.brigadier.arguments.StringArgumentType.string())
                                                        .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.customReview(
                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"descriptor")))))
                                        .then(ClientCommandManager.literal("fresh")
                                                .then(ClientCommandManager.argument("descriptor",com.mojang.brigadier.arguments.StringArgumentType.string())
                                                        .then(ClientCommandManager.argument("review",com.mojang.brigadier.arguments.StringArgumentType.word())
                                                                .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.customFresh(
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"descriptor"),
                                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"review")))))))
                                .then(terrainCommand())
                                .then(ClientCommandManager.literal("paperphase")
                                        .then(ClientCommandManager.literal("capture")
                                                .then(ClientCommandManager.argument("archive",com.mojang.brigadier.arguments.StringArgumentType.word())
                                                        .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.capturePaperPhase(
                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive")))))
                                        .then(ClientCommandManager.literal("start")
                                                .then(ClientCommandManager.argument("archive",com.mojang.brigadier.arguments.StringArgumentType.word())
                                                        .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.paperPhase(
                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive")))))
                                        .then(ClientCommandManager.literal("read")
                                                .executes(c->io.github.kelemiao.oleland.sandbox.IndependentExperiment.readPaperPhase())))
                                .then(ClientCommandManager.literal("vanilla-saved-local")
                                        .then(ClientCommandManager.argument("folder",com.mojang.brigadier.arguments.StringArgumentType.string())
                                                .executes(c->io.github.kelemiao.oleland.sandbox.VanillaExperiment.openClosed(
                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"folder")))))
                                .then(ClientCommandManager.literal("vanilla-keep")
                                        .executes(c->io.github.kelemiao.oleland.sandbox.VanillaExperiment.keep()))
                                .then(ClientCommandManager.literal("vanilla-saved")
                                        .executes(c->io.github.kelemiao.oleland.sandbox.VanillaExperiment.open(true)))
                                .then(ClientCommandManager.literal("fresh")
                                        .then(ClientCommandManager.argument("kind", com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.fresh(
                                                        com.mojang.brigadier.arguments.StringArgumentType.getString(c,"kind")))))
                                .then(ClientCommandManager.literal("pause").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.clock(io.github.kelemiao.oleland.kernel.execution.TickCommand.PAUSE)))
                                .then(ClientCommandManager.literal("resume").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.clock(io.github.kelemiao.oleland.kernel.execution.TickCommand.RESUME)))
                                .then(ClientCommandManager.literal("step")
                                        .then(ClientCommandManager.literal("1").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.clock(io.github.kelemiao.oleland.kernel.execution.TickCommand.step(1))))
                                        .then(ClientCommandManager.literal("10").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.clock(io.github.kelemiao.oleland.kernel.execution.TickCommand.step(10))))
                                        .then(ClientCommandManager.literal("100").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.clock(io.github.kelemiao.oleland.kernel.execution.TickCommand.step(100)))))
                                .then(ClientCommandManager.literal("observe")
                                        .then(ClientCommandManager.argument("x",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                .then(ClientCommandManager.argument("y",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                        .then(ClientCommandManager.argument("z",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                                .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.observe(
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"x"),
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"y"),
                                                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"z")))))))
                                .then(ClientCommandManager.literal("library")
                                        .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.openLibrary()))
                                .then(ClientCommandManager.literal("save")
                                        .then(ClientCommandManager.argument("archive",com.mojang.brigadier.arguments.StringArgumentType.word())
                                                .then(ClientCommandManager.argument("radius",com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,3))
                                                        .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.saveArchive(
                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"archive"),
                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"radius"))))))
                                .then(ClientCommandManager.literal("signal")
                                        .then(ClientCommandManager.literal("ui").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.openSignalUi()))
                                        .then(ClientCommandManager.literal("read").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.readSignals()))
                                        .then(ClientCommandManager.literal("clear").executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.clearSignals()))
                                        .then(ClientCommandManager.literal("export")
                                                .then(ClientCommandManager.argument("name",com.mojang.brigadier.arguments.StringArgumentType.word())
                                                        .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.exportSignals(
                                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c,"name")))))
                                        .then(ClientCommandManager.literal("toggle")
                                                .then(ClientCommandManager.argument("x",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                        .then(ClientCommandManager.argument("y",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                                .then(ClientCommandManager.argument("z",com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                                                                        .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.toggleSignal(
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"x"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"y"),
                                                                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"z"))))))))
                                .then(ClientCommandManager.literal("exit")
                                        .executes(c -> io.github.kelemiao.oleland.sandbox.IndependentExperiment.exit())))
                        .then(ClientCommandManager.literal("phaseprobe").executes(context ->
                                io.github.kelemiao.oleland.sandbox.PhaseProbeClient.request()))
                        .then(ClientCommandManager.literal("kernel").executes(context -> {
                            var session = SandboxSession.current();
                            var backend = session == null ? SandboxServer.PROFILE : session.backendProfile();
                            String report = "Oleland / " + backend.id() + " " + backend.deployment()
                                    + " " + backend.scheduling() + " / logic=" + ServerLogicHost.selected()
                                    + " / " + SandboxManager.state();
                            if (session != null) {
                                var info = session.kernelStatus();
                                var sync = info.synchronization();
                                var timing = session.entryTiming();
                                if (timing != null) report += "\n" + timing + "\n";
                                report += " replay=" + session.deferredCount() + " peak=" + session.deferredPeak();
                                report += "   chunks=" + info.chunks() + "   held=" + info.heldMachineChunks()
                                        + "   wake=" + info.queuedWakeups() + "   frozen=" + info.frozen()
                                        + "   Servux=" + (info.servux() ? "waiting " + sync.waiting()
                                        + ", unanswered " + sync.unanswered() : "off");
                                var inputs = info.inputs();
                                if (inputs != null) {
                                    var scope = inputs.scope();
                                    report += "\n#" + scope.capture() + " " + scope.dimension() + " " + scope.terrain()
                                            + " @clientGT " + scope.clientTick() + "   missingAtKey=" + scope.missingAtCapture()
                                            + "   added=" + inputs.laterChunks() + "   inferredBlockTicks=" + inputs.inferredBlockTicks();
                                    String localTicks = session.integratedTickRange();
                                    if (localTicks != null) report += "   integrated NBT @GT " + localTicks;
                                    var restored = session.restoredTicks();
                                    if (restored != null) report += "\nLanding @GT " + restored.tick()
                                            + " blocks=" + restored.blocks() + " fluids=" + restored.fluids()
                                            + " events=" + restored.events() + " skipped=" + restored.skipped();
                                    if(restored!=null)report+="\n"+Component.translatable("oleland.kernel.phase.landing",
                                            restored.loadedSourceChunks(),restored.missingSourceChunks(),restored.inactiveSourceChunks(),
                                            restored.sourcePendingWithoutOrder(),restored.sourceAmbiguousOrders(),
                                            restored.targetMissing(),restored.targetMismatch(),restored.targetOverlap()).getString();
                                    else report+="\n"+Component.translatable(localTicks==null?"oleland.kernel.phase.unobserved":"oleland.kernel.phase.pending").getString();
                                    if (info.servux() || localTicks != null) {
                                        var blocks = inputs.blocks();
                                        var entities = inputs.entities();
                                        report += (localTicks == null ? "\nServux blocks=" : "\nIntegrated blocks=") + blocks.accepted() + " entities=" + entities.accepted()
                                                + " pending=" + (blocks.pending() + entities.pending() + entities.buffered())
                                                + " missing=" + (blocks.missing() + entities.missing())
                                                + " noData=" + (blocks.noData() + entities.noData())
                                                + " removed=" + entities.removed()
                                                + " rejected=" + (blocks.rejected() + entities.rejected())
                                                + " stored=" + blocks.stored() + " replayFailed=" + blocks.replayFailed();
                                    }
                                }
                            }
                            if(session==null&&Minecraft.getInstance().level!=null&&!Minecraft.getInstance().hasSingleplayerServer())
                                report+="\n"+io.github.kelemiao.oleland.sandbox.PhaseProbeClient.diagnostic().getString();
                            context.getSource().sendFeedback(Component.literal(report));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("ui").executes(context -> openTools(true)))
                        .then(ClientCommandManager.literal("tools").executes(context -> openTools(false)))
                        .then(ClientCommandManager.literal("probe").executes(context -> {
                            SignalScreen.bindTarget(Minecraft.getInstance());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("export")
                                .then(ClientCommandManager.literal("changes")
                                        .executes(context -> exportFromCommand(false)))
                                .then(ClientCommandManager.literal("all")
                                        .executes(context -> exportFromCommand(true)))));
    }

    /** This namespace is client-only even if a parked/sandbox listener's global
     * Fabric command dispatcher has just been replaced, or Mixin callback order
     * makes the sandbox packet router run before Fabric's command interceptor.
     * The same command tree still appears in normal Fabric suggestions. */
    public static boolean executeLocalCommand(ClientPacketListener listener,String command){
        String words=command.startsWith("/")?command.substring(1):command;
        if(!io.github.kelemiao.oleland.kernel.CommandRoute.clientOnly(words))return false;
        var mc=Minecraft.getInstance();
        if(!mc.isSameThread()){
            mc.execute(()->executeLocalCommand(listener,command));return true;
        }
        if(mc.getConnection()==null||mc.player==null)return true;
        var session=SandboxSession.current();
        if(listener!=mc.getConnection()&&(session==null||session.sandboxListener()!=listener))return true;
        var source=(FabricClientCommandSource)mc.getConnection().getSuggestionsProvider();
        try{LOCAL_COMMANDS.execute(words,source);}
        catch(CommandSyntaxException|RuntimeException failure){
            source.sendError(Component.literal(failure.getMessage()==null?"Oleland local command failed":failure.getMessage()));
        }
        return true;
    }

    private static int openTools(boolean title) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.setScreen(new ToolScreen(null,title)));
        return 1;
    }

    /** 打开 Oleland 的设置界面。 */
    public static void openSettings() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        Screen parent = mc.screen;
        mc.setScreen(new OlelandConfigScreen(parent));
    }

    /**
     * /oleland export changes|all：在沙盒里直接把改动或整个快照区域导出成 .litematic，不出沙盒。
     */
    private static int exportFromCommand(boolean whole) {
        Minecraft mc = Minecraft.getInstance();
        SandboxSession session = SandboxSession.current();
        SandboxServer server = session == null ? null : session.server();
        if (SandboxManager.state() != SandboxManager.State.ACTIVE || server == null) {
            sendMessage(Component.translatable("oleland.message.not_in_sandbox"));
            return 0;
        }
        BlockPos centre = mc.player == null ? BlockPos.ZERO : mc.player.blockPosition();
        server.execute(() -> {
            Path file = null;
            String error = null;
            try {
                file = LitematicExport.write(session, whole, centre);
            } catch (Throwable failure) {
                LOGGER.error("Oleland: the sandbox could not be exported", failure);
                error = failure.toString();
            }
            Path written = file;
            String failed = error;
            mc.execute(() -> {
                if (written != null) {
                    sendMessage(Component.translatable("oleland.message.exported", written.toAbsolutePath().toString()));
                } else if (failed != null) {
                    sendMessage(Component.translatable("oleland.message.export_failed", failed));
                } else {
                    sendMessage(Component.translatable("oleland.message.export_nothing"));
                }
            });
        });
        return 1;
    }

    private static void sendMessage(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui != null && mc.gui.getChat() != null) {
            mc.gui.getChat().addMessage(message);
        }
    }

    private static void handleKeyPress() {
        boolean struck = toggleSandbox.consumeClick();
        while (toggleSandbox.consumeClick()) {
            // The keyboard repeats a key that is held down, and vanilla clicks the mapping on every repeat
            // (KeyboardHandler.keyPress): one press is one press, however long it is held.
        }
        boolean down = toggleSandbox.isDown();
        boolean pressed = struck && !keyWasDown;
        keyWasDown = down;
        if (!pressed) {
            return;
        }
        // GTA 动画、天堂制造的天空加速播放期间不响应这个键。
        if (GtaAnimation.running() || HeavenAnimation.running()) {
            return;
        }
        // 快捷键未绑定时，这个键改成打开设置界面（README「操作方式」）。
        if (toggleSandbox.isUnbound()) {
            openSettings();
            return;
        }
        SandboxManager.State state = SandboxManager.state();
        if (state == SandboxManager.State.ACTIVE) {
            Minecraft mc = Minecraft.getInstance();
            mc.setScreen(new OlelandExitScreen(mc.screen));
        } else if (state == SandboxManager.State.IDLE) {
            // The key asks for the sandbox, from the ground or from the air.
            SandboxManager.enter();
        }
        // On its way in or out the key is not answered: the sandbox is in charge within moments, and to
        // leave it the key is pressed again then. A press that took an entry back left the player with
        // nothing, told as a failure: found by hand on 2026-12-13, with the key held a moment.
    }

    /**
     * Keeps the real connection served. An error here must not crash the game, because that would also
     * drop the real server: it is logged. What drives the sandbox deals with its own failures, see
     * {@link SandboxManager#tick()}; nothing that a return could mend gets here.
     */
    private static void tick() {
        try {
            SandboxManager.tick();
        } catch (RuntimeException | Error failure) {
            LOGGER.error("The sandbox failed while ticking", failure);
            SandboxSession.fail(failure);
        }
        try {
            GtaAnimation.tickEveryTick();
        } catch (RuntimeException | Error failure) {
            LOGGER.error("Oleland: the animation guard failed while ticking", failure);
        }
        try {
            HeavenAnimation.tickEveryTick();
        } catch (RuntimeException | Error failure) {
            LOGGER.error("Oleland: the sky time acceleration failed while ticking", failure);
        }
    }
}
