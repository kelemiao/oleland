package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Which entity a packet turning a head is about. The game only offers to look the entity up, in a world. */
@Mixin(ClientboundRotateHeadPacket.class)
public interface RotateHeadPacketAccessor {
    @Accessor("entityId")
    int oleland$entityId();
}
