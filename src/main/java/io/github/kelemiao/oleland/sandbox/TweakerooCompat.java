package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.block.state.properties.StructureMode;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Restores the two Tweakeroo structure-block mixins that ConditionalMixin disables when it sees
 * Fabric Carpet. Oleland embeds Carpet for sandbox use, so the compatibility has to keep
 * Tweakeroo's real-world features while Carpet's own sandbox rules remain available.
 */
public final class TweakerooCompat {
    private static final String TOGGLES = "fi.dy.masa.tweakeroo.config.FeatureToggle";
    private static final String GENERIC_CONFIG = "fi.dy.masa.tweakeroo.config.Configs$Generic";
    private static final Access ACCESS = Access.load();

    private TweakerooCompat() {
    }

    /** The active Tweakeroo maximum, or -1 when its feature is absent or disabled. */
    public static int structureBlockLimit() {
        if (ACCESS == null) {
            return -1;
        }
        try {
            Object toggle = ACCESS.toggle.get(null);
            if (!Boolean.TRUE.equals(ACCESS.isEnabled.invoke(toggle))) {
                return -1;
            }
            Object config = ACCESS.maxSize.get(null);
            return (Integer) ACCESS.maxSizeValue.invoke(config);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            OlelandClient.LOGGER.warn(
                    "Sandbox: could not read Tweakeroo's structure-block limit; keeping the normal limit",
                    failure);
            return -1;
        }
    }

    /**
     * Tweakeroo widens StructureBlockEntity's search beyond the vanilla two-block radius. This is
     * the same bounding-box scan and CORNER filtering its disabled client mixin performed.
     */
    public static Stream<BlockPos> relatedCorners(StructureBlockEntity structure, int maxSize) {
        Level level = structure.getLevel();
        if (level == null) {
            return Stream.empty();
        }
        BlockPos position = structure.getBlockPos();
        String name = structure.getStructureName();
        int plainOffset = 48;
        int minX = position.getX() - maxSize - plainOffset - 2;
        int minZ = position.getZ() - maxSize - plainOffset - 2;
        int maxX = position.getX() + maxSize + plainOffset + 2;
        int maxZ = position.getZ() + maxSize + plainOffset + 2;
        int minY = Math.max(level.getMinY(), position.getY() - maxSize - plainOffset - 2);
        int maxY = Math.min(level.getMaxY(), position.getY() + maxSize + plainOffset + 2);
        List<BlockPos> corners = new ArrayList<>();
        for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
            for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
                LevelChunk chunk = level.getChunk(chunkX, chunkZ);
                if (chunk == null) {
                    continue;
                }
                for (var entity : chunk.getBlockEntities().values()) {
                    if (!(entity instanceof StructureBlockEntity other)) {
                        continue;
                    }
                    BlockPos corner = other.getBlockPos();
                    if (other.getMode() == StructureMode.CORNER
                            && Objects.equals(other.getStructureName(), name)
                            && corner.getX() >= minX && corner.getX() <= maxX
                            && corner.getY() >= minY && corner.getY() <= maxY
                            && corner.getZ() >= minZ && corner.getZ() <= maxZ) {
                        corners.add(corner);
                    }
                }
            }
        }
        return corners.stream();
    }

    private record Access(Field toggle, Method isEnabled, Field maxSize, Method maxSizeValue) {
        private static Access load() {
            if (!FabricLoader.getInstance().isModLoaded("tweakeroo")) {
                return null;
            }
            try {
                Class<?> toggles = Class.forName(TOGGLES);
                Field toggle = toggles.getField("TWEAK_STRUCTURE_BLOCK_LIMIT");
                Method isEnabled = toggle.getType().getMethod("getBooleanValue");
                Class<?> configs = Class.forName(GENERIC_CONFIG);
                Field maxSize = configs.getField("STRUCTURE_BLOCK_MAX_SIZE");
                Method maxSizeValue = maxSize.getType().getMethod("getIntegerValue");
                return new Access(toggle, isEnabled, maxSize, maxSizeValue);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                OlelandClient.LOGGER.warn(
                        "Sandbox: Tweakeroo's structure-block compatibility could not be prepared",
                        failure);
                return null;
            }
        }
    }
}
