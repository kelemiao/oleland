package io.github.kelemiao.oleland.sandbox;

import com.mojang.serialization.DataResult;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Regression checks for block-entity and nested item data received from a server whose data pack
 * has registries the sandbox does not. Run inside the client, where real registry access exists.
 */
public final class BlockEntityDataCompatRegression {
    private BlockEntityDataCompatRegression() {
    }

    /**
     * Returns a failure description, or {@code null} when an unknown enchantment and component are
     * removed without losing the sword, its known enchantment, its damage, or a removal marker.
     */
    public static String failure(RegistryAccess registries) {
        RegistryOps<Tag> ops = registries.createSerializationContext(NbtOps.INSTANCE);
        HolderLookup.RegistryLookup<Enchantment> enchantmentRegistry = registries.lookupOrThrow(Registries.ENCHANTMENT);
        Holder<Enchantment> sharpness = enchantmentRegistry.getOrThrow(Enchantments.SHARPNESS);

        ItemStack original = new ItemStack(Items.DIAMOND_SWORD);
        original.set(DataComponents.DAMAGE, 17);
        ItemEnchantments.Mutable enchantments = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        enchantments.set(sharpness, 5);
        original.set(DataComponents.STORED_ENCHANTMENTS, enchantments.toImmutable());

        DataResult<Tag> encodedResult = ItemStack.CODEC.encodeStart(ops, original);
        if (encodedResult.result().isEmpty() || !(encodedResult.result().get() instanceof CompoundTag encoded)) {
            return "the test sword could not be encoded: " + encodedResult.error().map(DataResult.Error::message).orElse("no result");
        }
        if (!(encoded.get("components") instanceof CompoundTag components)) {
            return "the encoded sword has no components compound: " + encoded;
        }
        CompoundTag stored = components.getCompound("minecraft:stored_enchantments").orElse(null);
        if (stored == null) {
            return "the encoded sword has no stored enchantments: " + components;
        }
        CompoundTag levels = stored.getCompound("levels").orElse(stored);
        levels.putInt("oleland_test:not_in_this_world", 2);
        stored.putInt("oleland_test:not_in_this_world", 2);
        components.put("oleland_test:not_a_component", new CompoundTag());
        components.putString("minecraft:unbreakable", "not-a-boolean");
        components.put("!minecraft:repair_cost", new CompoundTag());
        components.put("!oleland_test:not_a_removal", new CompoundTag());

        CompoundTag chest = new CompoundTag();
        chest.putString("id", "minecraft:chest");
        ListTag items = new ListTag();
        items.add(encoded);
        chest.put("Items", items);

        BlockEntityDataCompat.normalize(chest, registries);
        ListTag normalizedItems = chest.getList("Items").orElse(null);
        if (normalizedItems == null || normalizedItems.size() != 1
                || !(normalizedItems.get(0) instanceof CompoundTag normalized)) {
            return "normalization lost or removed the sword from the container: " + chest;
        }
        CompoundTag normalizedComponents = normalized.getCompound("components").orElse(null);
        if (normalizedComponents == null) {
            return "normalization removed every component from the sword: " + normalized;
        }
        if (normalizedComponents.contains("oleland_test:not_a_component")) {
            return "the unknown component was not removed";
        }
        if (normalizedComponents.contains("!oleland_test:not_a_removal")) {
            return "the unknown removal component was not removed";
        }
        if (!normalizedComponents.contains("!minecraft:repair_cost")) {
            return "the valid removal component was removed";
        }
        CompoundTag normalizedStored = normalizedComponents.getCompound("minecraft:stored_enchantments").orElse(null);
        if (normalizedStored == null) {
            return "normalization removed the stored enchantments component";
        }
        CompoundTag normalizedLevels = normalizedStored.getCompound("levels").orElse(normalizedStored);
        if (normalizedLevels.contains("oleland_test:not_in_this_world")
                || normalizedStored.contains("oleland_test:not_in_this_world")) {
            return "the unknown enchantment was not removed: " + normalizedStored;
        }
        if (normalizedLevels.getIntOr("minecraft:sharpness", 0) != 5
                && normalizedStored.getIntOr("minecraft:sharpness", 0) != 5) {
            return "the known sharpness enchantment was lost: " + normalizedStored;
        }

        DataResult<ItemStack> parsedResult = ItemStack.CODEC.parse(ops, normalized);
        if (parsedResult.result().isEmpty()) {
            return "the normalized sword still does not decode: "
                    + parsedResult.error().map(DataResult.Error::message).orElse("no result");
        }
        ItemStack parsed = parsedResult.result().get();
        if (parsed.get(DataComponents.DAMAGE) == null || parsed.get(DataComponents.DAMAGE) != 17) {
            return "the known damage component did not survive: " + parsed.get(DataComponents.DAMAGE);
        }
        if (parsed.get(DataComponents.UNBREAKABLE) != null) {
            return "the malformed known component was not removed";
        }
        if (parsed.get(DataComponents.REPAIR_COST) != null) {
            return "the removal marker did not remove the default repair cost: " + parsed.get(DataComponents.REPAIR_COST);
        }
        ItemEnchantments parsedEnchantments = parsed.get(DataComponents.STORED_ENCHANTMENTS);
        if (parsedEnchantments == null || parsedEnchantments.getLevel(sharpness) != 5) {
            return "the known enchantment did not survive decoding: " + parsedEnchantments;
        }

        CompoundTag trialSpawner = new CompoundTag();
        trialSpawner.putString("id", "minecraft:trial_spawner");
        trialSpawner.putString("normal_config", "oleland:missing/normal");
        trialSpawner.putString("ominous_config", "oleland:missing/ominous");
        trialSpawner.putInt("target_cooldown_length", 36000);
        BlockEntityDataCompat.normalize(trialSpawner, registries);
        if (trialSpawner.contains("normal_config") || trialSpawner.contains("ominous_config")) {
            return "unknown server-only trial-spawner configurations were left in data the sandbox cannot decode: " + trialSpawner;
        }
        if (trialSpawner.getIntOr("target_cooldown_length", 0) != 36000) {
            return "normalizing a trial spawner lost independent data: " + trialSpawner;
        }

        CompoundTag stringPiston = new CompoundTag();
        stringPiston.putString("id", "minecraft:piston");
        stringPiston.putString("blockState", "minecraft:cobblestone");
        BlockEntityDataCompat.normalize(stringPiston, registries);
        DataResult<BlockState> stringState = BlockState.CODEC.parse(ops, stringPiston.get("blockState"));
        if (stringState.result().isEmpty() || !stringState.result().get().equals(Blocks.COBBLESTONE.defaultBlockState())) {
            return "a piston's blockState given as a block id did not become the canonical state: "
                    + stringPiston + " (" + stringState.error().map(DataResult.Error::message).orElse("no result") + ")";
        }

        CompoundTag mappedPiston = new CompoundTag();
        mappedPiston.putString("id", "minecraft:piston");
        CompoundTag legacyState = new CompoundTag();
        legacyState.putString("id", "minecraft:piston");
        CompoundTag legacyProperties = new CompoundTag();
        legacyProperties.putString("extended", "false");
        legacyProperties.putString("facing", "up");
        legacyState.put("properties", legacyProperties);
        mappedPiston.put("blockState", legacyState);
        BlockEntityDataCompat.normalize(mappedPiston, registries);
        DataResult<BlockState> mappedState = BlockState.CODEC.parse(ops, mappedPiston.get("blockState"));
        BlockState expectedPiston = Blocks.PISTON.defaultBlockState()
                .setValue(PistonBaseBlock.EXTENDED, false)
                .setValue(PistonBaseBlock.FACING, Direction.UP);
        if (mappedState.result().isEmpty() || !mappedState.result().get().equals(expectedPiston)) {
            return "a piston's blockState given as {id, properties} did not become the canonical state: "
                    + mappedPiston + " (" + mappedState.error().map(DataResult.Error::message).orElse("no result") + ")";
        }
        if (!mappedPiston.getCompound("blockState").map(canonical -> canonical.contains("Properties")).orElse(false)) {
            return "the piston's normalized state lost its properties: " + mappedPiston;
        }

        CompoundTag stringTnt = new CompoundTag();
        stringTnt.putString("id", "minecraft:tnt");
        stringTnt.putString("block_state", "minecraft:tnt");
        stringTnt.putShort("fuse", (short) 37);
        BlockEntityDataCompat.normalize(stringTnt, registries);
        DataResult<BlockState> tntState = BlockState.CODEC.parse(ops, stringTnt.get("block_state"));
        if (tntState.result().isEmpty()
                || !tntState.result().get().equals(Blocks.TNT.defaultBlockState())) {
            return "a primed TNT's block_state given as a block id did not become the canonical state: "
                    + stringTnt + " (" + tntState.error().map(DataResult.Error::message).orElse("no result") + ")";
        }
        if (stringTnt.getShortOr("fuse", (short) 0) != 37) {
            return "normalizing a primed TNT lost its fuse: " + stringTnt;
        }

        CompoundTag mappedTnt = new CompoundTag();
        mappedTnt.putString("id", "minecraft:tnt");
        CompoundTag legacyTntState = new CompoundTag();
        legacyTntState.putString("id", "minecraft:tnt");
        legacyTntState.put("properties", new CompoundTag());
        mappedTnt.put("block_state", legacyTntState);
        BlockEntityDataCompat.normalize(mappedTnt, registries);
        DataResult<BlockState> mappedTntState = BlockState.CODEC.parse(ops, mappedTnt.get("block_state"));
        if (mappedTntState.result().isEmpty()
                || !mappedTntState.result().get().equals(Blocks.TNT.defaultBlockState())) {
            return "a primed TNT's block_state given as {id, properties} did not become the canonical state: "
                    + mappedTnt + " (" + mappedTntState.error().map(DataResult.Error::message).orElse("no result") + ")";
        }
        return null;
    }
}
