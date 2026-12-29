package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeRailPhase;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeWorldContext;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePaperArchive;
import io.github.kelemiao.oleland.mixin.session.ServerLevelAccessor;
import java.io.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.storage.TagValueOutput;

/** Native one-tick owner-thread exports. Embedded experiments must already
 * be explicitly paused. An explicitly requested local integrated frame is a
 * read-only sample between native ticks, without freezing or saving its source.
 * No remote source is queried or reconstructed. Missing/linked state refuses.
 */
public final class EmbeddedSessionCapture {
    private EmbeddedSessionCapture(){}
    private static final int MAX_ENTITIES=1024, MAX_TICKING=16384, MAX_EVENTS=4096;

    public static FrozenSession capture(SandboxServer server,int radius)throws IOException{
        if(!server.isSameThread())throw new IllegalStateException("Not the sandbox owner thread");
        var clock=server.tickRateManager();
        var level=server.sandboxLevel();
        if(level==null||level!=server.overworld()||!clock.isFrozen()||clock.isSteppingForward())
            throw new IOException("Pause an overworld sandbox before exporting");
        if(server.viaBlocks.hasIdentities())throw new IOException("Translated block identity requires the embedded compatibility adapter");
        return captureAtBoundary(server,level,null,radius,false);
    }

    /** Only a local singleplayer source explicitly requested by the current profile.
     * Minecraft owns all world state; no modifications or new chunk tickets. */
    public static FrozenSession captureIntegrated(IntegratedServer server,UUID profile,int radius)throws IOException{
        if(!server.isSameThread())throw new IllegalStateException("Not the integrated owner thread");
        if(server.isPublished())throw new IOException("Direct capture requires an unshared singleplayer world");
        return captureAtBoundary(server,server.overworld(),Objects.requireNonNull(profile),radius,false);
    }

    /** A separate narrowly scoped current-chunk capture for the no-login Paper block phase.
     * This does not relax the ordinary Fabric archive's landing-player invariant. */
    public static FrozenSession captureIntegratedPaperPhase(IntegratedServer server,UUID profile)throws IOException{
        if(!server.isSameThread())throw new IllegalStateException("Not the integrated owner thread");
        if(server.isPublished())throw new IOException("Direct capture requires an unshared singleplayer world");
        return captureAtBoundary(server,server.overworld(),Objects.requireNonNull(profile),0,true);
    }

    private static FrozenSession captureAtBoundary(MinecraftServer server,ServerLevel level,UUID profile,int radius,
                                                    boolean paperPhase)throws IOException{
        if(paperPhase?radius!=0:radius<1||radius>3)throw new IllegalArgumentException("Invalid capture scope");
        if(level==null||!Level.OVERWORLD.equals(level.dimension())||level.isHandlingTick()||server.isShutdown())
            throw new IOException("No complete native overworld tick boundary");
        if(server.getPlayerList().getPlayers().size()!=1)
            throw new IOException("Only one unlinked player is supported");
        var player=server.getPlayerList().getPlayers().getFirst();
        if((profile!=null&&!profile.equals(player.getUUID()))||player.level()!=level||!player.isAlive()
                ||player.isRemoved()||player.isPassenger()||player.isVehicle()||player.isSleeping()||player.isChangingDimension()
                ||player.containerMenu!=player.inventoryMenu||!player.inventoryMenu.getCarried().isEmpty()
                ||!player.inventoryMenu.getCraftSlots().isEmpty())
            throw new IOException("Unsupported player state or open crafting/container menu");
        var positions=new ArrayList<ChunkBatch.Position>();
        var owners=new LinkedHashSet<ChunkPos>();
        var center=player.chunkPosition();
        if(paperPhase&&!PaperActivePlan.remoteChunk(center.x,center.z))
            throw new IOException("Paper phase requires the player's current remote overworld chunk (|x| or |z| >= 16)");
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
            var owner=new ChunkPos(center.x+dx,center.z+dz);
            if(level.getChunkSource().getChunkNow(owner.x,owner.z)==null
                    ||!level.getChunkSource().isPositionTicking(owner.toLong())
                    ||!level.areEntitiesActuallyLoadedAndTicking(owner))
                throw new IOException("Chunk not fully active: "+owner);
            positions.add(new ChunkBatch.Position(owner.x,owner.z));owners.add(owner);
        }
        var eventFrames=events(level,owners);
        var entityFrames=entities(level,owners,player);
        var frame=player(player,level.getGameTime());
        UUID eventEpoch=UUID.randomUUID(),entityEpoch=UUID.randomUUID();
        var phase=new io.github.kelemiao.oleland.kernel.nativeplay.NativeScheduledPhase.Plan();
        var rng=paperPhase?null:io.github.kelemiao.oleland.kernel.nativeplay.NativeNamedRandomPhase.capture(level);
        var result=FrozenSession.capture(frame,NativeWorldContext.capture(level),positions,(x,z)->{
            var owner=new ChunkPos(x,z);
            var chunk=level.getChunkSource().getChunkNow(x,z);
            if(chunk==null)return null;
            var tag=SerializableChunkData.copyOf(level,chunk).write();
            io.github.kelemiao.oleland.kernel.nativeplay.NativeScheduledPhase.attach(level,chunk,tag);
            io.github.kelemiao.oleland.kernel.nativeplay.NativeNamedRandomPhase.attach(tag,rng);
            phase.add(tag);
            if(tag.getLong("LastUpdate").orElseThrow()!=frame.gameTime())return null;
            for(var value:tag.getListOrEmpty("block_entities")){
                var saved=(CompoundTag)value;
                if(!"minecraft:piston".equals(saved.getStringOr("id","")))continue;
                var pos=new BlockPos(saved.getInt("x").orElseThrow(),saved.getInt("y").orElseThrow(),saved.getInt("z").orElseThrow());
                if(!(chunk.getBlockEntities().get(pos) instanceof PistonMovingBlockEntity piston)||piston.isRemoved())return null;
                saved.putFloat("progress",piston.getProgress(1.0F));
            }
            tag.put("oleland:pending_block_events",metadata(eventEpoch,eventFrames.get(owner)));
            tag.put("oleland:active_entities",metadata(entityEpoch,entityFrames.get(owner)));
            var bytes=new ByteArrayOutputStream();
            NbtIo.write(tag,new DataOutputStream(bytes));
            return new ChunkSnapshot(x,z,frame.gameTime(),bytes.toByteArray());
        });
        if(result==null||level.getGameTime()!=frame.gameTime()||level.isHandlingTick())
            throw new IOException("Could not capture a complete native tick frame");
        phase.validate();
        if(paperPhase){
            var actual=NativePaperArchive.readFrozenPhase(result,level.registryAccess()).proof();
            if(actual.ticks()+actual.events()+actual.movingPistons()==0)
                throw new IOException("Current chunk has no supported active block phase");
        }
        return result;
    }

    private static CompoundTag metadata(UUID epoch,ListTag entries){
        var data=new CompoundTag();data.putString("epoch",epoch.toString());
        data.putInt("count",entries.size());data.put("entries",entries);return data;
    }
    private static Map<ChunkPos,ListTag> buckets(Set<ChunkPos> owners){
        var result=new LinkedHashMap<ChunkPos,ListTag>();
        for(var owner:owners)result.put(owner,new ListTag());return result;
    }
    private static Map<ChunkPos,ListTag> events(ServerLevel level,Set<ChunkPos> owners)throws IOException{
        var queue=((ServerLevelAccessor)level).oleland$blockEvents();
        if(queue.size()>MAX_EVENTS)throw new IOException("Too many pending native block events");
        var groups=buckets(owners);int i=0;
        for(var event:queue){
            var pos=event.pos();var group=groups.get(new ChunkPos(pos));int order=i++;
            if(group==null)continue;
            var name=BuiltInRegistries.BLOCK.getKey(event.block());
            if(name==null||BuiltInRegistries.BLOCK.getValue(name)!=event.block())throw new IOException("Unknown event block");
            var tag=new CompoundTag();tag.putInt("order",order);tag.putInt("x",pos.getX());tag.putInt("y",pos.getY());
            tag.putInt("z",pos.getZ());tag.putString("block",name.toString());tag.putInt("a",event.paramA());tag.putInt("b",event.paramB());
            group.add(tag);
        }
        return groups;
    }

    private static Map<ChunkPos,ListTag> entities(ServerLevel level,Set<ChunkPos> owners,ServerPlayer player)throws IOException{
        var ticking=new ArrayList<Entity>();
        ((ServerLevelAccessor)level).oleland$entityTickList().forEach(entity->{if(ticking.size()<=MAX_TICKING)ticking.add(entity);});
        if(ticking.size()>MAX_TICKING)throw new IOException("Too many active entities");
        var groups=buckets(owners);var included=new HashMap<UUID,Entity>();int count=0;
        for(int i=0;i<ticking.size();i++){
            var entity=ticking.get(i);
            if(entity==player)continue;
            var group=groups.get(entity.chunkPosition());
            if(group==null)continue;
            if(++count>MAX_ENTITIES||entity.tickCount<0||included.putIfAbsent(entity.getUUID(),entity)!=null)
                throw new IOException("Too many or duplicate active entities");
            var type=entity.getType();
            if(type!=EntityType.ITEM&&type!=EntityType.TNT&&type!=EntityType.FALLING_BLOCK&&!NativeRailPhase.supported(entity))
                throw new IOException("Unsupported entity: "+type);
            if(entity.isRemoved()||entity.isPassenger()||entity.isVehicle())
                throw new IOException("Linked or removed entity");
            var errors=new ProblemReporter.Collector();
            var output=TagValueOutput.createWithContext(errors,entity.registryAccess());
            if(!entity.save(output)||!errors.isEmpty())throw new IOException("Could not save active entity");
            var data=output.buildResult();
            if(data.contains("Passengers")||data.contains("Owner")||data.contains("Thrower")
                    ||data.contains("owner")||data.contains("Leash")||data.contains("leash"))
                throw new IOException("Linked entity metadata");
            var row=new CompoundTag();row.putInt("order",i);row.putInt("ticks",entity.tickCount);
            if(entity instanceof ItemEntity item){
                if(item.getAge()!=data.getShort("Age").orElseThrow())throw new IOException("Item age truncation");
                row.putInt("itemPhase",item.getId()&3);
            }else if(entity instanceof PrimedTnt tnt){
                if(tnt.getFuse()!=data.getShort("fuse").orElseThrow()||tnt.getFuse()<=0)throw new IOException("Invalid fuse");
            }else if(entity instanceof FallingBlockEntity falling){
                var state=falling.getBlockState();
                if(!(state.is(Blocks.SAND)||state.is(Blocks.RED_SAND)||state.is(Blocks.GRAVEL))
                        ||falling.forceTickAfterTeleportToDuplicate||falling.blockData!=null||data.getBooleanOr("HurtEntities",true)
                        ||falling.time!=data.getInt("Time").orElseThrow()||falling.time<0||falling.time>600)
                    throw new IOException("Unsupported falling material");
                var start=falling.getStartPos();
                if(level.isOutsideBuildHeight(start.getY())||Math.abs((long)start.getX())>=30000000
                        ||Math.abs((long)start.getZ())>=30000000)throw new IOException("Invalid falling start");
                row.putLong("fallingStart",start.asLong());
            }
            if(NativeRailPhase.supported(entity)){
                var rail=NativeRailPhase.capture(entity);NativeRailPhase.validateArchive(data,rail);
                NativeRailPhase.requireArchiveCoverage(data,owners);row.put(NativeRailPhase.KEY,rail);
            }
            row.put("data",data);group.add(row);
        }
        for(var entity:level.getAllEntities())
            if(entity!=player&&owners.contains(entity.chunkPosition())&&included.remove(entity.getUUID())!=entity)
                throw new IOException("Entity is present but not native ticking");
        if(!included.isEmpty())throw new IOException("Changed entity ownership");
        return groups;
    }

    private static PlayerSnapshot player(ServerPlayer player,long time)throws IOException{
        var inventory=player.getInventory();
        var bytes=NativePlayerData.bytes(NativePlayerData.captureTag(player));
        return new PlayerSnapshot(player.getUUID(),time,player.getX(),player.getY(),player.getZ(),
                player.getYRot(),player.getXRot(),inventory.getSelectedSlot(),bytes);
    }
}
