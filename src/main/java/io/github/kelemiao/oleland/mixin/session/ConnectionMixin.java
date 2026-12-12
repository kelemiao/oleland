package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Remembers which connection a listener belongs to, which is how packets find their owner, and holds back
 * what the sandbox's side tries to send to the real server.
 */
@Mixin(Connection.class)
public abstract class ConnectionMixin {
    @Inject(method = "setupInboundProtocol", at = @At("RETURN"))
    private void oleland$listener(ProtocolInfo<?> protocol, PacketListener listener, CallbackInfo ci) {
        SandboxSession.rememberListener((Connection) (Object) this, listener);
        if (SandboxSession.remote() != null) {
            SandboxSession.remote().listenerChanged((Connection) (Object) this, listener);
        }
    }

    /** Every way of sending a packet goes through this one in the end. */
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V", at = @At("HEAD"), cancellable = true)
    private void oleland$outbound(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (SandboxSession.leaksToRealServer((Connection) (Object) this, packet)) {
            ci.cancel();
        }
    }
}
