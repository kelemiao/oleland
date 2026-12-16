package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.kelemiao.oleland.sandbox.Servux;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import org.spongepowered.asm.mixin.Mixin;

/**
 * NEB handles the payloads it unwraps from its aggregation packet by handing each one straight to
 * Fabric API's channel handlers, without going through {@link io.github.kelemiao.oleland.sandbox.SandboxSession#dispatch}.
 * Servux answers are wrapped so MiniHUD's first-generation handler never receives a payload of a
 * type it does not own: a payload MiniHUD decoded itself is passed on, and one it could not decode
 * is kept for Oleland.
 */
@Mixin(ClientPlayNetworkAddon.class)
public abstract class ClientPlayNetworkAddonMixin {
    @WrapMethod(method = "receive")
    @SuppressWarnings({"rawtypes", "unchecked"})
    private void oleland$servuxAnswer(ClientPlayNetworking.PlayPayloadHandler handler, CustomPacketPayload payload,
                                      Operation<Void> original) {
        if (payload instanceof Servux.Answered answered) {
            if (Servux.hearFromFabric(answered) || answered.theirs() instanceof DiscardedPayload) {
                return;
            }
            original.call(handler, answered.theirs());
            return;
        }
        original.call(handler, payload);
    }
}
