package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.*;

/** v5 explicitly projects only the 36 native slots, four equipment slots, offhand,
 * and selected hotbar. No game mode, XP, ender chest, authority or machine state. */
public record PlatformBackpack(UUID profile,int held,List<Slot> slots){
    public enum State { WAITING, VERIFIED, FAILED }
    public static final int SIZE=41;
    // Small vetted vanilla palette; unknown/default mod semantics never guessed.
    private static final Set<String> ITEMS=Set.of("stone","dirt","cobblestone","glass","oak_planks",
            "redstone","redstone_torch","repeater","comparator","observer","piston","sticky_piston",
            "hopper","barrel","chest","lever","target","redstone_lamp","redstone_block","quartz",
            "iron_ingot","gold_ingot","diamond","emerald","iron_helmet","iron_chestplate","iron_leggings","iron_boots",
            "torch","bread","apple","oak_log","slime_block","honey_block","lapis_lazuli","ender_pearl");
    public record Slot(int index,String item,int amount,String label){
        public Slot{
            if(index<0||index>=SIZE||item==null||!item.startsWith("minecraft:")||!ITEMS.contains(item.substring(10))
                    ||amount<1||amount>64||label!=null&&(label.isBlank()||label.length()>64||label.chars().anyMatch(Character::isISOControl)))
                throw new IllegalArgumentException("Unsupported native backpack slot, item, count or label");
        }
    }
    public PlatformBackpack {
        if(profile==null||held<0||held>8||slots==null||slots.size()>SIZE)throw new IllegalArgumentException("Invalid profile/backpack");
        slots=List.copyOf(slots);
        int last=-1;for(var slot:slots){if(slot.index()<=last)throw new IllegalArgumentException("Noncanonical backpack slots");last=slot.index();}
    }
    void write(DataOutput out)throws IOException{
        out.writeLong(profile.getMostSignificantBits());out.writeLong(profile.getLeastSignificantBits());
        out.writeByte(held);out.writeByte(slots.size());
        for(var slot:slots){out.writeByte(slot.index());out.writeUTF(slot.item());out.writeByte(slot.amount());
            out.writeBoolean(slot.label()!=null);if(slot.label()!=null)out.writeUTF(slot.label());}
    }
    static PlatformBackpack read(DataInput in)throws IOException{
        var uuid=new UUID(in.readLong(),in.readLong());int held=in.readUnsignedByte(),n=in.readUnsignedByte();
        if(n>SIZE)throw new IOException("Too many inventory slots");
        var items=new ArrayList<Slot>();
        try{for(int i=0;i<n;i++)items.add(new Slot(in.readUnsignedByte(),in.readUTF(),in.readUnsignedByte(),in.readBoolean()?in.readUTF():null));
            return new PlatformBackpack(uuid,held,items);}
        catch(IllegalArgumentException invalid){throw new IOException("Invalid native backpack",invalid);}
    }
}
