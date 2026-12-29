package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The sandbox's server makes a player of its own for the client: fresh, with a fresh id and nothing
 * but the clothes they come in. The client keeps the player it has, under their own id, with what they
 * carry; so the sandbox's player is started under the client's id right before the server places
 * them, before anything on the server knows them. What they carry and where they stand is the
 * client's to say as well, when they are taken into the snapshot, see
 * {@code SandboxSession.takeThePlayerIn}.
 */
@Mixin(targets = "net.minecraft.server.network.config.PrepareSpawnTask$Ready")
public abstract class SpawnedPlayerMixin {
    @WrapOperation(method = "spawn", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;placeNewPlayer(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)V"))
    private void oleland$theWayTheClientHasThem(PlayerList players, Connection connection, ServerPlayer player,
                                             CommonListenerCookie cookie, Operation<Void> original) {
        if(SandboxSession.startThePlayer(players.getServer(),connection,player)){
            original.call(players, connection, player, cookie);
        } else {
            connection.disconnect(net.minecraft.network.chat.Component.literal("Oleland: this native login no longer owns the disposable host"));
        }
    }
}
