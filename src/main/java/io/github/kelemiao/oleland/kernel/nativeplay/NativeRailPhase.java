package io.github.kelemiao.oleland.kernel.nativeplay;

import java.io.IOException;
import java.util.Set;
import net.minecraft.nbt.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.minecart.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.RailShape;

/** Authoritative native minecart handoff, deliberately restricted to dry flat vanilla rails,
 * with no passengers, portals, loot RNG or experimental movement state. */
public final class NativeRailPhase {
    private NativeRailPhase(){}
    public static final String KEY="railPhase";
    private static final Set<String> CARTS=Set.of("minecraft:minecart","minecraft:chest_minecart","minecraft:hopper_minecart");
    private static void require(boolean ok,String why)throws IOException{if(!ok)throw new IOException("Native rail phase: "+why);}
    public static boolean supported(Entity entity){
        return entity.getType()==EntityType.MINECART||entity.getType()==EntityType.CHEST_MINECART||entity.getType()==EntityType.HOPPER_MINECART;
    }
    public static boolean supported(CompoundTag entity){return CARTS.contains(entity.getStringOr("id",""));}

    /** Scope includes the native rail at the current position, no imposed replacement movement. */
    private static AbstractMinecart checked(Entity entity)throws IOException{
        require(supported(entity)&&entity instanceof AbstractMinecart,"unsupported minecart type");
        var cart=(AbstractMinecart)entity;
        require(cart.level() instanceof ServerLevel,"no native owner");
        var level=(ServerLevel)cart.level();
        require(level.getServer().isSameThread()&&!level.isHandlingTick(),"not at owner boundary");
        require(cart.getBehavior().getClass()==OldMinecartBehavior.class&&!AbstractMinecart.useExperimentalMovement(level),"experimental rail movement");
        for(var owner:footprint(cart.position()))
            require(level.getChunkSource().getChunkNow(owner.x,owner.z)!=null,"rail neighborhood unavailable");
        require(cart.isAlive()&&!cart.isRemoved()&&!cart.isPassenger()&&!cart.isVehicle()
                &&!cart.noPhysics&&!cart.isNoGravity()&&!cart.isInWater()&&!cart.isInLava()&&!cart.isInPowderSnow
                &&!cart.wasInPowderSnow&&cart.getTicksFrozen()==0&&!cart.isOnFire()&&!cart.isInWall()
                &&cart.portalProcess==null&&cart.getPortalCooldown()==0,"linked or unsupported rail environment");
        if(cart instanceof AbstractMinecartContainer box)
            require(box.getContainerLootTable()==null,"unresolved loot table requires original RNG");
        // Vanilla's old rail movement clamps per-tick *displacement* to 0.4 while
        // powered rail acceleration can accumulate larger stored momentum. Entity.load
        // preserves components through 10.0; beyond that it silently replaces each by zero.
        // Require an actually lossless native reload, not an artificial displacement clamp.
        require(serializableMotion(cart.getDeltaMovement()),"nonportable native rail momentum");
        var pos=cart.getCurrentBlockPosOrRailBelow();
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        require(chunk!=null,"rail not loaded");
        var state=chunk.getBlockState(pos);
        require((state.is(Blocks.RAIL)||state.is(Blocks.POWERED_RAIL)||state.is(Blocks.DETECTOR_RAIL)||state.is(Blocks.ACTIVATOR_RAIL))
                &&state.getFluidState().isEmpty(),"not a dry supported vanilla rail");
        var shape=state.getValue(((BaseRailBlock)state.getBlock()).getShapeProperty());
        require(shape==RailShape.EAST_WEST||shape==RailShape.NORTH_SOUTH,"only straight flat rail phase supported");
        return cart;
    }

    // A current cart footprint and neighboring block interaction may straddle a chunk
    // boundary. No promise is made after it travels out of the captured rail corridor.
    private static Set<ChunkPos> footprint(Vec3 pos){
        var low=new ChunkPos(BlockPos.containing(pos.x-2,pos.y,pos.z-2));
        var high=new ChunkPos(BlockPos.containing(pos.x+2,pos.y,pos.z+2));
        var all=new java.util.HashSet<ChunkPos>();
        for(int x=low.x;x<=high.x;x++)for(int z=low.z;z<=high.z;z++)all.add(new ChunkPos(x,z));
        return all;
    }
    public static void requireArchiveCoverage(CompoundTag entity,Set<ChunkPos> owners)throws IOException{
        var pos=entity.read("Pos",Vec3.CODEC).orElseThrow(()->new IOException("Missing native rail position"));
        require(Double.isFinite(pos.lengthSqr())&&Math.abs(pos.x)<30000000&&Math.abs(pos.z)<30000000
                &&owners.containsAll(footprint(pos)),"current interaction neighborhood outside captured chunks");
    }

    /** Missing native transient properties are explicit, not inferred from coordinates. */
    public static CompoundTag capture(Entity entity)throws IOException{
        var cart=checked(entity);
        var out=new CompoundTag();out.putBoolean("onRails",cart.isOnRails());
        out.putInt("hurtTime",cart.getHurtTime());out.putInt("hurtDir",cart.getHurtDir());out.putFloat("damage",cart.getDamage());
        validateMetadata(out);
        return out;
    }
    public static void validateMetadata(CompoundTag phase)throws IOException{
        require(phase.keySet().equals(Set.of("onRails","hurtTime","hurtDir","damage"))
                &&phase.get("onRails") instanceof ByteTag b&&(b.byteValue()==0||b.byteValue()==1)
                &&phase.get("hurtTime") instanceof IntTag h&&h.intValue()>=0&&h.intValue()<=10
                &&phase.get("hurtDir") instanceof IntTag d&&(d.intValue()==1||d.intValue()==-1)
                &&phase.get("damage") instanceof FloatTag f&&Float.isFinite(f.floatValue())&&f.floatValue()>=-1&&f.floatValue()<=40,
                "invalid transient rail metadata");
    }

    /** Reject missing phase or a latent randomized container before the target can start. */
    private static boolean serializableMotion(Vec3 motion){
        return Double.isFinite(motion.lengthSqr())&&Math.abs(motion.x)<=10&&Math.abs(motion.y)<=10&&Math.abs(motion.z)<=10;
    }
    public static void validateArchive(CompoundTag entity,CompoundTag metadata)throws IOException{
        require(supported(entity),"unsupported rail archive type");
        require(serializableMotion(entity.read("Motion",Vec3.CODEC).orElseThrow(()->new IOException("Missing native rail momentum"))),"nonportable native rail momentum");
        require(!entity.contains("LootTable")&&!entity.contains("LootTableSeed")&&!entity.contains("Passengers")
                &&entity.getIntOr("PortalCooldown",0)==0&&!entity.getBooleanOr("NoGravity",false),"unsupported linked, portal or loot state");
        if("minecraft:hopper_minecart".equals(entity.getStringOr("id","")))
            require(entity.get("Enabled") instanceof ByteTag flag&&(flag.byteValue()==0||flag.byteValue()==1),"missing native hopper enabled flag");
        validateMetadata(metadata);
    }
    public static void restore(Entity entity,CompoundTag phase)throws IOException{
        validateMetadata(phase);var cart=checked(entity);
        cart.setOnRails(phase.getBooleanOr("onRails",false));
        cart.setHurtTime(phase.getIntOr("hurtTime",0));cart.setHurtDir(phase.getIntOr("hurtDir",1));cart.setDamage(phase.getFloatOr("damage",0));
        require(capture(entity).equals(phase),"native transient rail readback changed");
    }
}
