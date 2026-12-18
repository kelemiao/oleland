package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Vanilla's {@code removeAll()} only asks every connection to disconnect; the entry is taken out of
 * the list on a later network callback. A sandbox's server stops right away, so that callback never
 * comes: Carpet's fake players and any other players of a sandbox would remain in its dead player list.
 * Remove them as soon as they have been told to disconnect, as the sandbox always did.
 */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
    @Inject(method = "removeAll", at = @At("TAIL"))
    private void oleland$removeSandboxPlayersAtOnce(CallbackInfo ci) {
        PlayerList players = (PlayerList) (Object) this;
        for (ServerPlayer player : List.copyOf(players.getPlayers())) {
            if (player.level().getServer() instanceof SandboxServer) {
                players.remove(player);
            }
        }
    }
}
