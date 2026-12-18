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
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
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
    public static final String VERSION = /*$ mod_version*/"0.3.20";
    public static final String MINECRAFT_VERSION = /*$ minecraft*/"1.21.11";
    public static final Logger LOGGER = LoggerFactory.getLogger("Oleland");

    private static KeyMapping toggleSandbox;
    /** Whether the key was down at the end of the tick before: a key held down goes on being struck, and is one press. */
    private static boolean keyWasDown;
    /**
     * Mods known not to take two servers at once: a handler of theirs throws as a second one starts.
     * Xaero's minimap and world map have it from their library, {@code xaerolib} (run 327: "Multiple
     * servers running at once is not supported!"). For these no second sandbox server is started beside
     * another from the first, see {@link SandboxSession#oneServerAtATime(String)}; any other mod is found
     * out by the first sandbox whose server does not start beside one in charge.
     */
    private static final List<String> MODS_WITHOUT_TWO_SERVERS = List.of("xaerolib", "xaerominimap", "xaeroworldmap");

    @Override
    public void onInitializeClient() {
        LOGGER.info("Oleland {} for Minecraft {} initialising", VERSION, MINECRAFT_VERSION);
        OlelandConfig.load();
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
        for (String mod : MODS_WITHOUT_TWO_SERVERS) {
            if (FabricLoader.getInstance().isModLoaded(mod)) {
                SandboxSession.oneServerAtATime(mod + " is installed, which does not take two servers at once");
                break;
            }
        }
        if (FabricLoader.getInstance().isModLoaded("carpet")) {
            // Carpet keeps rules, its script server and connected players in process-wide static state.
            // As in a singleplayer game, it expects to be attached to one server at a time. Start the
            // next sandbox's server only after the last one has ended, so the installed Carpet can
            // manage each sandbox natively without two servers overwriting its static state.
            SandboxSession.oneServerAtATime("Carpet is installed and keeps server-wide state");
        }

        // Unbound by default. Pressing it opens the sandbox, or leaves it again while it is open. Held down,
        // it is one press; while the sandbox is on its way in or out it is not answered.
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        toggleSandbox = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.oleland.enter_sandbox", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            handleKeyPress();
            tick();
        });
        // /oleland 打开设置界面（README「操作方式」）。
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
                dispatcher.register(ClientCommandManager.literal("oleland")
                        .executes(context -> {
                            Minecraft.getInstance().execute(OlelandClient::openSettings);
                            return 1;
                        })
                        .then(ClientCommandManager.literal("export")
                                .then(ClientCommandManager.literal("changes")
                                        .executes(context -> exportFromCommand(false)))
                                .then(ClientCommandManager.literal("all")
                                        .executes(context -> exportFromCommand(true))))));
        // The sandbox's server says at the end of its tick when it has the player settled, see SandboxSession.
        ServerTickEvents.END_SERVER_TICK.register(SandboxSession::serverTicked);
    }

    /** 打开 Oleland 的设置界面；出了什么岔子只记日志。 */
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
