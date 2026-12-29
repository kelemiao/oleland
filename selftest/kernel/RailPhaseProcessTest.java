package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.nbt.*;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.UUIDUtil;
import static io.github.kelemiao.oleland.kernel.execution.ScheduledPhaseProcessTest.*;

public final class RailPhaseProcessTest {
    record Frame(ChunkBatch batch,Map<String,Object> values,Map<String,CompoundTag> entity){}
    private static final String ENT="oleland:active_entities";
    private static Frame observe(FabricProcessBackend.Link link,long gt)throws Exception{
        var batch=get(link.captureGroup(AREA)).orElseThrow(()->new AssertionError("native capture unavailable at "+gt));
        check(batch.gameTime()==gt,"capture time");
        var values=new TreeMap<String,Object>(observables(batch));var carts=new TreeMap<String,CompoundTag>();
        for(var c:batch.frames()){
            var data=nbt(c);
            var rows=data.getCompoundOrEmpty(ENT).getListOrEmpty("entries");
            for(var raw:rows){
                var row=(CompoundTag)raw;var entity=row.getCompoundOrEmpty("data");
                var id=entity.getStringOr("id","");
                check(Set.of("minecraft:minecart","minecraft:chest_minecart","minecraft:hopper_minecart").contains(id),"unexpected active entity "+id);
                check(carts.put(id,row)==null,"duplicate cart");
                values.put("cart/"+id,row);
            }
        }
        check(carts.size()==3,"not all 3 native rail entities captured");return new Frame(batch,values,carts);
    }
    static List<Frame> run(Path java,Path dir,ChunkBatch initial, String refusal, int frames,ExecutorService executor)throws Exception{
        var lines=new java.util.concurrent.CopyOnWriteArrayList<String>();
        java.util.function.Consumer<String> log=s->{lines.add(s);System.out.println(s);};
        var backend=initial==null?FabricProcessBackend.snapshots(java,dir,log,null):FabricProcessBackend.restore(java,dir,log,initial);
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.CHUNK_SNAPSHOT);FabricProcessBackend.Link link;
        var out=new ArrayList<Frame>();
        boolean source=initial==null,bad=refusal!=null;
        try(run){
            link=run.host();long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!link.readyForLogin()){
                if(link.failure()!=null||run.isRetired())break;
                check(System.nanoTime()<until,"boot timeout");Thread.sleep(25);
            }
            if(bad){check(!link.readyForLogin(),"incorrectly admitted missing cart sidecar");}
            else{
                check(link.readyForLogin(),"native rail boot failed: "+link.failure());var gt=get(link.readClock()).gameTime();
                if(source){for(int i=0;i<3;i++)step(link,gt++);}
                for(int i=0;i<frames;i++){
                    if(i>0)step(link,gt++);
                    Frame f=observe(link,gt);out.add(f);
                    System.out.println("RAIL "+dir.getFileName()+" +"+i+" x="+f.entity.values().stream().map(r->r.getCompoundOrEmpty("data").read("Pos",Vec3.CODEC).orElseThrow().x).toList()
                            +" momentum="+f.entity.values().stream().map(r->r.getCompoundOrEmpty("data").read("Motion",Vec3.CODEC).orElseThrow().x).toList()
                            +" hopper="+items(f,"minecraft:hopper_minecart", "minecraft:copper_ingot")
                            +" old-damage="+f.entity.get("minecraft:minecart").getCompoundOrEmpty("railPhase").getFloatOr("damage",-999));
                }
                if(source){
                    // Source capture 3..21 inclusive already complete. Actual incompatible
                    // noGravity state appears only after t+23. Not a synthetic edited archive.
                    step(link,gt++);step(link,gt++);
                    check(get(link.captureGroup(AREA)).isEmpty(),"unsupported live no-gravity source returned archive");
                    check(lines.stream().anyMatch(s->s.contains("unsupported no-gravity minecart introduced")),"negative source fixture missing");
                    System.out.println("PASS live native invalid source refused at complete capture");
                }
            }
        }finally{check(run.awaitRetired(30000),"rail server not retired");}
        if(bad){check(lines.stream().anyMatch(s->s.contains(refusal)),"wrong import rejection");System.out.println("PASS " +refusal+" rejected before control");}
        else check(get(link.termination()) instanceof Process p&&p.exitValue()==0,"native child exit");
        return out;
    }
    static int items(Frame f,String type,String item){
        int n=0;
        for(var r:f.entity.get(type).getCompoundOrEmpty("data").getListOrEmpty("Items")){
            var s=(CompoundTag)r;if(item.equals(s.getStringOr("id","")))n+=s.getIntOr("count",-100);
        }
        return n;
    }
    static int supply(Frame f){
        for(var c:f.batch.frames())try{
            for(var r:nbt(c).getListOrEmpty("block_entities")){
                var e=(CompoundTag)r;if(e.getIntOr("x",0)==-510&&e.getIntOr("y",0)==65&&e.getIntOr("z",0)==685)
                    return e.getListOrEmpty("Items").stream().mapToInt(x->((CompoundTag)x).getIntOr("count",0)).sum();
            }
        }catch(IOException failure){throw new RuntimeException(failure);}
        throw new AssertionError("supply missing");
    }
    static void compare(List<Frame> source,int from,List<Frame> target)throws Exception{
        for(int i=0;i<target.size();i++){
            var a=source.get(from+i).values;var b=target.get(i).values;
            if(!a.equals(b)){var keys=new TreeSet<>(a.keySet());keys.addAll(b.keySet());for(var k:keys)if(!Objects.equals(a.get(k),b.get(k)))throw new AssertionError("first rail divergence t"+(from+i)+" "+k+" source="+a.get(k)+" target="+b.get(k));}
        }
        System.out.println("PASS source t+"+from+".."+(from+target.size()-1)+" native exact cart UUID/type/position/velocity/age/phase, container quantities and ordered chunk state");
    }
    static ChunkBatch absent(ChunkBatch b)throws Exception{
        var frames=new ArrayList<ChunkSnapshot>();
        for(var c:b.frames()){
            var tag=nbt(c);boolean modified=false;
            for(var raw:tag.getCompoundOrEmpty(ENT).getListOrEmpty("entries")){var row=(CompoundTag)raw;if(row.contains("railPhase")){row.remove("railPhase");modified=true;break;}}
            if(!modified){frames.add(c);continue;}
            var bytes=new ByteArrayOutputStream();NbtIo.write(tag,new DataOutputStream(bytes));
            frames.add(new ChunkSnapshot(c.x(),c.z(),c.gameTime(),bytes.toByteArray()));
        }
        return new ChunkBatch(frames);
    }

    public static void main(String...args)throws Exception{
        var java=Path.of(args[0]);var root=Path.of(args[1]);var only=args.length>2&&Boolean.parseBoolean(args[2]);
        try(var ex=Executors.newVirtualThreadPerTaskExecutor()){
            var src=run(java,root.resolve("source"),null,null,19,ex);var start=src.getFirst();var end=src.getLast();
            for(String type:start.entity.keySet()){
                var a=start.entity.get(type).getCompoundOrEmpty("data");var b=end.entity.get(type).getCompoundOrEmpty("data");
                var x=a.read("Pos",Vec3.CODEC).orElseThrow().x;var y=b.read("Pos",Vec3.CODEC).orElseThrow().x;
                check(x< -512&&y> -512,"cart did not cross actual chunk boundary "+type+" "+x+"->"+y);
            }
            check(src.stream().anyMatch(f->f.entity.values().stream().anyMatch(r->r.getCompoundOrEmpty("data").read("Motion",Vec3.CODEC).orElseThrow().x>1)),
                    "source fixture did not exercise native cached momentum greater than one");
            check(items(start,"minecraft:hopper_minecart","minecraft:copper_ingot")==3&&items(end,"minecraft:hopper_minecart","minecraft:copper_ingot")>3
                    &&supply(end)+items(end,"minecraft:hopper_minecart","minecraft:copper_ingot")==16
                    &&items(end,"minecraft:chest_minecart","minecraft:iron_ingot")==19,"No native inventory transfer or conservation");
            check(src.stream().anyMatch(f->f.entity.get("minecraft:hopper_minecart").getCompoundOrEmpty("data").getBooleanOr("Enabled",false))
                    &&src.stream().anyMatch(f->!f.entity.get("minecraft:hopper_minecart").getCompoundOrEmpty("data").getBooleanOr("Enabled",true)),
                    "native activator did not disable hopper");
            boolean detector=false;
            for(var f:src)if(block(f.batch,-509,64,680).getCompoundOrEmpty("Properties").getStringOr("powered","").equals("true"))detector=true;
            check(detector,"native detector never powered");
            check(start.entity.get("minecraft:minecart").getCompoundOrEmpty("railPhase").getIntOr("hurtTime",0)>0
                    &&end.entity.get("minecraft:minecart").getCompoundOrEmpty("railPhase").getIntOr("hurtTime",-1)==0,"missing cooldown");
            if(only){System.out.println("PASS native rail source fixture qualified: cross-boundary 3 carts, actual hopper intake, damage timer");return;}
            compare(src,0,run(java,root.resolve("receiver"),start.batch,null,19,ex));
            compare(src,11,run(java,root.resolve("mid"),src.get(11).batch,null,8,ex));
            run(java,root.resolve("bad"),absent(start.batch),"Missing native rail phase",0,ex);
            ChunkBatch clipped=null;
            for(var f:src){
                var normal=f.entity.get("minecraft:minecart").getCompoundOrEmpty("data").read("Pos",Vec3.CODEC).orElseThrow();
                if(normal.x< -512&&normal.x> -513.8){clipped=new ChunkBatch(List.of(f.batch.frames().getFirst()));break;}
            }
            check(clipped!=null,"no captured edge phase for refusal");
            run(java,root.resolve("clipped"),clipped,"current interaction neighborhood outside captured chunks",0,ex);
            System.out.println("PASS two native rail source/receiver start phases and all three adversarial refusals");
        }
    }
}
