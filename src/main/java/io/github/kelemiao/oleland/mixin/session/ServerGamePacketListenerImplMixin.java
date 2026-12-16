package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Vanilla's server walks its player through the move the client sent, and if the end of that walk has the
 * player box newly touching a block that it did not touch before, it takes the player back to where they
 * were and teleports them there (see {@code isEntityCollidingWithAnythingNew}). In a creative-mode world
 * the report that would say "moved wrongly" is skipped, this look at the blocks is not: running against a
 * wall in the sandbox snapped the player back every tick, and the screen shivered.
 *
 * <p>The sandbox has no other players to keep honest, so on its server that check has nothing to say.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;isEntityCollidingWithAnythingNew(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;DDD)Z"))
    private boolean oleland$theSandboxTakesThePlayersWord(ServerGamePacketListenerImpl self, LevelReader levelReader,
                                                          Entity entity, AABB aABB, double d, double e, double f,
                                                          Operation<Boolean> original) {
        if (levelReader instanceof ServerLevel serverLevel && serverLevel.getServer() instanceof SandboxServer) {
            return false;
        }
        return original.call(self, levelReader, entity, aABB, d, e, f);
    }
}
