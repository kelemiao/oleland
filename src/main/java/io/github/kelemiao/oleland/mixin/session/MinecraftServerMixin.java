package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.CrashReport;
import net.minecraft.ReportType;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.nio.file.Path;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * As the thread of a server ends on an exception, vanilla writes a crash report into the game's
 * {@code crash-reports} folder before it hands the report to the client, which crashes too. The crash of
 * the sandbox's server ends that sandbox only, see {@code SandboxServer.onServerCrash}: the report is in
 * the log, and the game's folder is not to speak of a crash the game did not have. A launcher reads that
 * folder, and shows it as a crash of the game.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @ModifyExpressionValue(method = "runServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/ServerTickRateManager;nanosecondsPerTick()J"))
    private long oleland$entryInterval(long normal) {
        if ((Object) this instanceof SandboxServer local
                && SandboxSession.preparingEntry(local)) {
            return Math.min(normal, 10_000_000L);
        }
        return normal;
    }

    @WrapOperation(method = "runServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/CrashReport;saveToFile(Ljava/nio/file/Path;Lnet/minecraft/ReportType;)Z"))
    private boolean oleland$noCrashReportOfASandbox(CrashReport report, Path path, ReportType type, Operation<Boolean> original) {
        // Vanilla says then that it could not save the report; what became of it is said by onServerCrash.
        if ((Object) this instanceof SandboxServer) {
            return false;
        }
        return original.call(report, path, type);
    }

    /**
     * Vanilla's shutdown first runs every chunk through the pipeline until nothing is pending, so that
     * the save that follows has no work left. A sandbox world is thrown away and its save is skipped
     * by {@code SandboxServer.saveAllChunks}, so that wait would only hold the exit up for a second or
     * more. The rest of vanilla's {@code stopServer()} still runs: mods' stop hooks, Fabric's lifecycle
     * events and the world-unload events all see the sandbox exactly as they see a singleplayer server.
     */
    @Redirect(method = "stopServer", at = @At(value = "INVOKE",
            target = "Ljava/util/stream/Stream;anyMatch(Ljava/util/function/Predicate;)Z"))
    @SuppressWarnings({"rawtypes", "unchecked"})
    private boolean oleland$skipWaitingForASandboxToSettle(Stream stream, Predicate predicate) {
        if ((Object) this instanceof SandboxServer) {
            return false;
        }
        return stream.anyMatch(predicate);
    }

    // Release only the idle wait. Task draining, shutdown hooks and storage close still run.
    @org.spongepowered.asm.mixin.injection.ModifyArg(method = "waitUntilNextTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;managedBlock(Ljava/util/function/BooleanSupplier;)V"), index = 0)
    private java.util.function.BooleanSupplier oleland$untilStop(java.util.function.BooleanSupplier done) {
        if ((Object) this instanceof SandboxServer local)
            return () -> !local.isRunning() || done.getAsBoolean();
        return done;
    }
}
