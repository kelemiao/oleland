package io.github.kelemiao.oleland.mixin.session;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The world a play listener writes what it receives into, what the server said about how far
 * around the player it simulates when the client logged in, and the commands it may send.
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

    @Accessor("commands")
    CommandDispatcher<ClientSuggestionProvider> oleland$commands();

    @Accessor("commands")
    void oleland$commands(CommandDispatcher<ClientSuggestionProvider> commands);
}
