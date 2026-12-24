package io.github.kelemiao.oleland.snapshot;

import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;

/** Both sandbox stems use empty structure sets. There are no starts to search for in neighbours. */
public class SandboxFlatGenerator extends FlatLevelSource {
    public SandboxFlatGenerator(FlatLevelGeneratorSettings settings) {
        super(settings);
    }

    @Override
    public void createReferences(WorldGenLevel level, StructureManager structures, ChunkAccess chunk) {
    }
}
