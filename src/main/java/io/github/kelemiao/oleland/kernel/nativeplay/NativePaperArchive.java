package io.github.kelemiao.oleland.kernel.nativeplay;

import io.github.kelemiao.oleland.kernel.execution.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.*;

/** Same-version reviewed archive to one disposable native Paper RegionFile.
 * Only actual source frame data is used; player and unsupported world state
 * never become a native target save. */
public final class NativePaperArchive {
    private NativePaperArchive(){}
    private static void require(boolean ok,String why)throws IOException{if(!ok)throw new IOException(why);}
    private record Verified(CompoundTag tag,PaperActivePlan.Reading reading,List<PaperActivePlan.Event> events){}
    private static Verified verify(FrozenSession frame,RegistryAccess access)throws IOException{
        require(frame!=null&&frame.context()!=null&&PaperActivePlan.deterministicContext(frame.context())
                &&frame.chunks().frames().size()==1,"One deterministic actual native active chunk/context required");
        var chunk=frame.chunks().frames().getFirst();
        require(chunk.gameTime()==frame.context().gameTime(),"Mixed actual phase clock");
        var input=new DataInputStream(new ByteArrayInputStream(chunk.nbt()));
        var source=NbtIo.read(input,NbtAccounter.create(16L<<20));require(input.read()==-1,"Trailing native chunk data");
        NativeScheduledPhase.prepareSingleNativeSave(source,false);
        NativeNamedRandomPhase.discardForNonRandomScope(source);
        var events=NativePaperPhase.sourceEvents(source,chunk.x(),chunk.z());
        var proof=NativePaperPhase.analyze(source,access,chunk.x(),chunk.z(),chunk.gameTime(),events,true);
        source.remove(NativePaperPhase.EVENTS);source.remove(NativePaperPhase.ENTITIES);
        return new Verified(source,new PaperActivePlan.Reading(proof,frame.context()),events);
    }
    public static PaperActivePlan.Reading readFrozenPhase(FrozenSession frame,RegistryAccess access)throws IOException{
        return verify(frame,access).reading();
    }
    public static PaperActivePlan prepareArchive(Path archive,String approvedFabricReview,UUID expectedSourceProfile,
                                                  RegistryAccess access,Path scratch,PaperActivePlan.Scope scope)throws IOException{
        require(scope==PaperActivePlan.Scope.FROZEN_SINGLE_CHUNK_BLOCK_PHASE_DISCARD_PLAYER,"Explicit active Paper phase scope required");
        var frame=SessionArchive.read(archive,approvedFabricReview,expectedSourceProfile);
        var verified=verify(frame,access);var proof=verified.reading.proof();
        require(proof.ticks()+proof.events()+proof.movingPistons()>0,"Archive has no supported active block phase");
        require(Files.isDirectory(scratch,LinkOption.NOFOLLOW_LINKS),"Owned active scratch required");
        var dir=Files.createTempDirectory(scratch,"oleland-paper-phase-");
        try{
            var pos=new ChunkPos(proof.x(),proof.z());
            var file=dir.resolve("r."+pos.getRegionX()+"."+pos.getRegionZ()+".mca");
            var info=new RegionStorageInfo("oleland-paper-phase",Level.OVERWORLD,"chunk");
            try(var nativeFile=new RegionFile(info,file,dir,true)){
                try(var out=nativeFile.getChunkDataOutputStream(pos)){NbtIo.write(verified.tag,out);}
                try(var in=nativeFile.getChunkDataInputStream(pos)){
                    require(in!=null&&verified.tag.equals(NbtIo.read(in)),"Native active region readback mismatch");
                }
            }
            try(var files=Files.list(dir)){require(files.toList().equals(List.of(file)),"External native region stream unsupported");}
            require(Files.size(file)<=StaticTerrainPlan.MAX_REGION_BYTES,"Active region file budget");
            var region=new StaticTerrainPlan.Region(file.getFileName().toString(),Files.readAllBytes(file));
            return new PaperActivePlan(scope,approvedFabricReview,verified.reading,verified.events,region);
        }finally{
            try(var files=Files.list(dir)){for(var path:files.toList())Files.deleteIfExists(path);}Files.deleteIfExists(dir);
        }
    }
}