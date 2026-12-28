package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.*;

/** Explicit, Paper-only single-chunk deterministic block phase. No player,
 * entity, fluid, global RNG, cross-chunk order or arbitrary world continuation. */
public final class PaperActivePlan {
    public enum Scope { FROZEN_SINGLE_CHUNK_BLOCK_PHASE_DISCARD_PLAYER }
    public static final String VERIFIED_PAPER_SHA256="2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1";
    public static final int MAX_EVENTS=32,MAX_TICKS=32,MAX_PISTONS=16;
    public record Event(int x,int y,int z,String block,int a,int b){
        public Event{
            if(!interior(x,y,z)||!("minecraft:piston".equals(block)||"minecraft:sticky_piston".equals(block))
                    ||a<0||a>2||b<2||b>5)throw new IllegalArgumentException("Unsupported bounded native piston event");
        }
        void write(DataOutput out)throws IOException{out.writeInt(x);out.writeInt(y);out.writeInt(z);out.writeUTF(block);out.writeInt(a);out.writeInt(b);}
        static Event read(DataInput in)throws IOException{
            try{return new Event(in.readInt(),in.readInt(),in.readInt(),in.readUTF(),in.readInt(),in.readInt());}
            catch(IllegalArgumentException invalid){throw new IOException("Invalid native block event",invalid);}
        }
    }
    public record Proof(int x,int z,long gameTime,String sha256,int ticks,int events,int movingPistons){
        public Proof{
            if(!remoteChunk(x,z)||gameTime<0||sha256==null||!sha256.matches("[0-9a-f]{64}")
                    ||ticks<0||ticks>MAX_TICKS||events<0||events>MAX_EVENTS||movingPistons<0||movingPistons>MAX_PISTONS)
                throw new IllegalArgumentException("Invalid bounded Paper phase proof");
        }
        void write(DataOutput out)throws IOException{
            out.writeInt(x);out.writeInt(z);out.writeLong(gameTime);out.writeUTF(sha256);out.writeByte(ticks);out.writeByte(events);out.writeByte(movingPistons);
        }
        static Proof read(DataInput in)throws IOException{
            try{return new Proof(in.readInt(),in.readInt(),in.readLong(),in.readUTF(),in.readUnsignedByte(),in.readUnsignedByte(),in.readUnsignedByte());}
            catch(IllegalArgumentException invalid){throw new IOException("Malformed native active proof",invalid);}
        }
    }
    public record Reading(Proof proof,WorldContext context){
        public Reading{if(proof==null||context==null||proof.gameTime()!=context.gameTime())throw new IllegalArgumentException("Mixed native phase time");}
        void write(DataOutput out)throws IOException{proof.write(out);context.write(out);}
        static Reading read(DataInput in)throws IOException{
            try{return new Reading(Proof.read(in),WorldContext.read(in));}
            catch(IllegalArgumentException invalid){throw new IOException("Invalid phase/context",invalid);}
        }
    }
    private final Scope scope;
    private final String sourceReview;
    private final Reading initial;
    private final List<Event> events;
    private final StaticTerrainPlan.Region region;
    public PaperActivePlan(Scope scope,String sourceReview,Reading initial,List<Event> events,StaticTerrainPlan.Region region){
        if(scope!=Scope.FROZEN_SINGLE_CHUNK_BLOCK_PHASE_DISCARD_PLAYER||sourceReview==null||!sourceReview.matches("[0-9a-f]{64}")
                ||initial==null||events==null||events.size()!=initial.proof.events()||events.size()>MAX_EVENTS||region==null
                ||!region.name().equals("r."+(initial.proof.x()>>5)+"."+(initial.proof.z()>>5)+".mca"))
            throw new IllegalArgumentException("Explicit bounded Paper active phase required");
        if(initial.proof.ticks()+initial.proof.events()+initial.proof.movingPistons()==0)
            throw new IllegalArgumentException("No active block phase");
        if(!deterministicContext(initial.context))throw new IllegalArgumentException("Unsupported active world context");
        var seen=new HashSet<Event>();
        for(var event:events)if(event.x()>>4!=initial.proof.x()||event.z()>>4!=initial.proof.z()||!seen.add(event))
            throw new IllegalArgumentException("Active event outside one chunk or duplicate");
        this.scope=scope;this.sourceReview=sourceReview;this.initial=initial;this.events=List.copyOf(events);this.region=region;
    }
    public static boolean remoteChunk(int x,int z){
        return ChunkSnapshot.valid(x,z)&&Math.max(Math.abs((long)x),Math.abs((long)z))>=16;
    }
    public static boolean interior(int x,int y,int z){
        return remoteChunk(x>>4,z>>4)&&y>StaticTerrainDigest.MIN_Y+3&&y<StaticTerrainDigest.MAX_Y-4
                &&(x&15)>=3&&(x&15)<=12&&(z&15)>=3&&(z&15)<=12;
    }
    public static boolean deterministicContext(WorldContext context){
        if(context==null||context.hardcore()||context.weather().raining()||context.weather().thundering()
                ||context.weather().rain()!=0||context.weather().oldRain()!=0||context.weather().thunder()!=0||context.weather().oldThunder()!=0)return false;
        for(String name:List.of("random_tick_speed","spawn_mobs","spawn_monsters","advance_weather")){
            var rule=context.rules().stream().filter(r->r.id().equals("minecraft:"+name)).findFirst().orElse(null);
            if(rule==null||rule.value()!=0)return false;
        }
        return true;
    }
    public Scope scope(){return scope;}
    public String sourceReview(){return sourceReview;}
    public Reading initial(){return initial;}
    public List<Event> events(){return events;}
    public StaticTerrainPlan.Region region(){return region;}
}