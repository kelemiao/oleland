package io.github.kelemiao.oleland.mixin.litematica;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Points malilib's "best world" at the sandbox while the sandbox is in charge.
 * <p>
 * Litematica's server tasks are made with {@code WorldUtils.getBestWorld}, which in singleplayer is the
 * real integrated server's level, because {@code Minecraft.getSingleplayerServer()} is still that server
 * while a sandbox is in charge. The task scheduler is a single instance for every server and is ticked
 * from each server's tick by Litematica's own {@code MinecraftServer} mixin, so the sandbox's server
 * would tick a task that writes into the real world from the sandbox's thread: C2ME sees a chunk of the
 * real world changed from a thread that is not its main thread and throws "Async chunk modification".
 * While the sandbox is in charge the world the player is in is the sandbox's, so that is what the
 * task is given.
 */
@Pseudo
@Mixin(targets = "fi.dy.masa.malilib.util.WorldUtils")
public abstract class LitematicaWorldUtilsMixin {
    @Inject(method = "getBestWorld", at = @At("HEAD"), cancellable = true)
    private static void oleland$aWorldOfTheSandbox(Minecraft mc, CallbackInfoReturnable<Level> cir) {
        SandboxSession session = SandboxSession.current();
        if (session == null || !session.inCharge()) {
            return;
        }
        SandboxServer server = session.server();
        ServerLevel sandbox = server == null ? null : server.sandboxLevel();
        if (sandbox == null || mc.level == null || !sandbox.dimension().equals(mc.level.dimension())) {
            return;
        }
        cir.setReturnValue(sandbox);
    }
}
