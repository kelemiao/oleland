package io.github.kelemiao.oleland;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client entrypoint of Oleland.
 */
public final class OlelandClient implements ClientModInitializer {
    public static final String MOD_ID = "oleland";
    public static final String VERSION = /*$ mod_version*/ "0.1.0";
    public static final Logger LOGGER = LoggerFactory.getLogger("Oleland");

    @Override
    public void onInitializeClient() {
        LOGGER.info("Oleland {} for Minecraft {} initialising", VERSION, /*$ minecraft*/ "1.21.11");
    }
}
