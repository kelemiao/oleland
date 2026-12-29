package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import io.github.kelemiao.oleland.mixin.session.ServerLevelAccessor;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.SharedConstants;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.storage.LevelResource;

/** Genuine singleplayer save, not a reconstruction from client chunk packets. */
final class NativeSavedWorld {
    record Barrier(Path world,PlayerSnapshot player){}
    record Capture(SavedWorldImage image,PlayerSnapshot player){}
    record Proof(int terrain,int entities,int poi,int regions){}
    private static final Set<String> DIMS=Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final Set<String> DEFAULT_PACKS=Set.of("vanilla","fabric-convention-tags-v2","fabric-gametest-api-v1");
    private static final Pattern ID=Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Set<String> EXECUTABLE=Set.of("minecraft:command_block","minecraft:chain_command_block","minecraft:repeating_command_block","minecraft:command_block_minecart","minecraft:structure_block","minecraft:jigsaw");
    private NativeSavedWorld(){}
    static Barrier save(IntegratedServer server,UUID owner)throws IOException{
        if(!server.isSameThread()||!server.isPaused()||server.isPublished()||server.isShutdown()
                ||!server.levelKeys().equals(Set.of(Level.OVERWORLD,Level.NETHER,Level.END)))
            throw new IOException("Requires one paused, private vanilla three-dimension source");
        for(String actual:server.getPackRepository().getSelectedIds())if(!DEFAULT_PACKS.contains(actual))
            throw new IOException("Unreviewed active data pack: "+actual);
        var p=server.getPlayerList().getPlayer(owner);
        if(server.getPlayerList().getPlayers().size()!=1||p==null||p.level()!=server.overworld()||p.isPassenger()||p.isVehicle()
                ||!p.isAlive()||p.isSleeping()||p.isChangingDimension()||p.containerMenu!=p.inventoryMenu
                ||!p.inventoryMenu.getCarried().isEmpty()||!p.inventoryMenu.getCraftSlots().isEmpty())
            throw new IOException("Requires the one original overworld player, alive with closed containers");
        for(var level:server.getAllLevels())if(level.isHandlingTick()||!((ServerLevelAccessor)level).oleland$blockEvents().isEmpty())
            throw new IOException("Transient native block events cannot be represented by a normal save");
        var player=new PlayerSnapshot(owner,p.level().getGameTime(),p.getX(),p.getY(),p.getZ(),p.getYRot(),p.getXRot(),
                p.getInventory().getSelectedSlot(),NativePlayerData.bytes(NativePlayerData.captureTag(p)));
        // This is the explicit opt-in SAVE branch, not the ordinary non-writing live fork.
        // Vanilla flushes loaded dimensions/POI/entities and writes the original player's save.
        if(!server.saveEverything(true,true,true))throw new IOException("Original native save/flush did not complete");
        return new Barrier(server.getWorldPath(LevelResource.ROOT),player);
    }
    static Capture copy(Barrier b,Path game,Path independent,java.util.function.BooleanSupplier cancelled)throws IOException{
        var image=SavedWorldImage.capture(game.resolve("saves"),b.world(),independent.resolve("pending-worlds"),b.player().id(),cancelled);
        return new Capture(image,b.player());
    }
    static boolean held(IntegratedServer s,PlayerSnapshot p){
        return s.isSameThread()&&s.isPaused()&&!s.isPublished()&&!s.isShutdown()&&s.overworld().getGameTime()==p.gameTime()
                &&s.getPlayerList().getPlayers().size()==1&&s.getPlayerList().getPlayer(p.id())!=null;
    }
    private static void names(Tag v,int depth)throws IOException{
        if(depth>64)throw new IOException("Native data nesting unsupported");
        if(v instanceof CompoundTag c){
            for(var k:c.keySet()){checkName(k);names(c.get(k),depth+1);}
        }else if(v instanceof ListTag l){for(var child:l)names(child,depth+1);}
        else if(v instanceof StringTag s)checkName(s.asString().orElseThrow());
    }
    private static void checkName(String id)throws IOException{
        if(ID.matcher(id).matches()&&(!id.startsWith("minecraft:")||EXECUTABLE.contains(id)))
            throw new IOException("Non-vanilla registry or executable world content not admitted: "+id);
    }
    private static void identity(CompoundTag player,UUID expected)throws IOException{
        var id=player.getIntArray("UUID").orElseThrow(()->new IOException("Missing native player identity"));
        if(id.length!=4||!UUIDUtil.uuidFromIntArray(id).equals(expected))throw new IOException("Native saved player identity differs");
    }
    private static CompoundTag compressed(Path f,long max)throws IOException{
        return NbtIo.readCompressed(f,NbtAccounter.create(max));
    }
    static void requirePureVanillaData(Capture c)throws IOException{
        var data=compressed(c.image().copy().resolve("level.dat"),32L<<20).getCompoundOrEmpty("Data");
        var configuration=net.minecraft.world.level.WorldDataConfiguration.CODEC.parse(NbtOps.INSTANCE,data)
                .result().orElseThrow(()->new IOException("Invalid saved data pack configuration"));
        if(!configuration.dataPacks().getEnabled().equals(List.of("vanilla")))throw new IOException("Original Vanilla cannot reload an enabled non-vanilla persisted pack");
    }
    static Proof verifyClosed(SavedWorldImage image)throws IOException{
        var data=compressed(image.copy().resolve("level.dat"),32L<<20).getCompoundOrEmpty("Data");
        var configuration=net.minecraft.world.level.WorldDataConfiguration.CODEC.parse(NbtOps.INSTANCE,data)
                .result().orElseThrow(()->new IOException("Invalid native saved data pack configuration"));
        if(!configuration.dataPacks().getEnabled().equals(List.of("vanilla"))
                ||!configuration.enabledFeatures().equals(net.minecraft.world.level.WorldDataConfiguration.DEFAULT.enabledFeatures())
                ||!Set.of("trade_rebalance","minecart_improvements","redstone_experiments").containsAll(configuration.dataPacks().getDisabled()))
            throw new IOException("Closed native Vanilla requires its default actual feature flags and no external/Fabric data packs");
        long time=data.getLongOr("Time",-1L);
        if(time<0||time>Integer.MAX_VALUE-3600L)throw new IOException("Native source clock outside verified vanilla query range");
        return verifyImage(image,image.profile(),time,false);
    }
    static Proof verify(Capture c)throws IOException{
        return verifyImage(c.image(),c.player().id(),c.player().gameTime(),true);
    }
    private static Proof verifyImage(SavedWorldImage image,UUID owner,long time,boolean requireEmbeddedPlayer)throws IOException{
        var root=image.copy();var r=compressed(root.resolve("level.dat"),32L<<20);
        var data=r.getCompoundOrEmpty("Data");
        int version=SharedConstants.getCurrentVersion().dataVersion().version();
        if(data.getIntOr("DataVersion",-1)!=version||data.getLongOr("Time",-1L)!=time
                ||!data.getCompoundOrEmpty("WorldGenSettings").getCompoundOrEmpty("dimensions").keySet().equals(DIMS))
            throw new IOException("Native saved dimensions, data version or game time differ");
        // Vanilla omits DataPacks when it encodes its default. Use its public codec,
        // not a guessed fallback; the source owner's actual enabled pack IDs were checked too.
        var configuration=net.minecraft.world.level.WorldDataConfiguration.CODEC.parse(NbtOps.INSTANCE,data)
                .result().orElseThrow(()->new IOException("Invalid native saved data pack configuration"));
        var packs=configuration.dataPacks().getEnabled();boolean vanilla=false;
        for(String pack:packs){if(!DEFAULT_PACKS.contains(pack))throw new IOException("External/unreviewed datapack: "+pack);vanilla|=pack.equals("vanilla");}
        if(!vanilla||!data.getListOrEmpty("ScheduledEvents").isEmpty())throw new IOException("Non-default scheduled functions or missing base pack");
        if(requireEmbeddedPlayer||data.get("Player")!=null)identity(data.getCompoundOrEmpty("Player"),owner);
        names(data,0);
        var user=compressed(root.resolve("playerdata/"+owner+".dat"),16L<<20);identity(user,owner);names(user,0);
        if(!requireEmbeddedPlayer&&(user.getIntOr("DataVersion",-1)!=version||!DIMS.contains(user.getStringOr("Dimension",""))))
            throw new IOException("Closed native player data version/dimension unsupported");
        int terrain=0,entities=0,poi=0,regions=0;long allocated=0;
        for(var row:image.entries()){
            var relative=row.relative();var file=root.resolve(relative);
            if(relative.endsWith(".dat")&&!relative.equals("level.dat")&&!relative.startsWith("playerdata/")){
                var budget=NbtAccounter.create(32L<<20);var block=NbtIo.readCompressed(file,budget);names(block,0);allocated+=budget.getUsage();
            }
            if(!relative.endsWith(".mca")||row.size()==0)continue; // vanilla also keeps untouched zero-byte region placeholders
            if(row.size()<8192)throw new IOException("Incomplete native region header: "+relative);
            var parts=file.getFileName().toString().split("\\.");
            int rx=Integer.parseInt(parts[1]),rz=Integer.parseInt(parts[2]);
            var dim=relative.startsWith("DIM-1/")?Level.NETHER:relative.startsWith("DIM1/")?Level.END:Level.OVERWORLD;
            String kind=file.getParent().getFileName().toString();
            // A still-open original region need not be sector-padded until vanilla CLOSE.
            // Its full referenced payload must already fit actual EOF. RegionFile.close() may
            // pad; review a private scratch file, never mutate source/image/hash bytes.
            var scratch=Files.createTempDirectory(root.getParent(),"region-proof-");var probe=scratch.resolve(file.getFileName());
            try{
            Files.copy(file,probe);
            try(var raw=new RandomAccessFile(file.toFile(),"r");var hdr=new DataInputStream(Files.newInputStream(file));var region=new RegionFile(new RegionStorageInfo("saved-fork-review",dim,kind),probe,scratch,false)){
                for(int n=0;n<1024;n++){
                    int loc=hdr.readInt();if(loc==0)continue;
                    int sector=loc>>>8,size=loc&255;
                    long offset=sector*4096L;
                    if(sector<2||size<1||offset+5>row.size()||sector+(long)size>(row.size()+4095)/4096)throw new IOException("Invalid native region record");
                    raw.seek(offset);int payload=raw.readInt();int type=raw.readUnsignedByte();
                    if(payload<1||payload>size*4096L-4||offset+4+payload>row.size()||(type&128)!=0)throw new IOException("Missing or external native chunk payload");
                    var pos=new ChunkPos(rx*32+(n&31),rz*32+(n>>>5));
                    try(var input=region.getChunkDataInputStream(pos)){
                        if(input==null)throw new IOException("Missing native record "+pos);
                        var budget=NbtAccounter.create(16L<<20);var body=NbtIo.read(input,budget);
                        if(body.getIntOr("DataVersion",-1)!=version)throw new IOException("Cold fork requires native current-format records");
                        names(body,0);
                        if(kind.equals("region")){
                            if(body.getIntOr("xPos",Integer.MIN_VALUE)!=pos.x||body.getIntOr("zPos",Integer.MIN_VALUE)!=pos.z)throw new IOException("Native chunk ownership mismatch");
                            terrain++;
                        }else if(kind.equals("entities"))entities++;else poi++;
                        allocated+=budget.getUsage();if(allocated>2L<<30||terrain+entities+poi>16384)throw new IOException("Native review budget exceeded");
                    }
                }
            }
            }finally{Files.deleteIfExists(probe);Files.deleteIfExists(scratch);}
            regions++;
        }
        if(terrain==0)throw new IOException("No native saved terrain");
        return new Proof(terrain,entities,poi,regions);
    }
}