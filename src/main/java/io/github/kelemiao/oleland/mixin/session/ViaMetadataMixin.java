package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.ViaEntities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Pseudo
@Mixin(targets = "com.viaversion.viabackwards.api.rewriters.EntityRewriterBase", remap = false)
abstract class ViaMetadataMixin {
    @Inject(method = "handleEntityData", at = @At("HEAD"), require = 0)
    private void oleland$color(int id, List<?> data, @Coerce Object connection, CallbackInfo ci) {
        if (getClass().getSimpleName().equals("EntityPacketRewriter26_3"))
            ViaEntities.metadata(connection, id, data);
    }
}
