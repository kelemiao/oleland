package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets the sandbox's server be told to stop ticking without waiting for its thread, see {@code SandboxServer}. */
@Mixin(MinecraftServer.class)
public interface MinecraftServerAccessor {
    /** Whether the server thread is to go on ticking. */
    @Accessor("running")
    void oleland$running(boolean running);

    @Accessor("nextTickTimeNanos")
    void oleland$nextTick(long nanos);

    @Accessor("delayedTasksMaxNextTickTimeNanos")
    void oleland$delayedDeadline(long nanos);
}
