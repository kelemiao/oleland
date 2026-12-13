package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.client.Minecraft;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;

/**
 * Fabric API's network addons are the client's to send and receive what mods have to say, and the
 * one that counts is tied to the player's listener. The player is the same in the sandbox and out of
 * it, and their listener stays the real server's, so the tie has to be made by hand.
 *
 * <p>While the sandbox is in charge the sandbox's own addon counts, see {@link FabricNetworkingMixin}:
 * mods' payloads of the sandbox are theirs to handle, which is right. When the player is back in the
 * real world the real server's addon counts again, as it does by itself; what has to be seen to is
 * that the sandbox's connection ending does not clear it in its place, so the mixin has Fabric API
 * clear an addon only when it is the addon of the connection that ends.
 *
 * <p>Derived from Simulatica's {@code WorkshopFabricNetworkingMixin} and its companions (MIT, Copyright
 * (c) 2026 Ryan100C).
 */
public final class FabricNetworking {
    /** Fabric API's setters read and write a static field, and a network thread may call them. */
    private static final Object setters = new Object();

    private FabricNetworking() {
    }

    /** What Fabric API's setters are synchronized on. */
    public static Object setters() {
        return setters;
    }

    /**
     * The addon Fabric API is to hand out for the client now: the sandbox's own while the sandbox is
     * in charge, and {@code null} otherwise, which leaves it to Fabric API.
     */
    public static ClientPlayNetworkAddon currentAddon() {
        SandboxSession session = SandboxSession.current();
        ClientPacketListener listener = null;
        if (session == null || !session.inCharge()) {
            // Nobody is in the sandbox, so the addon is the player's own listener's. Fabric API's is
            // whichever play listener was made last, and a sandbox made ready in the background makes
            // one: left alone, what mods have to say on the real server's connection would be handed
            // to the sandbox's addon, and go missing.
            Minecraft minecraft = Minecraft.getInstance();
            listener = minecraft.getConnection();
        } else {
            listener = session.sandboxListener();
            if (listener == null || !session.ownsLocal(listener.getConnection())) {
                return null;
            }
        }
        return listener == null ? null : ClientNetworkingImpl.getAddon(listener);
    }

    /**
     * The sandbox's connection has come to the game, as far as Fabric API's events are concerned.
     * Fabric API says so when the play listener has handled the server's first packet; the sandbox's
     * listener is kept from that packet, for it would make a world, so it is said here instead, once
     * the sandbox is in charge.
     *
     * @param sandbox the sandbox's play listener
     */
    public static void joined(ClientPacketListener sandbox) {
        try {
            ClientNetworkingImpl.getAddon(sandbox).onServerReady();
        } catch (RuntimeException failure) {
            // Fabric API has a mod's handler throw here without the connection suffering for it.
            OlelandClient.LOGGER.error("A mod's handler for joining the sandbox's server threw", failure);
        }
    }

    /**
     * Makes the real server's addon the client's again. Call once the sandbox's connection is closed,
     * or on leaving a sandbox that never got that far.
     *
     * @param real the real server's play listener
     */
    public static void restore(ClientPacketListener real) {
        // A configuration that did not come to an end may have left its addon behind.
        synchronized (setters) {
            ClientNetworkingImpl.setClientConfigurationAddon(null);
            Connection connection = real.getConnection();
            boolean playing = connection.isConnected() && connection.getPacketListener() == real;
            ClientNetworkingImpl.setClientPlayAddon(playing ? ClientNetworkingImpl.getAddon(real) : null);
        }
    }
}
