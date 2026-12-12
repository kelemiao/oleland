package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Writes the three fields vanilla uses to tell an integrated server from a remote one. */
@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Accessor("singleplayerServer")
    void oleland$server(IntegratedServer server);

    @Accessor("pendingConnection")
    void oleland$pending(Connection connection);

    @Accessor("isLocalServer")
    void oleland$local(boolean local);

    /**
     * The text vanilla puts over the window, see {@code Minecraft.createTitle}. It is private, and what
     * is on the window is only to be had by asking for it again.
     */
    @Invoker("createTitle")
    String oleland$title();

    /**
     * One pass of the client's main loop that only draws. With {@code false} for the argument, vanilla
     * neither handles packets, nor runs queued tasks, nor lets game time pass; the caller does the first
     * two itself. This is what vanilla does while a world is loading.
     */
    @Invoker("runTick")
    void oleland$runFrame(boolean runGameLogic);
}
