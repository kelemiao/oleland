package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;

/** The same as {@link PacketDecoderMixin} for writing a packet. */
@Mixin(PacketEncoder.class)
public abstract class PacketEncoderMixin {
    @WrapMethod(method = "encode(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;Lio/netty/buffer/ByteBuf;)V")
    private void oleland$forConnection(ChannelHandlerContext context, Packet<?> packet, ByteBuf buffer, Operation<Void> original) {
        Connection connection = context.pipeline().get(Connection.class);
        if (connection == null) {
            original.call(context, packet, buffer);
            return;
        }
        SandboxSession.enterPacketScope(connection);
        try {
            original.call(context, packet, buffer);
        } finally {
            SandboxSession.leavePacketScope();
        }
    }
}
