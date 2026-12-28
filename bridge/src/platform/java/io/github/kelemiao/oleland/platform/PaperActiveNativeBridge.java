package io.github.kelemiao.oleland.platform;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePaperPhase;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.border.BorderStatus;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;

/** Paper 1.21.11 #133, compiled against the launcher-manifest-pinned native
 * runtime. No private field mutation: native setters/queue insertion only;
 * private event/old-weather fields are read-only exact-version proof. */
public final class PaperActiveNativeBridge implements PaperActiveAccess {
    private static final Set<String> ADMIN=Set.of("minecraft:command_blocks_work","minecraft:command_block_output",
            "minecraft:log_admin_commands","minecraft:send_command_feedback","minecraft:max_block_modifications",
            "minecraft:max_command_forks","minecraft:max_command_sequence_length");
    private final Field events,oldRain,oldThunder;
    public PaperActiveNativeBridge()throws ReflectiveOperationException{
        events=ServerLevel.class.getDeclaredField("blockEvents");events.setAccessible(true);
        oldRain=Level.class.getDeclaredField("oRainLevel");oldRain.setAccessible(true);
        oldThunder=Level.class.getDeclaredField("oThunderLevel");oldThunder.setAccessible(true);
    }
    private static void require(boolean ok,String why)throws IOException{if(!ok)throw new IOException(why);}
    private static ServerLevel owner(World world)throws IOException{
        var level=((CraftWorld)world).getHandle();var server=level.getServer();var clock=server.tickRateManager();
        require(server.isSameThread()&&level==server.overworld()&&!level.isHandlingTick()
                &&clock.isFrozen()&&!clock.isSteppingForward()&&world.getPlayers().isEmpty(),"No frozen no-player Paper native owner boundary");
        return level;
    }
    private static Map<String,GameRule<?>> nativeRules(GameRules rules)throws IOException{
        var found=new TreeMap<String,GameRule<?>>();
        for(var rule:rules.availableRules().toList()){
            String id=rule.getIdentifier().toString();
            require(id.startsWith("minecraft:"),"Nonvanilla native rule");
            if(ADMIN.contains(id)){require(Objects.equals(rules.get(rule),rule.defaultValue()),"Nondefault admin rule");continue;}
            require(found.putIfAbsent(id,rule)==null,"Duplicate native rule");
        }
        return found;
    }
    private static <T> WorldContext.Rule captureRule(GameRules rules,GameRule<T> rule)throws IOException{
        var value=rules.get(rule);String id=rule.getIdentifier().toString();
        if(value instanceof Integer i)return new WorldContext.Rule(id,true,i);
        if(value instanceof Boolean b)return new WorldContext.Rule(id,false,b?1:0);
        throw new IOException("Unsupported actual native rule type "+id);
    }
    private static <T> T decodeRule(GameRule<T> rule,WorldContext.Rule value)throws IOException{
        require(rule.getIdentifier().toString().equals(value.id()),"Wrong native rule id");
        Object raw;
        if(rule.valueClass()==Boolean.class){require(!value.integer(),"Wrong boolean native rule");raw=value.value()!=0;}
        else if(rule.valueClass()==Integer.class){require(value.integer(),"Wrong integer native rule");raw=value.value();}
        else throw new IOException("Unsupported native rule type");
        T cast=rule.valueClass().cast(raw);
        require(rule.deserialize(rule.serialize(cast)).result().filter(cast::equals).isPresent(),"Native rule codec refused "+value.id());
        return cast;
    }
    private static <T> void setRule(ServerLevel level,GameRules rules,GameRule<T> rule,WorldContext.Rule value)throws IOException{
        rules.set(rule,decodeRule(rule,value),level);
    }
    private WorldContext context(ServerLevel level)throws Exception{
        var data=level.serverLevelData;
        var rules=new ArrayList<WorldContext.Rule>();var nativeRules=level.getGameRules();
        for(var rule:nativeRules(nativeRules).values())rules.add(captureRule(nativeRules,rule));
        var border=level.getWorldBorder();require(border.getStatus()==BorderStatus.STATIONARY
                &&border.getLerpTime()==0&&border.getLerpTarget()==border.getSize(),"Actual Paper moving border unsupported");
        var weather=new WorldContext.Weather(data.isRaining(),data.isThundering(),data.getClearWeatherTime(),data.getRainTime(),data.getThunderTime(),
                level.rainLevel,oldRain.getFloat(level),level.thunderLevel,oldThunder.getFloat(level));
        return new WorldContext(level.getGameTime(),level.getDayTime(),data.getDifficulty().getId(),data.isDifficultyLocked(),data.isHardcore(),
                weather,new WorldContext.Border(border.getCenterX(),border.getCenterZ(),border.getSize(),border.getAbsoluteMaxSize(),
                border.getDamagePerBlock(),border.getSafeZone(),border.getWarningBlocks(),border.getWarningTime()),rules);
    }
    @Override public void restoreBeforeLoad(World world,int x,int z,WorldContext desired)throws Exception{
        var level=owner(world);require(PaperActivePlan.remoteChunk(x,z)&&PaperActivePlan.deterministicContext(desired)
                &&level.getChunkSource().getChunkNow(x,z)==null&&!world.isChunkLoaded(x,z),"Archived chunk loaded before frozen clock restore");
        var rules=level.getGameRules();var available=nativeRules(rules);
        require(available.keySet().equals(new TreeSet<>(desired.rules().stream().map(WorldContext.Rule::id).toList())),"Native Paper rule set differs");
        for(var frame:desired.rules())decodeRule(available.get(frame.id()),frame);
        var data=level.serverLevelData;
        require(data.isHardcore()==desired.hardcore(),"Native Paper hardcore differs");
        // This is a fresh no-player level and imported chunk does not yet exist in memory.
        // Native saved ticks are unpacked relative to this restored clock on activation.
        data.setGameTime(desired.gameTime());level.setDayTime(desired.dayTime());
        world.setDifficulty(org.bukkit.Difficulty.getByValue(desired.difficulty()));
        data.setDifficultyLocked(desired.difficultyLocked());
        for(var frame:desired.rules())setRule(level,rules,available.get(frame.id()),frame);
        var weather=desired.weather();data.setRaining(false);data.setThundering(false);
        data.setClearWeatherTime(weather.clearTime());data.setRainTime(weather.rainTime());data.setThunderTime(weather.thunderTime());
        level.setRainLevel(0);level.setThunderLevel(0);
        var border=level.getWorldBorder();var bounds=desired.border();
        border.setAbsoluteMaxSize(bounds.absoluteMaxSize());border.setCenter(bounds.centerX(),bounds.centerZ());border.setSize(bounds.size());
        border.setDamagePerBlock(bounds.damagePerBlock());border.setSafeZone(bounds.safeZone());border.setWarningBlocks(bounds.warningBlocks());border.setWarningTime(bounds.warningTime());
        require(desired.equals(context(level)),"Native Paper context readback differs before chunk activation: "+context(level));
    }
    @Override public boolean ticking(World world,int x,int z)throws Exception{
        var level=owner(world);return level.getChunkSource().isPositionTicking(ChunkPos.asLong(x,z))&&level.getChunkSource().getChunkNow(x,z)!=null;
    }
    private List<PaperActivePlan.Event> actualEvents(ServerLevel level,int x,int z)throws Exception{
        var result=new ArrayList<PaperActivePlan.Event>();
        var queue=(Iterable<?>)events.get(level);
        for(Object item:queue){
            require(item instanceof BlockEventData,"Wrong native event queue ABI");var event=(BlockEventData)item;var pos=event.pos();
            if(pos.getX()>>4!=x||pos.getZ()>>4!=z)continue;
            result.add(new PaperActivePlan.Event(pos.getX(),pos.getY(),pos.getZ(),BuiltInRegistries.BLOCK.getKey(event.block()).toString(),event.paramA(),event.paramB()));
        }
        require(result.size()<=PaperActivePlan.MAX_EVENTS,"Native event budget");return List.copyOf(result);
    }
    @Override public PaperActivePlan.Reading restoreEvents(World world,int x,int z,List<PaperActivePlan.Event> expected)throws Exception{
        var level=owner(world);require(ticking(world,x,z)&&actualEvents(level,x,z).isEmpty(),"Archived native event queue already active");
        for(var event:expected){
            require(event.x()>>4==x&&event.z()>>4==z,"Wrong active event chunk");
            level.blockEvent(new BlockPos(event.x(),event.y(),event.z()),BuiltInRegistries.BLOCK.getValue(Identifier.parse(event.block())),event.a(),event.b());
        }
        require(actualEvents(level,x,z).equals(expected),"Native Paper event queue changed on insertion");
        return read(world,x,z);
    }
    @Override public PaperActivePlan.Reading read(World world,int x,int z)throws Exception{
        var level=owner(world);require(ticking(world,x,z),"Actual native Paper chunk not ticking");
        for(var entity:level.getAllEntities())if(entity.chunkPosition().x==x&&entity.chunkPosition().z==z)
            throw new IOException("Unexpected active native entity in bounded chunk");
        var chunk=level.getChunkSource().getChunkNow(x,z);var tag=SerializableChunkData.copyOf(level,chunk).write();
        // Normal native persistence writes previous progress; compare actual current simulation endpoint.
        for(var raw:tag.getListOrEmpty("block_entities")){
            var saved=(CompoundTag)raw;if(!"minecraft:piston".equals(saved.getStringOr("id","")))continue;
            var pos=new BlockPos(saved.getInt("x").orElseThrow(),saved.getInt("y").orElseThrow(),saved.getInt("z").orElseThrow());
            require(chunk.getBlockEntities().get(pos) instanceof PistonMovingBlockEntity,"Missing actual native piston");
            var moving=(PistonMovingBlockEntity)chunk.getBlockEntities().get(pos);saved.putFloat("progress",moving.getProgress(1.0F));
        }
        var proof=NativePaperPhase.analyze(tag,level.registryAccess(),x,z,level.getGameTime(),actualEvents(level,x,z),false,level);
        return new PaperActivePlan.Reading(proof,context(level));
    }
}