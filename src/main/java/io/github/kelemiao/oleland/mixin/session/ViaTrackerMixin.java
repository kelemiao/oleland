package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.ViaEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.viaversion.viaversion.data.entity.EntityTrackerBase", remap = false)
abstract class ViaTrackerMixin {
    @Unique private ViaEntities oleland$seats;

    @Inject(method = "addEntity", at = @At("RETURN"), require = 0)
    private void oleland$spawn(int id, @Coerce Object type, CallbackInfoReturnable<?> result) {
        if (type instanceof Enum<?> kind && kind.name().equals("CUSHION")
                && kind.getDeclaringClass().getSimpleName().equals("EntityTypes26_3")) {
            if (oleland$seats == null) oleland$seats = ViaEntities.forTracker(this);
            if (oleland$seats != null) oleland$seats.add(id);
        } else if (oleland$seats != null) oleland$seats.remove(id);
    }

    @Inject(method = "removeEntity", at = @At("RETURN"), require = 0)
    private void oleland$gone(int id, CallbackInfoReturnable<?> result) {
        if (oleland$seats != null) oleland$seats.remove(id);
    }

    @Inject(method = "clearEntities", at = @At("RETURN"), require = 0)
    private void oleland$clear(CallbackInfo ci) {
        if (oleland$seats != null) oleland$seats.clear();
    }
}
