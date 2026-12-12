package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.RemoteSession;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.util.thread.BlockableEventLoop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * A task queued while an action of the real server is running would otherwise run later with the
 * sandbox in the foreground. It is wrapped so that it runs with the real session too.
 */
@Mixin(BlockableEventLoop.class)
public abstract class TaskMixin {
    @ModifyVariable(method = {"execute(Ljava/lang/Runnable;)V", "schedule(Ljava/lang/Runnable;)V"}, at = @At("HEAD"), argsOnly = true)
    private Runnable oleland$captureOwner(Runnable task) {
        if ((Object) this != Minecraft.getInstance() || !SandboxSession.inRemoteScope()) {
            return task;
        }
        RemoteSession owner = SandboxSession.remote();
        return () -> {
            RemoteSession open = SandboxSession.remote();
            if (open != null && open == owner) {
                owner.run(task);
            } else {
                task.run();
            }
        };
    }
}
