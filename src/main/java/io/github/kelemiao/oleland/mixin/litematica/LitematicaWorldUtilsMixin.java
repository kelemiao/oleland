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
 * Points malilib's "best world" at the sandbox from the key until the sandbox is left again.
 * <p>
 * Litematica's server tasks are made with {@code WorldUtils.getBestWorld}, which in singleplayer is the
 * real integrated server's level, because {@code Minecraft.getSingleplayerServer()} is still that server
 * while a sandbox is open. The task scheduler is a single instance for every server and is ticked
 * from each server's tick by Litematica's own {@code MinecraftServer} mixin, so a task made for the
 * real world would be run by the sandbox's server thread: C2ME sees a chunk of the real world changed
 * from a thread that is not its main thread and throws "Async chunk modification".
 * <p>
 * The sandbox is the world the player is in from the moment the key is pressed: the way in is prepared
 * for a tick or two while the screen still shows the real world, and a paste asked for in that moment
 * must be a paste into the sandbox, not into the world being left.
 */
@Pseudo
@Mixin(targets = "fi.dy.masa.malilib.util.WorldUtils")
public abstract class LitematicaWorldUtilsMixin {
    @Inject(method = "getBestWorld", at = @At("HEAD"), cancellable = true)
    private static void oleland$aWorldOfTheSandbox(Minecraft mc, CallbackInfoReturnable<Level> cir) {
        SandboxSession session = SandboxSession.current();
        if (session == null || session.isReturning()) {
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
