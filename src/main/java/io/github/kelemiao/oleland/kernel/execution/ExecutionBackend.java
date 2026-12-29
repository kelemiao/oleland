package io.github.kelemiao.oleland.kernel.execution;

import java.util.Set;
import java.util.concurrent.CompletionStage;

/**
 * One launch, one owner. No Minecraft types cross this interface. The host type
 * allows a caller that needs native world access to require it at compile time.
 * prepare may run alongside an older live server. Only launch owns the lane.
 */
public interface ExecutionBackend<H extends ExecutionBackend.Host> {
    enum Deployment { EMBEDDED, PROCESS }
    enum Scheduling { SINGLE, REGIONS }
    enum Capability { LOCAL_HANDOFF, GLOBAL_CLOCK, SIGNAL_RECORDER, CHUNK_SNAPSHOT, PLAYER_SNAPSHOT, FROZEN_SESSION, WORLD_CONTEXT, STATIC_TERRAIN_IMPORT, ACTIVE_PAPER_PHASE, REGION_OBSERVATION, VERIFIED_BACKPACK, VERIFIED_GAMEPLAY, PLAYER_ADMISSION }

    record Profile(String id, Deployment deployment, Scheduling scheduling, Set<Capability> capabilities) {
        public Profile {
            if (id == null || id.isBlank() || deployment == null || scheduling == null)
                throw new IllegalArgumentException("Incomplete execution profile");
            capabilities = Set.copyOf(capabilities);
            if (scheduling == Scheduling.REGIONS && capabilities.contains(Capability.GLOBAL_CLOCK))
                throw new IllegalArgumentException("Region clocks cannot promise global stepping");
        }

        public void require(Capability capability) {
            if (!capabilities.contains(capability))
                throw new UnsupportedOperationException(id + " has no " + capability);
        }
    }

    interface Host {
        /** Handshake readiness is separate from publication of the live host. */
        boolean readyForLogin();
        /** Return the actual thread/process exit, never just a stop acknowledgement. */
        CompletionStage<?> termination();
        /** Non-blocking and idempotent. */
        void requestStop();
        /** Admission on the owning scheduler. A true result does not imply completion. */
        boolean control(TickCommand command);
    }

    Profile profile();
    void prepare() throws Exception;
    H launch() throws Exception;
    /** Process implementations transfer an exact native launch gate; embedded hosts keep their existing path. */
    default H launchOwned(ProcessLaunchGate gate) throws Exception { gate.check(); return launch(); }
    /** Runs once, including after partial preparation. No live host still uses these resources. */
    void dispose() throws Exception;
}
