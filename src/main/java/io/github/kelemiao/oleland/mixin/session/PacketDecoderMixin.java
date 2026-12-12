package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketDecoder;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;

/**
 * Reading a packet reads holders and tags. For a packet of the real server that must happen with the
 * real server's tags, so the thread counts as working for that connection while it decodes.
 */
@Mixin(PacketDecoder.class)
public abstract class PacketDecoderMixin {
    @WrapMethod(method = "decode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Ljava/util/List;)V")
    private void oleland$forConnection(ChannelHandlerContext context, ByteBuf buffer, List<Object> output, Operation<Void> original) {
        Connection connection = context.pipeline().get(Connection.class);
        if (connection == null) {
            original.call(context, buffer, output);
            return;
        }
        SandboxSession.enterPacketScope(connection);
        try {
            original.call(context, buffer, output);
        } finally {
            SandboxSession.leavePacketScope();
        }
    }
}
