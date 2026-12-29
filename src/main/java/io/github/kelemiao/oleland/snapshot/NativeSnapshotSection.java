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
        var first=source.getNoiseBiome(0,0,0);
        var firstKey=biomeKey(first);
        // Single-palette native sections are common, including every empty region.
        if(source.getBiomes().bitsPerEntry()==0)
            return new NativeSnapshotSection(source.getStates().copy(),List.of(firstKey),null,source.hasOnlyAir());

        // Mixed sections usually contain only a few native biome holders. Probe the
        // actual identities first: unwrap once per encountered holder, never once per
        // cell, and defer the local lookup allocation until a THIRD distinct holder.
        // Aliases with the same key still share one index, regardless of Holder identity.
        Holder<Biome> second=null;
        ResourceKey<Biome> secondKey=null;
        int secondIndex=0;
        MoreBiomes more=null;
        byte[] choices=new byte[64];
        for(int cell=1;cell<64;cell++){
            var holder=source.getNoiseBiome(cell&3,cell>>>4,(cell>>>2)&3);
            int index;
            if(holder==first)index=0;
            else if(second!=null&&holder==second)index=secondIndex;
            else if(second==null){
                second=holder;
                secondKey=biomeKey(holder);
                secondIndex=firstKey.equals(secondKey)?0:1;
                index=secondIndex;
            }else{
                if(more==null)more=new MoreBiomes(first,firstKey,second,secondKey,secondIndex);
                index=more.index(holder);
            }
            choices[cell]=(byte)index;
        }
        List<ResourceKey<Biome>> keys=more!=null?List.copyOf(more.keys)
                :secondIndex==0?List.of(firstKey):List.of(firstKey,secondKey);
        return new NativeSnapshotSection(source.getStates().copy(),keys,keys.size()==1?null:choices,source.hasOnlyAir());
    }

    private static ResourceKey<Biome> biomeKey(Holder<Biome> holder) {
        if(holder==null)throw new IllegalStateException("Native snapshot cannot infer an absent source biome");
        return holder.unwrapKey().orElseThrow(()->new IllegalStateException("Native snapshot cannot infer an unregistered source biome"));
    }

    /** Transaction-local fallback for a native section with >2 distinct holders.
     * At most 64 cells can populate these tables. The value stores only the original
     * registry keys and byte cell indexes, never the temporary Holder cache. */
    private static final class MoreBiomes {
        final ArrayList<ResourceKey<Biome>> keys=new ArrayList<>(4);
        final IdentityHashMap<Holder<Biome>,Byte> indexes=new IdentityHashMap<>(4);
        MoreBiomes(Holder<Biome> first,ResourceKey<Biome> firstKey,Holder<Biome> second,
                   ResourceKey<Biome> secondKey,int secondIndex){
            keys.add(firstKey);
            if(secondIndex!=0)keys.add(secondKey);
            indexes.put(first,(byte)0);indexes.put(second,(byte)secondIndex);
        }
        int index(Holder<Biome> holder){
            Byte prior=indexes.get(holder);
            if(prior!=null)return prior&255;
            var key=biomeKey(holder);
            int index=keys.indexOf(key);
            if(index<0){index=keys.size();keys.add(key);}
            indexes.put(holder,(byte)index);
            return index;
        }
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