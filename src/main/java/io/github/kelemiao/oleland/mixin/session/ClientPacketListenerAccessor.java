package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The world a play listener writes what it receives into, and what the server said about how far
 * around the player it simulates when the client logged in.
 */
@Mixin(ClientPacketListener.class)
public interface ClientPacketListenerAccessor {
    @Mutable
    @Accessor("level")
    void oleland$level(ClientLevel level);

    @Accessor("level")
    ClientLevel oleland$level();

    @Accessor("serverSimulationDistance")
    int oleland$serverSimulationDistance();
}
