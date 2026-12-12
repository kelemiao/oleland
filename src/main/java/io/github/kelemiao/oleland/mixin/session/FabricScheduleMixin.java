package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Work that a payload of the real server makes a mod queue would otherwise run later with the sandbox in
 * the foreground. It is wrapped so that it runs for the real server, like the packet it comes from.
 */
@Mixin(targets = "net.fabricmc.fabric.impl.networking.client.ClientCommonNetworkAddon")
public abstract class FabricScheduleMixin {
    @ModifyArg(method = "schedule", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;execute(Ljava/lang/Runnable;)V"))
    private Runnable oleland$ownedTask(Runnable task) {
        Connection owner = ((FabricAddonAccessor) this).oleland$connection();
        return () -> SandboxSession.runFor(owner, task);
    }
}
