package io.github.kelemiao.oleland.bridge;

import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.gamerules.GameRules;

/** Explicit synthetic native game loot operation. On targets the fixture performs
 * future consumer calls only; only source primes an already instantiated stream. */
final class NamedRandomFixture {
    static final ChunkPos WEST=new ChunkPos(-33,42),EAST=new ChunkPos(-32,42);
    private static final BlockPos GRAVEL=WEST.getBlockAt(8,64,8);
    static void register(){
        ServerLifecycleEvents.SERVER_STARTING.register(s->{if(FabricBridge.awaited.isEmpty())FabricBridge.awaited=List.of(WEST,EAST);});
        ServerLifecycleEvents.SERVER_STARTED.register(s->{
            if(FabricBridge.rejected)return;
            s.tickRateManager().setFrozen(true);var level=s.overworld();
            level.getGameRules().set(GameRules.SPAWN_MOBS,false,s);
            level.getGameRules().set(GameRules.RANDOM_TICK_SPEED,0,s);
            for(var pos:FabricBridge.awaited){level.setChunkForced(pos.x,pos.z,true);level.getChunk(pos.x,pos.z);}
            if(!FabricBridge.restoring){
                level.setBlock(GRAVEL.below(),Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
                level.setBlock(GRAVEL,Blocks.GRAVEL.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                StringBuilder primes=new StringBuilder();
                for(int i=0;i<37;i++)primes.append(nativeDrop(level));
                if(primes.length()!=37)throw new AssertionError("lost native loot");
                System.out.println("RNG_NATIVE_PRIMED "+primes);
            }
            long[] last={level.getGameTime()};int[] relative={0};
            ServerTickEvents.END_SERVER_TICK.register(host->{
                if(!FabricBridge.ready||FabricBridge.rejected||host!=s||level.getGameTime()==last[0])return;
                if(level.getGameTime()!=last[0]+1)throw new AssertionError("Non-unit native loot fixture tick");
                last[0]=level.getGameTime();
                var row=new StringBuilder();
                for(int i=0;i<5;i++)row.append(nativeDrop(level));
                System.out.println("RNG_NATIVE_DROP +"+(++relative[0])+" "+row);
            });
        });
    }
    private static char nativeDrop(ServerLevel level){
        var actual=level.getBlockState(GRAVEL);
        if(!actual.is(Blocks.GRAVEL))throw new AssertionError("native gravel missing");
        // This is the actual vanilla loot operation with a normal iron shovel.
        // Not spawning item scatter: those other random streams are intentionally unknown.
        var drops=Block.getDrops(actual,level,GRAVEL,null,null,new ItemStack(Items.IRON_SHOVEL));
        if(drops.size()!=1||drops.getFirst().getCount()!=1)throw new AssertionError("unexpected native gravel loot "+drops);
        var item=drops.getFirst();
        if(item.is(Items.FLINT))return 'F';
        if(item.is(Items.GRAVEL))return 'G';
        throw new AssertionError("unexpected native gravel result "+item);
    }
}
