package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.nbt.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativeNamedRandomPhase;
import static io.github.kelemiao.oleland.kernel.execution.ScheduledPhaseProcessTest.*;

/** Real native loot source and isolated target: no synthetic RNG algorithm in the oracle. */
public final class NamedRandomProcessTest {
    record Timeline(List<ChunkBatch> frames,List<String> results){}
    static final String PREFIX="RNG_NATIVE_DROP ";
    private static NativeNamedRandomPhase.State state(ChunkBatch batch)throws Exception{
        NativeNamedRandomPhase.State first=null;boolean seen=false;
        for(var f:batch.frames()){
            var s=NativeNamedRandomPhase.read(nbt(f));
            if(seen)check(Objects.equals(first,s),"mixed actual frame RNG");
            else{first=s;seen=true;}
        }
        return first;
    }
    static Timeline run(Path java,Path dir,ChunkBatch initial,String refusal,int steps,ExecutorService executor)throws Exception{
        var lines=new CopyOnWriteArrayList<String>();var drops=new CopyOnWriteArrayList<String>();
        java.util.function.Consumer<String> log=s->{
            lines.add(s);System.out.println(s);
            int at=s.indexOf(PREFIX);
            if(at>=0){
                var row=s.substring(at+PREFIX.length()).trim().split(" ");
                if(row.length==2&&row[0].equals("+"+(drops.size()+1))&&row[1].matches("[FG]{5}"))drops.add(row[1]);
            }
        };
        var backend=initial==null?FabricProcessBackend.snapshots(java,dir,log,null):FabricProcessBackend.restore(java,dir,log,initial);
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.CHUNK_SNAPSHOT);
        var frames=new ArrayList<ChunkBatch>();FabricProcessBackend.Link link;
        try(run){
            link=run.host();long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!link.readyForLogin()){
                if(link.failure()!=null||run.isRetired())break;
                check(System.nanoTime()<until,"named RNG boot timeout");Thread.sleep(25);
            }
            if(refusal!=null)check(!link.readyForLogin(),"invalid named RNG import admitted");
            else{
                check(link.readyForLogin(),"named RNG source/target boot failed: "+link.failure());
                long gt=get(link.readClock()).gameTime();
                for(int i=0;i<=steps;i++){
                    if(i>0)step(link,gt++);
                    var batch=get(link.captureGroup(AREA)).orElseThrow(()->new AssertionError("native named RNG capture unavailable"));
                    check(batch.gameTime()==gt,"mixed frame time");
                    frames.add(batch);
                    System.out.println("NAMED_RNG "+dir.getFileName()+" +"+i+" "+(state(batch)==null?"unknown":state(batch).tableSha256()));
                }
                for(int i=0;i<80&&drops.size()<steps;i++)Thread.sleep(25);
                check(drops.size()==steps,"native consumer observations missing or malformed "+drops);
                check(lines.stream().anyMatch(s->s.contains("RNG_NATIVE_PRIMED"))==(initial==null),"only source may prime actual named state");
                if(initial!=null&&state(initial)!=null)check(lines.stream().anyMatch(s->s.contains("VERIFIED native named gravel RNG")),"no actual target readback");
            }
        }finally{check(run.awaitRetired(30000),"named RNG child not reaped");}
        if(refusal!=null){
            check(lines.stream().anyMatch(s->s.contains(refusal)),"wrong refusal");
            System.out.println("PASS actual target refused: "+refusal);
        }else check(get(link.termination()) instanceof Process p&&p.exitValue()==0,"native child exit");
        return new Timeline(List.copyOf(frames),List.copyOf(drops));
    }
    static void compare(Timeline source,int from,Timeline target)throws Exception{
        for(int i=0;i<target.frames.size();i++){
            var a=source.frames.get(from+i);var b=target.frames.get(i);
            check(state(a)!=null&&state(a).equals(state(b)),"first named native RNG state divergence at "+(from+i));
            check(observables(a).equals(observables(b)),"native terrain or scheduled tick divergence at "+(from+i));
        }
        check(source.results.subList(from,from+target.results.size()).equals(target.results),"native actual vanilla drop result diverged");
        System.out.println("PASS source offset "+from+": "+target.frames.size()+" states and "+(target.results.size()*5)
                +" actual vanilla gravel loot item decisions exactly match after independent named RNG restore");
    }
    static ChunkBatch alter(ChunkBatch source,String mode)throws Exception{
        var out=new ArrayList<ChunkSnapshot>();int i=0;
        for(var f:source.frames()){
            var data=nbt(f);
            if(mode.equals("legacy")||(mode.equals("mixed")&&i==0))data.remove(NativeNamedRandomPhase.KEY);
            var bytes=new ByteArrayOutputStream();NbtIo.write(data,new DataOutputStream(bytes));out.add(new ChunkSnapshot(f.x(),f.z(),f.gameTime(),bytes.toByteArray()));i++;
        }return new ChunkBatch(out);
    }
    public static void main(String...args)throws Exception{
        var java=Path.of(args[0]);var root=Path.of(args[1]);
        try(var ex=Executors.newVirtualThreadPerTaskExecutor()){
            var src=run(java,root.resolve("source"),null,null,20,ex);var initial=src.frames.getFirst();
            check(src.frames.stream().map(f->{try{return state(f);}catch(Exception exn){throw new RuntimeException(exn);}}).noneMatch(Objects::isNull),"source had no actual stream");
            var drops=String.join("",src.results);
            check(drops.contains("F")&&drops.contains("G"),"native fixture did not exercise random alternative");
            check(!state(src.frames.getFirst()).equals(state(src.frames.getLast())),"no actual native RNG progression");
            if(args.length>2&&Boolean.parseBoolean(args[2])){System.out.println("PASS named RNG source qualification only; no receiver claim");return;}
            compare(src,0,run(java,root.resolve("receiver"),initial,null,20,ex));
            compare(src,8,run(java,root.resolve("mid"),src.frames.get(8),null,12,ex));
            var legacy=run(java,root.resolve("legacy"),alter(initial,"legacy"),null,20,ex);
            check(state(legacy.frames.getFirst())==null,"invented absent source RNG");
            check(!legacy.results.equals(src.results),"missing source RNG contrast did not diverge");
            System.out.println("PASS missing source sequence stayed absent before first action, actual native new stream differs; no guessed recovery");
            // Identical, unmodified source archive on a receiver with a truly different
            // native datapack loot table. Do not substitute a manufactured mismatch result.
            run(java,root.resolve("bad"),initial,"actual gravel table differs from shipped vanilla resource",0,ex);
            run(java,root.resolve("mixed"),alter(initial,"mixed"),"mixed named RNG state across chunk batch",0,ex);
            System.out.println("PASS six native source/target/control processes, one exact observed vanilla named loot stream only");
        }
    }
}
