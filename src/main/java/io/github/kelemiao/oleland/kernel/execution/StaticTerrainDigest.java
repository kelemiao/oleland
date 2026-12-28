package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.security.*;
import java.util.*;

/** Bounded canonical proof of actual static terrain, quart biomes and portable container items.
 * It is not a simulation-phase digest or a representation of arbitrary block entity NBT. */
public final class StaticTerrainDigest {
    public static final int MIN_Y=-64, MAX_Y=320, MAX_CONTAINERS=128;
    private static final int BLOCK_COUNT=(MAX_Y-MIN_Y)*16*16, BIOME_COUNT=(MAX_Y-MIN_Y)/4*4*4;
    private StaticTerrainDigest(){}

    public record Slot(int index,String item,int count) {
        public Slot {
            if(index<0||index>=27||!vanilla(item)||count<1||count>99)throw new IllegalArgumentException("Invalid portable item slot");
        }
    }
    public record Container(int x,int y,int z,String block,List<Slot> items) {
        public Container {
            if(y<MIN_Y||y>=MAX_Y||Math.abs((long)x)>=30000000||Math.abs((long)z)>=30000000
                    ||!("minecraft:chest".equals(block)||"minecraft:barrel".equals(block))||items==null||items.size()>27)
                throw new IllegalArgumentException("Unsupported static container");
            int last=-1;for(var slot:items){if(slot.index<=last)throw new IllegalArgumentException("Duplicate/unsorted slot");last=slot.index;}
            items=List.copyOf(items);
        }
    }
    public static boolean vanilla(String id){return id!=null&&id.matches("minecraft:[a-z0-9_./-]{1,96}");}

    /** Deliberately narrow known full, nonhazardous, nonfalling landing support. */
    public static boolean landingFloor(String id){return Set.of("minecraft:bedrock","minecraft:dirt","minecraft:grass_block","minecraft:stone","minecraft:cobblestone","minecraft:smooth_stone","minecraft:gold_block","minecraft:iron_block","minecraft:deepslate","minecraft:bricks").contains(id);}
    public static boolean landingAir(String id){return "minecraft:air".equals(id)||"minecraft:cave_air".equals(id)||"minecraft:void_air".equals(id);}
    /** Bukkit may emit property names in a different order from Mojang. Include all values, canonicalize only order. */
    public static String canonicalBlock(String data){
        if(data==null||data.length()>1024)throw new IllegalArgumentException("Invalid block data");
        int at=data.indexOf('[');
        String id=at<0?data:data.substring(0,at);
        if(!vanilla(id))throw new IllegalArgumentException("Nonvanilla block");
        if(at<0)return id;
        if(!data.endsWith("]")||at==data.length()-2)throw new IllegalArgumentException("Invalid properties");
        var values=new TreeMap<String,String>();
        for(var pair:data.substring(at+1,data.length()-1).split(",",-1)){
            var parts=pair.split("=",-1);
            if(parts.length!=2||!parts[0].matches("[a-z0-9_]{1,64}")||!parts[1].matches("[a-z0-9_-]{1,96}")
                    ||values.putIfAbsent(parts[0],parts[1])!=null)throw new IllegalArgumentException("Invalid property");
        }
        return id+"["+String.join(",",values.entrySet().stream().map(e->e.getKey()+"="+e.getValue()).toList())+"]";
    }

    public static final class Builder{
        private final int x,z;
        private final MessageDigest hash;
        private final DataOutputStream output;
        private final Map<String,String> canonical=new HashMap<>();
        private int blocks,biomes;private boolean finished;
        public Builder(int x,int z)throws IOException{
            if(!ChunkSnapshot.valid(x,z))throw new IOException("Chunk outside portable bounds");
            this.x=x;this.z=z;
            try{hash=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
            output=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),hash));
            output.writeUTF("oleland-static-terrain-v1");output.writeInt(x);output.writeInt(z);
        }
        /** Caller walks every block y-major, z, x. */
        public void block(String completeData)throws IOException{
            if(finished||biomes!=0||++blocks>BLOCK_COUNT)throw new IOException("Unexpected terrain block order");
            output.writeUTF(canonical.computeIfAbsent(completeData,StaticTerrainDigest::canonicalBlock));
        }
        /** Caller walks quart samples y-major, z, x. */
        public void biome(String id)throws IOException{
            if(finished||blocks!=BLOCK_COUNT||++biomes>BIOME_COUNT||!vanilla(id))throw new IOException("Invalid terrain biome: blocks="+blocks+"/"+BLOCK_COUNT+" biomes="+biomes+" id="+id);
            output.writeUTF(id);
        }
        public String finish(Collection<Container> containers)throws IOException{
            if(finished||blocks!=BLOCK_COUNT||biomes!=BIOME_COUNT||containers.size()>MAX_CONTAINERS)
                throw new IOException("Incomplete bounded terrain proof");
            finished=true;var sorted=new ArrayList<>(containers);
            sorted.sort(Comparator.comparingInt(Container::y).thenComparingInt(Container::z).thenComparingInt(Container::x));
            var seen=new HashSet<String>();output.writeShort(sorted.size());
            for(var container:sorted){
                if(container.x>>4!=x||container.z>>4!=z||!seen.add(container.x+","+container.y+","+container.z))
                    throw new IOException("Duplicate or out-of-chunk container");
                output.writeInt(container.x);output.writeInt(container.y);output.writeInt(container.z);output.writeUTF(container.block);
                output.writeByte(container.items.size());
                for(var slot:container.items){output.writeByte(slot.index);output.writeUTF(slot.item);output.writeByte(slot.count);}
            }
            output.flush();return HexFormat.of().formatHex(hash.digest());
        }
    }
}
