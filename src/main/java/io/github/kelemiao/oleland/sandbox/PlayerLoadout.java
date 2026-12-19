package io.github.kelemiao.oleland.sandbox;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * What the player carries and how they are, as the client has them, for the sandbox's player to start
 * the same way.
 *
 * <p>The client keeps its player when the sandbox takes over, and the sandbox's server tells the client
 * about its own player as every server does to one who logs in: their inventory, the slot they have
 * selected, their health, food and experience. The client would be shown that in the place of what it
 * has: an empty hotbar, full health, no experience. So the sandbox's player is started with what the
 * client's has, before the server says a word about them, and nothing on the screen changes.
 *
 * <p>Taken on the client's thread and read on the sandbox server's; in between it is only replaced as
 * a whole. The items are copies that nobody else holds.
 *
 * @param items the player's slots as {@link Inventory} numbers them: 0 to 35 carried, 36 to 39 worn,
 *              from the boots up, 40 in the off hand
 * @param effects the potion effects the player is under, as the client has them
 * @param registries the real server's registries, as the client has them
 * @param flying whether the player was flying in creative mode, so the sandbox's player hovers where they are
 *               instead of being told they are not flying and coming down to the ground
 */
record PlayerLoadout(List<ItemStack> items, int selectedSlot, float health, float absorption, int food, float saturation,
                     int air, int experienceLevel, float experienceProgress, int totalExperience, List<MobEffectInstance> effects,
                     boolean flying, HolderLookup.Provider registries) {
    /** How many slots an inventory has: what is carried, what is worn, and the off hand. */
    private static final int CARRIED = 36;
    private static final int WORN = 4;

    /** Takes the player down as they are now. */
    static PlayerLoadout of(LocalPlayer player) {
        Inventory inventory = player.getInventory();
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            items.add(inventory.getItem(i).copy());
        }
        List<MobEffectInstance> effects = new ArrayList<>();
        for (MobEffectInstance effect : player.getActiveEffects()) {
            effects.add(new MobEffectInstance(effect));
        }
        return new PlayerLoadout(List.copyOf(items), inventory.getSelectedSlot(), player.getHealth(), player.getAbsorptionAmount(),
                player.getFoodData().getFoodLevel(), player.getFoodData().getSaturationLevel(), player.getAirSupply(),
                player.experienceLevel, player.experienceProgress, player.totalExperience, List.copyOf(effects),
                player.getAbilities().flying, player.level().registryAccess());
    }

    /** On the sandbox server's thread, before the server tells the client anything about the player. */
    void applyTo(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        // In the terms of the sandbox's registries: what an item has of enchantments and the like are entries
        // of registries, and the server cannot write an entry of the client's into a packet.
        SandboxTerms terms = new SandboxTerms(registries, player.level().registryAccess());
        for (int i = 0; i < items.size() && i < inventory.getContainerSize(); i++) {
            inventory.setItem(i, terms.stack(items.get(i)));
        }
        inventory.setSelectedSlot(selectedSlot);
        player.setHealth(health);
        player.setAbsorptionAmount(absorption);
        player.getFoodData().setFoodLevel(food);
        player.getFoodData().setSaturation(saturation);
        player.setAirSupply(air);
        player.experienceLevel = experienceLevel;
        player.experienceProgress = experienceProgress;
        player.totalExperience = totalExperience;
        // The server tells the client of each as it is added, as of its own; the client has it already,
        // and what it is told now says the same.
        for (MobEffectInstance effect : effects) {
            player.addEffect(new MobEffectInstance(effect), player);
        }
        // Creative lets the player fly but does not set them flying; the server says abilities as they are to
        // the client when it logs in, so the client would be told it is not flying and drop to the ground.
        // It flies as it did before the sandbox took over.
        player.getAbilities().flying = flying;
        player.onUpdateAbilities();
    }

    /** Whether the player's slot {@code inventorySlot} still holds what it held when this was taken. */
    boolean sameItem(int inventorySlot, ItemStack stack) {
        ItemStack taken = items.get(inventorySlot);
        return ItemStack.isSameItemSameComponents(taken, stack) && taken.getCount() == stack.getCount();
    }

    /**
     * The number the game gives a slot of the player's own inventory menu when the creative inventory
     * sets it: the hotbar comes last there, and what is worn comes before what is carried.
     */
    static int menuSlot(int inventorySlot) {
        if (inventorySlot < 9) {
            return 36 + inventorySlot;
        }
        if (inventorySlot < CARRIED) {
            return inventorySlot;
        }
        if (inventorySlot < CARRIED + WORN) {
            // Worn from the boots up; the menu numbers them from the helmet down.
            return 8 - (inventorySlot - CARRIED);
        }
        return 45;
    }
}
