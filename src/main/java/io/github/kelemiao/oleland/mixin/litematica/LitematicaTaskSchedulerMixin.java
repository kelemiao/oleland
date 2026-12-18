package io.github.kelemiao.oleland.mixin.litematica;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Ticks Litematica's server tasks on the sandbox's own server thread only while the sandbox is in charge.
 * <p>
 * The task scheduler is one instance shared by every server, and Litematica's {@code MinecraftServer}
 * mixin runs it from each server's tick. With the sandbox in charge, the real integrated server's tick
 * would run a sandbox task (and the other way around) on the wrong thread: chunks of the level the task
 * belongs to would be changed from a thread that is not that level's main thread, which C2ME refuses
 * with "Async chunk modification". So while the sandbox is in charge only the sandbox's server thread
 * may run them.
 */
@Pseudo
@Mixin(targets = "fi.dy.masa.litematica.scheduler.TaskScheduler")
public abstract class LitematicaTaskSchedulerMixin {
    @Inject(method = "runTasks", at = @At("HEAD"), cancellable = true)
    private void oleland$onlyTheSandboxsOwnThread(CallbackInfo ci) {
        SandboxSession session = SandboxSession.current();
        if (session == null || !session.inCharge()) {
            return;
        }
        SandboxServer server = session.server();
        Thread running = server == null ? null : server.getRunningThread();
        if (running == null || Thread.currentThread() != running) {
            ci.cancel();
        }
    }
}
