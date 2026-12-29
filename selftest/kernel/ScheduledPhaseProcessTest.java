package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.nbt.*;

/** Real frozen Minecraft source vs clean native targets; one contrast changes only block tie order. */
public final class ScheduledPhaseProcessTest {
    static final List<ChunkBatch.Position> AREA=List.of(new ChunkBatch.Position(-33,42),new ChunkBatch.Position(-32,42));
    static final String PHASE="oleland:scheduled_phase_v1";
    static <T>T get(CompletionStage<T>s)throws Exception{return s.toCompletableFuture().get(15,TimeUnit.SECONDS);}
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static CompoundTag nbt(ChunkSnapshot f)throws IOException{return NbtIo.read(new DataInputStream(new ByteArrayInputStream(f.nbt())),NbtAccounter.create(16L<<20));}
    static void step(FabricProcessBackend.Link l,long gt)throws Exception{
        check(get(l.apply(TickCommand.step(1))).accepted(),"step denied");
        for(int n=0;n<160;n++){var s=get(l.readClock());if(s.frozen()&&!s.stepping()&&s.gameTime()==gt+1)return;Thread.sleep(30);}
        throw new AssertionError("native tick did not complete");
    }
    static CompoundTag block(ChunkBatch frame,int x,int y,int z)throws IOException{
        for(var f:frame.frames())if(f.x()==(x>>4)&&f.z()==(z>>4))for(var raw:nbt(f).getListOrEmpty("sections")){
            var sec=(CompoundTag)raw;if(sec.getByteOr("Y",(byte)-120)!=(y>>4))continue;
            var states=sec.getCompoundOrEmpty("block_states");var pal=states.getListOrEmpty("palette");
            int bits=Math.max(4,32-Integer.numberOfLeadingZeros(pal.size()-1)),per=64/bits,index=0;
            if(pal.size()>1){var rawdata=states.getLongArray("data").orElseThrow();int cell=((y&15)<<8)|((z&15)<<4)|(x&15);index=(int)(rawdata[cell/per]>>>((cell%per)*bits))&((1<<bits)-1);}
            return (CompoundTag)pal.get(index);
        }
        throw new IOException("missing block at "+x+","+y+","+z);
    }
    static String state(ChunkBatch f,int x,int y,int z)throws IOException{return block(f,x,y,z).getStringOr("Name","");}
    static List<String>winners(ChunkBatch frame)throws IOException{
        return List.of(state(frame,-512,64,676),state(frame,-512,64,682));
    }
    record Order(String type,long rank,String entry){}
    static Map<String,Object> observables(ChunkBatch batch)throws IOException{
        var data=new TreeMap<String,Object>();var order=new ArrayList<Order>();
        for(var f:batch.frames()){
            var tag=nbt(f);
            for(var raw:tag.getListOrEmpty("sections")){
                var s=(CompoundTag)raw;if(s.contains("block_states"))data.put("section"+f.x()+"/"+s.getByte("Y").orElseThrow(),s.getCompoundOrEmpty("block_states"));
            }
            for(var raw:tag.getListOrEmpty("block_entities")){var be=(CompoundTag)raw;data.put("be"+be.getInt("x")+be.getInt("y")+be.getInt("z"),be);}
            for(String kind:List.of("block_ticks","fluid_ticks")){
                var ticks=tag.getListOrEmpty(kind);var orders=tag.getCompoundOrEmpty(PHASE).getLongArray(kind).orElseThrow();
                check(orders.length==ticks.size(),"order count");
                for(int i=0;i<orders.length;i++){var t=(CompoundTag)ticks.get(i);order.add(new Order(kind+"/"+t.getInt("t").orElseThrow()+"/"+t.getInt("p").orElseThrow(),orders[i],t.toString()));}
            }
            data.put("events"+f.x(),tag.getCompoundOrEmpty("oleland:pending_block_events").getListOrEmpty("entries"));
        }
        order.sort(Comparator.comparing(Order::type).thenComparingLong(Order::rank));
        data.put("trueDueOrder",order.stream().map(o->o.type+"/"+o.entry).toList());return data;
    }
    static ChunkBatch change(ChunkBatch batch,boolean strip)throws Exception{
        var chunks=new ArrayList<ChunkSnapshot>();
        for(var f:batch.frames()){
            var tag=nbt(f);if(strip){tag.remove(PHASE);}else {
                var m=tag.getCompoundOrEmpty(PHASE);var order=m.getLongArray("block_ticks").orElseThrow();
                for(int i=0;i<order.length;i++)order[i]=~order[i];
                m.putLongArray("block_ticks",order);
            }
            var out=new ByteArrayOutputStream();NbtIo.write(tag,new DataOutputStream(out));chunks.add(new ChunkSnapshot(f.x(),f.z(),f.gameTime(),out.toByteArray()));
        }return new ChunkBatch(chunks);
    }

    static List<ChunkBatch> run(Path java,Path dir,ChunkBatch initial,boolean reject,int steps,ExecutorService executor)throws Exception{
        var lines=new java.util.concurrent.CopyOnWriteArrayList<String>();
        java.util.function.Consumer<String> log=s->{lines.add(s);System.out.println(s);};
        var backend=initial==null?FabricProcessBackend.snapshots(java,dir,log,null):FabricProcessBackend.restore(java,dir,log,initial);
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.CHUNK_SNAPSHOT);
        var frames=new ArrayList<ChunkBatch>();FabricProcessBackend.Link link;
        try(run){
            link=run.host();long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!link.readyForLogin()){
                if(link.failure()!=null||run.isRetired())break;
                check(System.nanoTime()<until,"startup deadline");Thread.sleep(25);
            }
            if(reject){check(!link.readyForLogin(),"ambiguous unsigned order admitted");}
            else{
                check(link.readyForLogin(),"bridge not ready: "+link.failure());long gt=get(link.readClock()).gameTime();
                for(int i=0;i<=steps;i++){
                    if(i>0)step(link,gt+i-1);
                    var frame=get(link.captureGroup(AREA)).orElseThrow();check(frame.gameTime()==gt+i,"wrong capture time");
                    frames.add(frame);
                    System.out.println("PHASE "+dir.getFileName()+" t+"+i+" winners="+winners(frame));
                }
            }
        }finally{check(run.awaitRetired(30000),"server not retired");}
        if(reject){check(lines.stream().anyMatch(s->s.contains("ambiguous equal-priority tick order")),"wrong refusal");}
        else{check(get(link.termination()) instanceof Process p&&p.exitValue()==0,"server exit");}
        return frames;
    }
    record Deferred(String side,int delay,long order){}
    static List<Deferred> next(ChunkBatch frame)throws Exception{
        var work=new ArrayList<Deferred>();
        for(var f:frame.frames()){var tag=nbt(f);var list=tag.getListOrEmpty("block_ticks");
            var ranks=tag.getCompoundOrEmpty(PHASE).getLongArray("block_ticks").orElseThrow();
            for(int i=0;i<ranks.length;i++){var t=(CompoundTag)list.get(i);int x=t.getInt("x").orElseThrow();
                if(t.getInt("y").orElseThrow()==72&&t.getInt("z").orElseThrow()==677&&(x==-515||x==-509)){
                    check(t.getInt("p").orElseThrow()==0,"expected equal normal priority");
                    work.add(new Deferred(x==-509?"older-east":"new-west",t.getInt("t").orElseThrow(),ranks[i]));
                }
            }
        }
        work.sort(Comparator.comparingLong(Deferred::order));return work;
    }
    static void inspectCycles(String label,List<ChunkBatch> frames)throws Exception{
        var at0=next(frames.get(0));var at4=next(frames.get(4));
        check(at0.size()==1&&at0.getFirst().side.equals("older-east")&&at0.getFirst().delay==6,"pre-existing job missing: "+at0);
        check(at4.size()==2&&at4.stream().map(Deferred::side).toList().equals(List.of("older-east","new-west"))
                &&at4.stream().allMatch(x->x.delay==2)&&at4.get(0).order<at4.get(1).order,"new vanilla job preempted existing rank: "+at4);
        check("minecraft:diorite".equals(state(frames.get(9),-512,72,677)),"new job won native t6 race");
        int[] cycles=new int[2];boolean[] prior={false,false};
        var edges=new ArrayList<String>();
        for(int t=0;t<frames.size();t++)for(int i=0;i<2;i++){
            var st=block(frames.get(t),-513+i,80,680);check("minecraft:observer".equals(st.getStringOr("Name","")),"clock missing");
            boolean powered=Boolean.parseBoolean(st.getCompoundOrEmpty("Properties").getString("powered").orElseThrow());
            if(powered!=prior[i]){edges.add(i+(powered?"up":"down")+"@"+t);if(!powered)cycles[i]++;prior[i]=powered;}
        }
        check(cycles[0]>=2&&cycles[1]>=2,"clock did not complete two full high-low cycles on both sides: "+edges);
        System.out.println("PASS "+label+" prior/native-new same-due queue t0="+at0+" t4="+at4+" t9 old winner=diorite; actual clock cycles="+Arrays.toString(cycles)+" edges="+edges);
    }
    static void equal(String label,List<ChunkBatch> source,List<ChunkBatch> target)throws Exception{
        for(int t=0;t<source.size();t++){
            var a=observables(source.get(t));var b=observables(target.get(t));
            if(!a.equals(b)){
                var keys=new TreeSet<>(a.keySet());keys.addAll(b.keySet());
                for(var k:keys)if(!Objects.equals(a.get(k),b.get(k)))throw new AssertionError(label+" first divergence t+"+t+" field="+k+" source="+a.get(k)+" target="+b.get(k));
            }
        }
    }
    public static void main(String...args)throws Exception{
        var java=Path.of(args[0]);var root=Path.of(args[1]);int rounds=args.length>2?Integer.parseInt(args[2]):3;
        check(rounds>=1&&rounds<=3,"invalid rounds");
        try(var ex=Executors.newVirtualThreadPerTaskExecutor()){
            List<ChunkBatch> firstSource=null;
            for(int round=1;round<=rounds;round++){
                String suffix=round==1?"":String.valueOf(round);
                var source=run(java,root.resolve("source"+suffix),null,false,26,ex);var initial=source.getFirst();
                if(firstSource==null)firstSource=source;else equal("repeated source "+round,firstSource,source);
                int b=0,f=0;for(var frame:initial.frames()){var m=nbt(frame).getCompoundOrEmpty(PHASE);b+=m.getLongArray("block_ticks").orElseThrow().length;f+=m.getLongArray("fluid_ticks").orElseThrow().length;}
                check(b>=7&&f>=2,"real block/fluid tied jobs absent");inspectCycles("source "+round,source);
                if(args.length>3&&Boolean.parseBoolean(args[3])){System.out.println("PASS source fixture qualified; no receiver claim");return;}
                var forward=run(java,root.resolve("receiver"+suffix),initial,false,26,ex);
                equal("round "+round,source,forward);inspectCycles("target "+round,forward);
                var actual=winners(source.getLast());check(actual.equals(List.of("minecraft:diorite","minecraft:granite")),"opposite winners missing: "+actual);
                for(int x:new int[]{-505,-520})check(state(source.getLast(),x,63,685).equals("minecraft:water"),"native basin did not fill");
                System.out.println("PASS round "+round+" t0..26: both complete native block palettes, moving pistons, block/fluid scheduling, multi-cycle clock, direct native-new event ordering matched");
                if(round==1){
                    var flipped=run(java,root.resolve("reverse"),change(initial,false),false,10,ex);
                    check(winners(flipped.getLast()).equals(List.of(actual.get(1),actual.get(0))),"changing only native block suborder did not reverse both winners");
                    System.out.println("PASS reversing only the captured block tick tie order reversed both actual piston outcomes");
                    run(java,root.resolve("legacy"),change(initial,true),true,0,ex);
                    System.out.println("PASS indistinguishable legacy cross-chunk ties refused before bridge ready");
                }
            }
        }
    }
}
