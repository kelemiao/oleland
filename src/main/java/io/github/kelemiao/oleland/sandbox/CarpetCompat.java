package io.github.kelemiao.oleland.sandbox;

import carpet.CarpetServer;
import com.mojang.brigadier.CommandDispatcher;
import io.github.kelemiao.oleland.OlelandClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;

/**
 * Carpet keeps its settings, scripts and a few other server-wide objects in static fields and
 * hooks every {@code MinecraftServer} through its own mixins. A sandbox server is set up beside the
 * client's real connection, and in singleplayer beside the real integrated server, so let Carpet
 * take part only in a sandbox server: the real world is to stay a world without Carpet of its own,
 * and only one sandbox server may carry Carpet at a time.
 */
public final class CarpetCompat {
    /**
     * Carpet registers its commands from its own mixin into every world's {@code Commands}; that
     * includes real singleplayer worlds, where Carpet is to stay out of the way. The flag is set
     * only while a sandbox registers them again on its own dispatcher, after its world is ready.
     */
    private static final ThreadLocal<Boolean> REGISTERING_SANDBOX_COMMANDS = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final boolean PREPARED_CARPET = CarpetCompat.class.getClassLoader()
            .getResource("oleland/carpet-compat.marker") != null;

    private CarpetCompat() {
    }

    /** Whether Carpet is currently registering its command tree for a sandbox server. */
    public static boolean isSandboxCommandRegistration() {
        return REGISTERING_SANDBOX_COMMANDS.get();
    }

    /**
     * Puts Carpet's complete command tree into a sandbox server's dispatcher. Carpet's commands are
     * normally added while {@code ReloadableServerResources} builds {@code Commands}, which happens
     * before the server exists and for worlds of any server; the sandbox adds them here instead,
     * when its server is ready and its settings manager is attached to this server.
     */
    public static void registerSandboxCommands(SandboxServer server) {
        if (!FabricLoader.getInstance().isModLoaded("carpet")) {
            return;
        }
        REGISTERING_SANDBOX_COMMANDS.set(Boolean.TRUE);
        try {
            Class<?> carpetServer = Class.forName("carpet.CarpetServer");
            carpetServer.getMethod("registerCarpetCommands", CommandDispatcher.class,
                            Commands.CommandSelection.class, CommandBuildContext.class)
                    .invoke(null, server.getCommands().getDispatcher(), Commands.CommandSelection.INTEGRATED,
                            CommandBuildContext.simple(server.registryAccess(),
                                    server.getWorldData().enabledFeatures()));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            OlelandClient.LOGGER.warn("Sandbox: Carpet's commands could not be registered on its server", failure);
        } finally {
            REGISTERING_SANDBOX_COMMANDS.remove();
        }
    }

    /** Whether Carpet is allowed to manage this server: only the sandbox server's own lifetime. */
    public static boolean isCarpetServer(Object server) {
        return server instanceof SandboxServer;
    }

    /** Whether the packaged Carpet has Oleland's sandbox-aware conflict replacements. */
    public static boolean isPreparedCarpet() {
        return PREPARED_CARPET;
    }

    /**
     * Carpet's natural-spawn hook wraps every spawn round in {@code SpawnReporter.spawn_tries},
     * a per-category table that Carpet only fills from {@code CarpetServer.onServerLoaded}. The
     * real server skips that call here, so fill the table on its behalf; without it the first
     * natural spawn attempt in the real world reads a missing table entry and fails.
     */
    public static void prepareSpawnTries(MinecraftServer server) {
        if (!FabricLoader.getInstance().isModLoaded("carpet")) {
            return;
        }
        try {
            Class.forName("carpet.utils.SpawnReporter")
                    .getMethod("resetSpawnStats", MinecraftServer.class, boolean.class)
                    .invoke(null, server, true);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            OlelandClient.LOGGER.warn("Sandbox: Carpet's spawn tries could not be filled on the real server", failure);
        }
    }

    /** Whether the current call is running on a sandbox server's own thread. */
    public static boolean isSandboxOperation() {
        return CarpetServer.minecraft_server instanceof SandboxServer server
                && Thread.currentThread() == server.getRunningThread();
    }

    /**
     * Carpet's own mixin on {@code MinecraftServer.stopServer} is skipped by a sandbox, because
     * {@link SandboxServer#stopServer()} replaces that method without calling it. Its server-wide
     * state (settings manager, script server, loggers, HUD) must still be released when the sandbox
     * ends, before the next server is prepared.
     */
    public static void serverStopping(SandboxServer server) {
        callCarpet("onServerClosed", server);
    }

    /** The counterpart of {@link #serverStopping} for the end of the stop, as Carpet does at the tail. */
    public static void serverStopped(SandboxServer server) {
        callCarpet("onServerDoneClosing", server);
    }

    private static void callCarpet(String method, SandboxServer server) {
        if (!FabricLoader.getInstance().isModLoaded("carpet")) {
            return;
        }
        try {
            Class.forName("carpet.CarpetServer").getMethod(method, MinecraftServer.class).invoke(null, server);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            OlelandClient.LOGGER.warn("Sandbox: Carpet's {} could not be called when its server stopped", method, failure);
        }
    }
}
