package io.github.kelemiao.oleland.bridge;

import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.vehicle.minecart.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.gamerules.GameRules;

final class RailPhaseFixture {
    static void register(){
        var west=new ChunkPos(-33,42);var east=new ChunkPos(-32,42);
        ServerLifecycleEvents.SERVER_STARTING.register(s->FabricBridge.awaited=List.of(west,east));
        ServerLifecycleEvents.SERVER_STARTED.register(s->{
            if(FabricBridge.rejected||FabricBridge.restoring)return;
            var l=s.overworld();s.tickRateManager().setFrozen(true);
            l.getGameRules().set(GameRules.SPAWN_MOBS,false,s);l.getGameRules().set(GameRules.RANDOM_TICK_SPEED,0,s);
            for(var c:FabricBridge.awaited){l.setChunkForced(c.x,c.z,true);l.getChunk(c.x,c.z);}
            int flags=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE;
            List<EntityType<? extends AbstractMinecart>> types=List.of(EntityType.MINECART,EntityType.CHEST_MINECART,EntityType.HOPPER_MINECART);
            var entities=new ArrayList<AbstractMinecart>();
            for(int i=0;i<types.size();i++){
                int z=675+5*i;
                for(int x=-526;x<=-498;x++){
                    var p=new BlockPos(x,64,z);
                    l.setBlock(p.below(),Blocks.REDSTONE_BLOCK.defaultBlockState(),flags);
                    if(i==2&&x==-508)
                        l.setBlock(p,Blocks.ACTIVATOR_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE,RailShape.EAST_WEST)
                                .setValue(PoweredRailBlock.POWERED,true),flags);
                    else if(i==1&&x==-509)
                        l.setBlock(p,Blocks.DETECTOR_RAIL.defaultBlockState().setValue(DetectorRailBlock.SHAPE,RailShape.EAST_WEST),flags);
                    else l.setBlock(p,Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE,RailShape.EAST_WEST)
                            .setValue(PoweredRailBlock.POWERED,true),flags);
                }
                var cart=types.get(i).create(l,EntitySpawnReason.COMMAND);
                if(cart==null)throw new AssertionError("missing native cart");
                cart.setUUID(new UUID(0x51a1,i+1));cart.setPos(-515.8,64.0625,z+.5);cart.setDeltaMovement(.33,0,0);
                cart.setHurtTime(9);cart.setHurtDir(-1);cart.setDamage(12.5F);
                if(cart instanceof MinecartChest chest)chest.setItem(7,new ItemStack(Items.IRON_INGOT,19));
                if(cart instanceof MinecartHopper hopper)hopper.setItem(0,new ItemStack(Items.COPPER_INGOT,3));
                if(!l.addFreshEntity(cart))throw new AssertionError("native cart spawn failed");
                entities.add(cart);
            }
            // The hopper must actually pull items from the block inventory along its route.
            var supply=new BlockPos(-510,65,685);
            l.setBlock(supply,Blocks.CHEST.defaultBlockState(),flags);
            ((ChestBlockEntity)l.getBlockEntity(supply)).setItem(0,new ItemStack(Items.COPPER_INGOT,13));
            long start=l.getGameTime();
            ServerTickEvents.END_SERVER_TICK.register(host->{
                // Negative authority test AFTER the successful timeline, not a forged archive.
                if(l.getGameTime()==start+23 && !entities.getFirst().isNoGravity()){
                    entities.getFirst().setNoGravity(true);
                    System.out.println("FIXTURE live native unsupported no-gravity minecart introduced at +23");
                }
            });
            System.out.println("FIXTURE actual normal/chest/hopper rail carts, native damage cooldown, real supply chest");
        });
    }
}
