package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;

/**
 * Before a player is placed, vanilla has chunks loaded around where they are to stand, three chunks
 * out in every direction, and waits for them. The sandbox's player stands where they stood in the real
 * world, and has the real world's chunks in the client from the first frame on; the rest of the
 * snapshot is on its way the moment they are placed. Waiting for the whole area first only kept the
 * picture for longer, see {@code SandboxServer.SPAWN_CHUNK_RADIUS}.
 */
@Mixin(targets = "net.minecraft.server.network.config.PrepareSpawnTask$Preparing")
public abstract class PrepareSpawnTaskMixin {
    @WrapOperation(method = "method_72300", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerChunkCache;addTicketAndLoadWithRadius(Lnet/minecraft/server/level/TicketType;Lnet/minecraft/world/level/ChunkPos;I)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<?> oleland$smallerArea(ServerChunkCache cache, TicketType type, ChunkPos pos, int radius,
                                                     Operation<CompletableFuture<?>> original) {
        boolean sandbox = cache.getLevel() instanceof ServerLevel level && level.getServer() instanceof SandboxServer;
        return original.call(cache, type, pos, sandbox ? SandboxServer.SPAWN_CHUNK_RADIUS : radius);
    }
}
