package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.ConnectionScope;
import io.github.kelemiao.oleland.kernel.PlayAddonOwnership;
import io.github.kelemiao.oleland.kernel.InboundAuthority;
import io.github.kelemiao.oleland.mixin.session.FabricAddonAccessor;
import net.minecraft.client.Minecraft;
import net.fabricmc.fabric.impl.networking.AbstractChanneledNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientConfigurationNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import java.util.function.Consumer;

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

    private record Ingress(ClientPacketListener listener, Connection connection, ClientPlayNetworkAddon addon) {
        boolean current() {
            return InboundAuthority.addon(listener, SandboxSession.installedNativePlay(connection),
                    SandboxSession.ownerOf(listener), connection, addon,
                    ClientNetworkingImpl.getAddon(listener), connection.isConnected());
        }
    }
    private static final InboundAuthority.Scope<Ingress> INGRESS = new InboundAuthority.Scope<>();

    /** Source of a direct Fabric callback, not the current screen or default Fabric addon slot. */
    public static void receive(ClientPlayNetworkAddon addon, CustomPacketPayload payload,
                               Consumer<CustomPacketPayload> deliver) {
        Connection wire = owner(addon);
        ClientPacketListener listener = SandboxSession.installedNativePlay(wire);
        if (listener == null) return;
        Ingress endpoint = new Ingress(listener, wire, addon);
        if (!endpoint.current()) return;
        INGRESS.run(endpoint, () -> SandboxSession.receiveFabricPayload(listener, payload, deliver));
    }

    /** Called only inside the exact proven outer-source decoder scope. */
    static void withUnwrappedSource(ClientPacketListener listener, Connection wire, Runnable decode) {
        INGRESS.run(new Ingress(listener,wire,ClientNetworkingImpl.getAddon(listener)),decode);
    }

    private FabricNetworking() {
    }

    /** What Fabric API's setters are synchronized on. */
    public static Object setters() {
        return setters;
    }

    /** Publish an explicit native endpoint choice. A scoped/active endpoint
     * which lost its connection intentionally yields null, not the global
     * last-logged-in addon (which could belong to the original server). */
    public static PlayAddonOwnership.Choice<ClientPlayNetworkAddon> currentAddon(){
        Ingress ingress = INGRESS.current();
        if (ingress != null) return new PlayAddonOwnership.Choice<>(true, ingress.current() ? ingress.addon() : null);
        SandboxSession scoped=SandboxSession.speakingForMods();
        SandboxSession active=SandboxSession.current();
        var mc=Minecraft.getInstance();
        var listener=mc==null?null:mc.getConnection();
        var source=new PlayAddonOwnership.Endpoint<>(listener,live(listener));
        boolean disposableDefault;
        synchronized(setters){
            Connection held=owner(FABRIC.oleland$playAddon());
            disposableDefault=held!=null&&SandboxSession.retired(held);
        }
        return PlayAddonOwnership.choose(scoped!=null,endpoint(scoped),
                active!=null&&active.inCharge(),endpoint(active),source,disposableDefault,
                ClientNetworkingImpl::getAddon);
    }

    private static boolean live(ClientPacketListener listener){
        return listener!=null&&listener.getConnection().isConnected()
                &&SandboxSession.physicalListener(listener.getConnection())==listener;
    }
    private static PlayAddonOwnership.Endpoint<ClientPacketListener> endpoint(SandboxSession owner){
        if(owner==null)return null;
        var listener=owner.sandboxListener();
        return new PlayAddonOwnership.Endpoint<>(listener,live(listener)&&owner.ownsLocal(listener.getConnection()));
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
            ClientPlayNetworkAddon play = FABRIC.oleland$playAddon();
            var cleanup = ConnectionScope.cleanup(own, owner(configuration), owner(play));
            if (cleanup == ConnectionScope.Cleanup.CLEAR_CONFIG || cleanup == ConnectionScope.Cleanup.CLEAR_AND_RESTORE) {
                ClientNetworkingImpl.setClientConfigurationAddon(null);
            }
            if (cleanup == ConnectionScope.Cleanup.RESTORE_PLAY || cleanup == ConnectionScope.Cleanup.CLEAR_AND_RESTORE) {
                Connection connection = real==null ? null : real.getConnection();
                boolean playing = connection!=null && connection.isConnected() && SandboxSession.physicalListener(connection) == real;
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

    private static Connection owner(AbstractChanneledNetworkAddon<?> addon) {
        return addon == null ? null : ((FabricAddonAccessor) addon).oleland$connection();
    }
}
