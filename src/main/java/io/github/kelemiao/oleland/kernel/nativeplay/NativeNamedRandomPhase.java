package io.github.kelemiao.oleland.kernel.nativeplay;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.*;
import java.security.*;
import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.RandomSequence;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.loot.LootTable;

/**
 * One actual, already instantiated vanilla named loot stream. This is not the
 * world's seed, random-tick stream, other named streams, Gaussian cache, random
 * entity state or mod RNG. Never call RandomSequences.get/reset to invent it.
 */
public final class NativeNamedRandomPhase {
    private NativeNamedRandomPhase(){}
    public static final String KEY="oleland:native_named_rng_v1";
    public static final Identifier ID=Identifier.fromNamespaceAndPath("minecraft","blocks/gravel");
    private static final Identifier RESOURCE=Identifier.fromNamespaceAndPath("minecraft","loot_table/blocks/gravel.json");
    private static final ResourceKey<LootTable> TABLE=ResourceKey.create(Registries.LOOT_TABLE,ID);
    private static final int MAX_TABLE_BYTES=32768;
    private static IOException fail(String why){return new IOException("Native named gravel RNG: "+why);}
    private static void require(boolean ok,String why)throws IOException{if(!ok)throw fail(why);}
    public record State(String tableSha256,CompoundTag sequence) {
        public State {
            if(tableSha256==null||!tableSha256.matches("[0-9a-f]{64}")||sequence==null)throw new IllegalArgumentException("bad named sequence metadata");
            sequence=sequence.copy();
        }
        @Override public CompoundTag sequence(){return sequence.copy();}
    }
    @FunctionalInterface public interface Installer {void put(RandomSequence sequence)throws IOException;}

    private static RandomSequence existing(ServerLevel level){
        var result=new RandomSequence[1];
        level.getRandomSequences().forAllSequences((id,sequence)->{if(ID.equals(id))result[0]=sequence;});
        return result[0];
    }
    private static CompoundTag nativeEncode(RandomSequence sequence)throws IOException{
        try {
            var value=RandomSequence.CODEC.encodeStart(NbtOps.INSTANCE,sequence).getOrThrow();
            if(!(value instanceof CompoundTag tag))throw fail("unsupported native sequence codec");
            return tag;
        }catch(RuntimeException e){throw new IOException("Native named gravel RNG encoder failed",e);}
    }
    private static RandomSequence nativeDecode(CompoundTag encoded)throws IOException{
        // 1.21.11 native Xoroshiro codec is one pair of actual 64-bit core values.
        // Accept only the known shape, then require a lossless native codec round trip.
        require(encoded.keySet().equals(Set.of("source")) && encoded.getLongArray("source").filter(a->a.length==2).isPresent(),
                "only native two-long Xoroshiro core supported");
        var pair=encoded.getLongArray("source").orElseThrow();
        require(pair[0]!=0||pair[1]!=0,"invalid zero RNG state");
        try {
            var value=RandomSequence.CODEC.parse(NbtOps.INSTANCE,encoded).getOrThrow();
            require(encoded.equals(nativeEncode(value)),"lossy native sequence codec");
            return value;
        }catch(RuntimeException e){throw new IOException("Native named gravel RNG decoder failed",e);}
    }

    private static void canonical(DataOutputStream out,Tag tag,int depth,int[] left)throws IOException{
        require(depth<=24&&--left[0]>=0,"unbounded actual loot table");
        out.writeByte(tag.getId());
        if(tag instanceof CompoundTag compound){
            var keys=new TreeSet<>(compound.keySet());out.writeInt(keys.size());
            for(String key:keys){require(key.length()<=256,"overlong loot key");out.writeUTF(key);canonical(out,compound.get(key),depth+1,left);}
        }else if(tag instanceof ListTag list){
            out.writeInt(list.size());for(var item:list)canonical(out,item,depth+1,left);
        }else{
            var text=tag.toString();require(text.length()<=4096,"unbounded loot tag");out.writeUTF(text);
        }
    }
    private static byte[] canonical(Tag tag)throws IOException{
        var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){canonical(out,tag,0,new int[]{4096});}
        require(bytes.size()<=MAX_TABLE_BYTES,"loot table exceeds supported budget");return bytes.toByteArray();
    }
    /** Validate the actual reloaded table against the actual shipped vanilla resource,
     * not against a guessed sequence name or an arbitrary matching mod table. */
    public static String verifiedLootTable(MinecraftServer server)throws IOException{
        require(server.isSameThread(),"table read outside owning thread");
        try{
            var registries=server.reloadableRegistries();
            var jsonOps=RegistryOps.create(JsonOps.INSTANCE,registries.lookup());
            var nbtOps=RegistryOps.create(NbtOps.INSTANCE,registries.lookup());
            var actual=LootTable.DIRECT_CODEC.encodeStart(nbtOps,registries.getLootTable(TABLE)).getOrThrow();
            require(actual instanceof CompoundTag a&&a.getStringOr("random_sequence","").equals(ID.toString()),"actual loot table uses another RNG");
            var resources=server.getResourceManager().getResourceStack(RESOURCE).stream().filter(r->"vanilla".equals(r.sourcePackId())).toList();
            require(resources.size()==1,"cannot establish shipped vanilla gravel table");
            JsonElement raw;
            try(var input=resources.getFirst().open()){
                byte[] data=input.readNBytes(MAX_TABLE_BYTES+1);require(data.length<=MAX_TABLE_BYTES,"vanilla loot resource too large");
                raw=JsonParser.parseString(new String(data,java.nio.charset.StandardCharsets.UTF_8));
            }
            var vanilla=LootTable.DIRECT_CODEC.parse(jsonOps,raw).getOrThrow();
            var expected=LootTable.DIRECT_CODEC.encodeStart(nbtOps,vanilla).getOrThrow();
            byte[] actualBytes=canonical(actual);
            require(Arrays.equals(actualBytes,canonical(expected)),"source/target actual gravel table differs from shipped vanilla resource");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(actualBytes));
        }catch(RuntimeException|NoSuchAlgorithmException invalid){throw new IOException("Native named gravel RNG table verification failed",invalid);}
    }

    /** Read existing exact key only. Absence remains unknown/non-restorable, rather than
     * allocating a new sequence from the source seed. Can also read integrated source
     * between native ticks without freezing, saving or consuming its RNG. */
    public static State capture(ServerLevel level)throws IOException{
        require(level.getServer().isSameThread()&&!level.isHandlingTick()&&Level.OVERWORLD.equals(level.dimension()),
                "not a supported native owning boundary");
        var existing=existing(level);
        if(existing==null)return null;
        var state=nativeEncode(existing);nativeDecode(state);
        return new State(verifiedLootTable(level.getServer()),state);
    }
    public static void attach(CompoundTag frame,State state){
        if(state==null)return;
        var meta=new CompoundTag();meta.putString("id",ID.toString());meta.putString("tableSha256",state.tableSha256());
        meta.put("sequence",state.sequence());frame.put(KEY,meta);
    }
    public static State read(CompoundTag frame)throws IOException{
        if(!frame.contains(KEY))return null;
        var meta=frame.getCompound(KEY).orElseThrow(()->fail("invalid phase metadata"));
        require(meta.keySet().equals(Set.of("id","tableSha256","sequence"))&&ID.toString().equals(meta.getStringOr("id","")),
                "unsupported named RNG metadata key");
        var hash=meta.getStringOr("tableSha256","");
        require(hash.matches("[a-f0-9]{64}"),"invalid actual loot table digest");
        var state=meta.getCompound("sequence").orElseThrow(()->fail("missing native sequence"));
        nativeDecode(state);return new State(hash,state);
    }
    /** Platform conversions explicitly discard this validated optional evidence.
     * They do not gain an RNG migration feature from stripping it. */
    public static void discardForNonRandomScope(CompoundTag frame)throws IOException{read(frame);frame.remove(KEY);}

    public static final class Plan {
        private boolean seen;
        private State state;
        public void add(CompoundTag frame)throws IOException{
            var current=read(frame);
            require(!seen||Objects.equals(state,current),"mixed named RNG state across chunk batch");
            seen=true;state=current;
        }
        public void verifyTable(MinecraftServer server)throws IOException{
            if(state!=null)require(state.tableSha256.equals(verifiedLootTable(server)),"actual vanilla gravel loot table digest changed");
        }
        public void verifyLogin(Plan actual)throws IOException{
            // Old/absent frames carry no random truth. Only proven captured state can be compared.
            if(state!=null)require(state.equals(actual.state),"native named RNG changed during frozen login");
        }
        public void restore(ServerLevel level,Installer installer)throws IOException{
            if(state==null){
                System.out.println("Native named gravel RNG: unknown (no observed sequence in archive)");return;
            }
            var clock=level.getServer().tickRateManager();
            require(level.getServer().isSameThread()&&!level.isHandlingTick()&&clock.isFrozen()&&!clock.isSteppingForward(),
                    "unsafe named RNG activation");
            verifyTable(level.getServer());
            require(existing(level)==null,"target named stream already exists");
            installer.put(nativeDecode(state.sequence));
            require(state.equals(capture(level)),"actual target named RNG readback failed");
            System.out.println("VERIFIED native named gravel RNG (one vanilla loot stream) table="+state.tableSha256);
        }
    }
}
