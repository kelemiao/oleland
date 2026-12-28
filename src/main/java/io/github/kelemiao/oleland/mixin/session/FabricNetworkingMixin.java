package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.FabricCurrentAddons;
import io.github.kelemiao.oleland.sandbox.FabricNetworking;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.fabricmc.fabric.impl.networking.client.ClientConfigurationNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fabric API's "current" network addons belong to the connection that joined last, which is the
 * sandbox's while the sandbox is open. When the sandbox's connection ends they must not be cleared in
 * the place of the real server's, which the client is given back then, see {@link FabricNetworking}.
 */
@Mixin(ClientNetworkingImpl.class)
public abstract class FabricNetworkingMixin implements FabricCurrentAddons {
    @Shadow
    private static ClientPlayNetworkAddon currentPlayAddon;

    @Shadow
    private static ClientConfigurationNetworkAddon currentConfigurationAddon;

    @Override
    public ClientConfigurationNetworkAddon oleland$configurationAddon() {
        return currentConfigurationAddon;
    }

    @Override
    public ClientPlayNetworkAddon oleland$playAddon() {
        return currentPlayAddon;
    }

    /**
     * Fabric API takes the client's play addon to be the player's own listener's. The player's
     * listener is the real server's while the sandbox is in charge, so the sandbox's addon is handed
     * out in its place.
     */
    @Inject(method = "getClientPlayAddon", at = @At("HEAD"), cancellable = true)
    private static void oleland$sandboxAddon(CallbackInfoReturnable<ClientPlayNetworkAddon> cir) {
        var choice=FabricNetworking.currentAddon();
        if(choice.authoritative()){
            // An explicitly owned but unavailable addon is deliberately null.
            // Letting Fabric fall through here can send on the last unrelated login.
            cir.setReturnValue(choice.addon());
        }
    }

    @WrapMethod(method = "setClientPlayAddon")
    private static void oleland$onePlaySetter(ClientPlayNetworkAddon addon, Operation<Void> original) {
        synchronized (FabricNetworking.setters()) {
            original.call(addon);
        }
    }

    @WrapMethod(method = "setClientConfigurationAddon")
    private static void oleland$oneConfigurationSetter(ClientConfigurationNetworkAddon addon, Operation<Void> original) {
        synchronized (FabricNetworking.setters()) {
            original.call(addon);
        }
    }

    /**
     * What Fabric API does when a play connection ends. The addon is cleared only when it is the one of
     * the connection that ends: the sandbox's connection ends while the client is back with the real
     * server's addon already.
     */
    @WrapOperation(method = "lambda$clientInit$0", at = @At(value = "FIELD", target = "Lnet/fabricmc/fabric/impl/networking/client/ClientNetworkingImpl;currentPlayAddon:Lnet/fabricmc/fabric/impl/networking/client/ClientPlayNetworkAddon;"))
    private static void oleland$playEnded(ClientPlayNetworkAddon addon, Operation<Void> original,
                                          ClientPacketListener listener, Minecraft minecraft) {
        synchronized (FabricNetworking.setters()) {
            if (currentPlayAddon != null && ((FabricAddonAccessor) (Object) currentPlayAddon).oleland$connection()
                    == ((SandboxSession.ConnectionOwner) listener).oleland$connection()) {
                original.call(addon);
            }
        }
    }

    /** The same for a configuration connection. */
    @WrapOperation(method = "lambda$clientInit$1", at = @At(value = "FIELD", target = "Lnet/fabricmc/fabric/impl/networking/client/ClientNetworkingImpl;currentConfigurationAddon:Lnet/fabricmc/fabric/impl/networking/client/ClientConfigurationNetworkAddon;"))
    private static void oleland$configurationEnded(ClientConfigurationNetworkAddon addon, Operation<Void> original,
                                                   ClientConfigurationPacketListenerImpl listener, Minecraft minecraft) {
        synchronized (FabricNetworking.setters()) {
            if (currentConfigurationAddon != null
                    && ((FabricAddonAccessor) (Object) currentConfigurationAddon).oleland$connection()
                    == ((SandboxSession.ConnectionOwner) listener).oleland$connection()) {
                original.call(addon);
            }
        }
    }
}
