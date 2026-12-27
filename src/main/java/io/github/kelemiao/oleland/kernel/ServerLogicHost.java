package io.github.kelemiao.oleland.kernel;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.minecraft.server.level.ServerLevel;

import java.util.Objects;

/**
 * The vanilla path never enumerates providers or registers extra tick hooks.
 * The provider owns only its local instance. A failing tick follows the ordinary
 * sandbox crash/return path. Never continue the experiment under another ruleset.
 */
public final class ServerLogicHost {
    private static final String ID = System.getProperty("oleland.serverLogic", "vanilla").trim();
    private final EntrypointContainer<ServerLogic> provider;
    private ServerLogic.Instance instance;
    private boolean tickStarted;

    private ServerLogicHost(EntrypointContainer<ServerLogic> provider) {
        this.provider = provider;
    }

    public static String selected() { return ID; }

    public static ServerLogicHost resolve() {
        if ("vanilla".equals(ID)) return null;
        var matches = FabricLoader.getInstance().getEntrypointContainers("oleland_server_logic", ServerLogic.class)
                .stream().filter(p -> p.getProvider().getMetadata().getId().equals(ID)).toList();
        if (matches.size() != 1)
            throw new IllegalStateException("Expected one oleland_server_logic entrypoint for " + ID + ", found " + matches.size());
        return new ServerLogicHost(matches.getFirst());
    }

    public static void register() {
        if ("vanilla".equals(ID)) return;
        OlelandClient.LOGGER.warn("Oleland: custom sandbox logic selected by the user: {}", ID);
        ServerTickEvents.START_WORLD_TICK.register(level -> {
            if (level.getServer() instanceof SandboxServer host && level == host.sandboxLevel()) {
                var session = SandboxSession.ofServer(host);
                if (session != null && session.inCharge() && !session.isSimulationFrozenForTakeIn()
                        && host.tickRateManager().runsNormally()) host.logic().begin(level);
            }
        });
        ServerTickEvents.END_WORLD_TICK.register(level -> {
            if (level.getServer() instanceof SandboxServer host && level == host.sandboxLevel())
                host.logic().end();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (server instanceof SandboxServer host && host.logic() != null) host.logic().close();
        });
    }

    private void begin(ServerLevel level) {
        if (tickStarted) throw new IllegalStateException("Recursive sandbox tick");
        tickStarted = true;
        if (instance == null) {
            instance = Objects.requireNonNull(provider.getEntrypoint().attach(level), "Empty sandbox logic");
            OlelandClient.LOGGER.info("Oleland: attached server logic {}", ID);
        }
        instance.beforeTick();
    }

    private void end() {
        if (!tickStarted) return;
        instance.afterTick();
        tickStarted = false;
    }

    private void close() {
        if (instance == null) return;
        try {
            instance.close();
        } catch (RuntimeException | LinkageError failure) {
            OlelandClient.LOGGER.error("Could not detach sandbox logic " + ID, failure);
        } finally {
            instance = null;
        }
    }
}
