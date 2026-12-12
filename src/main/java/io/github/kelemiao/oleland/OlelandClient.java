package io.github.kelemiao.oleland;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.kelemiao.oleland.sandbox.FrameHold;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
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

        // Unbound by default. Pressing it opens the sandbox, or leaves it again while it is open.
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        toggleSandbox = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.oleland.enter_sandbox", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            handleKeyPress();
            tick();
        });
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
     * drop the real server: it is logged, and the player is taken back to the real world.
     */
    private static void tick() {
        try {
            SandboxManager.tick();
        } catch (RuntimeException | Error failure) {
            LOGGER.error("The sandbox failed while ticking; leaving it", failure);
            SandboxSession.fail(failure);
            SandboxManager.requestReturn();
        }
        // Last, so that a picture is not let go in the very tick it was begun to be kept.
        FrameHold.tick(Minecraft.getInstance());
    }
}
