package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import java.util.OptionalDouble;

/** Keep window, sum and last ID consistent even if servers overlap during a handoff. */
@Pseudo
@Mixin(targets = "carpettisaddition.logging.loggers.entityIdCounter.EntityIdCounterSampler", remap = false)
abstract class CarpetTisSamplerMixin {
    @WrapMethod(method = "recordForOneTick(I)V", require = 0)
    private void oleland$record(int id, Operation<Void> original) {
        synchronized (this) {
            original.call(id);
        }
    }

    @WrapMethod(method = "getRatePerGt()Ljava/util/OptionalDouble;", require = 0)
    private OptionalDouble oleland$rate(Operation<OptionalDouble> original) {
        synchronized (this) {
            return original.call();
        }
    }
}
