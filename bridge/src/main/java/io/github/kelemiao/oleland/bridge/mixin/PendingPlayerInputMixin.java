package io.github.kelemiao.oleland.bridge.mixin;

import io.github.kelemiao.oleland.bridge.PlayerTransferHold;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Before vanilla dispatches the packet to the owning server thread. Never touches
 * configuration or login listeners and dormant for all old bridge modes. */
@Mixin(Connection.class)
abstract class PendingPlayerInputMixin {
    @Inject(method="channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",at=@At("HEAD"),cancellable=true)
    private void olelandBridge$holdStrictInput(ChannelHandlerContext ctx,Packet<?> packet,CallbackInfo ci){
        if(((Connection)(Object)this).getPacketListener() instanceof ServerGamePacketListenerImpl play
                &&PlayerTransferHold.blocksInput(play.player,packet))ci.cancel();
    }
}
