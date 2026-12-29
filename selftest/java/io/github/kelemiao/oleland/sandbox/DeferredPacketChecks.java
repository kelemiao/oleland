package io.github.kelemiao.oleland.sandbox;

import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/** Dev-only native packet fixtures on the render thread with actual mixins applied.
 * No packet is handled by a live listener and no world is changed here.
 */
public final class DeferredPacketChecks {
    private static void require(boolean ok,String what){if(!ok)throw new AssertionError("return journal: "+what);}
    private static List<Packet<?>> drain(DeferredPackets q){
        var packets=new ArrayList<Packet<?>>();q.replay(packets::add);return packets;
    }

    /** Real native replay against the isolated smoke client's installed listener, including the sign GUI.
     * Only touches an empty client-side cell. Vanilla closing the editor may send its ordinary packet
     * to our fresh loopback server; SmokeTest independently checks that this server cell is still air.
     */
    public static BlockPos actualSignEditor(net.minecraft.client.Minecraft mc){
        var listener=mc.getConnection();
        if(listener==null || !(listener.getConnection().getRemoteAddress() instanceof java.net.InetSocketAddress endpoint)
                || endpoint.getAddress()==null || !endpoint.getAddress().isLoopbackAddress() || mc.screen!=null)
            throw new IllegalStateException("requires the unobstructed isolated loopback test client");
        var pos=mc.player.blockPosition().above(4);
        var original=mc.level.getBlockState(pos);
        require(original.is(Blocks.AIR) && mc.level.getBlockEntity(pos)==null,"fixture cell must start empty");
        var q=new DeferredPackets();
        var sign=new ClientboundBlockUpdatePacket(pos,Blocks.OAK_SIGN.defaultBlockState());
        var open=new ClientboundOpenSignEditorPacket(pos,true);
        var glass=new ClientboundBlockUpdatePacket(pos,Blocks.GLASS.defaultBlockState());
        q.keep(sign);q.keep(open);q.keep(glass);
        boolean[] opened={false};
        try{
            q.replay(packet->{
                if(packet instanceof ClientboundBlockUpdatePacket update)update.handle(listener);
                else if(packet instanceof ClientboundOpenSignEditorPacket editor){
                    editor.handle(listener);
                    opened[0]=mc.screen instanceof net.minecraft.client.gui.screens.inventory.SignEditScreen;
                }
            });
            require(opened[0] && mc.level.getBlockState(pos).is(Blocks.GLASS),"native sign editor did not open before glass");
        }finally{
            if(mc.screen instanceof net.minecraft.client.gui.screens.inventory.SignEditScreen)mc.setScreen(null);
            new ClientboundBlockUpdatePacket(pos,original).handle(listener);
        }
        return pos;
    }
    public static String verify(){
        var q=new DeferredPackets();
        var first=new ClientboundMoveEntityPacket.Pos(7,(short)100,(short)0,(short)0,true);
        var second=new ClientboundMoveEntityPacket.Pos(7,(short)20,(short)0,(short)0,true);
        q.keep(first);q.keep(second);
        require(drain(q).equals(List.of(first,second)),"relative deltas collapsed");
        var absolute=new ClientboundEntityPositionSyncPacket(7,new PositionMoveRotation(new Vec3(1,2,3),Vec3.ZERO,0,0),true);
        q.keep(first);q.keep(absolute);q.keep(second);
        require(drain(q).equals(List.of(absolute,second)),"absolute motion supersession or remaining delta");

        q.keep(new ClientboundSetEquipmentPacket(7,List.of(Pair.of(EquipmentSlot.MAINHAND,new ItemStack(Items.STICK)))));
        q.keep(new ClientboundSetEquipmentPacket(7,List.of(Pair.of(EquipmentSlot.OFFHAND,new ItemStack(Items.TORCH)))));
        var gear=drain(q);
        require(gear.size()==1 && gear.getFirst() instanceof ClientboundSetEquipmentPacket equipment
                && equipment.getSlots().size()==2
                && equipment.getSlots().stream().anyMatch(s->s.getFirst()==EquipmentSlot.MAINHAND && s.getSecond().is(Items.STICK))
                && equipment.getSlots().stream().anyMatch(s->s.getFirst()==EquipmentSlot.OFFHAND && s.getSecond().is(Items.TORCH)),
                "lost partial equipment update");

        var effect=new ClientboundUpdateMobEffectPacket(7,new MobEffectInstance(MobEffects.SPEED,100),false);
        var remove=new ClientboundRemoveEntitiesPacket(7);
        q.keep(effect);q.keep(first);
        DeferredPackets.forgetEntities(q,remove);q.keep(remove);
        require(drain(q).equals(List.of(remove)),"retired entity retained effect or delta");

        BlockPos pos=new BlockPos(3,64,-8);
        var one=new ClientboundBlockUpdatePacket(pos,Blocks.STONE.defaultBlockState());
        var event=new ClientboundBlockEventPacket(pos,Blocks.STONE,0,0);
        var two=new ClientboundBlockUpdatePacket(pos,Blocks.GLASS.defaultBlockState());
        q.keep(one);q.keep(event);q.keep(two);
        require(drain(q).equals(List.of(one,event,two)),"block-event dependency was reordered");
        var boundary=new BlockPos(15,64,-8);
        var neighbor=new BlockPos(16,64,-8);
        var priorNeighbor=new ClientboundBlockUpdatePacket(neighbor,Blocks.STONE.defaultBlockState());
        var laterNeighbor=new ClientboundBlockUpdatePacket(neighbor,Blocks.GLASS.defaultBlockState());
        var crossEvent=new ClientboundBlockEventPacket(boundary,Blocks.PISTON,0,0);
        q.keep(priorNeighbor);q.keep(crossEvent);q.keep(laterNeighbor);
        var neighborUnload=new ClientboundForgetLevelChunkPacket(new ChunkPos(neighbor));
        DeferredPackets.forgetChunk(q,neighborUnload);q.keep(neighborUnload);
        require(drain(q).equals(List.of(priorNeighbor,crossEvent,neighborUnload)),"boundary event lost neighbouring prerequisite");
        q.keep(one);q.keep(two);
        var unload=new ClientboundForgetLevelChunkPacket(new ChunkPos(pos));
        DeferredPackets.forgetChunk(q,unload);q.keep(unload);
        require(drain(q).equals(List.of(unload)),"unloaded chunk retained earlier block state");
        // Vanilla opens the editor against the sign currently at pos, not the later replacement.
        // Its packet carries no block payload, so a journal must not reduce the prefix away.
        var sign = new ClientboundBlockUpdatePacket(pos, Blocks.OAK_SIGN.defaultBlockState());
        var openSign = new ClientboundOpenSignEditorPacket(pos, true);
        q.keep(sign); q.keep(openSign); q.keep(two);
        require(drain(q).equals(List.of(sign,openSign,two)), "opaque sign editor lost preceding sign state");
        // A subsequent despawn must not discard an earlier entity state seen by an unclassified native handler.
        q.keep(effect); q.keep(openSign); q.keep(first);
        DeferredPackets.forgetEntities(q,remove); q.keep(remove);
        require(drain(q).equals(List.of(effect,openSign,remove)), "retiring entity lost state sealed by a dependency");
        var priorTime = new ClientboundSetTimePacket(10L,10L,true);
        var finalTime = new ClientboundSetTimePacket(20L,20L,false);
        q.keep(priorTime); q.keep(openSign); q.keep(finalTime);
        require(drain(q).equals(List.of(priorTime,openSign,finalTime))
                && !q.lastClockObservation(priorTime) && q.lastClockObservation(finalTime),
                "time dependency or final-clock catch-up ownership");
        q.clear();
        require(!q.lastClockObservation(finalTime), "retired clock survived clear");
        require(drain(q).isEmpty(),"duplicate replay");
        return "native relative/absolute movement, equipment merge, retired entity effect/chunk, block-event order, one-shot replay";
    }
}
