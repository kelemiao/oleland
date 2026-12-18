package io.github.kelemiao.oleland.mixin.litematica;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs Litematica's server tasks only on the thread of the server that owns the world they change.
 * <p>
 * Litematica keeps one task scheduler for the singleplayer server, and its {@code MinecraftServer} mixin
 * ticks that scheduler from every server's tick — the real integrated server's, the sandbox's, and a
 * sandbox that is being started or stopped. Each chunk task holds the level it was made for (possibly a
 * sandbox level of a session that has since been left). A task run by a thread that is not the main
 * thread of that level's server writes chunks from the wrong thread, and C2ME throws
 * "Async chunk modification" (or "Async entity load").
 * <p>
 * So before running the list, look at the world of every chunk task: if its server's main thread is not
 * the current thread, hold the whole list back for this tick. The task is then run on the next tick of
 * the thread that owns its world (if that server still ticks), or not at all when it has stopped.
 * The client's own scheduler (the non-server instance) is left alone: it runs on the client thread.
 */
@Pseudo
@Mixin(targets = "fi.dy.masa.litematica.scheduler.TaskScheduler")
public abstract class LitematicaTaskSchedulerMixin {
    private static final Logger LOGGER = LoggerFactory.getLogger("Oleland");
    private static final AtomicBoolean SAID_HELD = new AtomicBoolean();
    private static final AtomicBoolean SAID_RAN = new AtomicBoolean();

    @Inject(method = "runTasks", at = @At("HEAD"), cancellable = true)
    private void oleland$onlyTheThreadOfTheTasksWorld(CallbackInfo ci) {
        if (!oleland$isTheServers()) {
            return;
        }
        boolean any = false;
        for (Object world : oleland$taskWorlds()) {
            if (!(world instanceof ServerLevel level)) {
                continue;
            }
            any = true;
            MinecraftServer server = level.getServer();
            if (server != null && !server.isSameThread()) {
                hold(ci, "a task is of " + level.dimension().identifier() + ", whose server runs on another thread, not "
                        + Thread.currentThread().getName());
                return;
            }
        }
        if (any && SAID_RAN.compareAndSet(false, true)) {
            LOGGER.info("Litematica's server tasks are being run by the thread of the world they belong to");
        }
    }

    private static void hold(CallbackInfo ci, String why) {
        ci.cancel();
        if (SAID_HELD.compareAndSet(false, true)) {
            LOGGER.info("Litematica's server tasks are held back: {}", why);
        }
    }

    /** The scheduler of {@code INSTANCE_SERVER} is the one Litematica ticks from every server's tick. */
    private boolean oleland$isTheServers() {
        try {
            Field field = this.getClass().getDeclaredField("isServer");
            field.setAccessible(true);
            return field.getBoolean(this);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    /** The {@code world} of every chunk task in the list, taken through a snapshot of it. */
    private Object[] oleland$taskWorlds() {
        try {
            Field tasksField = this.getClass().getDeclaredField("tasks");
            tasksField.setAccessible(true);
            List<?> tasks = (List<?>) tasksField.get(this);
            Object[] snapshot = tasks.toArray();
            Object[] worlds = new Object[snapshot.length];
            for (int i = 0; i < snapshot.length; i++) {
                worlds[i] = oleland$worldOf(snapshot[i]);
            }
            return worlds;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return new Object[0];
        }
    }

    /** The level a task was made for; null for a task that changes no blocks (or on any surprise). */
    private static Object oleland$worldOf(Object task) {
        for (Class<?> type = task.getClass(); type != null; type = type.getSuperclass()) {
            if (!"fi.dy.masa.litematica.scheduler.tasks.TaskProcessChunkBase".equals(type.getName())) {
                continue;
            }
            try {
                Field field = type.getDeclaredField("world");
                field.setAccessible(true);
                return field.get(task);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }
        return null;
    }
}
