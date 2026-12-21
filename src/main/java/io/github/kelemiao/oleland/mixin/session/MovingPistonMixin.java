package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The client can finish a stroke and replace its payload independently of the server. */
@Mixin(PistonMovingBlockEntity.class)
public abstract class MovingPistonMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private static void oleland$holdStroke(Level level, BlockPos pos, BlockState state,
                                           PistonMovingBlockEntity piston, CallbackInfo ci) {
        if (level.isClientSide() && SandboxSession.holdMotion(level, pos)) {
            ci.cancel();
        }
    }
}
