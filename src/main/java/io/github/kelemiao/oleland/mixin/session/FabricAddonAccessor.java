package io.github.kelemiao.oleland.mixin.session;

import net.fabricmc.fabric.impl.networking.AbstractChanneledNetworkAddon;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Which connection a Fabric API network addon belongs to. */
@Mixin(AbstractChanneledNetworkAddon.class)
public interface FabricAddonAccessor {
    @Accessor("connection")
    Connection oleland$connection();
}
