package io.github.kelemiao.oleland.snapshot;

import com.mojang.serialization.Lifecycle;
import com.sun.management.ThreadMXBean;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import java.lang.management.ManagementFactory;
import java.util.*;

/** Real native class tests and an actual-client packet/source proof. */
public final class NativeSnapshotProof {
    private static int checks;
    private static void expect(boolean ok,String what){checks++;if(!ok)throw new AssertionError(what);}
    private static void refuses(Runnable work,String why) {
        try{work.run();throw new AssertionError("accepted "+why);}
        catch(IllegalArgumentException|IllegalStateException expected){checks++;}
    }
    private static final ResourceKey<Biome> PROBE=ResourceKey.create(Registries.BIOME,Identifier.fromNamespaceAndPath("oleland","snapshot_probe"));
    private static Registry<Biome> registry(HolderGetter<Biome> actual,boolean reverse,boolean missing) {
        var out=new MappedRegistry<Biome>(Registries.BIOME,Lifecycle.stable());
        if(reverse&&!missing)Registry.register(out,PROBE,actual.getOrThrow(Biomes.DESERT).value());
        Registry.register(out,Biomes.PLAINS,actual.getOrThrow(Biomes.PLAINS).value());
        if(!reverse&&!missing)Registry.register(out,PROBE,actual.getOrThrow(Biomes.DESERT).value());
        return out.freeze();
    }
    private static PalettedContainerFactory factory(Registry<Biome> biomes){
        return PalettedContainerFactory.create(new RegistryAccess.ImmutableRegistryAccess(List.of(biomes)));
    }
    private static LevelChunkSection mixed(PalettedContainerFactory f,Registry<Biome> r) {
        var blocks=f.createForBlockStates();blocks.set(1,2,3,Blocks.COPPER_BLOCK.defaultBlockState());
        blocks.set(15,15,15,Blocks.BARREL.defaultBlockState());
        var biomes=f.createForBiomes();biomes.set(1,2,3,r.getOrThrow(PROBE));biomes.set(2,3,1,r.getOrThrow(PROBE));
        return new LevelChunkSection(blocks,biomes);
    }
    public static void sectionProof(HolderGetter<Biome> original) {
        var a=registry(original,false,false);var b=registry(original,true,false);var absent=registry(original,false,true);
        var source=mixed(factory(a),a);var owned=NativeSnapshotSection.capture(source);
        expect(a.getId(a.getOrThrow(PROBE).value())!=b.getId(b.getOrThrow(PROBE).value()),"actual native numeric registry IDs differ");
        source.setBlockState(1,2,3,Blocks.DIRT.defaultBlockState());
        expect(owned.getBlockState(1,2,3).is(Blocks.COPPER_BLOCK),"original native section mutation isolated");
        var reconstructed=owned.materialize(b,factory(b));var holder=reconstructed.getNoiseBiome(1,2,3);
        expect(holder==b.getOrThrow(PROBE)&&holder!=a.getOrThrow(PROBE),"exact key mapped across distinct target holder");
        expect(reconstructed.getNoiseBiome(1,1,1)==b.getOrThrow(Biomes.PLAINS),"other biome cell preserved");
        expect(reconstructed.getBlockState(15,15,15).is(Blocks.BARREL),"native section boundary preserved");
        reconstructed.setBlockState(1,2,3,Blocks.AIR.defaultBlockState());
        expect(owned.getBlockState(1,2,3).is(Blocks.COPPER_BLOCK),"native host mutation isolated");
        refuses(()->owned.materialize(absent,factory(absent)),"unknown biome defaulting to plains");
        var changed=owned.changed(Map.of((2<<8)|(3<<4)|1,Blocks.GOLD_BLOCK.defaultBlockState()));
        expect(changed.getBlockState(1,2,3).is(Blocks.GOLD_BLOCK)&&owned.getBlockState(1,2,3).is(Blocks.COPPER_BLOCK),"immutable section replacement");
        var tag=new CompoundTag();tag.putInt("count",12);var pos=new BlockPos.MutableBlockPos(1,2,3);
        var saved=new WorldSnapshot.BlockEntityData(pos,tag);pos.set(4,5,6);tag.putInt("count",91);saved.tag().putInt("count",33);
        expect(saved.pos().equals(new BlockPos(1,2,3))&&saved.tag().getIntOr("count",-1)==12,"immutable NBT coordinate and object");
    }
    /** Exercise the local cache's uncommon cases with real native registries and palettes.
     * Names/ids are portable, Holder instances and numeric ids are not. */
    private static void paletteProof(HolderLookup<Biome> lookup){
        var entries=new ArrayList<Holder.Reference<Biome>>();
        entries.add(lookup.getOrThrow(Biomes.PLAINS));
        lookup.listElements().filter(h->!h.key().equals(Biomes.PLAINS))
                .sorted(Comparator.comparing(h->h.key().identifier().toString()))
                .limit(63).forEach(entries::add);
        expect(entries.size()==64,"64 distinct actual vanilla biome values");
        var a=fullRegistry(entries,false,false);var b=fullRegistry(entries,true,false);
        var absent=fullRegistry(entries,true,true);
        var sourceFactory=factory(a);var targetFactory=factory(b);
        List<ResourceKey<Biome>> keys=entries.stream().map(Holder.Reference::key).toList();
        expect(a.getId(a.getOrThrow(keys.getFirst()).value())!=b.getId(b.getOrThrow(keys.getFirst()).value()),
                "real numeric ID permutation");
        for(int count:new int[]{1,2,3,4,8,9,16,32,64})for(int layout=0;layout<3;layout++){
            var section=layoutSection(sourceFactory,a,keys,count,layout);
            var before=new ArrayList<ResourceKey<Biome>>(64);
            for(int i=0;i<64;i++)before.add(keyAt(section,i));
            var image=NativeSnapshotSection.capture(section);
            expect(image.biomeKeys().equals(new ArrayList<>(new LinkedHashSet<>(before))),
                    "exact first-encounter palette order "+count+"/"+layout);
            var result=image.materialize(b,targetFactory);
            for(int i=0;i<64;i++){
                var expected=before.get(i);
                expect(image.biomeKey(i&3,i>>>4,(i>>>2)&3).equals(expected)
                                &&result.getNoiseBiome(i&3,i>>>4,(i>>>2)&3)==b.getOrThrow(expected),
                        "exact native cell "+count+"/"+layout+"/"+i);
            }
            // Mutating either native palette after capture cannot modify the retained key/cell data.
            var replacement=before.get(0).equals(keys.getLast())?keys.getFirst():keys.getLast();
            ((PalettedContainer<Holder<Biome>>)section.getBiomes()).set(0,0,0,a.getOrThrow(replacement));
            ((PalettedContainer<Holder<Biome>>)result.getBiomes()).set(0,0,0,b.getOrThrow(replacement));
            expect(image.biomeKey(0,0,0).equals(before.get(0)),"isolated source and host biome mutation");
            if(count==64)refuses(()->image.materialize(absent,factory(absent)),"64-key palette missing rare final key");
        }

        var small=registry(lookup,false,false);var other=registry(lookup,true,false);
        var alienKey=ResourceKey.create(Registries.BIOME,Identifier.fromNamespaceAndPath("oleland","snapshot_same_value_other_key"));
        var third=new MappedRegistry<Biome>(Registries.BIOME,Lifecycle.stable());
        Registry.register(third,Biomes.PLAINS,lookup.getOrThrow(Biomes.PLAINS).value());
        Registry.register(third,alienKey,lookup.getOrThrow(Biomes.DESERT).value());third.freeze();
        var smallFactory=factory(small);
        var plain=small.getOrThrow(Biomes.PLAINS);var otherPlain=other.getOrThrow(Biomes.PLAINS);
        var probe=small.getOrThrow(PROBE);var otherProbe=other.getOrThrow(PROBE);
        var alias=third.getOrThrow(alienKey);
        expect(plain!=otherPlain&&probe!=otherProbe&&alias.value()==probe.value(),
                "distinct Holder objects for same key and same value for distinct key");
        var aliases=smallFactory.createForBiomes();
        aliases.set(1,0,0,otherPlain);
        var one=NativeSnapshotSection.capture(new LevelChunkSection(smallFactory.createForBlockStates(),aliases));
        expect(one.biomeKeys().equals(List.of(Biomes.PLAINS))&&one.biomeKey(1,0,0).equals(Biomes.PLAINS),
                "second actual Holder aliases first exact key");
        aliases.set(2,0,0,probe);aliases.set(3,0,0,otherProbe);
        aliases.set(0,0,1,alias);
        var values=NativeSnapshotSection.capture(new LevelChunkSection(smallFactory.createForBlockStates(),aliases));
        expect(values.biomeKeys().equals(List.of(Biomes.PLAINS,PROBE,alienKey))
                        &&values.biomeKey(1,0,0).equals(Biomes.PLAINS)
                        &&values.biomeKey(3,0,0).equals(PROBE)
                        &&values.biomeKey(0,0,1).equals(alienKey),
                "third/fourth Holder alias, same biome value under distinct source key not collapsed");
        refuses(()->values.materialize(small,smallFactory),"same value cannot substitute a missing distinct key");
        // A real direct/native holder has a biome value but no portable source key.
        var direct=Holder.direct(probe.value());
        refuses(()->NativeSnapshotSection.capture(new LevelChunkSection(smallFactory.createForBlockStates(),
                new PalettedContainer<>(direct,smallFactory.biomeStrategy()))),"single-value unregistered native holder");
        for(int placement:new int[]{0,1,3}){
            var unknown=smallFactory.createForBiomes();
            if(placement==3){unknown.set(1,0,0,probe);unknown.set(2,0,0,otherPlain);}
            unknown.set(placement,0,0,direct);
            refuses(()->NativeSnapshotSection.capture(new LevelChunkSection(smallFactory.createForBlockStates(),unknown)),
                    "unregistered direct holder at encounter "+placement);
        }
    }
    private static Registry<Biome> fullRegistry(List<Holder.Reference<Biome>> entries,boolean reverse,boolean missing) {
        var out=new MappedRegistry<Biome>(Registries.BIOME,Lifecycle.stable());
        for(int i=0;i<entries.size();i++){
            int index=reverse?entries.size()-1-i:i;
            if(missing&&index==entries.size()-1)continue;
            var original=entries.get(index);
            Registry.register(out,original.key(),original.value());
        }
        return out.freeze();
    }
    private static LevelChunkSection layoutSection(PalettedContainerFactory factory,Registry<Biome> registry,
                                                    List<ResourceKey<Biome>> keys,int count,int layout){
        var blocks=factory.createForBlockStates();
        blocks.set(1,2,3,Blocks.COPPER_BLOCK.defaultBlockState());
        blocks.set(15,15,15,Blocks.BARREL.defaultBlockState());
        var biomes=factory.createForBiomes();
        for(int i=0;i<64;i++){
            int index=switch(layout){case 0->i%count;case 1->i*count/64;default->((i*29+5)&63)%count;};
            biomes.set(i&3,i>>>4,(i>>>2)&3,registry.getOrThrow(keys.get(index)));
        }
        return new LevelChunkSection(blocks,biomes);
    }
    private static ResourceKey<Biome> keyAt(LevelChunkSection section,int i){
        return section.getNoiseBiome(i&3,i>>>4,(i>>>2)&3).unwrapKey().orElseThrow();
    }
    public static int live(ClientLevel source,ChunkPos at) {
        int before=checks;
        var biomeLookup=source.registryAccess().lookupOrThrow(Registries.BIOME);
        sectionProof(biomeLookup);paletteProof(biomeLookup);
        var raw=source.getChunkSource().getChunk(at.x,at.z,ChunkStatus.FULL,false);
        expect(raw!=null&&!raw.isEmpty(),"actual source column loaded");
        var packet=new ClientboundLevelChunkWithLightPacket(raw,source.getChunkSource().getLightEngine(),null,null);
        var s1=WorldSnapshot.capture(source,at,0);var s2=WorldSnapshot.capture(source,at,0);
        expect(s1.content()==WorldSnapshot.Content.SOURCE_CACHE&&!s1.hasChunk(at.x+1,at.z),"explicit absent source terrain");
        var captured=s1.readFromPacket(packet,source);
        expect(captured!=null&&captured.sectionCount()==source.getSectionsCount(),"actual entire chunk packet decoded");
        refuses(()->s2.putNewChunk(at.x,at.z,captured),"packet from distinct capture generation of same world");
        refuses(()->s1.putNewChunk(at.x+1,at.z,captured),"another column");
        expect(!s1.putNewChunk(at.x,at.z,captured),"complete original column not overwritten");
        expect(s1.chunkCount()==1&&s1.addedChunkCount()==0,"no foreign publication");
        var factory=PalettedContainerFactory.create(source.registryAccess());
        var sections=new LevelChunkSection[source.getSectionsCount()];
        for(int i=0;i<sections.length;i++)sections[i]=new LevelChunkSection(factory);
        var chestPos=new BlockPos(at.getMinBlockX()+1,source.getMinY()+1,at.getMinBlockZ()+1);
        sections[0].setBlockState(1,1,1,Blocks.CHEST.defaultBlockState());
        var tag=new CompoundTag();tag.putString("id","minecraft:chest");tag.putString("proof","original");
        var column=new WorldSnapshot.Chunk(sections,List.of(new WorldSnapshot.BlockEntityData(chestPos,tag)));
        var projection=WorldSnapshot.of(source,source.getMinSectionY(),Map.of(at.toLong(),column));
        expect(projection.content()==WorldSnapshot.Content.SCHEMATIC_PROJECTION,"projection provenance distinct");
        var prior=projection.chunk(at.x,at.z);
        projection.setBlockStates(List.of(chestPos,chestPos),List.of(Blocks.STONE.defaultBlockState(),Blocks.CHEST.defaultBlockState()));
        expect(prior.blockEntities().size()==1&&projection.blockEntityTag(at.x,at.z,chestPos)==null,"destruction cannot resurrect stale NBT");
        expect(projection.putBlockEntity(at.x,at.z,chestPos,tag),"valid native block entity data");
        projection.setBlockStates(List.of(chestPos),List.of(Blocks.BARREL.defaultBlockState()));
        expect(!projection.putBlockEntity(at.x,at.z,chestPos,tag)&&projection.blockEntityTag(at.x,at.z,chestPos)==null,"late chest data cannot fill barrel");
        expect(sections[0].getBlockState(1,1,1).is(Blocks.CHEST),"snapshot edit did not mutate source section");
        return checks-before;
    }
    private static volatile Object measured;
    private record Measurement(long nanos,long bytes){}
    private static Measurement bench(boolean current,LevelChunkSection[] workload,ThreadMXBean mx) {
        long tid=Thread.currentThread().threadId(), before=mx.getThreadAllocatedBytes(tid), start=System.nanoTime();
        Object[] columns=new Object[441];
        for(int n=0;n<columns.length;n++) {
            if(current)columns[n]=new WorldSnapshot.Chunk(workload,List.of());
            else{
                var original=new LevelChunkSection[workload.length];
                for(int i=0;i<original.length;i++)original[i]=workload[i].copy(); // retired actual capture
                columns[n]=original;
            }
        }
        long elapsed=System.nanoTime()-start,mem=mx.getThreadAllocatedBytes(tid)-before;
        measured=columns;return new Measurement(elapsed,mem);
    }
    public static void main(String[] args) {
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
        var lookup=net.minecraft.data.registries.VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME);
        sectionProof(lookup);paletteProof(lookup);
        if(args.length>0&&args[0].equals("verify-only")){
            System.out.println("Native palette correctness: "+checks+" checks PASS");return;
        }
        var a=registry(lookup,false,false);var f=factory(a);
        var mx=(ThreadMXBean)ManagementFactory.getThreadMXBean();mx.setThreadAllocatedMemoryEnabled(true);
        for(int mixedCount:new int[]{2,24}){
            var workload=new LevelChunkSection[24];
            for(int i=0;i<24;i++)workload[i]=(i<mixedCount)?mixed(f,a):new LevelChunkSection(f);
            compare(workload,mx,mixedCount+" mixed sections/column");
        }
        var entries=new ArrayList<Holder.Reference<Biome>>();
        entries.add(lookup.getOrThrow(Biomes.PLAINS));
        lookup.listElements().filter(h->!h.key().equals(Biomes.PLAINS))
                .sorted(Comparator.comparing(h->h.key().identifier().toString())).limit(63).forEach(entries::add);
        var many=fullRegistry(entries,false,false);
        var manyFactory=factory(many);var keys=entries.stream().map(Holder.Reference::key).toList();
        var heterogeneous=new LevelChunkSection[24];
        int[] counts={2,3,4,8,9,16,32,64};
        for(int i=0;i<24;i++)heterogeneous[i]=layoutSection(manyFactory,many,keys,counts[i%counts.length],i/8);
        compare(heterogeneous,mx,"heterogeneous 2/3/4/8/9/16/32/64-key native sections");
    }
    private static void compare(LevelChunkSection[] workload,ThreadMXBean mx,String layout) {
        for(int warm=0;warm<3;warm++){bench(false,workload,mx);bench(true,workload,mx);}
        long[] baseline=new long[9],candidate=new long[9],baseBytes=new long[9],currentBytes=new long[9];
        for(int trial=0;trial<9;trial++){
            Measurement oldValue,newValue;
            if((trial&1)==0){oldValue=bench(false,workload,mx);newValue=bench(true,workload,mx);}
            else{newValue=bench(true,workload,mx);oldValue=bench(false,workload,mx);}
            baseline[trial]=oldValue.nanos;candidate[trial]=newValue.nanos;baseBytes[trial]=oldValue.bytes;currentBytes[trial]=newValue.bytes;
        }
        for(var values:List.of(baseline,candidate,baseBytes,currentBytes))Arrays.sort(values);
        System.out.printf(Locale.ROOT,"Native snapshot: %d checks PASS; 441x24 real native sections with %s; warmed median old %.3fms %dB; new %.3fms %dB; allocation ratio %.3f%n",checks,layout,baseline[4]/1e6,baseBytes[4],candidate[4]/1e6,currentBytes[4],(double)currentBytes[4]/baseBytes[4]);
    }
}