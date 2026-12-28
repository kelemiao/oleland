package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.kernel.execution.ClockBridge;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.GameType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;

/** Only the disposable source receives test items. No account, commands or operator privileges. */
final class FabricPlayerFixture {
    static void register(boolean combined) {
        if (System.getenv(ClockBridge.ENV) == null) return;
        if (System.getenv("CLASSPATH") != null) throw new AssertionError("controller classpath leaked into child");
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var player = handler.player;
            if (!server.tickRateManager().isFrozen() || !"OlelandProbe".equals(player.getScoreboardName()))
                throw new AssertionError("Unexpected fixture login");
            var inventory = player.getInventory();
            inventory.setItem(0, new ItemStack(Items.QUARTZ, 9));
            var stack = new ItemStack(Items.REPEATER, 27);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("GT probe"));
            inventory.setItem(6, stack);
            inventory.setItem(23, new ItemStack(Items.OBSERVER, 11));
            inventory.setItem(39, new ItemStack(Items.IRON_HELMET));
            inventory.setItem(40, new ItemStack(Items.REDSTONE, 43));
            inventory.setSelectedSlot(6);
            // Mutate the real frozen server player, then send its native packets.
            // The clean receiver has no source fixture.
            player.setGameMode(GameType.CREATIVE);
            var abilities=player.getAbilities();
            abilities.flying=true;
            abilities.setFlyingSpeed(0.0625F);
            abilities.setWalkingSpeed(0.125F);
            player.forceAddEffect(new MobEffectInstance(MobEffects.NIGHT_VISION,1100,1,false,true,true,
                    new MobEffectInstance(MobEffects.NIGHT_VISION,1500,0,false,true,true)),player);
            player.forceAddEffect(new MobEffectInstance(MobEffects.ABSORPTION,900,0,true,false,true),player);
            player.setHealth(12.5F);
            player.setAbsorptionAmount(2.5F);
            var food=new CompoundTag();
            food.putInt("foodLevel",13);food.putInt("foodTickTimer",7);
            food.putFloat("foodSaturationLevel",3.75F);food.putFloat("foodExhaustionLevel",2.25F);
            var problems=new ProblemReporter.Collector();
            player.getFoodData().readAdditionalSaveData(TagValueInput.create(problems,player.registryAccess(),food));
            if(!problems.isEmpty())throw new AssertionError("Fixture native food setup failed");
            player.experienceLevel=7;player.experienceProgress=0.375F;player.totalExperience=133;
            player.getEnderChestInventory().setItem(2,new ItemStack(Items.LAPIS_LAZULI,17));
            var ender=new ItemStack(Items.ENDER_PEARL,3);
            ender.set(DataComponents.CUSTOM_NAME,Component.literal("Native ender probe"));
            player.getEnderChestInventory().setItem(26,ender);
            NativePlayerData.synchronize(player);
            handler.send(new ClientboundSetHeldSlotPacket(6));
            player.inventoryMenu.broadcastFullState();
            if (combined) handler.teleport(-517.25, -60, 673.75, 112.5F, -23.25F);
            else handler.teleport(-12.25, -60, 8.75, 112.5F, -23.25F);
        });
    }
}
