package io.github.kelemiao.oleland.kernel.nativeplay;

import io.github.kelemiao.oleland.kernel.execution.PlatformGameplay;
import io.github.kelemiao.oleland.kernel.execution.PlatformBackpack;
import java.io.*;
import java.util.Set;
import net.minecraft.nbt.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.ItemStackWithSlot;

/** Both sides must prove the same bounded native fields; no arbitrary player-save
 * root/entity tag, account profile, permission flags or unknown item components. */
public final class NativePlatformGameplay {
    private NativePlatformGameplay(){}
    public static PlatformGameplay prepare(io.github.kelemiao.oleland.kernel.execution.PlayerSnapshot frame,HolderLookup.Provider registry)throws IOException{
        var input=new PlatformGameplay(frame.id(),frame.selected(),frame.inventory());
        var value=decode(input,registry);
        return new PlatformGameplay(frame.id(),frame.selected(),frame.inventory(),proof(frame.id(),frame.selected(),value.canonical()));
    }
    /** Compound keys have no order in NBT semantics. Hash typed exact data rather
     * than implementation-specific hash-table iteration order (Paper vs Fabric).
     * Lists retain ordering; primitive types and every value are preserved. */
    public static String proof(java.util.UUID id,int held,CompoundTag nativeTag)throws IOException{
        try{
            var sha=java.security.MessageDigest.getInstance("SHA-256");
            try(var out=new DataOutputStream(new java.security.DigestOutputStream(OutputStream.nullOutputStream(),sha))){
                out.writeInt(0x4f4c4736);out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());out.writeByte(held);
                typed(out,nativeTag);
            }
            return java.util.HexFormat.of().formatHex(sha.digest());
        }catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private static void typed(DataOutputStream out,Tag tag)throws IOException{
        out.writeByte(tag.getId());
        if(tag instanceof CompoundTag compound){
            var keys=new java.util.TreeSet<>(compound.keySet());out.writeInt(keys.size());
            for(var key:keys){out.writeUTF(key);typed(out,compound.get(key));}
        }else if(tag instanceof ListTag list){
            out.writeInt(list.size());for(var child:list)typed(out,child);
        }else tag.write(out);
    }
    public static NativePlayerData.Decoded verify(PlatformGameplay input,HolderLookup.Provider registry)throws IOException{
        var decoded=decode(input,registry);
        if(!input.proof().equals(proof(input.profile(),input.held(),decoded.canonical())))
            throw new IOException("Native canonical source gameplay proof differs");
        return decoded;
    }
    public static NativePlayerData.Decoded decode(PlatformGameplay gameplay,HolderLookup.Provider registry)throws IOException{
        // Reject recursive item-component objects before invoking a native codec.
        // The accepted wire represents ordinary primitive stack fields and literal names.
        var in=new DataInputStream(new ByteArrayInputStream(gameplay.payload()));
        CompoundTag root=NbtIo.read(in,new NbtAccounter(4L<<20,32));
        if(in.read()!=-1||!Set.of("DataVersion","Inventory",NativePlayerData.STATE).containsAll(root.keySet())
                ||!(root.get(NativePlayerData.STATE) instanceof CompoundTag state))
            throw new IOException("Unsupported gameplay root or missing native extension");
        if(!Set.of("Health","Absorption","Food","XpLevel","XpProgress","XpTotal","Effects","EnderItems","GameMode",
                "Flying","FlyingSpeed","WalkingSpeed").containsAll(state.keySet()))
            throw new IOException("Unsupported gameplay field");
        rawSlots(root,"Inventory",PlatformBackpack.SIZE);rawSlots(state,"EnderItems",27);
        var decoded=NativePlayerData.decode(gameplay.payload(),registry);
        if(decoded.state()==null)throw new IOException("A complete native gameplay state is required, no legacy fallback");
        for(var row:decoded.inventory())slot(row);
        for(var row:decoded.state().enderItems())slot(row);
        if(decoded.state().health()>20||decoded.state().absorption()>20)
            throw new IOException("Nonstandard health attributes require an unsupported native entity transfer");
        return decoded;
    }
    private static void rawSlots(CompoundTag frame,String key,int limit)throws IOException{
        if(!frame.contains(key))return; // Native codec represents empty lists by absence.
        if(!(frame.get(key) instanceof ListTag slots)||slots.size()>limit)throw new IOException("Invalid raw item list");
        for(var tag:slots){
            if(!(tag instanceof CompoundTag row)||!Set.of("Slot","id","count","components").containsAll(row.keySet()))
                throw new IOException("Unsupported raw stack fields");
            var components=row.get("components");
            String label=null;
            if(components!=null){
                if(!(components instanceof CompoundTag patch)||!Set.of("minecraft:custom_name").containsAll(patch.keySet())
                        ||patch.contains("minecraft:custom_name")&&!(patch.get("minecraft:custom_name") instanceof StringTag))
                    throw new IOException("Unsupported raw item component payload");
                label=patch.getString("minecraft:custom_name").orElse(null);
            }
            try{
                var slot=new PlatformBackpack.Slot(row.getIntOr("Slot",-1),row.getStringOr("id",""),row.getIntOr("count",-1),label);
                if(slot.index()>=limit)throw new IllegalArgumentException("Slot outside container");
            }catch(IllegalArgumentException rejected){throw new IOException("Unsupported raw stored item",rejected);}
        }
    }
    private static void slot(ItemStackWithSlot row)throws IOException{
        var stack=row.stack();var patch=stack.getComponentsPatch();var label=stack.get(DataComponents.CUSTOM_NAME);
        if(stack.getCount()>stack.getMaxStackSize()||(!patch.isEmpty()&&!(patch.size()==1&&label!=null
                &&patch.get(DataComponents.CUSTOM_NAME)!=null&&Component.literal(label.getString()).equals(label))))
            throw new IOException("Nonportable native gameplay item component");
        try{new PlatformBackpack.Slot(row.slot(),BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),stack.getCount(),label==null?null:label.getString());}
        catch(IllegalArgumentException unsupported){throw new IOException("Unsupported gameplay item or slot",unsupported);}
    }
}
