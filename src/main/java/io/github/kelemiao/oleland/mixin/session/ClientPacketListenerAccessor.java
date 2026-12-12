package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** What the server said about how far around the player it simulates, when the client logged in. */
@Mixin(ClientPacketListener.class)
public interface ClientPacketListenerAccessor {
    @Accessor("serverSimulationDistance")
    int oleland$serverSimulationDistance();
}
