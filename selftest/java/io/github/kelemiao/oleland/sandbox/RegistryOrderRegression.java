package io.github.kelemiao.oleland.sandbox;

import com.mojang.serialization.Lifecycle;
import io.netty.buffer.Unpooled;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.ArrayList;
import net.minecraft.core.Registry;

public final class RegistryOrderRegression {
    private RegistryOrderRegression() {}

    public static boolean roundTrip(RegistryAccess remote, ItemStack trident) {
        var original = remote.lookupOrThrow(Registries.ENCHANTMENT);
        var reversed = new MappedRegistry<Enchantment>(Registries.ENCHANTMENT, Lifecycle.stable());
        for (int i = original.size() - 1; i >= 0; --i) {
            var entry = original.get(i).orElseThrow();
            reversed.register(entry.key(), entry.value(), RegistrationInfo.BUILT_IN);
        }
        reversed.freeze();
        var registries = new ArrayList<Registry<?>>();
        remote.registries().filter(r -> r.value() != original).forEach(r -> registries.add(r.value()));
        registries.add(reversed);
        var local = new RegistryAccess.ImmutableRegistryAccess(registries);
        if (reversed.getId(original.byId(0)) == 0) return false;
        RealRegistriesPack.alignIds(remote, local);
        for (int i = 0; i < original.size(); i++) {
            if (original.byId(i) != reversed.byId(i) || reversed.getId(original.byId(i)) != i) return false;
        }
        var buffer = Unpooled.buffer();
        try {
            var stack = new SandboxTerms(remote, local).stack(trident);
            ItemStack.STREAM_CODEC.encode(new RegistryFriendlyByteBuf(buffer, local), stack);
            var decoded = ItemStack.STREAM_CODEC.decode(new RegistryFriendlyByteBuf(buffer, remote));
            return ItemStack.isSameItemSameComponents(trident, decoded);
        } finally {
            buffer.release();
        }
    }
}
