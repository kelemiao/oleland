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
        if (session == null) {
            // 备好等钥匙的沙盒服务器也在 tick：它的线程同样会跑这个全局单例的任务，
            // 而那时玩家在真实世界，任务该由真实服务器的线程来跑。
            session = SandboxSession.parked();
        }
        if (session == null) {
            return;
        }
        SandboxServer server = session.server();
        Thread running = server == null ? null : server.getRunningThread();
        boolean sandboxThread = running != null && Thread.currentThread() == running;
        // 沙盒在管：只让沙盒自己的服务器线程跑；不在管：沙盒线程别跑（任务属于真实世界）。
        if (session.inCharge() ? !sandboxThread : sandboxThread) {
            ci.cancel();
        }
    }
}
