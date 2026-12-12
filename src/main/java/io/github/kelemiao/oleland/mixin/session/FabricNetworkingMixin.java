package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.FabricNetworking;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.fabricmc.fabric.impl.networking.client.ClientConfigurationNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fabric API's "current" network addons belong to the sandbox's connection while the sandbox is open.
 * Working for the real server, they are the real server's, see {@link FabricNetworking}.
 */
@Mixin(ClientNetworkingImpl.class)
public abstract class FabricNetworkingMixin {
    @Shadow
    private static ClientPlayNetworkAddon currentPlayAddon;
    @Shadow
    private static ClientConfigurationNetworkAddon currentConfigurationAddon;

    @Unique
    private static Connection oleland$owner() {
        return FabricNetworking.owner();
    }

    @Inject(method = "getClientConfigurationAddon", at = @At("HEAD"), cancellable = true)
    private static void oleland$getConfiguration(CallbackInfoReturnable<ClientConfigurationNetworkAddon> cir) {
        Connection owner = oleland$owner();
        if (owner != null) {
            cir.setReturnValue(FabricNetworking.configurationAddon(owner));
        }
    }

    @Inject(method = "getClientPlayAddon", at = @At("HEAD"), cancellable = true)
    private static void oleland$getPlay(CallbackInfoReturnable<ClientPlayNetworkAddon> cir) {
        Connection owner = oleland$owner();
        if (owner != null) {
            PacketListener listener = owner.getPacketListener();
            cir.setReturnValue(listener instanceof ClientPacketListener play
                    ? ClientNetworkingImpl.getAddon(play) : FabricNetworking.playAddon(owner));
        }
    }

    @Inject(method = "setClientConfigurationAddon", at = @At("HEAD"), cancellable = true)
    private static void oleland$setConfiguration(ClientConfigurationNetworkAddon addon, CallbackInfo ci) {
        Connection owner = oleland$owner();
        if (owner != null) {
            FabricNetworking.configurationAddon(owner, addon);
            ci.cancel();
        }
    }

    @Inject(method = "setClientPlayAddon", at = @At("HEAD"), cancellable = true)
    private static void oleland$setPlay(ClientPlayNetworkAddon addon, CallbackInfo ci) {
        Connection owner = oleland$owner();
        if (owner != null) {
            FabricNetworking.playAddon(owner, addon);
            ci.cancel();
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
     * What Fabric API does when a play connection ends. The sandbox's connection must not clear the
     * addon that is the client's on the real server's behalf, so only the connection whose addon it is
     * clears it.
     */
    @WrapOperation(method = "lambda$clientInit$0", at = @At(value = "FIELD", target = "Lnet/fabricmc/fabric/impl/networking/client/ClientNetworkingImpl;currentPlayAddon:Lnet/fabricmc/fabric/impl/networking/client/ClientPlayNetworkAddon;"))
    private static void oleland$playEnded(ClientPlayNetworkAddon addon, Operation<Void> original,
                                          ClientPacketListener listener, Minecraft minecraft) {
        Connection source = SandboxSession.sourceConnection();
        if (source == null) {
            source = ((SandboxSession.ConnectionOwner) listener).oleland$connection();
        }
        FabricNetworking.forget(source);
        if (SandboxSession.retired(source)) {
            return;
        }
        synchronized (FabricNetworking.setters()) {
            if (currentPlayAddon != null && ((FabricAddonAccessor) (Object) currentPlayAddon).oleland$connection() == source) {
                original.call(addon);
            }
        }
    }

    /** The same for a configuration connection. */
    @WrapOperation(method = "lambda$clientInit$1", at = @At(value = "FIELD", target = "Lnet/fabricmc/fabric/impl/networking/client/ClientNetworkingImpl;currentConfigurationAddon:Lnet/fabricmc/fabric/impl/networking/client/ClientConfigurationNetworkAddon;"))
    private static void oleland$configurationEnded(ClientConfigurationNetworkAddon addon, Operation<Void> original,
                                                   ClientConfigurationPacketListenerImpl listener, Minecraft minecraft) {
        Connection source = SandboxSession.sourceConnection();
        if (source == null) {
            source = ((SandboxSession.ConnectionOwner) listener).oleland$connection();
        }
        FabricNetworking.forget(source);
        if (SandboxSession.retired(source)) {
            return;
        }
        synchronized (FabricNetworking.setters()) {
            if (currentConfigurationAddon != null
                    && ((FabricAddonAccessor) (Object) currentConfigurationAddon).oleland$connection() == source) {
                original.call(addon);
            }
        }
    }
}
