package io.github.kelemiao.oleland.kernel.nativeplay;

import io.github.kelemiao.oleland.kernel.execution.*;
import java.io.*;
import java.security.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;

/** Shared Mojang-native content proof: source and independently loaded Paper
 * state are read through the same bounded vanilla palette/phase semantics. */
public final class NativePaperPhase {
    public static final String EVENTS="oleland:pending_block_events",ENTITIES="oleland:active_entities";
    private static final Set<String> ACTIVE=Set.of("minecraft:observer","minecraft:piston","minecraft:sticky_piston",
            "minecraft:piston_head","minecraft:moving_piston");
    private static final Set<String> INERT=Set.of("minecraft:air","minecraft:cave_air","minecraft:void_air","minecraft:bedrock",
            "minecraft:dirt","minecraft:grass_block","minecraft:stone","minecraft:cobblestone","minecraft:smooth_stone",
            "minecraft:diorite","minecraft:andesite","minecraft:granite","minecraft:deepslate","minecraft:redstone_block","minecraft:gold_block","minecraft:iron_block");
    private NativePaperPhase(){}
    private static void require(boolean ok,String why)throws IOException{if(!ok)throw new IOException(why);}
    private static boolean supported(String id){return INERT.contains(id)||ACTIVE.contains(id);}
    private static <T extends Comparable<T>> String value(BlockState state,Property<T> property){return property.getName(state.getValue(property));}
    private static String stateKey(BlockState state)throws IOException{
        var id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        require(supported(id)&&state.getFluidState().isEmpty(),"Unsupported active block "+id);
        var props=new TreeMap<String,String>();for(var property:state.getProperties())props.put(property.getName(),value(state,property));
        return props.isEmpty()?id:id+"["+String.join(",",props.entrySet().stream().map(e->e.getKey()+"="+e.getValue()).toList())+"]";
    }
    private static int integer(CompoundTag tag,String key)throws IOException{
        if(!(tag.get(key) instanceof IntTag value))throw new IOException("Missing native integer "+key);
        return value.intValue();
    }
    private static BlockPos position(CompoundTag tag)throws IOException{return new BlockPos(integer(tag,"x"),integer(tag,"y"),integer(tag,"z"));}
    private static ListTag phaseList(CompoundTag frame,String name)throws IOException{
        var phase=frame.getCompound(name).orElseThrow(()->new IOException("Missing actual phase "+name));
        var stamp=phase.getStringOr("epoch","");
        try{require(UUID.fromString(stamp).toString().equals(stamp),"Invalid phase stamp");}
        catch(IllegalArgumentException invalid){throw new IOException("Invalid phase stamp",invalid);}
        var entries=phase.getList("entries").orElseThrow();
        require(phase.keySet().equals(Set.of("epoch","count","entries"))&&integer(phase,"count")==entries.size(),"Invalid phase envelope");
        return entries;
    }
    /** Actual source archive event order inside this one chunk, not a global-world queue claim. */
    public static List<PaperActivePlan.Event> sourceEvents(CompoundTag frame,int x,int z)throws IOException{
        require(phaseList(frame,ENTITIES).isEmpty(),"Non-player live entity phase not supported");
        var list=phaseList(frame,EVENTS);
        require(list.size()<=PaperActivePlan.MAX_EVENTS,"Active event budget");
        var result=new ArrayList<PaperActivePlan.Event>();int previous=-1;var seen=new HashSet<PaperActivePlan.Event>();
        for(var tag:list){
            require(tag instanceof CompoundTag,"Invalid actual event");var item=(CompoundTag)tag;
            require(item.keySet().equals(Set.of("x","y","z","order","block","a","b")),"Unexpected event metadata");
            int order=integer(item,"order");require(order>previous,"Wrong source event order");previous=order;
            var e=new PaperActivePlan.Event(integer(item,"x"),integer(item,"y"),integer(item,"z"),item.getStringOr("block",""),integer(item,"a"),integer(item,"b"));
            require(e.x()>>4==x&&e.z()>>4==z&&seen.add(e),"Wrong native event owner or duplicate");
            result.add(e);
        }
        return List.copyOf(result);
    }
    private static void canonical(DataOutputStream out,Tag tag)throws IOException{
        out.writeByte(tag.getId());
        if(tag instanceof CompoundTag compound){
            var keys=new TreeSet<>(compound.keySet());out.writeShort(keys.size());
            for(String key:keys){out.writeUTF(key);canonical(out,compound.get(key));}
        }else if(tag instanceof ListTag list){
            out.writeShort(list.size());for(var entry:list)canonical(out,entry);
        }else out.writeUTF(tag.toString());
    }

    public static PaperActivePlan.Proof analyze(CompoundTag frame,RegistryAccess access,int x,int z,long gameTime,
                                                List<PaperActivePlan.Event> events,boolean strictSource)throws IOException{
        return analyze(frame,access,x,z,gameTime,events,strictSource,null);
    }
    public static PaperActivePlan.Proof analyze(CompoundTag frame,RegistryAccess access,int x,int z,long gameTime,
                                                List<PaperActivePlan.Event> events,boolean strictSource,LevelHeightAccessor actualLevel)throws IOException{
        try{return analyzeNative(frame,access,x,z,gameTime,events,strictSource,actualLevel);}
        catch(RuntimeException invalid){throw new IOException("Native active phase rejected",invalid);}
    }
    private static PaperActivePlan.Proof analyzeNative(CompoundTag frame,RegistryAccess access,int cx,int cz,long gameTime,
                                                      List<PaperActivePlan.Event> events,boolean strictSource,LevelHeightAccessor actualLevel)throws IOException{
        require(PaperActivePlan.remoteChunk(cx,cz)&&frame.getIntOr("DataVersion",-1)==SharedConstants.getCurrentVersion().dataVersion().version()
                &&integer(frame,"xPos")==cx&&integer(frame,"zPos")==cz&&frame.getLong("LastUpdate").orElseThrow()==gameTime,
                "Wrong native active time/version/coordinates");
        var dimension=access.lookupOrThrow(Registries.DIMENSION_TYPE).getValueOrThrow(BuiltinDimensionTypes.OVERWORLD);
        var height=actualLevel==null?LevelHeightAccessor.create(dimension.minY(),dimension.height()):actualLevel;
        require(height.getMinY()==StaticTerrainDigest.MIN_Y&&height.getMaxY()==StaticTerrainDigest.MAX_Y-1
                &&integer(frame,"yPos")==height.getMinSectionY(),"Wrong native overworld height");
        var factory=PalettedContainerFactory.create(access);var biomes=access.lookupOrThrow(Registries.BIOME);
        var seenSections=new HashSet<Integer>();
        for(var raw:frame.getList("sections").orElseThrow()){
            require(raw instanceof CompoundTag,"Invalid native section");
            var section=(CompoundTag)raw;int sy=section.getByte("Y").orElseThrow();
            require(seenSections.add(sy)&&sy>=height.getMinSectionY()-1&&sy<=height.getMaxSectionY()+1,"Wrong native section coordinate");
            if(sy<height.getMinSectionY()||sy>height.getMaxSectionY()){
                require(!section.contains("block_states")&&!section.contains("biomes"),"Invalid light-only section");continue;
            }
            var states=section.getCompound("block_states").orElseThrow();
            for(var rawState:states.getList("palette").orElseThrow()){
                require(rawState instanceof CompoundTag,"Invalid native block palette");
                var state=(CompoundTag)rawState;var id=state.getString("Name").orElseThrow();
                require(supported(id),"Unsupported active palette "+id);
                var block=BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));var props=state.getCompoundOrEmpty("Properties");
                require(block.getStateDefinition().getProperties().size()==props.size(),"Incomplete native block properties");
                for(var prop:block.getStateDefinition().getProperties())
                    require(prop.getValue(props.getString(prop.getName()).orElseThrow()).isPresent(),"Malformed native block property");
            }
            var biome=section.getCompound("biomes").orElseThrow();
            for(var rawBiome:biome.getList("palette").orElseThrow()){
                var key=rawBiome.asString().orElseThrow();require(StaticTerrainDigest.vanilla(key)&&biomes.containsKey(Identifier.parse(key)),"Unknown native biome");
            }
            factory.blockStatesContainerCodec().parse(NbtOps.INSTANCE,states).getOrThrow();
            factory.biomeContainerCodec().parse(NbtOps.INSTANCE,biome).getOrThrow();
        }
        for(int sy=height.getMinSectionY();sy<=height.getMaxSectionY();sy++)require(seenSections.contains(sy),"Incomplete native phase sections");
        var data=SerializableChunkData.parse(height,factory,frame);
        require(data!=null&&data.chunkStatus()==ChunkStatus.FULL&&data.entities().isEmpty()&&data.packedTicks().fluids().isEmpty()
                &&data.blendingData()==null&&data.belowZeroRetrogen()==null&&data.upgradeData().isEmpty()
                &&(data.carvingMask()==null||data.carvingMask().length==0),"Unsupported native chunk lifecycle/fluid/entity state");
        for(var pending:data.postProcessingSections())require(pending==null||pending.isEmpty(),"Pending native postprocessing");
        var structures=data.structureData();
        require(structures.keySet().stream().allMatch(k->structures.get(k) instanceof CompoundTag t&&t.isEmpty()),"Structure phase not supported");
        if(strictSource){
            var tag=frame.copy();tag.remove(EVENTS);tag.remove(ENTITIES);
            require(tag.keySet().equals(data.write().keySet()),"Unknown or incomplete source native fields");
        }
        var sections=new HashMap<Integer,LevelChunkSection>();for(var sec:data.sectionData())if(sec.chunkSection()!=null)sections.put(sec.y(),sec.chunkSection());
        var entities=new HashMap<BlockPos,CompoundTag>();
        for(var tag:data.blockEntities()){
            var pos=position(tag);require(new ChunkPos(pos).equals(data.chunkPos())&&PaperActivePlan.interior(pos.getX(),pos.getY(),pos.getZ())
                    &&entities.put(pos,tag)==null&&"minecraft:piston".equals(tag.getStringOr("id","")),"Unsupported native block entity");
        }
        var moving=new TreeMap<Long,CompoundTag>();var terrain=new StaticTerrainDigest.Builder(cx,cz);
        for(int y=height.getMinY();y<=height.getMaxY();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var state=sections.get(y>>4).getBlockState(x,y&15,z);
            var id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            var pos=data.chunkPos().getBlockAt(x,y,z);
            require(!ACTIVE.contains(id)||PaperActivePlan.interior(pos.getX(),pos.getY(),pos.getZ()),"Active mechanism outside bounded chunk interior");
            if("minecraft:piston".equals(id)||"minecraft:sticky_piston".equals(id)){
                var direction=state.getValue(BlockStateProperties.FACING);
                require(direction.getAxis().isHorizontal(),"Only bounded horizontal piston phase supported");
                // At most two payload/head blocks, then air within this archived
                // chunk's inner margin. Never assume unarchived neighbour blocks.
                boolean air=false;
                for(int d=1;d<=3;d++){
                    var at=pos.relative(direction,d);int lx=at.getX()&15,lz=at.getZ()&15;
                    require(new ChunkPos(at).equals(data.chunkPos())&&lx>=2&&lx<=13&&lz>=2&&lz<=13,
                            "Piston motion could depend on cross-chunk terrain");
                    if(sections.get(at.getY()>>4).getBlockState(lx,at.getY()&15,lz).isAir()){air=true;break;}
                }
                require(air,"Piston motion exceeds bounded two-block native payload");
            }
            terrain.block(stateKey(state));
            if(state.hasBlockEntity()){
                var saved=entities.remove(pos);
                require(saved!=null&&"minecraft:moving_piston".equals(id),"Missing or unsupported moving piston");
                var entity=BlockEntity.loadStatic(pos,state,saved,access);
                require(entity instanceof PistonMovingBlockEntity&&entity.getType().isValid(state),"Native moving piston rejected");
                var piston=(PistonMovingBlockEntity)entity;
                require(piston.getDirection().getAxis().isHorizontal(),"Unsupported moving piston direction");
                var next=pos.relative(piston.getDirection());
                require(new ChunkPos(next).equals(data.chunkPos())&&(next.getX()&15)>=2&&(next.getX()&15)<=13
                        &&(next.getZ()&15)>=2&&(next.getZ()&15)<=13,"Moving piston could cross native chunk");
                float progress=saved.getFloat("progress").orElseThrow();require(Float.isFinite(progress)&&progress>=0&&progress<=1,"Invalid native piston progress");
                require(INERT.contains(BuiltInRegistries.BLOCK.getKey(piston.getMovedState().getBlock()).toString())
                        ||"minecraft:piston_head".equals(BuiltInRegistries.BLOCK.getKey(piston.getMovedState().getBlock()).toString())
                        ||"minecraft:piston".equals(BuiltInRegistries.BLOCK.getKey(piston.getMovedState().getBlock()).toString())
                        ||"minecraft:sticky_piston".equals(BuiltInRegistries.BLOCK.getKey(piston.getMovedState().getBlock()).toString()),
                        "Unsupported moving payload");
                var normalized=saved.copy();normalized.remove("keepPacked");
                require(normalized.equals(entity.saveWithFullMetadata(access)),"Lossy native moving piston state");
                moving.put(pos.asLong(),normalized);
            }
        }
        require(entities.isEmpty()&&moving.size()<=PaperActivePlan.MAX_PISTONS,"Orphan or excess native moving pistons");
        for(int y=height.getMinY();y<=height.getMaxY();y+=4)for(int z=0;z<16;z+=4)for(int x=0;x<16;x+=4){
            var biome=sections.get(y>>4).getNoiseBiome(x>>2,(y&15)>>2,z>>2);
            terrain.biome(biome.unwrapKey().orElseThrow().identifier().toString());
        }
        var blockTicks=frame.getList("block_ticks").orElseThrow();
        require(blockTicks.size()==data.packedTicks().blocks().size()&&blockTicks.size()<=PaperActivePlan.MAX_TICKS
                &&frame.getList("fluid_ticks").orElseThrow().isEmpty(),"Invalid native scheduled ticks");
        var unique=new HashSet<BlockPos>();
        for(var raw:blockTicks){
            require(raw instanceof CompoundTag,"Invalid native scheduled tick");var tick=(CompoundTag)raw;var pos=position(tick);
            int delay=integer(tick,"t"),priority=integer(tick,"p");
            require(tick.keySet().equals(Set.of("x","y","z","t","p","i"))&&"minecraft:observer".equals(tick.getStringOr("i",""))
                    &&delay>=0&&delay<=1200&&priority>=-3&&priority<=3&&unique.add(pos)&&new ChunkPos(pos).equals(data.chunkPos())
                    &&PaperActivePlan.interior(pos.getX(),pos.getY(),pos.getZ()),"Unsupported native scheduled observer tick");
        }
        require(events.size()<=PaperActivePlan.MAX_EVENTS&&new HashSet<>(events).size()==events.size(),"Invalid active events");
        MessageDigest hash;try{hash=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}var out=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),hash));
        out.writeUTF("oleland-paper-active-phase-v1");out.writeUTF(terrain.finish(List.of()));
        canonical(out,blockTicks);out.writeShort(moving.size());for(var entry:moving.entrySet()){out.writeLong(entry.getKey());canonical(out,entry.getValue());}
        out.writeShort(events.size());for(var event:events){out.writeInt(event.x());out.writeInt(event.y());out.writeInt(event.z());out.writeUTF(event.block());out.writeInt(event.a());out.writeInt(event.b());}
        out.flush();
        return new PaperActivePlan.Proof(cx,cz,gameTime,HexFormat.of().formatHex(hash.digest()),blockTicks.size(),events.size(),moving.size());
    }
}