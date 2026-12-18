package io.github.kelemiao.oleland.mixin.litematica;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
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
 * Keeps Litematica's server tasks off any thread but the one whose world they change.
 * <p>
 * Litematica runs one task scheduler for the singleplayer server, and its {@code MinecraftServer} mixin
 * ticks that scheduler from every server's tick — the real integrated server's and the sandbox's alike.
 * The tasks each hold the level they were made for. A task of the sandbox run by the real server's thread
 * (or a task of the real world run by the sandbox's thread) writes chunks from a thread that is not that
 * level's main thread, and C2ME throws "Async chunk modification" (or "Async entity load").
 * <p>
 * The client's own scheduler (the non-server instance) is left alone: it runs on the client thread.
 * The whole task list is held back whenever a task of another world is in it, so the task is simply
 * run on the next tick of the server whose world it belongs to.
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
        SandboxSession session = SandboxSession.current();
        if (session == null) {
            session = SandboxSession.parked();
        }
        if (session == null) {
            return;
        }
        SandboxServer server = session.server();
        if (server == null) {
            return;
        }
        Thread running = server.getRunningThread();
        ServerLevel sandbox = server.sandboxLevel();
        boolean sandboxThread = running != null && Thread.currentThread() == running;
        boolean current = SandboxSession.current() == session && !session.isReturning();
        if (sandboxThread) {
            if (!current) {
                hold(ci, "the sandbox's thread, but the sandbox is not the one in charge");
            } else if (oleland$aTaskOfAnotherWorld(sandbox)) {
                hold(ci, "the sandbox's thread, but a task is of another world");
            } else if (SAID_RAN.compareAndSet(false, true)) {
                LOGGER.info("Litematica's server tasks are being run by the sandbox's own thread");
            }
        } else if (SandboxSession.current() != null || oleland$aTaskOfTheSandbox(sandbox)) {
            hold(ci, "not the sandbox's thread (" + Thread.currentThread().getName()
                    + "), but the tasks are the sandbox's");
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

    private boolean oleland$aTaskOfAnotherWorld(Object sandbox) {
        for (Object world : oleland$taskWorlds()) {
            if (world != null && world != sandbox) {
                return true;
            }
        }
        return false;
    }

    private boolean oleland$aTaskOfTheSandbox(Object sandbox) {
        for (Object world : oleland$taskWorlds()) {
            if (world == sandbox) {
                return true;
            }
        }
        return false;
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
