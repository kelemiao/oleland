package io.github.kelemiao.oleland.sandbox;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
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
}
