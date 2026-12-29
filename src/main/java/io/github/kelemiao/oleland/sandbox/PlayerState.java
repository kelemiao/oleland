package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.mixin.session.ItemCooldownsAccessor;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The player as they were when the sandbox took over, to set them up that way again when it is left.
 *
 * <p>The player is the same object in the sandbox and out of it, and the sandbox's server goes on
 * telling the client about them: what they hold, how much health they have, what they may do. Leaving
 * means the body the real server has kept all along, which has none of that. So the client takes the
 * player down before the sandbox's first word and sets them up from that after its last. What the real
 * server said about them in the meantime is applied afterwards, as for everything else.
 *
 * <p>Where the body stands is not in here, that is {@link SandboxSession.Stance}.
 *
 * <p>Used on the client thread only.
 */
record PlayerState(List<ItemStack> inventory, int selectedSlot, ItemStack carried,
                   float health, float absorption, int food, float saturation, int air, double fallDistance,
                   int experienceLevel, float experienceProgress, int totalExperience,
                   List<MobEffectInstance> effects, List<SynchedEntityData.DataValue<?>> entityData,
                   GameType mode, Abilities abilities, Map<Identifier, Object> cooldowns,
                   Entity camera, boolean restoreCamera, Entity vehicle, List<GuiMessage> chat, List<String> chatHistory) {

    /** Takes the player down as they are now. */
    static PlayerState capture(Minecraft mc, boolean restoreCamera) {
        LocalPlayer player = mc.player;
        Inventory inventory = player.getInventory();
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            items.add(inventory.getItem(i).copy());
        }
        Abilities source = player.getAbilities();
        Abilities abilities = new Abilities();
        abilities.invulnerable = source.invulnerable;
        abilities.flying = source.flying;
        abilities.mayfly = source.mayfly;
        abilities.instabuild = source.instabuild;
        abilities.mayBuild = source.mayBuild;
        abilities.setFlyingSpeed(source.getFlyingSpeed());
        abilities.setWalkingSpeed(source.getWalkingSpeed());
        List<MobEffectInstance> effects = new ArrayList<>();
        for (MobEffectInstance effect : player.getActiveEffects()) {
            effects.add(new MobEffectInstance(effect));
        }
        ChatComponentAccessor chat = (ChatComponentAccessor) (Object) mc.gui.getChat();
        return new PlayerState(items, inventory.getSelectedSlot(), player.containerMenu.getCarried().copy(),
                player.getHealth(), player.getAbsorptionAmount(), player.getFoodData().getFoodLevel(),
                player.getFoodData().getSaturationLevel(), player.getAirSupply(), player.fallDistance,
                player.experienceLevel, player.experienceProgress, player.totalExperience,
                List.copyOf(effects), List.copyOf(EntityMirrors.everyValue(player.getEntityData())),
                mc.gameMode.getPlayerMode(), abilities, cooldownsOf(player),
                mc.getCameraEntity(), restoreCamera, player.getVehicle(), List.copyOf(chat.oleland$allMessages()),
                List.copyOf(chat.oleland$recentChat()));
    }

    /** The item cooldowns the client knows, copied: what is on cooldown and until when. */
    private static Map<Identifier, Object> cooldownsOf(LocalPlayer player) {
        return new HashMap<>(cooldowns(player));
    }

    @SuppressWarnings("unchecked")
    private static Map<Identifier, Object> cooldowns(LocalPlayer player) {
        return (Map<Identifier, Object>) (Object) ((ItemCooldownsAccessor) player.getCooldowns()).oleland$cooldowns();
    }

    /**
     * Sets the player up again. A container the sandbox opened is closed on the client side only: the
     * real server has none to close.
     */
    void restore(Minecraft mc, java.util.function.BooleanSupplier owns) {
        if(!owns.getAsBoolean())return;
        LocalPlayer player = mc.player;
        if (player.containerMenu != player.inventoryMenu) {
            player.clientSideCloseContainer();
        }
        if(!owns.getAsBoolean())return;
        if (player.isUsingItem()) {
            player.stopUsingItem();
        }

        if(!owns.getAsBoolean())return;
        Inventory slots = player.getInventory();
        for (int i = 0; i < slots.getContainerSize(); i++) {
            if(!owns.getAsBoolean())return;
            slots.setItem(i, inventory.get(i).copy());
        }
        if(!owns.getAsBoolean())return;
        slots.setSelectedSlot(selectedSlot);
        player.inventoryMenu.setCarried(carried.copy());
        slots.setChanged();

        if(!owns.getAsBoolean())return;
        player.setHealth(health);
        player.setAbsorptionAmount(absorption);
        player.getFoodData().setFoodLevel(food);
        player.getFoodData().setSaturation(saturation);
        player.setAirSupply(air);
        player.fallDistance = fallDistance;
        player.experienceLevel = experienceLevel;
        player.experienceProgress = experienceProgress;
        player.totalExperience = totalExperience;
        player.removeAllEffects();
        for (MobEffectInstance effect : effects) {
            if(!owns.getAsBoolean())return;
            player.forceAddEffect(effect, player);
        }
        // Pose, sprinting, sneaking, air, fire, name: all the server keeps in the player's synced data.
        if(!owns.getAsBoolean())return;
        player.getEntityData().assignValues(entityData);
        // 沙盒里死过一瞬的玩家：死亡计时归零，否则死亡姿态会留下（血量已由上面的 synced data 恢复）。
        player.deathTime = 0;

        if(!owns.getAsBoolean())return;
        mc.gameMode.setLocalMode(mode);
        Abilities target = player.getAbilities();
        target.invulnerable = abilities.invulnerable;
        target.flying = abilities.flying;
        target.mayfly = abilities.mayfly;
        target.instabuild = abilities.instabuild;
        target.mayBuild = abilities.mayBuild;
        target.setFlyingSpeed(abilities.getFlyingSpeed());
        target.setWalkingSpeed(abilities.getWalkingSpeed());
        player.onUpdateAbilities();

        Map<Identifier, Object> live = cooldowns(player);
        live.clear();
        live.putAll(cooldowns);

        if(!owns.getAsBoolean())return;
        mc.setCameraEntity(restoreCamera && camera != null && !camera.isRemoved() ? camera : player);
        if(!owns.getAsBoolean())return;
        if (vehicle != null && !vehicle.isRemoved() && vehicle != player) {
            // The real server still has the body in it; the client gets back in on its own.
            // force: leaving the sandbox called stopRiding, which leaves 60 ticks of boardingCooldown behind.
            player.startRiding(vehicle, true, false);
        }

        // What was said in the sandbox was said in the sandbox. With the real server's chat kept
        // in sync (0.2.15) the chat log is shared, so what came and went stays.
        if(!owns.getAsBoolean())return;
        if (!OlelandConfig.chatSync()) {
            ChatComponentAccessor chat = (ChatComponentAccessor) (Object) mc.gui.getChat();
            chat.oleland$allMessages().clear();
            chat.oleland$allMessages().addAll(this.chat);
            chat.oleland$recentChat().clear();
            chat.oleland$recentChat().addAll(chatHistory);
            chat.oleland$refreshTrimmed();
        }
    }
}
