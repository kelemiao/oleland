package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.kernel.execution.ClockBridge;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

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
            handler.send(new ClientboundSetHeldSlotPacket(6));
            player.inventoryMenu.broadcastFullState();
            if (combined) handler.teleport(-517.25, -60, 673.75, 112.5F, -23.25F);
            else handler.teleport(-12.25, -60, 8.75, 112.5F, -23.25F);
        });
    }
}
