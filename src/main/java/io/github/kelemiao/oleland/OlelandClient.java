package io.github.kelemiao.oleland;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client entrypoint of Oleland.
 */
public final class OlelandClient implements ClientModInitializer {

    public static final String MOD_ID = "oleland";
    public static final String VERSION = /*$ mod_version*/"0.1.0";
    public static final String MINECRAFT_VERSION = /*$ minecraft*/"1.21.11";
    public static final Logger LOGGER = LoggerFactory.getLogger("Oleland");

    private static KeyMapping toggleSandbox;

    @Override
    public void onInitializeClient() {
        LOGGER.info("Oleland {} for Minecraft {} initialising", VERSION, MINECRAFT_VERSION);
        // Worlds of sandboxes that an earlier run of the game left behind, because it crashed or was killed.
        int removed = SandboxServer.removeLeftovers();
        if (removed > 0) {
            LOGGER.info("Removed {} world(s) of sandboxes that an earlier run of the game left behind", removed);
        }

        // Unbound by default. Pressing it opens the sandbox, or leaves it again while it is open.
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        toggleSandbox = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.oleland.enter_sandbox", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            handleKeyPress();
            tick();
        });
        // The sandbox's server says at the end of its tick when it has the player settled, see SandboxSession.
        ServerTickEvents.END_SERVER_TICK.register(SandboxSession::serverTicked);
    }

    private static void handleKeyPress() {
        while (toggleSandbox.consumeClick()) {
            if (SandboxManager.isActive()) {
                SandboxManager.requestReturn();
            } else if (!SandboxManager.cancelEntry()) {
                // The key asks for the sandbox. An entry that is still waiting for the body to come down
                // is taken back instead; cancelEntry says so.
                SandboxManager.enter(SandboxManager.DEFAULT_RADIUS_CHUNKS);
            }
        }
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
    }
}
