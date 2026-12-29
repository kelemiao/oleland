package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.security.*;
import java.util.*;

/** v6 bounded native whitelisted player payload, not a player save or world clock. */
public record PlatformGameplay(UUID profile,int held,byte[] payload,String proof){
    // An unreviewed payload is used only for decoding/negative tests, never published
    // by the source planner. The receiving native adapter requires a matching proof.
    public PlatformGameplay(UUID profile,int held,byte[] payload){this(profile,held,payload,"0".repeat(64));}
    public PlatformGameplay{
        if(profile==null||held<0||held>8||payload==null||payload.length==0||payload.length>PlayerSnapshot.MAX_BYTES||proof==null||!proof.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid gameplay identity, selected slot or size");
        payload=payload.clone();
    }
    @Override public byte[] payload(){return payload.clone();}
    public static String digest(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    /** Bind actual profile and selected slot as well as native encoded payload. */
    public String digest(){
        var canonical=java.nio.ByteBuffer.allocate(17+64+payload.length)
                .putLong(profile.getMostSignificantBits()).putLong(profile.getLeastSignificantBits()).put((byte)held).put(proof.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).put(payload);
        return digest(canonical.array());
    }
    void write(DataOutput out)throws IOException{
        out.writeLong(profile.getMostSignificantBits());out.writeLong(profile.getLeastSignificantBits());out.writeByte(held);
        out.writeInt(payload.length);out.writeUTF(proof);out.writeUTF(digest());out.write(payload);
    }
    static PlatformGameplay read(DataInput in)throws IOException{
        UUID id=new UUID(in.readLong(),in.readLong());int held=in.readUnsignedByte(),len=in.readInt();
        if(len<1||len>PlayerSnapshot.MAX_BYTES)throw new IOException("Gameplay payload budget");
        String proof=in.readUTF(),expected=in.readUTF();byte[] bytes=new byte[len];in.readFully(bytes);
        try{
            var result=new PlatformGameplay(id,held,bytes,proof);
            if(!result.digest().equals(expected))throw new IOException("Gameplay identity/selected/payload digest mismatch");
            return result;
        }catch(IllegalArgumentException bad){throw new IOException("Invalid gameplay payload",bad);}
    }
    public record Receipt(PlatformBackpack.State state,String digest){
        public Receipt{
            if(state==null||digest==null||(state==PlatformBackpack.State.VERIFIED?!digest.matches("[a-f0-9]{64}"):!digest.isEmpty()))
                throw new IllegalArgumentException("Malformed native gameplay receipt");
        }
        void write(DataOutput out)throws IOException{out.writeByte(state.ordinal());out.writeUTF(digest);}
        static Receipt read(DataInput in)throws IOException{
            int state=in.readUnsignedByte();if(state>=PlatformBackpack.State.values().length)throw new IOException("Invalid gameplay status");
            try{return new Receipt(PlatformBackpack.State.values()[state],in.readUTF());}catch(IllegalArgumentException bad){throw new IOException("Invalid gameplay receipt",bad);}
        }
    }
}
