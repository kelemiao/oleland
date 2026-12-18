package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;

/**
 * Notifies an installed Carpet of the sandbox's shutdown while {@link SandboxServer#stopServer()}
 * replaces vanilla's method. Everything else about Carpet is native: when the player has installed
 * Carpet, its own entrypoint and mixins manage the sandbox {@code IntegratedServer} exactly as they
 * manage a singleplayer world, including command registration and rule application.
 */
final class CarpetServerHooks {
    private static final boolean INSTALLED = FabricLoader.getInstance().isModLoaded("carpet");

    private CarpetServerHooks() {
    }

    /** The equivalent of Carpet's own callback at the head of vanilla {@code stopServer}. */
    static void serverStopping(SandboxServer server) {
        call("onServerClosed", server);
    }

    /** The equivalent of Carpet's own callback at the tail of vanilla {@code stopServer}. */
    static void serverStopped(SandboxServer server) {
        call("onServerDoneClosing", server);
    }

    private static void call(String method, SandboxServer server) {
        if (!INSTALLED) {
            return;
        }
        try {
            Class.forName("carpet.CarpetServer")
                    .getMethod(method, MinecraftServer.class)
                    .invoke(null, server);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            OlelandClient.LOGGER.warn("Sandbox: Carpet's {} could not be called when its server stopped", method, failure);
        }
    }
}
