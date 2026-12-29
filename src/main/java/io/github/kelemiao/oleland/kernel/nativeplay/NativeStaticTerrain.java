package io.github.kelemiao.oleland.kernel.nativeplay;

import io.github.kelemiao.oleland.kernel.execution.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Container;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;

/** Same-version native static terrain only. Possible active work is refused, not
 * deleted to make an animation resemble a completed transfer. No player/entity
 * NBT, seed, context, arbitrary global phase, or original save is written. */
public final class NativeStaticTerrain {
    private static final String EVENTS="oleland:pending_block_events",ENTITIES="oleland:active_entities";
    private static final Set<String> BLOCKS=Set.of(
            "air","cave_air","void_air","bedrock","dirt","coarse_dirt","rooted_dirt","grass_block",
            "podzol","mycelium","stone","cobblestone","mossy_cobblestone","smooth_stone","deepslate",
            "cobbled_deepslate","diorite","andesite","granite","tuff","calcite","blackstone",
            "netherrack","end_stone","obsidian","crying_obsidian","clay","bricks","bookshelf",
            "glass","tinted_glass","chest","barrel","redstone_block","gold_block","iron_block",
            "diamond_block","emerald_block","coal_block","lapis_block","copper_block","netherite_block",
            "quartz_block","amethyst_block","raw_iron_block","raw_gold_block","raw_copper_block",
            "terracotta","moss_block");
    private static final List<String> SUFFIX=List.of("_ore","_planks","_log","_wood","_wool","_concrete",
            "_terracotta","_stained_glass","_bricks","_tiles");
    private NativeStaticTerrain(){}
    private static void require(boolean ok,String detail)throws IOException{if(!ok)throw new IOException(detail);}
    private static boolean supported(String id){
        if(!StaticTerrainDigest.vanilla(id))return false;
        var name=id.substring("minecraft:".length());
        return BLOCKS.contains(name)||SUFFIX.stream().anyMatch(name::endsWith)
                ||name.equals("polished_diorite")||name.equals("polished_andesite")||name.equals("polished_granite")
                ||name.equals("polished_deepslate")||name.equals("polished_blackstone")||name.equals("polished_tuff");
    }

    private static void emptyPhase(CompoundTag tag,String key)throws IOException{
        require(tag.get(key) instanceof CompoundTag,"Missing actual phase evidence "+key);
        var data=tag.getCompoundOrEmpty(key);
        try{
            require(data.keySet().equals(Set.of("epoch","count","entries"))
                    &&UUID.fromString(data.getStringOr("epoch",""))!=null
                    &&data.getIntOr("count",-1)==0&&data.get("entries") instanceof ListTag list&&list.isEmpty(),
                    "Active or incomplete phase "+key);
        }catch(IllegalArgumentException bad){throw new IOException("Invalid phase evidence "+key,bad);}
    }

    private static <T extends Comparable<T>> String value(BlockState state,Property<T> property){return property.getName(state.getValue(property));}
    private static String stateKey(BlockState state)throws IOException{
        var id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        require(supported(id)&&state.getFluidState().isEmpty(),"Nonportable block "+id);
        var props=new TreeMap<String,String>();
        for(var property:state.getProperties())props.put(property.getName(),value(state,property));
        if(id.equals("minecraft:chest"))require("single".equals(props.get("type")),"Double chest is unsupported");
        if(id.equals("minecraft:barrel"))require("false".equals(props.get("open")),"Open barrel is unsupported");
        return props.isEmpty()?id:id+"["+String.join(",",props.entrySet().stream().map(e->e.getKey()+"="+e.getValue()).toList())+"]";
    }

    private record Validated(ChunkSnapshot source,CompoundTag nativeTag,StaticTerrainPlan.ChunkProof proof){}

    private static Validated validate(ChunkSnapshot snapshot,RegistryAccess access,StaticTerrainPlan.Landing landing)throws IOException{
        var in=new DataInputStream(new ByteArrayInputStream(snapshot.nbt()));
        var source=NbtIo.read(in,NbtAccounter.create(16L<<20));
        require(in.read()==-1&&source.getIntOr("DataVersion",-1)==SharedConstants.getCurrentVersion().dataVersion().version()
                &&source.getInt("xPos").orElseThrow()==snapshot.x()&&source.getInt("zPos").orElseThrow()==snapshot.z()
                &&source.getLong("LastUpdate").orElseThrow()==snapshot.gameTime(),"Wrong native chunk/version");
        emptyPhase(source,EVENTS);emptyPhase(source,ENTITIES);
        require(source.get("block_ticks") instanceof ListTag b&&b.isEmpty()&&source.get("fluid_ticks") instanceof ListTag f&&f.isEmpty(),
                "Pending scheduled ticks are not portable");
        var dimension=access.lookupOrThrow(Registries.DIMENSION_TYPE).getValueOrThrow(BuiltinDimensionTypes.OVERWORLD);
        require(dimension.minY()==StaticTerrainDigest.MIN_Y&&dimension.height()==StaticTerrainDigest.MAX_Y-StaticTerrainDigest.MIN_Y,
                "Nonstandard source overworld height");
        var height=LevelHeightAccessor.create(dimension.minY(),dimension.height());
        require(source.getInt("yPos").orElseThrow()==height.getMinSectionY(),"Wrong section height");
        var factory=PalettedContainerFactory.create(access);var biomes=access.lookupOrThrow(Registries.BIOME);
        var seenSections=new HashSet<Integer>();
        for(var value:source.getList("sections").orElseThrow()){
            require(value instanceof CompoundTag,"Invalid section");
            var section=(CompoundTag)value;int y=section.getByte("Y").orElseThrow();
            require(seenSections.add(y)&&y>=height.getMinSectionY()-1&&y<=height.getMaxSectionY()+1,"Invalid section coordinate");
            if(y<height.getMinSectionY()||y>height.getMaxSectionY()){
                require(!section.contains("block_states")&&!section.contains("biomes"),"Invalid extra section");continue;
            }
            var states=section.getCompound("block_states").orElseThrow();
            for(var entry:states.getList("palette").orElseThrow()){
                require(entry instanceof CompoundTag,"Invalid block palette");var tag=(CompoundTag)entry;
                var key=tag.getString("Name").orElseThrow();
                require(supported(key),"Nonportable block "+key);
                var id=Identifier.parse(key);require(BuiltInRegistries.BLOCK.containsKey(id),"Unknown block");
                var block=BuiltInRegistries.BLOCK.getValue(id);var props=tag.getCompoundOrEmpty("Properties");
                require(block.getStateDefinition().getProperties().size()==props.size(),"Incomplete block properties");
                for(var prop:block.getStateDefinition().getProperties())
                    require(prop.getValue(props.getString(prop.getName()).orElseThrow()).isPresent(),"Invalid block property");
            }
            var palette=section.getCompound("biomes").orElseThrow();
            for(var entry:palette.getList("palette").orElseThrow()){
                var key=entry.asString().orElseThrow();
                require(StaticTerrainDigest.vanilla(key)&&biomes.containsKey(Identifier.parse(key)),"Nonportable biome");
            }
            factory.blockStatesContainerCodec().parse(NbtOps.INSTANCE,states).getOrThrow();
            factory.biomeContainerCodec().parse(NbtOps.INSTANCE,palette).getOrThrow();
        }
        for(int y=height.getMinSectionY();y<=height.getMaxSectionY();y++)require(seenSections.contains(y),"Missing native section");
        var data=SerializableChunkData.parse(height,factory,source);
        require(data!=null&&data.chunkStatus()==ChunkStatus.FULL&&data.entities().isEmpty()
                &&data.packedTicks().blocks().isEmpty()&&data.packedTicks().fluids().isEmpty()
                &&data.blendingData()==null&&data.belowZeroRetrogen()==null&&data.upgradeData().isEmpty()
                &&(data.carvingMask()==null||data.carvingMask().length==0),"Not complete portable static terrain");
        for(var list:data.postProcessingSections())require(list==null||list.isEmpty(),"Pending chunk postprocessing");
        var structures=data.structureData();
        require(structures.keySet().stream().allMatch(k->structures.get(k) instanceof CompoundTag t&&t.isEmpty()),"Structure continuation unsupported");
        var nativeTag=source.copy();nativeTag.remove(EVENTS);nativeTag.remove(ENTITIES);
        NativeScheduledPhase.prepareSingleNativeSave(nativeTag,true);
        NativeNamedRandomPhase.discardForNonRandomScope(nativeTag);
        require(nativeTag.keySet().equals(data.write().keySet()),"Unknown or incomplete native chunk fields");

        var sections=new HashMap<Integer,LevelChunkSection>();for(var section:data.sectionData())
            if(section.chunkSection()!=null)sections.put(section.y(),section.chunkSection());
        if(landing!=null&&(landing.x()>>4)==snapshot.x()&&(landing.z()>>4)==snapshot.z()){
            int lx=landing.x()&15,lz=landing.z()&15,y=landing.y();
            for(int z=lz-1;z<=lz+1;z++)for(int x=lx-1;x<=lx+1;x++){
                require(StaticTerrainDigest.landingFloor(BuiltInRegistries.BLOCK.getKey(sections.get((y-1)>>4).getBlockState(x,(y-1)&15,z).getBlock()).toString()),"Unsafe archived landing support");
                for(int h=y;h<=height.getMaxY();h++)
                    require(sections.get(h>>4).getBlockState(x,h&15,z).isAir(),"Archived landing not open to sky");
            }
        }
        var blockEntities=new HashMap<BlockPos,CompoundTag>();
        for(var saved:data.blockEntities()){
            var p=new BlockPos(saved.getInt("x").orElseThrow(),saved.getInt("y").orElseThrow(),saved.getInt("z").orElseThrow());
            require(new ChunkPos(p).equals(data.chunkPos())&&!height.isOutsideBuildHeight(p.getY())&&blockEntities.put(p,saved)==null,
                    "Invalid/duplicate block entity position");
        }
        var containers=new ArrayList<StaticTerrainDigest.Container>();var digest=new StaticTerrainDigest.Builder(snapshot.x(),snapshot.z());
        var allowedFields=Set.of("id","x","y","z","Items","keepPacked","components");
        var stateKeys=new IdentityHashMap<BlockState,String>();
        for(int y=height.getMinY();y<=height.getMaxY();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var section=sections.get(y>>4);require(section!=null,"Missing decoded section");
            var state=section.getBlockState(x,y&15,z);String key=stateKeys.get(state);
            if(key==null){key=stateKey(state);stateKeys.put(state,key);}digest.block(key);
            if(state.hasBlockEntity()){
                var pos=data.chunkPos().getBlockAt(x,y,z);var saved=blockEntities.remove(pos);
                require(saved!=null&&allowedFields.containsAll(saved.keySet())
                        &&saved.get("components") instanceof CompoundTag extras&&extras.isEmpty(),"Unsupported native container metadata");
                String id=saved.getStringOr("id","");
                require(id.equals("minecraft:chest")||id.equals("minecraft:barrel"),"Unsupported block entity "+id);
                var entity=BlockEntity.loadStatic(pos,state,saved,access);
                require(entity instanceof Container&&entity.getType().isValid(state),"Invalid native container");
                var original=saved.copy();original.remove("keepPacked");
                require(original.equals(entity.saveWithFullMetadata(access)),"Lossy native container");
                var slots=new ArrayList<StaticTerrainDigest.Slot>();var inventory=(Container)entity;
                require(inventory.getContainerSize()==27,"Nonportable container size");
                for(int slot=0;slot<inventory.getContainerSize();slot++){
                    var stack=inventory.getItem(slot);if(stack.isEmpty())continue;
                    String item=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                    require(StaticTerrainDigest.vanilla(item)&&stack.getComponentsPatch().isEmpty()
                            &&stack.getCount()>0&&stack.getCount()<=stack.getMaxStackSize(),"Unsupported item components");
                    slots.add(new StaticTerrainDigest.Slot(slot,item,stack.getCount()));
                }
                containers.add(new StaticTerrainDigest.Container(pos.getX(),pos.getY(),pos.getZ(),id,slots));
            }
        }
        require(blockEntities.isEmpty(),"Orphan native block entities");
        for(int y=height.getMinY();y<=height.getMaxY();y+=4)for(int z=0;z<16;z+=4)for(int x=0;x<16;x+=4){
            var biome=sections.get(y>>4).getNoiseBiome(x>>2,(y&15)>>2,z>>2);
            var id=biome.unwrapKey().orElseThrow().identifier().toString();digest.biome(id);
        }
        String hash=digest.finish(containers);
        // Fresh target phase: no legacy tick counters or source/world/player context.
        // The native static block/biome/container content remains unchanged.
        nativeTag.putLong("LastUpdate",0);nativeTag.putLong("InhabitedTime",0);
        return new Validated(snapshot,nativeTag,new StaticTerrainPlan.ChunkProof(snapshot.x(),snapshot.z(),hash));
    }

    public static StaticTerrainPlan prepareArchive(Path archive,String approvedSourceReview,UUID expectedSourceProfile,
                                                  RegistryAccess access,Path scratch,StaticTerrainPlan.Scope scope)throws IOException{
        return prepareArchive(archive,approvedSourceReview,expectedSourceProfile,access,scratch,scope,null);
    }
    public static StaticTerrainPlan prepareArchive(Path archive,String approvedSourceReview,UUID expectedSourceProfile,
                                                  RegistryAccess access,Path scratch,StaticTerrainPlan.Scope scope,StaticTerrainPlan.Landing landing)throws IOException{
        require(scope!=null&&(scope==StaticTerrainPlan.Scope.TERRAIN_ONLY_DISCARD_PLAYER_AND_WORLD_PHASE||landing!=null),"Explicit scope/landing required");
        var source=SessionArchive.read(archive,approvedSourceReview,expectedSourceProfile);
        return prepare(source,approvedSourceReview,access,scratch,scope,landing);
    }

    private static StaticTerrainPlan prepare(FrozenSession source,String sourceReview,RegistryAccess access,Path scratch,StaticTerrainPlan.Scope scope,StaticTerrainPlan.Landing landing)throws IOException{
        require(source!=null&&scope!=null
                &&source.chunks().frames().size()<=StaticTerrainPlan.MAX_CHUNKS,"Explicit bounded terrain-only scope required");
        if(landing!=null)require(source.chunks().frames().stream().anyMatch(c->c.x()==landing.x()>>4&&c.z()==landing.z()>>4),"Explicit landing outside archived chunks");
        PlatformBackpack backpack=null;
        if(scope==StaticTerrainPlan.Scope.TERRAIN_WITH_BACKPACK_DISCARD_OTHER_PLAYER_AND_WORLD_PHASE){
            require(landing!=null,"Backpack requires explicit safe landing");
            var frame=source.player();var slots=new ArrayList<PlatformBackpack.Slot>();
            try{
                for(var row:NativePlayerData.decode(frame.inventory(),access).inventory()){
                    var stack=row.stack();var patch=stack.getComponentsPatch();
                    var label=stack.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
                    require(stack.getCount()<=stack.getMaxStackSize()&&(patch.isEmpty()||patch.size()==1&&label!=null
                            &&patch.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME)!=null
                            &&net.minecraft.network.chat.Component.literal(label.getString()).equals(label)),
                            "Unsupported inventory components; no partial import");
                    slots.add(new PlatformBackpack.Slot(row.slot(),BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                            stack.getCount(),label==null?null:label.getString()));
                }
                backpack=new PlatformBackpack(frame.id(),frame.selected(),slots);
            }catch(RuntimeException unsupported){throw new IOException("Backpack contents not representable",unsupported);}
        }
        PlatformGameplay gameplay=null;
        if(scope==StaticTerrainPlan.Scope.TERRAIN_WITH_GAMEPLAY_DISCARD_WORLD_PHASE){
            require(landing!=null,"Gameplay requires explicit safe landing");
            var frame=source.player();
            try{gameplay=NativePlatformGameplay.prepare(frame,access);}
            catch(RuntimeException unsupported){throw new IOException("Unsupported native gameplay state",unsupported);}
        }
        var validated=new ArrayList<Validated>();
        try{for(var frame:source.chunks().frames())validated.add(validate(frame,access,landing));}
        catch(RuntimeException invalid){throw new IOException("Native static chunk validation rejected",invalid);}
        require(Files.isDirectory(scratch,LinkOption.NOFOLLOW_LINKS),"Owned static terrain scratch directory required");
        var dir=Files.createTempDirectory(scratch,"oleland-static-region-");
        try{
        var groups=new TreeMap<String,List<Validated>>();
        for(var frame:validated){
            var pos=new ChunkPos(frame.source.x(),frame.source.z());
            groups.computeIfAbsent("r."+pos.getRegionX()+"."+pos.getRegionZ()+".mca",k->new ArrayList<>()).add(frame);
        }
        var info=new RegionStorageInfo("oleland-static-terrain",Level.OVERWORLD,"chunk");
        for(var group:groups.entrySet())try(var file=new RegionFile(info,dir.resolve(group.getKey()),dir,true)){
            for(var frame:group.getValue()){
                var pos=new ChunkPos(frame.source.x(),frame.source.z());
                try(var out=file.getChunkDataOutputStream(pos)){NbtIo.write(frame.nativeTag,out);}
                try(var in=file.getChunkDataInputStream(pos)){require(in!=null&&frame.nativeTag.equals(NbtIo.read(in)),"Native region readback differs");}
            }
        }
        var regions=new ArrayList<StaticTerrainPlan.Region>();long total=0;
        try(var files=Files.list(dir)){
            for(var path:files.sorted().toList()){
                require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&groups.containsKey(path.getFileName().toString()),"Nonportable external region stream");
                require((total+=Files.size(path))<=StaticTerrainPlan.MAX_REGION_BYTES,"Region file budget");
                regions.add(new StaticTerrainPlan.Region(path.getFileName().toString(),Files.readAllBytes(path)));
            }
        }
        return new StaticTerrainPlan(scope,sourceReview,source.player().gameTime(),source.context()!=null,
                validated.stream().map(Validated::proof).toList(),regions,landing,backpack,gameplay);
        }finally{
            // Region bytes have been defensively copied. Clean only this exact
            // native helper-owned direct child, never the caller scratch parent.
            try(var files=Files.list(dir)){for(var path:files.toList())Files.deleteIfExists(path);}
            Files.deleteIfExists(dir);
        }
    }
}
