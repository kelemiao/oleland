package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/**
 * What the client has, said in the terms of the sandbox server's registries.
 *
 * <p>The client and the sandbox's server each have their own of every registry a data pack fills. The
 * client's are the real server's, sent to it as it logged in; the sandbox's came with its world. An
 * entry of one is a stranger to the other: to write an entry into a packet, a server looks it up in
 * its own registry by the object itself, and does not find it (run 202: a cow's variant, and the
 * connection between the client and the sandbox broke). What is said of an entry is its name, and both
 * have the vanilla entries by the same name. So what crosses from the client to the sandbox's server
 * is said again by name here: stacks whole, through their written form, which takes the enchantments
 * and the rest of their components with it, and single entries. An entry the sandbox has nothing by
 * the name of is left out.
 *
 * <p>The other way needs nothing: the server writes the number an entry has in its registry, and the
 * client reads the number in its own, where the vanilla entries are in the same order.
 *
 * <p>A reference to another entity is said by name too, as a server says it to a client: who owns a
 * tamed animal, whom a fox trusts. The client's own object of it does not cross. Such a reference keeps
 * the last one it found in its level, and looked up on the screen that is the client's player (run 228:
 * the sandbox's wolf had that for its owner). The sandbox's server is given the name alone, and looks
 * it up in its own level.
 */
final class SandboxTerms {
    private final RegistryOps<Tag> writtenByTheClient;
    private final RegistryOps<Tag> readByTheSandbox;
    private final HolderLookup.Provider ofTheSandbox;

    SandboxTerms(HolderLookup.Provider ofTheClient, HolderLookup.Provider ofTheSandbox) {
        this.writtenByTheClient = ofTheClient.createSerializationContext(NbtOps.INSTANCE);
        this.readByTheSandbox = ofTheSandbox.createSerializationContext(NbtOps.INSTANCE);
        this.ofTheSandbox = ofTheSandbox;
    }

    /** The stack as the sandbox's server can write it: every component of it said again in its terms. */
    ItemStack stack(ItemStack stack) {
        if (stack.isEmpty()) {
            return stack;
        }
        Optional<Tag> written = ItemStack.CODEC.encodeStart(writtenByTheClient, stack).result();
        ItemStack read = written.flatMap(tag -> ItemStack.CODEC.parse(readByTheSandbox, tag).result()).orElse(null);
        if (read == null) {
            // Something in its components names an entry the sandbox has not: the item by itself, without.
            OlelandClient.LOGGER.warn("Sandbox: the sandbox's server has {} without what cannot be said in its own terms", stack);
            return new ItemStack(stack.getItem(), stack.getCount());
        }
        return read;
    }

    /** The entry of the sandbox's registry that goes by the same name, if it has one. */
    <T> Optional<Holder<T>> entry(Holder<T> entry) {
        return entry.unwrapKey()
                .flatMap(key -> ofTheSandbox.<T>lookupOrThrow(ResourceKey.createRegistryKey(key.registry())).get(key))
                .map(same -> (Holder<T>) same);
    }

    /**
     * A value of an entity's synced data as the sandbox's server can write it, or {@code null} when the
     * sandbox has nothing by the name of it. Stacks and entries are said again; a tag is copied, for
     * the server changes what it holds in place; a reference to another entity is made anew by its
     * name; the rest goes as it is.
     */
    @SuppressWarnings("unchecked")
    <T> T said(T value) {
        if (value instanceof ItemStack stack) {
            return (T) stack(stack);
        }
        if (value instanceof Holder<?> entry) {
            return (T) entry(entry).orElse(null);
        }
        if (value instanceof CompoundTag tag) {
            return (T) tag.copy();
        }
        if (value instanceof Optional<?> optional && optional.orElse(null) instanceof EntityReference<?> reference) {
            EntityReference<LivingEntity> byName = EntityReference.of(reference.getUUID());
            return (T) Optional.of(byName);
        }
        return value;
    }
}
