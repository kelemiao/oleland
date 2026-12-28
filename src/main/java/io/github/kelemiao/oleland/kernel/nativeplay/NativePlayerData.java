package io.github.kelemiao.oleland.kernel.nativeplay;

import io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot;

import java.io.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/**
 * Native, explicitly tagged gameplay data inside PlayerSnapshot's bounded NBT payload.
 * Legacy inventory-only frames remain readable. A legacy bridge's exact inventory
 * re-encoding check rejects this extension, rather than silently importing less data.
 * Never save/load a whole player entity, authority, credentials, permissions or account data.
 * Call capture/restore only on the owner thread of a frozen disposable world.
 */
public final class NativePlayerData {
    public static final String STATE = "oleland:player_state_v1";
    private static final String INVENTORY = "Inventory", ENDER = "EnderItems", EFFECTS = "Effects";
    private static final int MAX_EFFECTS = 64, MAX_EFFECT_DEPTH = 8, ENDER_SLOTS = 27;
    private static final Set<String> FOOD_FIELDS = Set.of("foodLevel","foodTickTimer","foodSaturationLevel","foodExhaustionLevel");
    private NativePlayerData() {}

    public record State(float health, float absorption, CompoundTag food, int xpLevel, float xpProgress, int xpTotal,
                        List<MobEffectInstance> effects, List<ItemStackWithSlot> enderItems, GameType mode,
                        boolean flying, float flyingSpeed, float walkingSpeed) {}
    public record Decoded(List<ItemStackWithSlot> inventory, State state, CompoundTag canonical) {}

    private static void require(boolean ok,String detail)throws IOException { if(!ok)throw new IOException(detail); }
    private static boolean bounded(float v,float min,float max){return Float.isFinite(v)&&v>=min&&v<=max;}
    private static int version(){return SharedConstants.getCurrentVersion().dataVersion().version();}

    public static List<ItemStackWithSlot> contents(Container inventory){
        var items=new ArrayList<ItemStackWithSlot>();
        for(int slot=0;slot<inventory.getContainerSize();slot++){
            var stack=inventory.getItem(slot);
            if(!stack.isEmpty())items.add(new ItemStackWithSlot(slot,stack));
        }
        return items;
    }

    private static CompoundTag foodData(FoodData food,HolderLookup.Provider registries)throws IOException{
        var errors=new ProblemReporter.Collector();
        var output=TagValueOutput.createWithContext(errors,registries);
        food.addAdditionalSaveData(output);
        require(errors.isEmpty(),"Could not serialize food");
        return output.buildResult();
    }

    private static void validateFood(CompoundTag food,HolderLookup.Provider registries)throws IOException{
        int level=food.getIntOr("foodLevel",-1), timer=food.getIntOr("foodTickTimer",-1);
        require(food.keySet().equals(FOOD_FIELDS)&&level>=0&&level<=20&&timer>=0&&timer<=80
                &&bounded(food.getFloatOr("foodSaturationLevel",Float.NaN),0,level)
                &&bounded(food.getFloatOr("foodExhaustionLevel",Float.NaN),0,40),"Invalid food state");
        var errors=new ProblemReporter.Collector();var nativeFood=new FoodData();
        nativeFood.readAdditionalSaveData(TagValueInput.create(errors,registries,food));
        require(errors.isEmpty()&&food.equals(foodData(nativeFood,registries)),"Lossy food state");
    }

    private static String effectKey(MobEffectInstance effect)throws IOException{
        var key=effect.getEffect().unwrapKey().orElseThrow(()->new IOException("Unregistered effect")).identifier();
        require(key.getNamespace().equals("minecraft"),"Unsupported modded effect "+key);
        return key.toString();
    }

    private static List<MobEffectInstance> orderedEffects(Collection<MobEffectInstance> effects)throws IOException{
        require(effects.size()<=MAX_EFFECTS,"Too many active effects");
        var sorted=new TreeMap<String,MobEffectInstance>();
        for(var effect:effects)
            require(sorted.putIfAbsent(effectKey(effect),effect)==null,"Duplicate effect");
        return List.copyOf(sorted.values());
    }

    // Limit recursion before invoking the native recursive effect codec. The exact
    // codec round trip below rejects unknown keys and lossy/clamped values.
    private static void validateEffectTags(ListTag list)throws IOException {
        require(list.size()<=MAX_EFFECTS,"Too many effect rows");
        for(var entry:list){
            require(entry instanceof CompoundTag,"Invalid effect data");
            CompoundTag row=(CompoundTag)entry;
            require(row.getStringOr("id","").startsWith("minecraft:"),"Unsupported effect id");
            for(int depth=0;;depth++){
                require(depth<MAX_EFFECT_DEPTH,"Effect chain too deep");
                int duration=row.getIntOr("duration",0),amp=row.getIntOr("amplifier",0);
                require((duration==-1||duration>0)&&amp>=0&&amp<=255,"Invalid effect duration/amplifier");
                if(!row.contains("hidden_effect"))break;
                require(row.get("hidden_effect") instanceof CompoundTag,"Invalid hidden effect");
                row=row.getCompoundOrEmpty("hidden_effect");
            }
        }
    }

    private static void validateState(State s,HolderLookup.Provider registries)throws IOException{
        require(bounded(s.health,Float.MIN_VALUE,1024)&&bounded(s.absorption,0,1024)
                &&s.xpLevel>=0&&s.xpTotal>=0&&bounded(s.xpProgress,0,1),"Invalid health or experience");
        validateFood(s.food,registries);
        require(s.mode!=null&&bounded(s.flyingSpeed,0,1)&&bounded(s.walkingSpeed,0,1),"Invalid game mode or ability speeds");
        var canonical=new Abilities();s.mode.updatePlayerAbilities(canonical);
        require((!s.flying||canonical.mayfly)&&(!canonical.flying||s.flying),"Invalid flight for mode");
        require(orderedEffects(s.effects).equals(s.effects),"Noncanonical effect ordering");
        validateSlots(s.enderItems,false);
    }

    /** Mode determines native capability flags; never import arbitrary authority flags. */
    private static void validateAbilities(Abilities a,GameType mode)throws IOException{
        var standard=new Abilities();mode.updatePlayerAbilities(standard);
        require(a.invulnerable==standard.invulnerable&&a.mayfly==standard.mayfly
                &&a.instabuild==standard.instabuild&&a.mayBuild==standard.mayBuild
                &&(!a.flying||a.mayfly)&&(!standard.flying||a.flying),"Unsupported nonstandard ability flags");
    }

    private static void validateSlots(List<ItemStackWithSlot> items,boolean main)throws IOException{
        require(items.size()<=(main?Inventory.INVENTORY_SIZE+Inventory.EQUIPMENT_SLOT_MAPPING.size():ENDER_SLOTS),"Too many inventory slots");
        int last=-1;
        for(var item:items){
            int slot=item.slot();
            require(slot>last&&!item.stack().isEmpty()&&(main?(slot<Inventory.INVENTORY_SIZE
                    ||Inventory.EQUIPMENT_SLOT_MAPPING.containsKey(slot)):slot<ENDER_SLOTS),"Invalid or duplicate inventory slot");
            last=slot;
        }
    }

    private static CompoundTag encode(List<ItemStackWithSlot> items,State state,HolderLookup.Provider registries)throws IOException{
        validateSlots(items,true);
        var errors=new ProblemReporter.Collector();
        var output=TagValueOutput.createWithContext(errors,registries);
        output.putInt("DataVersion",version());
        var slots=output.list(INVENTORY,ItemStackWithSlot.CODEC);for(var stack:items)slots.add(stack);
        require(errors.isEmpty(),"Could not serialize inventory");
        var root=output.buildResult();
        if(state!=null){
            validateState(state,registries);
            var s=TagValueOutput.createWithContext(errors,registries);
            s.putFloat("Health",state.health);s.putFloat("Absorption",state.absorption);
            s.putInt("XpLevel",state.xpLevel);s.putFloat("XpProgress",state.xpProgress);s.putInt("XpTotal",state.xpTotal);
            s.putInt("GameMode",state.mode.getId());s.putBoolean("Flying",state.flying);
            s.putFloat("FlyingSpeed",state.flyingSpeed);s.putFloat("WalkingSpeed",state.walkingSpeed);
            var ender=s.list(ENDER,ItemStackWithSlot.CODEC);for(var stack:state.enderItems)ender.add(stack);
            var effects=s.list(EFFECTS,MobEffectInstance.CODEC);for(var effect:state.effects)effects.add(effect);
            require(errors.isEmpty(),"Could not serialize native gameplay state");
            var tag=s.buildResult();tag.put("Food",state.food.copy());
            validateEffectTags(tag.getListOrEmpty(EFFECTS));
            root.put(STATE,tag);
        }
        require(root.sizeInBytes()<=4L*PlayerSnapshot.MAX_BYTES,"Player data exceeds NBT budget");
        return root;
    }

    public static CompoundTag captureTag(ServerPlayer player)throws IOException{
        var mode=player.gameMode();var abilities=player.getAbilities();
        validateAbilities(abilities,mode);
        var registry=player.registryAccess();var ender=player.getEnderChestInventory();
        require(ender.getContainerSize()==ENDER_SLOTS,"Unsupported ender inventory size");
        var state=new State(player.getHealth(),player.getAbsorptionAmount(),foodData(player.getFoodData(),registry),
                player.experienceLevel,player.experienceProgress,player.totalExperience,orderedEffects(player.getActiveEffects()),
                contents(ender),mode,abilities.flying,abilities.getFlyingSpeed(),abilities.getWalkingSpeed());
        return encode(contents(player.getInventory()),state,registry);
    }

    public static byte[] bytes(CompoundTag root)throws IOException{
        var out=new ByteArrayOutputStream();NbtIo.write(root,new DataOutputStream(out));
        require(out.size()>0&&out.size()<=PlayerSnapshot.MAX_BYTES,"Player payload exceeds limit");
        return out.toByteArray();
    }

    public static Decoded decode(byte[] bytes,HolderLookup.Provider registries)throws IOException{
        require(bytes!=null&&bytes.length>0&&bytes.length<=PlayerSnapshot.MAX_BYTES,"Invalid player payload");
        var stream=new DataInputStream(new ByteArrayInputStream(bytes));
        var root=NbtIo.read(stream,NbtAccounter.create(4L*PlayerSnapshot.MAX_BYTES));
        require(stream.read()==-1&&root.getIntOr("DataVersion",-1)==version(),"Wrong or trailing player data");
        require(root.get(INVENTORY) instanceof ListTag || !root.contains(INVENTORY),"Invalid inventory data");
        require(root.getListOrEmpty(INVENTORY).size()<=Inventory.INVENTORY_SIZE+Inventory.EQUIPMENT_SLOT_MAPPING.size(),"Too many inventory slots");
        var problems=new ProblemReporter.Collector();
        var input=TagValueInput.create(problems,registries,root);
        var items=new ArrayList<ItemStackWithSlot>();
        for(var stack:input.listOrEmpty(INVENTORY,ItemStackWithSlot.CODEC))items.add(stack);
        State state=null;
        if(root.contains(STATE)){
            require(root.get(STATE) instanceof CompoundTag,"Malformed gameplay extension");
            var tag=root.getCompoundOrEmpty(STATE);
            require(tag.get("Food") instanceof CompoundTag,"Missing food state");
            require(tag.get(EFFECTS) instanceof ListTag||!tag.contains(EFFECTS),"Invalid effect data");
            require(tag.get(ENDER) instanceof ListTag||!tag.contains(ENDER),"Invalid ender inventory");
            require(tag.getListOrEmpty(ENDER).size()<=ENDER_SLOTS,"Too many ender slots");
            validateEffectTags(tag.getListOrEmpty(EFFECTS));
            var s=TagValueInput.create(problems,registries,tag);
            var effects=new ArrayList<MobEffectInstance>();
            for(var effect:s.listOrEmpty(EFFECTS,MobEffectInstance.CODEC))effects.add(effect);
            var ender=new ArrayList<ItemStackWithSlot>();
            for(var stack:s.listOrEmpty(ENDER,ItemStackWithSlot.CODEC))ender.add(stack);
            int mode=tag.getIntOr("GameMode",-1);
            require(mode>=0&&mode<=3,"Invalid game mode");
            state=new State(tag.getFloatOr("Health",Float.NaN),tag.getFloatOr("Absorption",Float.NaN),tag.getCompoundOrEmpty("Food"),
                    tag.getIntOr("XpLevel",-1),tag.getFloatOr("XpProgress",Float.NaN),tag.getIntOr("XpTotal",-1),
                    List.copyOf(effects),List.copyOf(ender),GameType.byId(mode),tag.getBooleanOr("Flying",false),
                    tag.getFloatOr("FlyingSpeed",Float.NaN),tag.getFloatOr("WalkingSpeed",Float.NaN));
        }
        require(problems.isEmpty()&&root.equals(encode(items,state,registries)),"Lossy or unknown player data");
        return new Decoded(List.copyOf(items),state,root);
    }

    /** An old inventory-only archive promises only its inventory, not invented gameplay state. */
    public static boolean matches(Decoded expected,CompoundTag observed){
        if(expected.state!=null)return expected.canonical.equals(observed);
        var legacy=observed.copy();legacy.remove(STATE);
        return expected.canonical.equals(legacy);
    }

    /** Restore only whitelisted fields using native APIs; validate whole-frame on owner thread after handshake. */
    public static void restore(ServerPlayer player,Decoded input)throws IOException{
        var inventory=player.getInventory();var state=input.state;
        require(contents(inventory).isEmpty(),"Not an empty target inventory");
        for(var item:input.inventory)require(item.slot()<inventory.getContainerSize(),"Missing inventory slot");
        if(state!=null){
            require(player.getEnderChestInventory().getContainerSize()==ENDER_SLOTS
                    &&contents(player.getEnderChestInventory()).isEmpty()&&player.getActiveEffects().isEmpty(),"Not a clean gameplay target");
            if(player.gameMode()!=state.mode)player.setGameMode(state.mode);
            require(player.gameMode()==state.mode,"Native mode change refused");
        }
        for(var item:input.inventory)inventory.setItem(item.slot(),item.stack().copy());
        if(state==null)return;
        for(var item:state.enderItems)player.getEnderChestInventory().setItem(item.slot(),item.stack().copy());
        for(var effect:state.effects)player.forceAddEffect(effect,player);
        var errors=new ProblemReporter.Collector();
        player.getFoodData().readAdditionalSaveData(TagValueInput.create(errors,player.registryAccess(),state.food));
        require(errors.isEmpty(),"Could not restore native food state");
        player.setHealth(state.health);player.setAbsorptionAmount(state.absorption);
        player.experienceLevel=state.xpLevel;player.experienceProgress=state.xpProgress;player.totalExperience=state.xpTotal;
        var abilities=player.getAbilities();abilities.flying=state.flying;
        abilities.setFlyingSpeed(state.flyingSpeed);abilities.setWalkingSpeed(state.walkingSpeed);
        validateAbilities(abilities,state.mode);
        // This is an actual native owner-thread re-read, not a copy of input bytes.
        require(matches(input,captureTag(player)),"Native gameplay state did not restore exactly");
    }

    /** Explicit native packets of the actual active server player, even while the game tick is frozen. */
    public static void synchronize(ServerPlayer player){
        player.onUpdateAbilities();
        var food=player.getFoodData();
        player.connection.send(new ClientboundSetHealthPacket(player.getHealth(),food.getFoodLevel(),food.getSaturationLevel()));
        player.connection.send(new ClientboundSetExperiencePacket(player.experienceProgress,player.totalExperience,player.experienceLevel));
        for(var effect:player.getActiveEffects())
            player.connection.send(new ClientboundUpdateMobEffectPacket(player.getId(),effect,false));
    }
}
