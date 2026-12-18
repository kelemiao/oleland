package io.github.kelemiao.oleland.sandbox;

import com.mojang.serialization.Codec;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.ArrayList;

/**
 * Small adaptations so block entity data from a real server can be loaded by this generation of the game.
 */
public final class BlockEntityDataCompat {
    private static final String[] SHERD_SIDES = {"back", "left", "right", "front"};

    private BlockEntityDataCompat() {
    }

    public static void normalize(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        if ("minecraft:piston".equals(tag.getStringOr("id", ""))) {
            normalizeBlockState(tag, "blockState");
        }
        if ("minecraft:tnt".equals(tag.getStringOr("id", ""))) {
            normalizeBlockState(tag, "block_state");
        }
        if (tag.get("sherds") instanceof CompoundTag map) {
            ListTag list = new ListTag();
            for (String side : SHERD_SIDES) {
                CompoundTag sideTag = map.getCompound(side).orElse(null);
                String id = sideTag == null ? "minecraft:air" : sideTag.getStringOr("id", "minecraft:air");
                list.add(StringTag.valueOf(id));
            }
            tag.put("sherds", list);
        }
    }

    /**
     * Block-state fields are {@code BlockState.CODEC} values in vanilla NBT ({@code {Name, Properties}}),
     * but Servux and some server implementations send them as a plain block id or in the
     * {@code {id, properties}} form. Moving pistons use {@code blockState}; primed TNT uses
     * {@code block_state}. Both variants fail to decode and reset the state to the default. Convert them
     * back to the canonical form; an unknown block id is dropped so the holder falls back to its default.
     */
    private static void normalizeBlockState(CompoundTag tag, String field) {
        Tag raw = tag.get(field);
        if (raw == null) {
            return;
        }
        if (raw instanceof CompoundTag state && state.contains("Name")) {
            return;
        }
        String id;
        CompoundTag properties = null;
        if (raw instanceof StringTag name) {
            id = name.value();
        } else if (raw instanceof CompoundTag state) {
            id = state.getStringOr("id", "");
            if (state.get("properties") instanceof CompoundTag props) {
                properties = props;
            }
        } else {
            tag.remove(field);
            return;
        }
        Identifier blockId = Identifier.tryParse(id);
        if (blockId == null || BuiltInRegistries.BLOCK.getValue(blockId) == null) {
            tag.remove(field);
            return;
        }
        CompoundTag canonical = new CompoundTag();
        canonical.putString("Name", id);
        if (properties != null && !properties.isEmpty()) {
            CompoundTag out = new CompoundTag();
            for (String key : properties.keySet()) {
                Tag value = properties.get(key);
                if (value instanceof StringTag text) {
                    out.putString(key, text.value());
                } else if (value instanceof NumericTag number) {
                    if (value instanceof net.minecraft.nbt.ByteTag byteTag) {
                        out.putString(key, byteTag.value() != 0 ? "true" : "false");
                    } else {
                        out.putString(key, String.valueOf(number.box()));
                    }
                }
            }
            if (!out.isEmpty()) {
                canonical.put("Properties", out);
            }
        }
        tag.put(field, canonical);
    }

    /**
     * Also removes item components which this world's registries cannot read. A server's data pack
     * can define enchantments which the local sandbox world does not have; an unknown entry inside a
     * component makes the whole item stack fail to decode, and in a container that failure used to
     * print a long serialization error for every affected slot. Keeping the item and every known
     * component is much closer to what the real server had, and costs no repeated decoder warnings.
     */
    public static void normalize(CompoundTag tag, HolderLookup.Provider registries) {
        if (tag == null || registries == null) {
            return;
        }
        if ("minecraft:trial_spawner".equals(tag.getStringOr("id", ""))) {
            // Trial-spawner configurations are server-side registry entries and are not sent to
            // vanilla clients. A key the sandbox does not have would otherwise fail the whole
            // block-entity decode. Omitting the field selects TrialSpawnerConfig.DEFAULT, which
            // keeps the trial spawner present and functional instead of losing it.
            omitUnknownTrialConfig(tag, registries, "normal_config");
            omitUnknownTrialConfig(tag, registries, "ominous_config");
        }
        RegistryOps<Tag> ops = registries.createSerializationContext(NbtOps.INSTANCE);
        normalizeTree(tag, ops, registries);
    }

    private static void omitUnknownTrialConfig(CompoundTag tag, HolderLookup.Provider registries, String field) {
        Tag value = tag.get(field);
        if (!(value instanceof StringTag configName)) {
            return;
        }
        Identifier id = Identifier.tryParse(configName.value());
        boolean known = id != null && registries.lookup(Registries.TRIAL_SPAWNER_CONFIG)
                .flatMap(registry -> registry.get(ResourceKey.create(Registries.TRIAL_SPAWNER_CONFIG, id)))
                .isPresent();
        if (!known) {
            tag.remove(field);
        }
    }

    private static void normalizeTree(CompoundTag compound, RegistryOps<Tag> ops,
                                       HolderLookup.Provider registries) {
        normalize(compound);
        for (String key : new ArrayList<>(compound.keySet())) {
            Tag child = compound.get(key);
            if (child instanceof CompoundTag nested) {
                normalizeTree(nested, ops, registries);
                if (looksLikeItemStack(nested)) {
                    CompoundTag safe = normalizeItemStack(nested, ops, registries);
                    if (safe == null) {
                        compound.remove(key);
                    } else {
                        compound.put(key, safe);
                    }
                }
            } else if (child instanceof ListTag list) {
                normalizeList(list, ops, registries);
            }
        }
    }

    private static void normalizeList(ListTag list, RegistryOps<Tag> ops,
                                       HolderLookup.Provider registries) {
        for (int i = list.size() - 1; i >= 0; i--) {
            Tag element = list.get(i);
            if (!(element instanceof CompoundTag nested)) {
                continue;
            }
            normalizeTree(nested, ops, registries);
            if (!looksLikeItemStack(nested)) {
                continue;
            }
            CompoundTag safe = normalizeItemStack(nested, ops, registries);
            if (safe == null) {
                list.remove(i);
            } else {
                list.set(i, safe);
            }
        }
    }

    /**
     * An NBT compound that is an item stack rather than, for example, a decorated pot's side tag.
     * The latter only has an id; a stack also says how many there are, which slot it is in, or what
     * components it carries.
     */
    private static boolean looksLikeItemStack(CompoundTag tag) {
        return tag.get("id") instanceof StringTag
                && (tag.contains("count") || tag.contains("components") || tag.contains("Slot"));
    }

    private static CompoundTag normalizeItemStack(CompoundTag stack, RegistryOps<Tag> ops,
                                                  HolderLookup.Provider registries) {
        Identifier itemId = Identifier.tryParse(stack.getStringOr("id", ""));
        if (itemId == null || BuiltInRegistries.ITEM.getValue(itemId) == null) {
            return null;
        }
        if (stack.get("components") instanceof CompoundTag components) {
            boolean changed = false;
            for (String rawKey : new ArrayList<>(components.keySet())) {
                boolean removal = rawKey.startsWith("!");
                String key = removal ? rawKey.substring(1) : rawKey;
                Identifier componentId = Identifier.tryParse(key);
                DataComponentType<?> type = componentId == null
                        ? null : BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(componentId);
                Tag value = components.get(rawKey);
                if (type == null || value == null) {
                    components.remove(rawKey);
                    changed = true;
                    continue;
                }
                if (removal) {
                    // "!minecraft:foo" removes a component from the item's defaults. It carries an
                    // empty value rather than the component's value codec, so checking that value
                    // with the component codec would delete every legitimate removal.
                    continue;
                }
                if (isEnchantmentComponent(key)
                        && value instanceof CompoundTag enchantments
                        && pruneEnchantments(enchantments, registries)) {
                    changed = true;
                }
                if (!componentMayLoad(type, value, ops)) {
                    components.remove(rawKey);
                    changed = true;
                }
            }
            if (components.isEmpty()) {
                stack.remove("components");
                changed = true;
            }
            if (changed && ItemStack.CODEC.parse(ops, stack).result().isEmpty()) {
                return withoutComponents(stack, ops);
            }
            return stack;
        }
        return ItemStack.CODEC.parse(ops, stack).result().isPresent() ? stack : null;
    }

    private static CompoundTag withoutComponents(CompoundTag stack, RegistryOps<Tag> ops) {
        CompoundTag bare = stack.copy();
        bare.remove("components");
        return ItemStack.CODEC.parse(ops, bare).result().isPresent() ? bare : null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean componentMayLoad(DataComponentType type, Tag value, RegistryOps<Tag> ops) {
        try {
            Codec codec = type.codec();
            return codec == null || codec.parse(ops, value).result().isPresent();
        } catch (RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    private static boolean isEnchantmentComponent(String id) {
        return "minecraft:enchantments".equals(id) || "minecraft:stored_enchantments".equals(id);
    }

    private static boolean pruneEnchantments(CompoundTag enchantments,
                                             HolderLookup.Provider registries) {
        Tag levels = enchantments.get("levels");
        if (levels instanceof CompoundTag map) {
            return pruneEnchantmentLevels(map, registries);
        }
        return pruneEnchantmentLevels(enchantments, registries);
    }

    private static boolean pruneEnchantmentLevels(CompoundTag map,
                                                  HolderLookup.Provider registries) {
        HolderLookup.RegistryLookup<Enchantment> enchantmentRegistry =
                registries.lookupOrThrow(Registries.ENCHANTMENT);
        boolean changed = false;
        for (String key : new ArrayList<>(map.keySet())) {
            Tag value = map.get(key);
            Identifier id = Identifier.tryParse(key);
            if (id == null || !(value instanceof NumericTag) || enchantmentRegistry.get(
                    ResourceKey.create(Registries.ENCHANTMENT, id)).isEmpty()) {
                map.remove(key);
                changed = true;
            }
        }
        return changed;
    }
}
