package io.github.kelemiao.oleland.selftest;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Client entrypoint of the self-test harness.
 *
 * <p>The harness exists only in self-test builds and arms itself only when the launcher has put
 * {@value #PROPERTIES_FILE} into the game directory. Without that file this entrypoint does nothing.
 * See {@code selftest/README.md}.
 */
public final class SelfTest implements ClientModInitializer {
    /** Written by the launcher before the client starts; its absence means "not a self-test launch". */
    public static final String PROPERTIES_FILE = "oleland-selftest.properties";

    private static final Logger LOGGER = LoggerFactory.getLogger("OlelandSelfTest");

    private SelfTestRun run;
    private boolean lookedForProperties;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (run != null) {
                keepInputOut(mc);
                run.tickStart(mc);
            }
        });
    }

    /**
     * The window of the test client takes the focus when it opens, and vanilla then hands it the mouse:
     * whoever is at the computer could turn the player by only moving it. For the time of the test the
     * game is told, once a tick, that its window is not the one in front, which is what vanilla goes by,
     * and the mouse is given back. Vanilla pauses the game when its window is not in front unless told
     * not to, see {@code pauseOnLostFocus} below.
     */
    private static void keepInputOut(Minecraft mc) {
        mc.setWindowActive(false);
        if (mc.mouseHandler.isMouseGrabbed()) {
            mc.mouseHandler.releaseMouse();
        }
    }

    private void onClientTick(Minecraft mc) {
        if (!lookedForProperties) {
            lookedForProperties = true;
            Path file = mc.gameDirectory.toPath().resolve(PROPERTIES_FILE);
            if (!Files.isRegularFile(file)) {
                return;
            }
            try {
                run = SelfTestRun.start(SelfTestProperties.load(file));
            } catch (IOException | IllegalArgumentException e) {
                // The result file may be unknown at this point, so the launcher learns of this from the exit.
                LOGGER.error("[selftest] cannot start: {}", e.toString());
                mc.stop();
                return;
            }
            // The window of the test client comes up on whoever's desktop, and it must not matter whether
            // it is the one in front: vanilla opens the pause menu, and stops what can be stopped, as
            // soon as its window has not got the focus for half a second. It would do so once a tick here,
            // see keepInputOut.
            mc.options.pauseOnLostFocus = false;
        }

        run.tick(mc);
    }
}
