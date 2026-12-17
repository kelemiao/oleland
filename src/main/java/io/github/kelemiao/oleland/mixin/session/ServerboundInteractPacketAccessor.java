package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 让沙盒看清客户端这一击打的是哪个实体 id（沙盒服务端里没有别的玩家）。 */
@Mixin(ServerboundInteractPacket.class)
public interface ServerboundInteractPacketAccessor {
    @Accessor("entityId")
    int oleland$entityId();
}
