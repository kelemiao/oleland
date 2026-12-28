package io.github.kelemiao.oleland.bridge.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerGamePacketListenerImpl.class)
public interface PlayerTeleportAccessor {
    @Accessor("awaitingPositionFromClient")
    Vec3 olelandBridge$pendingTeleport();
}
