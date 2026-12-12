package io.github.kelemiao.oleland.selftest;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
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
    /** The key to strike once this tick is over, see {@link #strikeForwardKeyLater}. */
    private static KeyMapping keyToStrike;
    /** What the check of the tick after that is called. */
    private static String struckKeyName;
    /** The key struck after the last tick, for as long as its check is out. */
    private KeyMapping struckKey;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (run != null) {
                keepInputOut(mc);
                run.tickStart(mc);
                if (struckKey != null) {
                    checkStruckKey(mc);
                }
            }
        });
    }

    /**
     * Whoever is at the computer may strike a key while the test runs, and the game is told once a tick
     * that no key is held, see {@link #keepInputOut}. To see that nothing comes of a key, the forward
     * key is struck as the keyboard strikes it once this tick is over, and the tick that follows checks
     * on it.
     *
     * @param name what the check is called
     */
    public static void strikeForwardKeyLater(String name) {
        keyToStrike = Minecraft.getInstance().options.keyUp;
        struckKeyName = name;
    }

    private void strikeKey(Minecraft mc) {
        keyToStrike.setDown(true);
        KeyMapping.click(keyToStrike.getDefaultKey());
        struckKey = keyToStrike;
        keyToStrike = null;
    }

    /** What came of the key struck after the last tick: with the keys kept out, nothing. */
    private void checkStruckKey(Minecraft mc) {
        int held = 0;
        int clicks = 0;
        for (KeyMapping keyMapping : mc.options.keyMappings) {
            if (keyMapping.isDown()) {
                held++;
            }
            while (keyMapping.consumeClick()) {
                clicks++;
            }
        }
        run.check(struckKeyName, held == 0 && clicks == 0,
                held + " keys held, " + clicks + " clicks waiting; the forward key was struck after the last tick");
        struckKey = null;
    }

    /**
     * The window of the test client takes the focus when it opens, and vanilla then hands it the mouse:
     * whoever is at the computer could turn the player by only moving it, and any key struck there while
     * the window has the focus would reach the game. For the time of the test the game is told, once a
     * tick, that its window is not the one in front, which is what vanilla goes by, the mouse is given
     * back, and the keys are let go of before the game goes by them. Vanilla pauses the game when its
     * window is not in front unless told not to, see {@code pauseOnLostFocus} below.
     */
    private static void keepInputOut(Minecraft mc) {
        mc.setWindowActive(false);
        if (mc.mouseHandler.isMouseGrabbed()) {
            mc.mouseHandler.releaseMouse();
        }
        for (KeyMapping keyMapping : mc.options.keyMappings) {
            keyMapping.setDown(false);
            while (keyMapping.consumeClick()) {
                // What the key asked for is dropped with it.
            }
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
        if (keyToStrike != null) {
            strikeKey(mc);
        }
    }
}
