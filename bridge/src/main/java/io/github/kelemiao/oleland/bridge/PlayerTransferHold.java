package io.github.kelemiao.oleland.bridge;

import net.minecraft.server.level.ServerPlayer;

/** Vanilla freeze excludes players. Keep only the admitted disposable handoff
 * player's gameplay tick from aging food/effects between restore and verification.
 * Packet handling/teleport acknowledgements continue, and all verified players
 * immediately return to native gameplay ticks. Dormant without an actual transfer. */
public final class PlayerTransferHold {
    private static ServerPlayer held;
    private PlayerTransferHold() {}

    static void begin(ServerPlayer player) {
        var server=player.level().getServer();
        if(!server.isSameThread()||!server.tickRateManager().isFrozen()||held!=null)
            throw new IllegalStateException("Expected a single frozen native handoff");
        held=player;
    }

    static void release(ServerPlayer player) {
        if(held==player)held=null;
    }

    public static boolean holding(ServerPlayer player) {
        if(held!=player)return false;
        var server=player.level().getServer();
        var clock=server.tickRateManager();
        return server.isSameThread()&&clock.isFrozen()&&!clock.isSteppingForward();
    }
}
