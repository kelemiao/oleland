package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * What a sandbox's server leaves out, because the client is not quite its own: the world on the
 * screen is the real server's, and nothing of the sandbox is kept once the player has left.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
    /**
     * Nothing of a sandbox world is kept: its server is stopped without saving, see
     * {@code SandboxServer.stopServer()}, and the world is deleted as soon as the server has stopped.
     * So none of its chunks is ever written to disk, not by the stop and not by a save the server would
     * do while the player is in the sandbox.
     */
    @Inject(method = "saveAllChunks(Z)V", at = @At("HEAD"), cancellable = true)
    private void oleland$nothingOfASandboxIsKept(boolean flush, CallbackInfo ci) {
        if (((ChunkMapAccessor) this).oleland$level().getServer() instanceof SandboxServer) {
            ci.cancel();
        }
    }

    /**
     * A sandbox's server does not send its chunks. The client has the world's chunks, and they are the
     * real server's; the sandbox's server loads copies of them around its player only to run the world,
     * and outside the snapshot its copies are void. Making them into packets would be its thread's work
     * for nothing, hundreds of chunks each time a player arrives somewhere.
     *
     * <p>The chunk is kept out of the queue altogether, and not merely kept from being sent: a server
     * tells only the players who have been sent a chunk of what changes in it, the packet of the chunk
     * being about to carry the changes itself. A chunk left waiting would take everything the sandbox
     * does in it along with it.
     */
    @Inject(method = "markChunkPendingToSend(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/chunk/LevelChunk;)V",
            at = @At("HEAD"), cancellable = true)
    private static void oleland$theClientHasTheWorld(ServerPlayer player, LevelChunk chunk, CallbackInfo ci) {
        if (player.level().getServer() instanceof SandboxServer
                && !io.github.kelemiao.oleland.sandbox.SandboxSession.sandboxChunkMayBeSent(
                        player.level(), chunk.getPos())) {
            ci.cancel();
        }
    }
}
