package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import java.util.Set;

/** Native entity identity and exact player tracker subscription, owner-thread observation only. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public interface TrackedEntityAccessor {
    @Accessor("entity") Entity oleland$entity();
    @Accessor("seenBy") Set<ServerPlayerConnection> oleland$seenBy();

    // Native tracker operations used by the actual re-track regression fixture.
    @Invoker("removePlayer") void oleland$removePlayer(ServerPlayer player);
    @Invoker("updatePlayer") void oleland$updatePlayer(ServerPlayer player);
}
