package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.ticks.LevelTicks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BiConsumer;

/**
 * Keeps the sandbox world from simulating while the player is on the way in. The real server keeps
 * running during that window, so the sandbox must not run from the older key-time snapshot; the
 * latest real state is materialized when the client hands it over, and only then does simulation resume.
 *
 * <p>Chunk loading and the server's connection work stay active. Scheduled block and fluid ticks are
 * skipped at their queue rather than their callbacks: ticking the callback would already have removed
 * the due tick from the queue and silently lost part of the machine's timing.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/ticks/LevelTicks;tick(JILjava/util/function/BiConsumer;)V"))
    private void oleland$holdScheduledTicksDuringTakeIn(LevelTicks<?> ticks, long gameTime, int maxTicks,
                                                       BiConsumer<BlockPos, ?> tickConsumer,
                                                       Operation<Void> original) {
        if (!SandboxSession.shouldFreezeForTakeIn((ServerLevel) (Object) this)) {
            original.call(ticks, gameTime, maxTicks, tickConsumer);
        }
    }

    @Inject(method = "tickChunk(Lnet/minecraft/world/level/chunk/LevelChunk;I)V", at = @At("HEAD"), cancellable = true)
    private void oleland$freezeChunkTicksDuringTakeIn(LevelChunk chunk, int randomTickSpeed, CallbackInfo ci) {
        if (SandboxSession.shouldFreezeForTakeIn((ServerLevel) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void oleland$freezeEntityTicksDuringTakeIn(Entity entity, CallbackInfo ci) {
        if (SandboxSession.shouldFreezeForTakeIn((ServerLevel) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "runBlockEvents()V", at = @At("HEAD"), cancellable = true)
    private void oleland$freezeBlockEventsDuringTakeIn(CallbackInfo ci) {
        if (SandboxSession.shouldFreezeForTakeIn((ServerLevel) (Object) this)) {
            ci.cancel();
        }
    }
}
