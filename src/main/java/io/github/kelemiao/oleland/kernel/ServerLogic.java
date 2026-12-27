package io.github.kelemiao.oleland.kernel;

import net.minecraft.server.level.ServerLevel;

/**
 * Optional Fabric entrypoint "oleland_server_logic". A provider is selected by its
 * mod id at process startup. Return a fresh instance per sandbox. No callbacks for
 * a parked server, a waiting dimension, the original server or paused simulation.
 * Never tick the level recursively or retain its reference after close.
 */
public interface ServerLogic {
    Instance attach(ServerLevel sandbox);

    interface Instance extends AutoCloseable {
        /** Called on the local server thread around one running world tick. */
        void beforeTick();
        default void afterTick() {}
        @Override default void close() {}
    }
}
