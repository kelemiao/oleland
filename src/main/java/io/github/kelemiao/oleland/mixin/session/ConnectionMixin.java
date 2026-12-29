package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import org.spongepowered.asm.mixin.Unique;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Remembers which connection a listener belongs to, which is how packets find their owner, and hands
 * what the client sends on the real connection to the sandbox while the sandbox is in charge.
 *
 * <p>Runs before NotEnoughBandwidth's own inject on {@code send}, which wraps every packet into its
 * aggregation payload: a packet Oleland routes to the sandbox is cancelled before that mod wraps it,
 * while a packet meant for the real server is left to pass through untouched so the mod wraps and
 * flushes it as usual and its zstd stream stays in step. The sandbox's own connection is a memory
 * channel whose packets NEB does not wrap anyway.
 */
@Mixin(value = Connection.class, priority = 0)
public abstract class ConnectionMixin implements SandboxSession.Wire {
    @Unique private Integer oleland$lastConfirmed;

    @Shadow
    @Nullable
    private volatile PacketListener packetListener;
    @Shadow private Channel channel;

    @Inject(method = "setupInboundProtocol", at = @At("RETURN"))
    private void oleland$listener(ProtocolInfo<?> protocol, PacketListener listener, CallbackInfo ci) {
        SandboxSession.rememberListener((Connection) (Object) this, listener);
    }

    @Inject(method = "doSendPacket", at = @At("HEAD"), cancellable = true)
    private void oleland$validateMove(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (SandboxSession.rejectWireMove((Connection) (Object) this, packet)) ci.cancel();
    }

    /** Every way of sending a packet goes through this one in the end. */
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V", at = @At("HEAD"), cancellable = true)
    private void oleland$outbound(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        Connection connection = (Connection) (Object) this;
        if (io.github.kelemiao.oleland.sandbox.PreservedFabricFork.blocks(connection, packet) || io.github.kelemiao.oleland.sandbox.VanillaExperiment.blocks(connection,packet) || SandboxSession.toTheSandbox(connection, packet)) {
            ci.cancel();
        } else if (packet instanceof ServerboundAcceptTeleportationPacket ack) {
            // Remember only packets actually routed to THIS wire. The local server
            // and the remote server have independent teleport number sequences.
            if (SandboxSession.rejectTeleportConfirmation(connection, oleland$lastConfirmed, ack.getId())) {
                ci.cancel();
            } else {
                oleland$lastConfirmed = ack.getId();
            }
        }
    }

    @Override
    public Channel oleland$nativeChannel(){return this.channel;}

    @Override
    public PacketListener oleland$packetListener() {
        return this.packetListener;
    }

    @Inject(method="getPacketListener",at=@At("HEAD"),cancellable=true)
    private void oleland$aggregationListener(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<PacketListener> cir) {
        var physical=this.packetListener;
        var view=SandboxSession.aggregationListenerView((Connection)(Object)this,physical);
        if(view!=physical)cir.setReturnValue(view);
    }
}
