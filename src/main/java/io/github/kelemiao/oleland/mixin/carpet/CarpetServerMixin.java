package io.github.kelemiao.oleland.mixin.carpet;

import com.mojang.brigadier.CommandDispatcher;
import io.github.kelemiao.oleland.sandbox.CarpetCompat;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps Carpet's static server state on the sandbox server only.
 *
 * <p>Carpet's own mixin hooks every {@code MinecraftServer} and assumes that a process only ever
 * runs one of them. Oleland runs a sandbox server beside a real server (or the singleplayer
 * integrated server), and may prepare the next sandbox in the background. Without this guard,
 * starting or stopping the sandbox overwrites Carpet's global server/script references, clears its
 * connected player sets, and resets rules that belong to another server. The sandbox is the only
 * server where Carpet is wanted, so everything that Carpet does on a server's behalf is ignored
 * elsewhere, and its commands are only registered while a sandbox server is being constructed.
 */
@Pseudo
@Mixin(targets = "carpet.CarpetServer")
public abstract class CarpetServerMixin {
    @Inject(method = "registerCarpetCommands", at = @At("HEAD"), cancellable = true)
    private static void oleland$commandsOnlyForSandbox(CommandDispatcher<CommandSourceStack> dispatcher,
                                                        Commands.CommandSelection selection,
                                                        CommandBuildContext buildContext, CallbackInfo ci) {
        if (!CarpetCompat.isSandboxCommandRegistration()) {
            ci.cancel();
        }
    }

    @Inject(method = "onServerLoaded", at = @At("HEAD"), cancellable = true)
    private static void oleland$loadOnlyForSandbox(MinecraftServer server, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(server)) {
            CarpetCompat.prepareSpawnTries(server);
            ci.cancel();
        }
    }

    @Inject(method = "onServerLoadedWorlds", at = @At("HEAD"), cancellable = true)
    private static void oleland$worldsOnlyForSandbox(MinecraftServer server, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(server)) {
            ci.cancel();
        }
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private static void oleland$tickOnlyForSandbox(MinecraftServer server, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(server)) {
            ci.cancel();
        }
    }

    @Inject(method = "onServerClosed", at = @At("HEAD"), cancellable = true)
    private static void oleland$closeOnlyForSandbox(MinecraftServer server, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(server)) {
            ci.cancel();
        }
    }

    @Inject(method = "onServerDoneClosing", at = @At("HEAD"), cancellable = true)
    private static void oleland$doneOnlyForSandbox(MinecraftServer server, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(server)) {
            ci.cancel();
        }
    }

    @Inject(method = "onPlayerLoggedIn", at = @At("HEAD"), cancellable = true)
    private static void oleland$joinOnlyForSandbox(ServerPlayer player, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(player.level().getServer())) {
            ci.cancel();
        }
    }

    @Inject(method = "onPlayerLoggedOut", at = @At("HEAD"), cancellable = true)
    private static void oleland$leaveOnlyForSandbox(ServerPlayer player, Component reason, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(player.level().getServer())) {
            ci.cancel();
        }
    }

    @Inject(method = "onReload", at = @At("HEAD"), cancellable = true)
    private static void oleland$reloadOnlyForSandbox(MinecraftServer server, CallbackInfo ci) {
        if (!CarpetCompat.isCarpetServer(server)) {
            ci.cancel();
        }
    }
}
