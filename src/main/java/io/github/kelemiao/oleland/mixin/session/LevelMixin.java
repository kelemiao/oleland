package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The sandbox hears of a block before it changes.
 *
 * <p>Every change to a block of a loaded chunk comes through {@link Level#setBlock(BlockPos, BlockState, int, int)},
 * whoever on the client makes it: the player's own doing, predicted before any server says a word; a packet of
 * a server, which the client level hands straight to this method; or the setting right of a prediction that
 * went wrong. So the chunk can be taken down as it is, while nothing of it is different yet.
 *
 * <p>This is asked for every block that changes anywhere in the game, the sandbox's own world included; the
 * session tells at once whether the level is the world on the screen.
 */
@Mixin(Level.class)
public abstract class LevelMixin {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"))
    private void oleland$beforeTheBlockChanges(BlockPos pos, BlockState state, int flags, int maxUpdateDepth,
            CallbackInfoReturnable<Boolean> cir) {
        SandboxSession.blockAboutToChange((Level) (Object) this, pos, state);
        SandboxSession.sandboxBlockAboutToChange((Level) (Object) this, pos, state);
    }

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("RETURN"))
    private void oleland$observeChange(BlockPos pos, BlockState state, int flags, int maxUpdateDepth,
            CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && (Object) this instanceof net.minecraft.server.level.ServerLevel level
                && level.getServer() instanceof io.github.kelemiao.oleland.sandbox.SandboxServer server) {
            SandboxSession session = SandboxSession.ofServer(server);
            if (session != null && server.isSameThread()) session.signals.change(level, pos);
        }
    }

    /**
     * While the sandbox is taking over, its pending block-entity tickers stay where they were when
     * the snapshot was taken. Chunk loading and player tracking still proceed normally.
     */
    @Inject(method = "tickBlockEntities", at = @At("HEAD"), cancellable = true)
    private void oleland$freezeBlockEntitiesDuringTakeIn(CallbackInfo ci) {
        if (SandboxSession.shouldFreezeForTakeIn((Level) (Object) this)) {
            ci.cancel();
        }
    }
}
