package io.github.kelemiao.oleland.bridge;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.ticks.*;

final class PhaseObserveFixture {
    static void register(){
        boolean[] planted={false};
        ServerTickEvents.END_SERVER_TICK.register(s->{
            if(s.getPlayerList().getPlayers().size()!=1||!s.tickRateManager().isFrozen())return;
            if(planted[0]){
                var player=s.getPlayerList().getPlayers().getFirst();
                if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of("oleland-phase-observe.uuid"))
                        &&s.getTickCount()%5==0
                        &&net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player,
                        io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.Reply.TYPE))
                    net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                        io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.Reply.denied(1234,
                        io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.Status.BUDGET));
                return;
            }
            var p=s.getPlayerList().getPlayers().getFirst();var l=p.level();var center=p.chunkPosition();
            if(center.x!=-1||center.z!=-1)return;
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                if(!l.getChunkSource().isPositionTicking(new ChunkPos(center.x+dx,center.z+dz).toLong()))return;
            planted[0]=true;
            int flags=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE;
            l.getGameRules().set(GameRules.SPAWN_MOBS,false,s);
            var a=new BlockPos(-1,64,-8);var b=new BlockPos(0,64,-8);var water=new BlockPos(-3,64,-9);var piston=new BlockPos(-5,64,-10);
            l.setBlock(a,Blocks.OBSERVER.defaultBlockState(),flags);l.setBlock(b,Blocks.OBSERVER.defaultBlockState(),flags);
            l.setBlock(water,Blocks.WATER.defaultBlockState(),flags);
            l.setBlock(piston,Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING,Direction.EAST),flags);
            var scope=new net.minecraft.world.level.levelgen.structure.BoundingBox(-32,l.getMinY(),-32,15,l.getMaxY(),15);
            l.getBlockTicks().clearArea(scope);l.getFluidTicks().clearArea(scope);
            ((io.github.kelemiao.oleland.bridge.mixin.PendingBlockEventsAccessor)l).olelandBridge$pendingEvents().clear();
            long gt=l.getGameTime();
            // Actual scheduler receives opposite-to-chunk order and a genuine pending piston event.
            // These test-only explicitly known scheduling sequence values give an independent oracle.
            l.getBlockTicks().schedule(new ScheduledTick<>(Blocks.OBSERVER,b,gt+6000,TickPriority.HIGH,10001));
            l.getBlockTicks().schedule(new ScheduledTick<>(Blocks.OBSERVER,a,gt+6000,TickPriority.HIGH,10002));
            l.getFluidTicks().schedule(new ScheduledTick<>(Fluids.WATER,water,gt+7000,TickPriority.NORMAL,10003));
            l.blockEvent(piston,Blocks.PISTON,0,Direction.EAST.get3DDataValue());
            l.setBlock(new BlockPos(-2,-59,-12),Blocks.EMERALD_BLOCK.defaultBlockState(),flags);
            System.out.println("FIXTURE actual frozen owner phase GT="+gt+" 2 block / 1 fluid / 1 event; no client writes");
        });
    }
}
