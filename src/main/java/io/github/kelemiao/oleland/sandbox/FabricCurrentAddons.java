package io.github.kelemiao.oleland.sandbox;

import net.fabricmc.fabric.impl.networking.client.ClientConfigurationNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;

/**
 * Fabric API's current network addons as Fabric API holds them, whoever's they are. The client-facing
 * getter answers for the player's listener, or for the sandbox's while one is in charge, see
 * {@code FabricNetworkingMixin}; what is set for a sandbox still logging in is seen only here.
 * Implemented on {@code ClientNetworkingImpl} by {@code FabricNetworkingMixin}, as {@code ConnectionOwner}
 * is on the connections, see {@link SandboxSession}.
 */
public interface FabricCurrentAddons {
    /** Fabric API's current configuration addon, {@code null} if none is. */
    ClientConfigurationNetworkAddon oleland$configurationAddon();

    /** Fabric API's current play addon, {@code null} if none is. */
    ClientPlayNetworkAddon oleland$playAddon();
}
