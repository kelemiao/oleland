package io.github.kelemiao.oleland.bridge;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.game.*;
import java.util.UUID;

/** Vanilla freeze excludes players. Keep only the admitted disposable handoff
 * player's gameplay tick from aging food/effects between restore and verification.
 * Packet handling/teleport acknowledgements continue, and all verified players
 * immediately return to native gameplay ticks. Dormant without an actual transfer. */
public final class PlayerTransferHold {
    private static ServerPlayer held;
    // Only configured in a dedicated child negotiating strict saved-state admission,
    // before the first PLAY handler exists. Netty may observe it on any thread.
    private static volatile UUID strictProfile;
    static void fence(UUID profile){
        if(strictProfile!=null)throw new IllegalStateException("Duplicate admission fence");
        strictProfile=java.util.Objects.requireNonNull(profile);
    }
    static void admit(UUID profile){
        if(!profile.equals(strictProfile))throw new IllegalStateException("Admission fence identity changed");
        strictProfile=null;
    }
    public static boolean blocksInput(ServerPlayer player,Packet<?> packet){
        var waiting=strictProfile;
        if(waiting==null||!waiting.equals(player.getUUID()))return false;
        // Configuration/login traffic isn't a PLAY listener. Allow protocol progress only.
        return !(packet instanceof ServerboundKeepAlivePacket||packet instanceof ServerboundPongPacket
                ||packet instanceof ServerboundClientTickEndPacket||packet instanceof ServerboundChatAckPacket
                ||packet instanceof ServerboundChunkBatchReceivedPacket||packet instanceof ServerboundAcceptTeleportationPacket
                ||packet instanceof ServerboundResourcePackPacket||packet instanceof ServerboundPlayerLoadedPacket);
    }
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
