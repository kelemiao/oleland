package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Scenario "litematica": with Litematica as the content source, the sandbox is the schematic placement
 * Litematica shows and not the world around the player.
 *
 * <p>The scenario writes a small .litematic file (a 3x3 stone platform) into the schematics directory,
 * has Litematica read it and add an enabled placement of it just under the player, sets the content
 * source to {@code litematica}, enters the sandbox and looks at the blocks there: the platform has to
 * be the stone of the schematic. After leaving, the real server's world has to be what it was before,
 * and the placement and the schematic file are cleared away again.
 */
final class LitematicaTest implements Stage {
    private static final int WAIT_TICKS = 400;
    private static final long TIMEOUT_MILLIS = 180_000L;
    private static final String SCHEMATIC_NAME = "oleland-projection-selftest";
    private static final String REGION_NAME = "oleland";
    private static final int PLATFORM = 3;

    private enum Part {
        SETUP,
        ENTER,
        LEAVING
    }

    private Part part = Part.SETUP;
    private int ticks;
    private BlockPos origin;
    private BlockPos probe;
    private BlockState beforeState;
    private Path schematicFile;
    private Object manager;
    private Object placement;

    @Override
    public String name() {
        return "litematica/" + part;
    }

    @Override
    public long timeoutMillis() {
        return TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case SETUP -> {
                if (ticks == 1) {
                    try {
                        setUp(mc, run);
                        go(Part.ENTER);
                    } catch (ReflectiveOperationException | IOException failure) {
                        run.check("litematica-setup", false, "setting the projection up failed: " + failure);
                    }
                }
            }
            case ENTER -> {
                if (ticks == 1) {
                    run.check("sandbox-asked-for", SandboxManager.enter(), "SandboxManager.enter() said no");
                }
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    BlockState inSandbox = mc.level.getBlockState(probe);
                    run.check("the-projection-is-the-sandbox", inSandbox.is(Blocks.STONE),
                            "the block at " + probe.toShortString() + " in the sandbox is " + inSandbox
                                    + ", not the stone the projection puts there");
                    int stones = 0;
                    for (int dx = 0; dx < PLATFORM; dx++) {
                        for (int dz = 0; dz < PLATFORM; dz++) {
                            BlockPos corner = new BlockPos(origin.getX() + dx, origin.getY(), origin.getZ() + dz);
                            if (mc.level.getBlockState(corner).is(Blocks.STONE)) {
                                stones++;
                            }
                        }
                    }
                    run.check("the-projection-is-all-there", stones == PLATFORM * PLATFORM,
                            stones + " of the " + (PLATFORM * PLATFORM) + " blocks of the platform at "
                                    + origin.toShortString() + " are stone in the sandbox");
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-entered", false, "the sandbox did not take charge: current=" + open
                            + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    BlockState back = mc.level.getBlockState(probe);
                    run.check("the-real-world-is-left-alone", back.equals(beforeState),
                            "the block at " + probe.toShortString() + " after leaving is " + back
                                    + "; before the sandbox it was " + beforeState);
                    cleanUp(run);
                    return null;
                }
                if (ticks > WAIT_TICKS) {
                    run.check("sandbox-left", false, "the sandbox did not finish leaving: state="
                            + SandboxManager.state() + ", current=" + SandboxSession.current());
                }
            }
        }
        return this;
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }

    private void setUp(Minecraft mc, SelfTestRun run) throws ReflectiveOperationException, IOException {
        boolean litematica = FabricLoader.getInstance().isModLoaded("litematica");
        boolean malilib = FabricLoader.getInstance().isModLoaded("malilib");
        run.check("litematica-installed", litematica && malilib,
                "litematica=" + litematica + ", malilib=" + malilib
                        + "; put the litematica and malilib jars into run-selftest/client/mods for this scenario");

        BlockPos feet = mc.player.blockPosition();
        origin = feet.offset(-1, -1, -1);
        probe = feet.below();
        beforeState = mc.level.getBlockState(probe);
        run.check("the-spot-is-free-beforehand", !beforeState.is(Blocks.STONE),
                "the block at " + probe.toShortString() + " is " + beforeState + " before the sandbox");

        Class<?> dataManager = Class.forName("fi.dy.masa.litematica.data.DataManager");
        Path schematicDir = (Path) dataManager.getMethod("getSchematicsBaseDirectory").invoke(null);
        Files.createDirectories(schematicDir);
        schematicFile = schematicDir.resolve(SCHEMATIC_NAME + ".litematic");
        NbtIo.writeCompressed(schematicTag(), schematicFile);
        run.note("wrote " + schematicFile.getFileName() + " (" + Files.size(schematicFile) + " bytes)");

        Class<?> schematicClass = Class.forName("fi.dy.masa.litematica.schematic.LitematicaSchematic");
        Object schematic = schematicClass.getMethod("createFromFile", Path.class, String.class)
                .invoke(null, schematicDir, SCHEMATIC_NAME);
        run.check("schematic-is-read-by-litematica", schematic != null,
                "Litematica could not read " + schematicFile.getFileName());

        Class<?> placementClass = Class.forName("fi.dy.masa.litematica.schematic.placement.SchematicPlacement");
        manager = dataManager.getMethod("getSchematicPlacementManager").invoke(null);
        // A run that failed halfway could have left the same placement behind: take it out first.
        for (Object old : allPlacements()) {
            if (SCHEMATIC_NAME.equals(placementClass.getMethod("getName").invoke(old))) {
                manager.getClass().getMethod("removeSchematicPlacement", placementClass, boolean.class)
                        .invoke(manager, old, true);
            }
        }
        placement = placementClass
                .getMethod("createFor", schematicClass, BlockPos.class, String.class, boolean.class, boolean.class)
                .invoke(null, schematic, origin, SCHEMATIC_NAME, true, true);
        run.check("placement-is-created", placement != null, "SchematicPlacement.createFor returned null");
        manager.getClass().getMethod("addSchematicPlacement", placementClass, boolean.class)
                .invoke(manager, placement, false);
        manager.getClass().getMethod("setSelectedSchematicPlacement", placementClass).invoke(manager, placement);
        run.check("placement-is-enabled", Boolean.TRUE.equals(placementClass.getMethod("isEnabled").invoke(placement)),
                "Litematica's placement " + SCHEMATIC_NAME + " is not enabled");
        run.note("placement " + SCHEMATIC_NAME + ": a " + PLATFORM + "x1x" + PLATFORM + " stone platform at "
                + origin.toShortString());

        OlelandConfig.setContentSource(OlelandConfig.ContentSource.LITEMATICA);
        run.note("content source is now " + OlelandConfig.contentSource());
    }

    private void cleanUp(SelfTestRun run) {
        OlelandConfig.setContentSource(OlelandConfig.ContentSource.WORLD);
        boolean removed = false;
        boolean deleted = false;
        try {
            if (manager != null && placement != null) {
                Class<?> placementClass = Class.forName(
                        "fi.dy.masa.litematica.schematic.placement.SchematicPlacement");
                manager.getClass().getMethod("removeSchematicPlacement", placementClass, boolean.class)
                        .invoke(manager, placement, true);
                removed = !allPlacements().contains(placement);
            }
            if (schematicFile != null) {
                deleted = Files.deleteIfExists(schematicFile);
            }
        } catch (ReflectiveOperationException | IOException | RuntimeException failure) {
            run.note("cleaning the projection up failed: " + failure);
        }
        run.check("the-projection-is-cleared-away", removed && deleted,
                "placement removed=" + removed + ", schematic file deleted=" + deleted);
        run.note("content source is back to " + OlelandConfig.contentSource());
    }

    private List<?> allPlacements() throws ReflectiveOperationException {
        return (List<?>) manager.getClass().getMethod("getAllSchematicsPlacements").invoke(manager);
    }

    /** A .litematic with one region: a PLATFORM x 1 x PLATFORM floor of stone, all of palette entry 0. */
    private static CompoundTag schematicTag() {
        long now = System.currentTimeMillis();
        int blocks = PLATFORM * PLATFORM;

        CompoundTag metadata = new CompoundTag();
        metadata.putString("Name", SCHEMATIC_NAME);
        metadata.putString("Author", "Oleland selftest");
        metadata.putString("Description", "A stone platform for the litematica selftest");
        metadata.putInt("RegionCount", 1);
        metadata.putInt("TotalVolume", blocks);
        metadata.putInt("TotalBlocks", blocks);
        metadata.putLong("TimeCreated", now);
        metadata.putLong("TimeModified", now);
        metadata.put("EnclosingSize", vec(PLATFORM, 1, PLATFORM));

        CompoundTag stone = new CompoundTag();
        stone.putString("Name", "minecraft:stone");
        ListTag palette = new ListTag();
        palette.add(stone);

        CompoundTag region = new CompoundTag();
        region.put("Position", vec(0, 0, 0));
        region.put("Size", vec(PLATFORM, 1, PLATFORM));
        region.put("BlockStatePalette", palette);
        // Two bits a block for a palette of one entry: PLATFORM*PLATFORM blocks fit into one long of zeros.
        region.putLongArray("BlockStates", new long[] {0L});
        region.put("TileEntities", new ListTag());
        region.put("Entities", new ListTag());

        CompoundTag regions = new CompoundTag();
        regions.put(REGION_NAME, region);

        CompoundTag root = new CompoundTag();
        root.putInt("MinecraftDataVersion", SharedConstants.WORLD_VERSION);
        root.putInt("Version", 7);
        root.put("Metadata", metadata);
        root.put("Regions", regions);
        return root;
    }

    private static CompoundTag vec(int x, int y, int z) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        return tag;
    }
}
