package io.github.kelemiao.oleland.sandbox;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;

/** Uses native registries in the joined, disposable test ClientLevel; sends no packets.
 * All fixture bodies are local; only exact, still-owned objects are removed at the end. */
public final class NativeEntityReturnProof {
    private NativeEntityReturnProof() { }
    public record Proof(boolean refused, boolean foreignIntact, boolean healthy, boolean mount) { }
    public static Proof run(Minecraft mc) {
        ClientLevel level=mc.level;
        if(level==null||mc.player==null)throw new IllegalStateException("real joined test world required");
        double x=mc.player.getX(),y=mc.player.getY()+1,z=mc.player.getZ();
        var objects=new ArrayList<ArmorStand>();
        try {
            for(int n=1;n<=4;n++)stand(level,objects,x+n,y,z);
            // Mirror.capture enumerates this same real native structure. Select the collider
            // first, the healthy body last: passing cannot mean it ran before the failure.
            var ordered=new ArrayList<ArmorStand>();
            for(var entity:level.entitiesForRendering())
                for(var fixture:objects)if(entity==fixture)ordered.add(fixture);
            if(ordered.size()!=4)throw new IllegalStateException("fixture bodies not registered in the native render world");
            var vehicle=ordered.get(0);var rider=ordered.get(1);
            var extra=ordered.get(2);var healthy=ordered.get(3);
            if(!rider.startRiding(vehicle,true,false)) throw new IllegalStateException("native initial mount refused");
            healthy.hurtTime=6; healthy.hurtDuration=9;
            double oldX=healthy.getX();
            var src=EntityMirrors.capture(level,mc.player);
            rider.stopRiding();
            level.removeEntity(vehicle.getId(),Entity.RemovalReason.DISCARDED);
            var foreign=new ArmorStand(level,x+5,y,z);
            foreign.setId(vehicle.getId());
            objects.add(foreign);level.addEntity(foreign);
            if(!healthy.startRiding(extra,true,false)) throw new IllegalStateException("native fixture mount refused");
            healthy.setPos(oldX+6,y,z);healthy.hurtTime=1;healthy.hurtDuration=2;
            boolean refused=false;
            try{src.restore(level);}catch(IllegalStateException failure){
                refused=failure.getMessage().startsWith("Incomplete native entity restoration");
                if(!refused)throw failure;
            }
            return new Proof(refused,level.getEntity(vehicle.getId())==foreign && foreign.getX()==x+5 && !foreign.isRemoved(),
                    level.getEntity(healthy.getId())==healthy && healthy.getX()==oldX && healthy.hurtTime==6 && healthy.hurtDuration==9,
                    rider.getVehicle()==null && foreign.getPassengers().isEmpty() && healthy.getVehicle()==null);
        }finally{
            for(int i=objects.size()-1;i>=0;i--){
                var body=objects.get(i);
                if(level.getEntity(body.getId())==body)level.removeEntity(body.getId(),Entity.RemovalReason.DISCARDED);
            }
        }
    }
    private static ArmorStand stand(ClientLevel level,List<ArmorStand> objects,double x,double y,double z){
        var body=new ArmorStand(level,x,y,z);
        if(level.getEntity(body.getId())!=null) throw new IllegalStateException("unexpected fixture id conflict");
        objects.add(body);level.addEntity(body);return body;
    }
}
