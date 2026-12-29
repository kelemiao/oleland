package io.github.kelemiao.oleland.kernel.nativeplay;

import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Explicit read-only observation protocol. No world writes or arbitrary coordinates. */
public final class NativePhaseWire {
    private NativePhaseWire(){}
    public static final int LIMIT=4096;
    public enum Status{OK,NOT_ALLOWED,NOT_READY,UNAVAILABLE,AMBIGUOUS,BUDGET}
    public record Request(long nonce) implements CustomPacketPayload{
        public static final Type<Request> TYPE=new Type<>(Identifier.fromNamespaceAndPath("oleland","native_phase_probe_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Request> CODEC=StreamCodec.of((b,v)->b.writeLong(v.nonce),b->new Request(b.readLong()));
        public Type<Request> type(){return TYPE;}
    }
    public record Reply(long nonce,Status status,long gameTime,String dimension,int centerX,int centerZ,
                        int missing,int inactive,int blocks,int fluids,int events,String digest) implements CustomPacketPayload{
        public static final Type<Reply> TYPE=new Type<>(Identifier.fromNamespaceAndPath("oleland","native_phase_report_v1"));
        public Reply{
            Objects.requireNonNull(status);Objects.requireNonNull(dimension);Objects.requireNonNull(digest);
            if(gameTime < -1||dimension.length()>128||Math.abs((long)centerX)>1875000||Math.abs((long)centerZ)>1875000
                    ||missing<0||missing>9||inactive<0||inactive>9||inactive+missing>9
                    ||blocks<0||fluids<0||events<0||(long)blocks+fluids+events>LIMIT)
                throw new IllegalArgumentException("Invalid phase report");
            if(status==Status.OK?gameTime<0||dimension.isEmpty()||missing!=0||inactive!=0||!digest.matches("[a-f0-9]{64}")
                    :!digest.isEmpty()||blocks!=0||fluids!=0||events!=0)
                throw new IllegalArgumentException("Invalid phase result");
            if((status==Status.NOT_ALLOWED||status==Status.NOT_READY)
                    &&(gameTime!=-1||!dimension.isEmpty()||centerX!=0||centerZ!=0||missing!=0||inactive!=0))
                throw new IllegalArgumentException("Denied response carried observation metadata");
        }
        public static Reply denied(long nonce,Status status){
            if(status==Status.OK)throw new IllegalArgumentException();
            return new Reply(nonce,status,-1,"",0,0,0,0,0,0,0,"");
        }
        public static final StreamCodec<RegistryFriendlyByteBuf,Reply> CODEC=StreamCodec.of((b,v)->{
            b.writeLong(v.nonce);b.writeEnum(v.status);b.writeLong(v.gameTime);b.writeUtf(v.dimension,128);b.writeInt(v.centerX);b.writeInt(v.centerZ);
            b.writeVarInt(v.missing);b.writeVarInt(v.inactive);b.writeVarInt(v.blocks);b.writeVarInt(v.fluids);b.writeVarInt(v.events);b.writeUtf(v.digest,64);
        },b->new Reply(b.readLong(),b.readEnum(Status.class),b.readLong(),b.readUtf(128),b.readInt(),b.readInt(),
                b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readUtf(64)));
        public Type<Reply> type(){return TYPE;}
    }
}
