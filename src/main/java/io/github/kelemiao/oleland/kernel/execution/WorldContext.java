package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.*;

/** Versioned, pure transport for explicitly supported native overworld context.
 * No RNG, seed, arbitrary data, dimensions, command text, or credentials. */
public record WorldContext(long gameTime,long dayTime,int difficulty,boolean difficultyLocked,boolean hardcore,
                           Weather weather,Border border,List<Rule> rules) {
    private static final int VERSION=1;
    public static final int MAX_BYTES=32768, MAX_RULES=128;
    public static final long MAX_TIME=Long.MAX_VALUE-1_000_000;
    public record Weather(boolean raining,boolean thundering,int clearTime,int rainTime,int thunderTime,
                          float rain,float oldRain,float thunder,float oldThunder) {
        public Weather {
            if(clearTime<0||rainTime<0||thunderTime<0||!unit(rain)||!unit(oldRain)||!unit(thunder)||!unit(oldThunder))
                throw new IllegalArgumentException("Invalid native weather");
        }
    }
    /** Only a stationary border is representable. No elapsed interpolation is invented. */
    public record Border(double centerX,double centerZ,double size,int absoluteMaxSize,
                         double damagePerBlock,double safeZone,int warningBlocks,int warningTime) {
        public Border {
            if(!finite(centerX,-29999984,29999984)||!finite(centerZ,-29999984,29999984)
                    ||!finite(size,1,59999968)||absoluteMaxSize<1||absoluteMaxSize>29999984
                    ||!finite(damagePerBlock,0,10000)||!finite(safeZone,0,30000000)
                    ||warningBlocks<0||warningBlocks>1_000_000||warningTime<0||warningTime>1_000_000)
                throw new IllegalArgumentException("Invalid stationary world border");
        }
    }
    /** Integer values are bounded here and additionally checked by native rule-specific codecs. */
    public record Rule(String id,boolean integer,int value) {
        public Rule {
            if(id==null||!id.matches("minecraft:[a-z0-9_./-]{1,96}")
                    ||(integer?(value< -1||value>1_000_000):(value!=0&&value!=1)))
                throw new IllegalArgumentException("Invalid vanilla rule");
        }
    }
    public WorldContext {
        if(gameTime<0||gameTime>MAX_TIME||dayTime<0||dayTime>MAX_TIME||difficulty<0||difficulty>3
                ||weather==null||border==null||rules==null||rules.isEmpty()||rules.size()>MAX_RULES)
            throw new IllegalArgumentException("Invalid world context");
        String previous="";
        for(var rule:rules){
            if(rule==null||rule.id().compareTo(previous)<=0)throw new IllegalArgumentException("Duplicate or unordered world rule");
            previous=rule.id();
        }
        rules=List.copyOf(rules);
    }
    private static boolean unit(float value){return Float.isFinite(value)&&value>=0&&value<=1;}
    private static boolean finite(double value,double min,double max){return Double.isFinite(value)&&value>=min&&value<=max;}

    void write(DataOutput out)throws IOException{
        out.writeByte(VERSION);out.writeLong(gameTime);out.writeLong(dayTime);out.writeByte(difficulty);
        out.writeBoolean(difficultyLocked);out.writeBoolean(hardcore);
        out.writeBoolean(weather.raining);out.writeBoolean(weather.thundering);
        out.writeInt(weather.clearTime);out.writeInt(weather.rainTime);out.writeInt(weather.thunderTime);
        out.writeFloat(weather.rain);out.writeFloat(weather.oldRain);out.writeFloat(weather.thunder);out.writeFloat(weather.oldThunder);
        out.writeDouble(border.centerX);out.writeDouble(border.centerZ);out.writeDouble(border.size);
        out.writeInt(border.absoluteMaxSize);out.writeDouble(border.damagePerBlock);out.writeDouble(border.safeZone);
        out.writeInt(border.warningBlocks);out.writeInt(border.warningTime);
        out.writeShort(rules.size());
        for(var rule:rules){out.writeUTF(rule.id);out.writeBoolean(rule.integer);out.writeInt(rule.value);}
    }

    static WorldContext read(DataInput in)throws IOException{
        if(in.readUnsignedByte()!=VERSION)throw new IOException("Unknown world context format");
        try{
            long gt=in.readLong(),dt=in.readLong();int difficulty=in.readUnsignedByte();
            boolean locked=bool(in),hardcore=bool(in),raining=bool(in),thunder=bool(in);
            var weather=new Weather(raining,thunder,in.readInt(),in.readInt(),in.readInt(),
                    in.readFloat(),in.readFloat(),in.readFloat(),in.readFloat());
            var border=new Border(in.readDouble(),in.readDouble(),in.readDouble(),in.readInt(),
                    in.readDouble(),in.readDouble(),in.readInt(),in.readInt());
            int count=in.readUnsignedShort();if(count<1||count>MAX_RULES)throw new IOException("Invalid world rule count");
            var rules=new ArrayList<Rule>(count);
            for(int i=0;i<count;i++){
                int length=in.readUnsignedShort();if(length<11||length>106)throw new IOException("Invalid rule identifier length");
                byte[] id=new byte[length];in.readFully(id);
                rules.add(new Rule(new String(id,java.nio.charset.StandardCharsets.US_ASCII),bool(in),in.readInt()));
            }
            return new WorldContext(gt,dt,difficulty,locked,hardcore,weather,border,rules);
        }catch(IllegalArgumentException invalid){throw new IOException("Malformed world context",invalid);}
    }
    private static boolean bool(DataInput in)throws IOException{
        int value=in.readUnsignedByte();if(value>1)throw new IOException("Invalid world context boolean");return value==1;
    }
}
