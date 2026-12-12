package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SessionMetadata;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.core.RegistryAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A registry access that is put together while working for the real server, as after a {@code /reload},
 * gets the copies as its static layer, so that it carries the real server's tags from then on.
 */
@Mixin(ClientRegistryLayer.class)
public abstract class ClientRegistryLayerMixin {
    @WrapOperation(method = "createRegistryAccess", at = @At(value = "FIELD", target = "Lnet/minecraft/client/multiplayer/ClientRegistryLayer;STATIC_ACCESS:Lnet/minecraft/core/RegistryAccess$Frozen;"))
    private static RegistryAccess.Frozen oleland$staticAccess(Operation<RegistryAccess.Frozen> original) {
        return SessionMetadata.staticAccess(original.call());
    }
}
