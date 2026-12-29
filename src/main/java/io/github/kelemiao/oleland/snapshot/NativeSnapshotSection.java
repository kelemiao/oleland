package io.github.kelemiao.oleland.snapshot;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import java.util.*;
import java.util.function.Predicate;

/**
 * A source-section value, not a live level or a mutable native section. A private copy of the
 * vanilla block-state palette preserves the real global block states without an intermediary
 * registry or per-block array. Biomes instead carry portable native registry keys and compact
 * cell indexes. No Holder from the original client's BIOME registry survives this capture.
 */
public final class NativeSnapshotSection {
    private final PalettedContainer<BlockState> blocks;
    private final List<ResourceKey<Biome>> palette;
    /** null for one biome; otherwise 64 cells, not a 4096-block array. */
    private final byte[] cells;
    private final boolean empty;
    private NativeSnapshotSection(PalettedContainer<BlockState> ownedBlocks,List<ResourceKey<Biome>> palette,byte[] cells,boolean empty) {
        this.blocks=ownedBlocks;this.palette=palette;this.cells=cells;this.empty=empty;
    }
    static NativeSnapshotSection capture(LevelChunkSection source) {
        // Single-palette native sections are common, including every empty region. No 64-cell
        // traversal or temporary index map is needed in that case.
        if(source.getBiomes().bitsPerEntry()==0)
            return new NativeSnapshotSection(source.getStates().copy(),List.of(biomeKey(source,0,0,0)),null,source.hasOnlyAir());
        Map<ResourceKey<Biome>,Integer> ids=new LinkedHashMap<>();
        byte[] choices=new byte[64];
        for(int y=0;y<4;y++)for(int z=0;z<4;z++)for(int x=0;x<4;x++) {
            var key=biomeKey(source,x,y,z);
            int index=ids.computeIfAbsent(key,unused->ids.size());
            choices[(y<<4)|(z<<2)|x]=(byte)index;
        }
        return new NativeSnapshotSection(source.getStates().copy(),List.copyOf(ids.keySet()),ids.size()==1?null:choices,source.hasOnlyAir());
    }
    private static ResourceKey<Biome> biomeKey(LevelChunkSection source,int x,int y,int z) {
        return source.getNoiseBiome(x,y,z).unwrapKey().orElseThrow(()->new IllegalStateException("Native snapshot cannot infer an unregistered source biome"));
    }
    public BlockState getBlockState(int x,int y,int z){return blocks.get(x,y,z);}
    public boolean hasOnlyAir(){return empty;}
    public boolean maybeHas(Predicate<BlockState> predicate){return blocks.maybeHas(predicate);}
    public List<ResourceKey<Biome>> biomeKeys(){return palette;}
    public ResourceKey<Biome> biomeKey(int x,int y,int z){
        Objects.checkIndex(x,4);Objects.checkIndex(y,4);Objects.checkIndex(z,4);
        return palette.get(cells==null?0:cells[(y<<4)|(z<<2)|x]&255);
    }
    /** Transaction-private working palette. Never return the captured storage itself. */
    PalettedContainer<BlockState> copyBlocks(){return blocks.copy();}
    NativeSnapshotSection changed(Map<Integer,BlockState> updates) {
        var next=copyBlocks();updates.forEach((at,state)->next.set(at&15,(at>>>8)&15,(at>>>4)&15,state));
        int[] filled={0};next.count((state,count)->{if(!state.isAir() || !state.getFluidState().isEmpty())filled[0]+=count;});
        return new NativeSnapshotSection(next,palette,cells,filled[0]==0);
    }
    static Holder<Biome> exactBiome(HolderGetter<Biome> target,ResourceKey<Biome> source) {
        return target.get(source).<Holder<Biome>>map(value->value)
                .orElseThrow(()->new IllegalStateException("Native snapshot target has no biome "+source.identifier()));
    }
    public LevelChunkSection materialize(HolderGetter<Biome> target,PalettedContainerFactory factory) {
        var resolved=new ArrayList<Holder<Biome>>(palette.size());
        for(var key:palette)resolved.add(exactBiome(target,key));
        var local=new PalettedContainer<>(resolved.getFirst(),factory.biomeStrategy());
        if(cells!=null)for(int y=0;y<4;y++)for(int z=0;z<4;z++)for(int x=0;x<4;x++)
            local.set(x,y,z,resolved.get(cells[(y<<4)|(z<<2)|x]&255));
        // Construct the actual native section, including all native and mod counters.
        return new LevelChunkSection(blocks.copy(),local);
    }
}