package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.RegistryDataCollector;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket;
import net.minecraft.network.protocol.configuration.ClientboundResetChatPacket;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The configuration listener disconnects on its own, without going through the base class, so the
 * sandbox's connection needs the same here. And the sandbox's configuration must leave the client's
 * registries alone: the client is logged into the real server, and its registries and their tags are
 * that server's. The sandbox's server runs the vanilla data packs, so it is lent the real world's
 * registries instead, and its registry data and tags are left out.
 */
@Mixin(ClientConfigurationPacketListenerImpl.class)
public abstract class ClientConfigurationListenerMixin {
    @Inject(method = "onDisconnect", at = @At("HEAD"), cancellable = true)
    private void oleland$sandboxDisconnect(DisconnectionDetails details, CallbackInfo ci) {
        Connection connection = ((SandboxSession.ConnectionOwner) this).oleland$connection();
        SandboxSession session = SandboxSession.owning(connection);
        if (session != null) {
            // Vanilla would also forget the resource packs the real server downloaded.
            session.sandboxDisconnected(details);
            ci.cancel();
        } else if (SandboxSession.retired(connection)) {
            ci.cancel();
        }
    }

    /** A reset of the chat by the sandbox's server does not clear the chat: the player is in the real world. */
    @Inject(method = "handleResetChat", at = @At("HEAD"), cancellable = true)
    private void oleland$keepChat(ClientboundResetChatPacket packet, CallbackInfo ci) {
        if (isTheSandbox()) {
            ci.cancel();
        }
    }

    /** The sandbox's registry data is not collected: nothing of it is applied, see {@link #oleland$lendTheRealWorldsRegistries}. */
    @Inject(method = "handleRegistryData", at = @At("HEAD"), cancellable = true)
    private void oleland$noRegistryData(ClientboundRegistryDataPacket packet, CallbackInfo ci) {
        if (isTheSandbox()) {
            ci.cancel();
        }
    }

    /** The sandbox's tags are not collected either: the client's tags are the real server's. */
    @Inject(method = "handleUpdateTags", at = @At("HEAD"), cancellable = true)
    private void oleland$keepTags(ClientboundUpdateTagsPacket packet, CallbackInfo ci) {
        if (isTheSandbox()) {
            ci.cancel();
        }
    }

    /** Whether this is the sandbox's configuration listener: the sandbox asked for, or the one made ready. */
    private boolean isTheSandbox() {
        return SandboxSession.owning(((SandboxSession.ConnectionOwner) this).oleland$connection()) != null;
    }

    /**
     * Where vanilla collects the registries of the connection that is configuring, the sandbox's
     * connection gets the real world's. The client makes no world from the sandbox's server, so it has
     * no use for registries of its own; the sandbox's packets are read and written with these instead.
     */
    @WrapOperation(method = "method_57043", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/RegistryDataCollector;collectGameRegistries(Lnet/minecraft/server/packs/resources/ResourceProvider;Lnet/minecraft/core/RegistryAccess$Frozen;Z)Lnet/minecraft/core/RegistryAccess$Frozen;"))
    private RegistryAccess.Frozen oleland$lendTheRealWorldsRegistries(RegistryDataCollector collector, ResourceProvider resources,
                                                                       RegistryAccess.Frozen current, boolean memory,
                                                                       Operation<RegistryAccess.Frozen> original) {
        if (!isTheSandbox()) {
            return original.call(collector, resources, current, memory);
        }
        return (RegistryAccess.Frozen) Minecraft.getInstance().level.registryAccess();
    }
}
