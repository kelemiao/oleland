package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Notices when the connection to the sandbox closes on its own, and marks which connection's packets the
 * current thread is working on. The latter is what tells the registries whose tags to answer with while a
 * packet of the real server is read or written on a network thread.
 */
@Mixin(Connection.class)
public abstract class ConnectionStateMixin {
    @WrapMethod(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V")
    private void oleland$packetScope(ChannelHandlerContext context, Packet<?> packet, Operation<Void> original) {
        Connection connection = (Connection) (Object) this;
        SandboxSession.enterPacketScope(connection);
        try {
            original.call(context, packet);
        } finally {
            SandboxSession.leavePacketScope();
        }
    }

    @WrapMethod(method = "channelInactive")
    private void oleland$inactiveScope(ChannelHandlerContext context, Operation<Void> original) {
        Connection connection = (Connection) (Object) this;
        SandboxSession.enterPacketScope(connection);
        try {
            original.call(context);
        } finally {
            SandboxSession.leavePacketScope();
        }
    }

    @WrapMethod(method = "handleDisconnection")
    private void oleland$closed(Operation<Void> original) {
        Connection connection = (Connection) (Object) this;
        SandboxSession.localConnectionFailed(connection);
        SandboxSession.enterPacketScope(connection);
        try {
            original.call();
        } finally {
            SandboxSession.leavePacketScope();
        }
    }
}
