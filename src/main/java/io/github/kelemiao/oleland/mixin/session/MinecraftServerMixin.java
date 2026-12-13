package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.CrashReport;
import net.minecraft.ReportType;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.file.Path;

/**
 * As the thread of a server ends on an exception, vanilla writes a crash report into the game's
 * {@code crash-reports} folder before it hands the report to the client, which crashes too. The crash of
 * the sandbox's server ends that sandbox only, see {@code SandboxServer.onServerCrash}: the report is in
 * the log, and the game's folder is not to speak of a crash the game did not have. A launcher reads that
 * folder, and shows it as a crash of the game.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @WrapOperation(method = "runServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/CrashReport;saveToFile(Ljava/nio/file/Path;Lnet/minecraft/ReportType;)Z"))
    private boolean oleland$noCrashReportOfASandbox(CrashReport report, Path path, ReportType type, Operation<Boolean> original) {
        // Vanilla says then that it could not save the report; what became of it is said by onServerCrash.
        if ((Object) this instanceof SandboxServer) {
            return false;
        }
        return original.call(report, path, type);
    }
}
