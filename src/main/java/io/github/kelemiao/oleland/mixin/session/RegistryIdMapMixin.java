package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SessionMetadata;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Holders a registry hands out by id are replaced by the game's own when they come out of a copy, see
 * {@link SessionMetadata#canonicalWireHolder}. This is the id map a registry is on the network.
 */
@Mixin(targets = "net.minecraft.core.Registry$1")
public abstract class RegistryIdMapMixin {
    /** The reference to the registry, which the compiler named. */
    @Shadow
    @Final
    private Registry<?> field_40939;

    @Inject(method = "byId(I)Lnet/minecraft/core/Holder;", at = @At("RETURN"), cancellable = true)
    private void oleland$canonical(int id, CallbackInfoReturnable<Holder<?>> cir) {
        if (!(field_40939 instanceof SessionMetadata.StaticClone registry) || !registry.oleland$isStaticClone()) {
            return;
        }
        Holder<?> original = cir.getReturnValue();
        Holder<?> canonical = SessionMetadata.canonicalWireHolder(original);
        if (canonical != original) {
            cir.setReturnValue(canonical);
        }
    }
}
