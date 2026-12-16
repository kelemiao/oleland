package io.github.kelemiao.oleland.mixin.session;

import net.fabricmc.fabric.impl.networking.PayloadTypeRegistryImpl;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(PayloadTypeRegistryImpl.class)
public interface PayloadTypeRegistryImplAccessor {
    @Accessor("packetTypes")
    Map<Identifier, CustomPacketPayload.TypeAndCodec<?, ?>> oleland$packetTypes();
}
