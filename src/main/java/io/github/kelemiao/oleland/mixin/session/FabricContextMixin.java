package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.RemoteSession;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A mod that receives a payload of the real server while the sandbox is shown gets the real player as
 * the context's player, not the sandbox's.
 */
@Mixin(targets = "net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon$ContextImpl")
public abstract class FabricContextMixin {
    @Shadow
    public abstract PacketSender responseSender();

    @Inject(method = "player", at = @At("HEAD"), cancellable = true)
    private void oleland$player(CallbackInfoReturnable<LocalPlayer> cir) {
        RemoteSession remote = SandboxSession.remote();
        Connection owner = ((FabricAddonAccessor) responseSender()).oleland$connection();
        if (remote != null && remote.owns(owner)) {
            cir.setReturnValue(remote.player());
        }
    }
}
