package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.WrapWithCondition;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** TIS counts process-wide IDs. Leave its other per-server tick callbacks alone. */
@Pseudo
@Mixin(targets = "carpettisaddition.CarpetTISAdditionServer", remap = false)
abstract class CarpetTisServerMixin {
    @WrapWithCondition(method = "onTick", require = 0, at = @At(value = "INVOKE",
            target = "Lcarpettisaddition/logging/loggers/entityIdCounter/EntityIdCounterHUDLogger;tick()V"))
    private boolean oleland$sampleOnce(@Coerce Object logger, MinecraftServer server) {
        if (!(server instanceof SandboxServer)) return true;
        SandboxSession session = SandboxSession.current();
        return session != null && session.server() == server && session.inCharge()
                && Minecraft.getInstance().getSingleplayerServer() == null;
    }
}
