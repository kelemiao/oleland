package io.github.kelemiao.oleland.sandbox;

import com.mojang.serialization.Codec;
import io.github.kelemiao.oleland.OlelandClient;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * client reads the number in its own, whose order is imposed on the sandbox by RealRegistriesPack.alignIds.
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
        if (read != null) {
            return read;
        }
        // Something in one of its components names an entry the sandbox has not, and the stack as a whole
        // cannot be said. Said again component by component instead: all that can be are kept, and only
        // those that name what the sandbox has not are left out.
        DataComponentPatch patch = stack.getComponentsPatch();
        DataComponentPatch.Builder kept = DataComponentPatch.builder();
        List<String> leftOut = new ArrayList<>();
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : patch.entrySet()) {
            DataComponentType<?> type = entry.getKey();
            Optional<?> value = entry.getValue();
            if (value.isEmpty()) {
                remove(kept, type);
            } else if (type.isTransient()) {
                // The game's own writing of a stack leaves these out too.
            } else if (!carryInto(kept, type, value.get())) {
                leftOut.add(String.valueOf(BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type)));
            }
        }
        if (!leftOut.isEmpty()) {
            OlelandClient.LOGGER.warn("Sandbox: of {} the sandbox's server has nothing by the name of: {}; the rest of it is kept",
                    stack, leftOut);
        }
        return new ItemStack(stack.getItemHolder(), stack.getCount(), kept.build());
    }

    /** Says one component's value again in the sandbox's terms and puts it in the patch; false if it cannot be said. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private boolean carryInto(DataComponentPatch.Builder into, DataComponentType type, Object value) {
        try {
            Codec codec = type.codec();
            if (codec != null) {
                Optional<Tag> written = codec.encodeStart(writtenByTheClient, value).result();
                if (written.isPresent()) {
                    Optional<Object> inTheSandbox = codec.parse(readByTheSandbox, written.get()).result();
                    if (inTheSandbox.isPresent()) {
                        into.set(type, inTheSandbox.get());
                        return true;
                    }
                }
            }
        } catch (RuntimeException failure) {
            // Taken apart by hand below: one unknown entry should not cost the known ones around it.
        }
        Object salvaged;
        try {
            salvaged = salvage(type, value);
        } catch (RuntimeException failure) {
            salvaged = null;
        }
        if (salvaged != null) {
            into.set(type, salvaged);
            return true;
        }
        return false;
    }

    /**
     * Takes apart the components that hold named entries or other stacks: enchantments (a server's
     * own enchantment is not in the sandbox's registry, but the vanilla ones beside it are), a
     * container's stacks (one stack in a shulker box with an unknown component should not cost the
     * box its contents), a bundle's and charged projectiles' stacks. Each kept stack is said again
     * through {@link #stack(ItemStack)}, and an enchantment is looked up by its name in the sandbox.
     * Returns null if this is not one of those or nothing can be kept of it.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private Object salvage(DataComponentType type, Object value) {
        if (type == DataComponents.ENCHANTMENTS && value instanceof ItemEnchantments enchantments) {
            ItemEnchantments.Mutable kept = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
            for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchantments.entrySet()) {
                entry(entry.getKey()).ifPresent(known -> kept.set(known, entry.getIntValue()));
            }
            return kept.toImmutable();
        }
        if (type == DataComponents.CONTAINER && value instanceof ItemContainerContents contents) {
            NonNullList<ItemStack> slots = NonNullList.withSize(27, ItemStack.EMPTY);
            contents.copyInto(slots);
            for (int slot = 0; slot < slots.size(); slot++) {
                slots.set(slot, stack(slots.get(slot)));
            }
            return ItemContainerContents.fromItems(slots);
        }
        if (type == DataComponents.BUNDLE_CONTENTS && value instanceof BundleContents contents) {
            List<ItemStack> items = new ArrayList<>();
            for (ItemStack item : contents.items()) {
                items.add(stack(item));
            }
            return new BundleContents(items);
        }
        if (type == DataComponents.CHARGED_PROJECTILES && value instanceof ChargedProjectiles projectiles) {
            List<ItemStack> items = new ArrayList<>();
            for (ItemStack item : projectiles.getItems()) {
                items.add(stack(item));
            }
            return ChargedProjectiles.of(items);
        }
        return null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void remove(DataComponentPatch.Builder patch, DataComponentType type) {
        patch.remove(type);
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
