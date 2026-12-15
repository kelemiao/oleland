package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.FabricAddonAccessor;
import net.minecraft.client.Minecraft;
import net.fabricmc.fabric.impl.networking.AbstractChanneledNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientConfigurationNetworkAddon;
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
    /** Whether Fabric API held a configuration addon as a sandbox was last left, see {@link #lastFoundConfiguration}. */
    private static volatile boolean lastFoundConfiguration;
    /** Fabric API's class, which the mixin has say what it holds; its constructor does nothing. */
    private static final FabricCurrentAddons FABRIC = (FabricCurrentAddons) (Object) new ClientNetworkingImpl();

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
        SandboxSession speaking = SandboxSession.speakingForMods();
        if (speaking != null) {
            // The sandbox's own connection is having its say to the mods before it is in charge: what
            // they send in answer goes by the sandbox's addon, as it will once the sandbox is in charge.
            ClientPacketListener listener = speaking.sandboxListener();
            return listener == null ? null : ClientNetworkingImpl.getAddon(listener);
        }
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
     * or on giving up a sandbox that never got that far.
     *
     * <p>Only what Fabric API holds for {@code own} is replaced. While one sandbox is in use the next is
     * made ready, and it logs in meanwhile: its configuration addon is Fabric API's current one for a
     * moment, and a play addon of its own comes after. Cleared in their place, the next sandbox's
     * configuration would be told of a packet with nobody to read it, and its connection would close
     * (run 275: {@code getNegotiatedVersion()} on a {@code null} addon).
     *
     * @param real the real server's play listener
     * @param own  the connection of the sandbox that is being left or given up, {@code null} if it never had one
     */
    public static void restore(ClientPacketListener real, Connection own) {
        synchronized (setters) {
            ClientConfigurationNetworkAddon configuration = FABRIC.oleland$configurationAddon();
            lastFoundConfiguration = configuration != null;
            if (configuration != null && !isOf(configuration, own)) {
                // Another's configuration is going on: nothing of Fabric API's is this sandbox's to touch.
                return;
            }
            if (configuration != null) {
                // Its own, of a configuration that did not come to an end.
                ClientNetworkingImpl.setClientConfigurationAddon(null);
            }
            ClientPlayNetworkAddon play = FABRIC.oleland$playAddon();
            if (play == null || isOf(play, own)) {
                Connection connection = real.getConnection();
                boolean playing = connection.isConnected() && connection.getPacketListener() == real;
                ClientNetworkingImpl.setClientPlayAddon(playing ? ClientNetworkingImpl.getAddon(real) : null);
            }
        }
    }

    /**
     * Whether Fabric API held a configuration addon as a sandbox was last left or given up: the next
     * sandbox's, in the first moment of its login. Said as it was, whatever was done about it; the
     * self-test tells by it whether a leaving fell in that moment.
     */
    public static boolean lastFoundConfiguration() {
        return lastFoundConfiguration;
    }

    /** Whether the addon is the one of {@code connection}. */
    private static boolean isOf(AbstractChanneledNetworkAddon<?> addon, Connection connection) {
        return ((FabricAddonAccessor) addon).oleland$connection() == connection;
    }
}
