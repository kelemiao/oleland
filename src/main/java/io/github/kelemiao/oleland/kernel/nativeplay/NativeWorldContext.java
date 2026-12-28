package io.github.kelemiao.oleland.kernel.nativeplay;

import io.github.kelemiao.oleland.kernel.execution.WorldContext;
import java.io.IOException;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.border.BorderStatus;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;

/** Owner-thread only native overworld context. No world save, seed, RNG, or mod rule load. */
public final class NativeWorldContext {
    private NativeWorldContext(){}

    // Explicit 1.21.11 vanilla gameplay rules; optional feature-gated rules are
    // included only when actually available on both sides. Administrative and
    // command-execution policy is not imported and must remain native default.
    private static final Set<GameRule<?>> SUPPORTED=Set.of(
            GameRules.ADVANCE_TIME,GameRules.ADVANCE_WEATHER,GameRules.ALLOW_ENTERING_NETHER_USING_PORTALS,
            GameRules.BLOCK_DROPS,GameRules.BLOCK_EXPLOSION_DROP_DECAY,GameRules.DROWNING_DAMAGE,
            GameRules.ELYTRA_MOVEMENT_CHECK,GameRules.ENDER_PEARLS_VANISH_ON_DEATH,GameRules.ENTITY_DROPS,
            GameRules.FALL_DAMAGE,GameRules.FIRE_DAMAGE,GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER,
            GameRules.FORGIVE_DEAD_PLAYERS,GameRules.FREEZE_DAMAGE,GameRules.GLOBAL_SOUND_EVENTS,
            GameRules.IMMEDIATE_RESPAWN,GameRules.KEEP_INVENTORY,GameRules.LAVA_SOURCE_CONVERSION,
            GameRules.LIMITED_CRAFTING,GameRules.LOCATOR_BAR,GameRules.MAX_ENTITY_CRAMMING,
            GameRules.MAX_MINECART_SPEED,GameRules.MAX_SNOW_ACCUMULATION_HEIGHT,GameRules.MOB_DROPS,
            GameRules.MOB_EXPLOSION_DROP_DECAY,GameRules.MOB_GRIEFING,GameRules.NATURAL_HEALTH_REGENERATION,
            GameRules.PLAYER_MOVEMENT_CHECK,GameRules.PLAYERS_NETHER_PORTAL_CREATIVE_DELAY,
            GameRules.PLAYERS_NETHER_PORTAL_DEFAULT_DELAY,GameRules.PLAYERS_SLEEPING_PERCENTAGE,
            GameRules.PROJECTILES_CAN_BREAK_BLOCKS,GameRules.PVP,GameRules.RAIDS,GameRules.RANDOM_TICK_SPEED,
            GameRules.REDUCED_DEBUG_INFO,GameRules.RESPAWN_RADIUS,GameRules.SHOW_ADVANCEMENT_MESSAGES,
            GameRules.SHOW_DEATH_MESSAGES,GameRules.SPAWNER_BLOCKS_WORK,GameRules.SPAWN_MOBS,
            GameRules.SPAWN_MONSTERS,GameRules.SPAWN_PATROLS,GameRules.SPAWN_PHANTOMS,
            GameRules.SPAWN_WANDERING_TRADERS,GameRules.SPAWN_WARDENS,GameRules.SPECTATORS_GENERATE_CHUNKS,
            GameRules.SPREAD_VINES,GameRules.TNT_EXPLODES,GameRules.TNT_EXPLOSION_DROP_DECAY,
            GameRules.UNIVERSAL_ANGER,GameRules.WATER_SOURCE_CONVERSION);
    private static final Set<GameRule<?>> DEFAULT_ONLY=Set.of(GameRules.COMMAND_BLOCKS_WORK,
            GameRules.COMMAND_BLOCK_OUTPUT,GameRules.LOG_ADMIN_COMMANDS,GameRules.SEND_COMMAND_FEEDBACK,
            GameRules.MAX_BLOCK_MODIFICATIONS,GameRules.MAX_COMMAND_FORKS,GameRules.MAX_COMMAND_SEQUENCE_LENGTH);

    private static void require(boolean ok,String detail)throws IOException{if(!ok)throw new IOException(detail);}
    private static String id(GameRule<?> rule){return rule.getIdentifier().toString();}
    private static int limit(GameRule<?> rule){
        if(rule==GameRules.RANDOM_TICK_SPEED||rule==GameRules.RESPAWN_RADIUS)return 4096;
        if(rule==GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER||rule==GameRules.MAX_ENTITY_CRAMMING)return 1024;
        if(rule==GameRules.PLAYERS_SLEEPING_PERCENTAGE||rule==GameRules.MAX_MINECART_SPEED)return 1000;
        return 1_000_000;
    }
    private static int minimum(GameRule<?> rule){return rule==GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER?-1:0;}

    private static Map<String,GameRule<?>> available(GameRules rules)throws IOException{
        var found=new TreeMap<String,GameRule<?>>();
        for(var rule:rules.availableRules().toList()){
            if(DEFAULT_ONLY.contains(rule)){
                require(Objects.equals(rules.get(rule),rule.defaultValue()),"Unsupported nondefault administrative rule "+id(rule));
                continue;
            }
            require(SUPPORTED.contains(rule)&&"minecraft".equals(rule.getIdentifier().getNamespace()),"Unsupported game rule "+id(rule));
            require(found.putIfAbsent(id(rule),rule)==null,"Duplicate game rule");
        }
        return found;
    }

    private static <T> WorldContext.Rule captureRule(GameRules rules,GameRule<T> rule)throws IOException{
        T value=rules.get(rule);
        if(value instanceof Boolean bool)return new WorldContext.Rule(id(rule),false,bool?1:0);
        if(value instanceof Integer number){
            require(number>=minimum(rule)&&number<=limit(rule),"Out-of-budget vanilla game rule "+id(rule));
            validateValue(rule,value);
            return new WorldContext.Rule(id(rule),true,number);
        }
        throw new IOException("Unknown native rule value type "+id(rule));
    }

    private static <T> void validateValue(GameRule<T> rule,T value)throws IOException{
        var parsed=rule.deserialize(rule.serialize(value)).result();
        require(parsed.isPresent()&&Objects.equals(parsed.get(),value),"Native rule codec rejected "+id(rule));
    }

    private static <T> T decodeRule(GameRule<T> rule,WorldContext.Rule frame)throws IOException{
        require(id(rule).equals(frame.id()),"Wrong native rule id");
        Object value;
        if(rule.valueClass()==Boolean.class){
            require(!frame.integer(),"Wrong native rule type "+frame.id());
            value=frame.value()==1;
        }else if(rule.valueClass()==Integer.class){
            require(frame.integer()&&frame.value()>=minimum(rule)&&frame.value()<=limit(rule),"Out-of-budget rule "+frame.id());
            value=frame.value();
        }else throw new IOException("Unsupported native rule type");
        T typed=rule.valueClass().cast(value);
        validateValue(rule,typed);
        return typed;
    }

    private static List<WorldContext.Rule> captureRules(GameRules rules)throws IOException{
        var list=new ArrayList<WorldContext.Rule>();
        for(var rule:available(rules).values())list.add(captureRule(rules,rule));
        return List.copyOf(list);
    }

    private static Map<String,GameRule<?>> validateRules(GameRules rules,WorldContext context)throws IOException{
        var available=available(rules);
        require(available.keySet().equals(new TreeSet<>(context.rules().stream().map(WorldContext.Rule::id).toList())),
                "Native supported rule set differs");
        for(var frame:context.rules())decodeRule(available.get(frame.id()),frame);
        return available;
    }

    private static <T> void applyRule(GameRules rules,GameRule<T> rule,WorldContext.Rule frame,MinecraftServer callback)throws IOException{
        rules.set(rule,decodeRule(rule,frame),callback);
    }

    private static void applyRules(GameRules rules,WorldContext context,MinecraftServer callback)throws IOException{
        var available=validateRules(rules,context);
        for(var frame:context.rules())applyRule(rules,available.get(frame.id()),frame,callback);
    }

    /** Actual native owner-boundary observation; caller decides frozen or live tick-end semantics. */
    public static WorldContext capture(ServerLevel level)throws IOException{
        var server=level.getServer();
        require(server.isSameThread()&&level==server.overworld()&&!level.isHandlingTick(),"World context outside owner boundary");
        var data=server.getWorldData();var primary=data.overworldData();
        var access=(NativeWeatherAccess)(Object)level;
        var weather=new WorldContext.Weather(primary.isRaining(),primary.isThundering(),
                primary.getClearWeatherTime(),primary.getRainTime(),primary.getThunderTime(),
                access.oleland$rain(),access.oleland$oldRain(),access.oleland$thunder(),access.oleland$oldThunder());
        var border=level.getWorldBorder();
        require(border.getStatus()==BorderStatus.STATIONARY&&border.getLerpTime()==0&&border.getLerpTarget()==border.getSize(),
                "Moving world border is unsupported");
        var bounds=new WorldContext.Border(border.getCenterX(),border.getCenterZ(),border.getSize(),
                border.getAbsoluteMaxSize(),border.getDamagePerBlock(),border.getSafeZone(),border.getWarningBlocks(),border.getWarningTime());
        try{return new WorldContext(level.getGameTime(),level.getDayTime(),data.getDifficulty().getId(),
                data.isDifficultyLocked(),data.isHardcore(),weather,bounds,captureRules(level.getGameRules()));}
        catch(IllegalArgumentException invalid){throw new IOException("Unsupported native world context",invalid);}
    }

    private static void validateTarget(MinecraftServer server,WorldContext context)throws IOException{
        require(server.isSameThread(),"World context outside simulation thread");
        require(server.getWorldData().isHardcore()==context.hardcore(),"Incompatible native hardcore setting");
        validateRules(server.getWorldData().getGameRules(),context);
    }

    private static void applyWeather(net.minecraft.world.level.storage.ServerLevelData data,WorldContext.Weather weather){
        data.setRaining(weather.raining());data.setThundering(weather.thundering());
        data.setClearWeatherTime(weather.clearTime());data.setRainTime(weather.rainTime());data.setThunderTime(weather.thunderTime());
    }

    /** Before a fresh receiver creates its levels or activates archived chunk ticks. */
    public static void prepare(MinecraftServer server,WorldContext context)throws IOException{
        validateTarget(server,context);
        var data=server.getWorldData();var level=data.overworldData();
        level.setGameTime(context.gameTime());level.setDayTime(context.dayTime());
        data.setDifficulty(Difficulty.byId(context.difficulty()));data.setDifficultyLocked(context.difficultyLocked());
        applyWeather(level,context.weather());applyRules(data.getGameRules(),context,null);
        var border=context.border();
        level.setLegacyWorldBorderSettings(Optional.of(new WorldBorder.Settings(border.centerX(),border.centerZ(),
                border.damagePerBlock(),border.safeZone(),border.warningBlocks(),border.warningTime(),
                border.size(),0,border.size())));
    }

    /** Dedicated startup may apply its default difficulty and border. Reapply
     * only these explicitly validated fields once after native levels exist,
     * before readiness and before any player is admitted or any simulation step. */
    public static void restore(MinecraftServer server,WorldContext context)throws IOException{
        validateTarget(server,context);
        var level=server.overworld();var clock=server.tickRateManager();
        require(clock.isFrozen()&&!clock.isSteppingForward()&&level!=null&&!level.isHandlingTick(),
                "Expected frozen new overworld");
        require(level.getGameTime()==context.gameTime(),"World time advanced before context restore");
        server.setDifficulty(Difficulty.byId(context.difficulty()),true);
        server.setDifficultyLocked(context.difficultyLocked());
        applyRules(level.getGameRules(),context,server);
        level.setDayTime(context.dayTime());
        var weather=context.weather();applyWeather(server.getWorldData().overworldData(),weather);
        level.setRainLevel(weather.rain());level.setThunderLevel(weather.thunder());
        var access=(NativeWeatherAccess)(Object)level;
        access.oleland$oldRain(weather.oldRain());access.oleland$oldThunder(weather.oldThunder());
        var bounds=context.border();var border=level.getWorldBorder();
        border.setAbsoluteMaxSize(bounds.absoluteMaxSize());border.setCenter(bounds.centerX(),bounds.centerZ());
        border.setSize(bounds.size());border.setDamagePerBlock(bounds.damagePerBlock());border.setSafeZone(bounds.safeZone());
        border.setWarningBlocks(bounds.warningBlocks());border.setWarningTime(bounds.warningTime());
        verify(level,context);
    }

    public static void verify(ServerLevel level,WorldContext expected)throws IOException{
        var actual=capture(level);
        if(!expected.equals(actual))throw new IOException("Native world context readback differs");
    }
}
