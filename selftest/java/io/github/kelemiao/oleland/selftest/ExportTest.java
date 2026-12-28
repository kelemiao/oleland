package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ReportedNbtException;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Scenario "export": the sandbox writes its blocks to .litematic files on demand, either only what
 * changed since the snapshot or the whole area the snapshot covers.
 *
 * <p>The scenario opens the sandbox, sets one block of stone through a command to the sandbox, sends
 * {@code /oleland export changes} and {@code /oleland export all} the way a player would, and reads the
 * files the sandbox writes: the .litematic layout (Version 7, Metadata, one region), the region naming
 * the stone that was put there, and the whole export covering more than the changes export.
 */
final class ExportTest implements Stage {
    private static final int WAIT_TICKS = 400;
    private static final long TIMEOUT_MILLIS = 180_000L;
    private static final int STONE_ABOVE = 3;

    private enum Part {
        ENTER,
        CHANGE,
        EXPORT_CHANGES,
        EXPORT_ALL,
        LEAVING
    }

    private Part part = Part.ENTER;
    private int ticks;
    private BlockPos changeAt;
    private List<Path> filesBefore = List.of();
    private Path changesFile;
    private Path wholeFile;
    private long changesSize;

    @Override
    public String name() {
        return "export/" + part;
    }

    @Override
    public long timeoutMillis() {
        return TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case ENTER -> {
                if (ticks == 1) {
                    run.check("sandbox-asked-for", SandboxManager.enter(), "SandboxManager.enter() said no");
                }
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    changeAt = mc.player.blockPosition().above(STONE_ABOVE);
                    filesBefore = litematicFiles();
                    run.note("before exporting there are " + filesBefore.size() + " .litematic file(s)");
                    go(Part.CHANGE);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-entered", false, "the sandbox did not take charge: current=" + open
                            + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case CHANGE -> {
                if (ticks == 1) {
                    mc.player.connection.sendCommand("setblock " + changeAt.getX() + " " + changeAt.getY() + " "
                            + changeAt.getZ() + " minecraft:stone");
                } else if (mc.level.getBlockState(changeAt).is(Blocks.STONE)) {
                    run.check("sandbox-change-is-made", true, "stone put at " + changeAt.toShortString()
                            + " through a command to the sandbox");
                    go(Part.EXPORT_CHANGES);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-change-is-made", false, "a stone was asked for at " + changeAt.toShortString()
                            + "; after " + ticks + " ticks there is " + mc.level.getBlockState(changeAt));
                }
            }
            case EXPORT_CHANGES -> {
                if (ticks == 1) {
                    mc.player.connection.sendUnattendedCommand("oleland export changes", null);
                } else {
                    Path fresh = freshExport("changes");
                    CompoundTag root = fresh == null ? null : readOrNull(fresh);
                    if (root != null) {
                        changesFile = fresh;
                        checkExport(run, fresh, root, "changes", true);
                        changesSize = volumeOf(root);
                        go(Part.EXPORT_ALL);
                    } else if (ticks > WAIT_TICKS) {
                        run.check("export-changes-file", false, fresh == null
                                ? "no new oleland-changes-*.litematic appeared in schematics after " + ticks
                                        + " ticks; there are " + litematicFiles().size() + " file(s)"
                                : fresh.getFileName() + " could not be read as NBT after " + ticks + " ticks");
                    }
                }
            }
            case EXPORT_ALL -> {
                if (ticks == 1) {
                    mc.player.connection.sendUnattendedCommand("oleland export all", null);
                } else {
                    Path fresh = freshExport("whole");
                    CompoundTag root = fresh == null ? null : readOrNull(fresh);
                    if (root != null) {
                        wholeFile = fresh;
                        checkExport(run, fresh, root, "whole", false);
                        long whole = volumeOf(root);
                        long changes = changesSize;
                        run.check("whole-covers-more-than-changes", whole > changes, "the whole export covers " + whole
                                + " blocks and the changes export " + changes + "; files: " + wholeFile.getFileName()
                                + " and " + changesFile.getFileName());
                        SandboxManager.requestReturn();
                        go(Part.LEAVING);
                    } else if (ticks > WAIT_TICKS) {
                        run.check("export-whole-file", false, fresh == null
                                ? "no new oleland-whole-*.litematic appeared in schematics after " + ticks
                                        + " ticks; there are " + litematicFiles().size() + " file(s)"
                                : fresh.getFileName() + " could not be read as NBT after " + ticks + " ticks");
                    }
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    run.check("export-survives-the-sandbox", Files.isRegularFile(changesFile) && Files.isRegularFile(wholeFile),
                            "the exported files are still in schematics after leaving the sandbox: "
                                    + changesFile.getFileName() + ", " + wholeFile.getFileName());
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

    private static List<Path> litematicFiles() {
        Path dir = FabricLoader.getInstance().getGameDir().resolve("schematics");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".litematic")).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** A file of the given kind that was not in schematics when the export was asked for, or null. */
    private Path freshExport(String kind) {
        String prefix = "oleland-" + kind + "-";
        for (Path file : litematicFiles()) {
            if (file.getFileName().toString().startsWith(prefix) && !filesBefore.contains(file)) {
                return file;
            }
        }
        return null;
    }

    /** The file read as NBT, or null while the sandbox is still writing it (or it never appears). */
    private static CompoundTag readOrNull(Path file) {
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        } catch (IOException | ReportedNbtException e) {
            // Vanilla reports a file it cannot read (half written, as it may be while a write is on
            // the way) as a ReportedNbtException, not as the IOException it declares.
            return null;
        }
    }

    private void checkExport(SelfTestRun run, Path file, CompoundTag root, String kind, boolean hasTheStone) {
        int version = root.getIntOr("Version", -1);
        boolean layout = root.contains("Metadata") && root.contains("Regions") && root.contains("MinecraftDataVersion");
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            size = -1;
        }
        run.check("export-" + kind + "-file", layout && version == 7 && size > 0, file.getFileName() + ": "
                + size + " bytes, Version " + version + ", Metadata " + root.contains("Metadata") + ", Regions "
                + root.contains("Regions") + ", MinecraftDataVersion " + root.contains("MinecraftDataVersion"));

        CompoundTag regions = root.getCompoundOrEmpty("Regions");
        CompoundTag region = regions.getCompoundOrEmpty("Oleland");
        run.check("export-" + kind + "-one-region", regions.keySet().size() == 1 && !region.isEmpty(),
                "regions in " + file.getFileName() + ": " + regions.keySet());

        ListTag palette = region.getListOrEmpty("BlockStatePalette");
        List<String> names = new ArrayList<>();
        boolean stone = false;
        for (int i = 0; i < palette.size(); i++) {
            String name = palette.getCompoundOrEmpty(i).getStringOr("Name", "");
            names.add(name);
            if (name.equals("minecraft:stone")) {
                stone = true;
            }
        }
        if (hasTheStone) {
            run.check("export-" + kind + "-names-the-stone", stone, "the palette of " + file.getFileName()
                    + " has " + palette.size() + " state(s): " + (names.size() <= 12 ? names : names.subList(0, 12) + " ..."));
        } else {
            run.check("export-" + kind + "-has-a-palette", palette.size() > 0, "the palette of "
                    + file.getFileName() + " has " + palette.size() + " state(s)");
        }

        CompoundTag metadata = root.getCompoundOrEmpty("Metadata");
        int totalBlocks = metadata.getIntOr("TotalBlocks", -1);
        long blocks = region.getLongArray("BlockStates").map(words -> (long) words.length).orElse(-1L);
        run.check("export-" + kind + "-has-blocks", totalBlocks > 0 && blocks > 0,
                "Metadata.TotalBlocks " + totalBlocks + ", BlockStates " + blocks + " long(s)");
    }

    private static long volumeOf(CompoundTag root) {
        CompoundTag size = root.getCompoundOrEmpty("Regions").getCompoundOrEmpty("Oleland").getCompoundOrEmpty("Size");
        return (long) size.getIntOr("x", 0) * size.getIntOr("y", 0) * size.getIntOr("z", 0);
    }
}
