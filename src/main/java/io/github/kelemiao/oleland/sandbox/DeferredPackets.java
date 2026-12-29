package io.github.kelemiao.oleland.sandbox;

import com.mojang.datafixers.util.Pair;
import io.github.kelemiao.oleland.kernel.ReturnJournal;
import io.github.kelemiao.oleland.mixin.session.MoveEntityPacketAccessor;
import io.github.kelemiao.oleland.mixin.session.RotateHeadPacketAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import java.util.*;
import java.util.function.Consumer;

/**
 * Minecraft packet semantics at the edge of the autonomous return ledger.
 * The real server's authoritative absolutes supersede earlier observations; partial
 * payloads retain every increment or merge only compatible properties. Key domains
 * prevent a retired entity or reloaded chunk from inheriting an earlier occupant's data.
 * Used only on the client thread.
 */
final class DeferredPackets {
    private record EntityScope(int id){}
    private record ChunkScope(long id){}
    private record LightMask(BitSet sky,BitSet emptySky,BitSet block,BitSet emptyBlock){}
    private enum Global { STATE }
    private static final int RETURN_BUDGET=65536;
    private final ReturnJournal<Packet<?>> journal=new ReturnJournal<>();
    private ClientboundSetTimePacket lastClock;
    boolean lastClockObservation(ClientboundSetTimePacket packet){return lastClock == packet;}
    private int received;
    private boolean budgetReported;

    int received(){return received;}
    int size(){return journal.size();}
    int peak(){return journal.peak();}
    boolean needsReturn(){
        if(size()<RETURN_BUDGET || budgetReported)return false;
        budgetReported=true;
        return true;
    }
    int blockUpdatesAt(BlockPos pos){
        return journal.count(p->p instanceof ClientboundBlockUpdatePacket block && block.getPos().equals(pos));
    }

    private static ReturnJournal.Key entity(int id,Object field){return new ReturnJournal.Key(new EntityScope(id),field);}
    private static ReturnJournal.Key chunk(long id,Object field){return new ReturnJournal.Key(new ChunkScope(id),field);}
    private static ReturnJournal.Key block(BlockPos p){return chunk(ChunkPos.asLong(p),List.of("block",p.immutable()));}
    private static ReturnJournal.Key global(String field){return new ReturnJournal.Key(Global.STATE,field);}

    void keep(Packet<?> packet){
        if(received<Integer.MAX_VALUE)received++;
        if(packet instanceof ClientboundSectionBlocksUpdatePacket section){
            // Independent absolute block updates, never discard unrelated positions in a section.
            section.runUpdates((pos,state)->keepOne(new ClientboundBlockUpdatePacket(pos.immutable(),state)));
        }else keepOne(packet);
    }

    private void absoluteMotion(int id,Packet<?> packet){
        var key=entity(id,"motion");
        journal.supersede(key);
        journal.replace(key,packet);
    }

    private void keepOne(Packet<?> packet){
        if(packet instanceof ClientboundMoveEntityPacket move){
            // Deltas are relative to earlier position state, not interchangeable absolutes.
            journal.append(entity(((MoveEntityPacketAccessor)move).oleland$entityId(),"motion"),packet);
        }else if(packet instanceof ClientboundEntityPositionSyncPacket sync){
            absoluteMotion(sync.id(),packet);
        }else if(packet instanceof ClientboundTeleportEntityPacket teleport){
            if(teleport.relatives().isEmpty())absoluteMotion(teleport.id(),packet);
            else journal.append(entity(teleport.id(),"motion"),packet);
        }else if(packet instanceof ClientboundRotateHeadPacket head){
            journal.replace(entity(((RotateHeadPacketAccessor)head).oleland$entityId(),"head"),packet);
        }else if(packet instanceof ClientboundSetEntityDataPacket data){
            journal.replace(entity(data.id(),"data"),packet,(a,b)->mergeData((ClientboundSetEntityDataPacket)a,
                    (ClientboundSetEntityDataPacket)b));
        }else if(packet instanceof ClientboundSetEquipmentPacket equipment){
            journal.replace(entity(equipment.getEntity(),"equipment"),packet,(a,b)->mergeEquipment(
                    (ClientboundSetEquipmentPacket)a,(ClientboundSetEquipmentPacket)b));
        }else if(packet instanceof ClientboundUpdateAttributesPacket attributes){
            // Attribute packets describe only their listed attributes. Identical coverage is safely replaceable.
            Set<?> coverage=new HashSet<>(attributes.getValues().stream().map(v->v.attribute()).toList());
            journal.replace(entity(attributes.getEntityId(),List.of("attributes",Set.copyOf(coverage))),packet);
        }else if(packet instanceof ClientboundSetPassengersPacket passengers){
            journal.replace(entity(passengers.getVehicle(),"passengers"),packet);
        }else if(packet instanceof ClientboundSetEntityLinkPacket link){
            journal.replace(entity(link.getSourceId(),"link"),packet);
        }else if(packet instanceof ClientboundUpdateMobEffectPacket effect){
            journal.replace(entity(effect.getEntityId(),List.of("effect",effect.getEffect().getRegisteredName())),packet);
        }else if(packet instanceof ClientboundRemoveMobEffectPacket effect){
            journal.replace(entity(effect.entityId(),List.of("effect",effect.effect().getRegisteredName())),packet);
        }else if(packet instanceof ClientboundAddEntityPacket added){
            // Entity IDs can be reused. Keep spawn order and retire any previous occupant's queued details.
            journal.supersedeScope(new EntityScope(added.getId()));
            journal.append(packet);
        }else if(packet instanceof ClientboundSetTimePacket clock){
            lastClock=clock;
            journal.replace(global("time"),packet);
        }else if(packet instanceof ClientboundMoveVehiclePacket){
            journal.replace(global("vehicle"),packet);
        }else if(packet instanceof ClientboundPlayerRotationPacket){
            journal.replace(global("look"),packet);
        }else if(packet instanceof ClientboundLevelChunkWithLightPacket full){
            long id=ChunkPos.asLong(full.getX(),full.getZ());
            journal.supersedeScope(new ChunkScope(id));
            journal.replace(chunk(id,"full"),packet);
        }else if(packet instanceof ClientboundLightUpdatePacket light){
            // A light packet covers only selected sections. Equal masks are complete
            // replacements for those sections; different masks keep their arrival order.
            var d=light.getLightData();
            var mask=new LightMask((BitSet)d.getSkyYMask().clone(),(BitSet)d.getEmptySkyYMask().clone(),
                    (BitSet)d.getBlockYMask().clone(),(BitSet)d.getEmptyBlockYMask().clone());
            journal.replace(chunk(ChunkPos.asLong(light.getX(),light.getZ()),mask),packet);
        }else if(packet instanceof ClientboundBlockUpdatePacket update){
            journal.replace(block(update.getPos()),packet);
        }else if(packet instanceof ClientboundBlockEntityDataPacket data){
            // NBT needs its own block type already present; never move a later type
            // change backwards over this payload.
            journal.seal(block(data.getPos()));
            journal.append(chunk(ChunkPos.asLong(data.getPos()),"block-entity"),packet);
        }else if(packet instanceof ClientboundBlockEventPacket event){
            // A native event (for example a boundary piston) can consume state in
            // neighbouring chunks. Keep every prerequisite ahead of this event,
            // even if a later complete chunk replaces the final terrain.
            var center = new ChunkPos(event.getPos());
            for (int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                journal.sealScope(new ChunkScope(ChunkPos.asLong(center.x+dx,center.z+dz)));
            journal.append(packet);
        }else if(packet instanceof ClientboundRemoveEntitiesPacket || packet instanceof ClientboundForgetLevelChunkPacket){
            // The corresponding retirement was applied to the identified scope by the network edge.
            journal.append(packet);
        }else{
            // Unknown retained vanilla/mod messages can read the world, entities and clock
            // established by earlier packets. Never move the later replacement across them.
            journal.appendBarrier(packet);
        }
    }

    private static ClientboundSetEntityDataPacket mergeData(ClientboundSetEntityDataPacket before,ClientboundSetEntityDataPacket after){
        var values=new LinkedHashMap<Integer,SynchedEntityData.DataValue<?>>();
        for(var value:before.packedItems())values.put(value.id(),value);
        for(var value:after.packedItems())values.put(value.id(),value);
        return new ClientboundSetEntityDataPacket(after.id(),List.copyOf(values.values()));
    }

    private static ClientboundSetEquipmentPacket mergeEquipment(ClientboundSetEquipmentPacket before,ClientboundSetEquipmentPacket after){
        var slots=new LinkedHashMap<EquipmentSlot,Pair<EquipmentSlot,ItemStack>>();
        for(var value:before.getSlots())slots.put(value.getFirst(),value);
        for(var value:after.getSlots())slots.put(value.getFirst(),value);
        return new ClientboundSetEquipmentPacket(after.getEntity(),List.copyOf(slots.values()));
    }

    /** A live, absolute pose already replaced all earlier unseen motion. */
    void forgetMotion(int id){journal.forget(entity(id,"motion"));}

    /** A player's spawn has already been shown during local experimentation. */
    void forgetAddedEntity(int id){
        journal.rewrite(p->p instanceof ClientboundAddEntityPacket added && added.getId()==id ? null:p);
    }
    void forgetRemoveEntities(int id){
        journal.rewrite(p->{
            if(!(p instanceof ClientboundRemoveEntitiesPacket removed)||!removed.getEntityIds().contains(id))return p;
            var left=new it.unimi.dsi.fastutil.ints.IntArrayList();
            for(int other:removed.getEntityIds())if(other!=id)left.add(other);
            return left.isEmpty()?null:new ClientboundRemoveEntitiesPacket(left);
        });
    }

    static void forgetEntities(DeferredPackets queue,ClientboundRemoveEntitiesPacket packet){
        for(int id:packet.getEntityIds())queue.journal.supersedeScope(new EntityScope(id));
    }
    static void forgetChunk(DeferredPackets queue,ClientboundForgetLevelChunkPacket packet){
        queue.journal.supersedeScope(new ChunkScope(packet.pos().toLong()));
    }

    void replay(Consumer<Packet<?>> handler){journal.drain(handler);}
    void clear(){journal.clear();lastClock=null;}
}
