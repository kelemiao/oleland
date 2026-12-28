package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

/** Local, explicitly requested frozen-session transport file. No login credentials
 * or executable data. Integrity is not a signature: import additionally requires
 * the explicitly reviewed installation digest and expected player identity.
 */
public final class SessionArchive {
    private static final int MAGIC=0x4f4c5341, VERSION=1, VERSION_CONTEXT=2;
    private static final String GAME="1.21.11";
    private static final int MAX_PAYLOAD=ChunkBatch.MAX_BYTES+PlayerSnapshot.MAX_BYTES+WorldContext.MAX_BYTES+4096;
    private SessionArchive(){}

    private static void digestFormat(String digest){
        if(digest==null||!digest.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Expected reviewed SHA-256");
    }
    private static byte[] hash(byte[] data){
        try{return MessageDigest.getInstance("SHA-256").digest(data);}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }

    /** Never replace a file. A failed or interrupted write is not a valid archive. */
    public static void writeNew(Path destination,String installation,FrozenSession session)throws IOException{
        digestFormat(installation);Objects.requireNonNull(session);
        var encoded=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(encoded)){session.write(out,session.context()!=null);}
        byte[] payload=encoded.toByteArray();
        if(payload.length<1||payload.length>MAX_PAYLOAD)throw new IOException("Session archive exceeds budget");
        try(var channel=FileChannel.open(destination,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
            var out=new DataOutputStream(Channels.newOutputStream(channel))){
            out.writeInt(MAGIC);out.writeInt(session.context()==null?VERSION:VERSION_CONTEXT);out.writeUTF(GAME);out.writeUTF(installation);
            var id=session.player().id();
            out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());
            out.writeInt(payload.length);out.write(hash(payload));out.write(payload);out.flush();channel.force(true);
        }
    }

    public static FrozenSession read(Path source,String expectedInstallation,UUID expectedPlayer)throws IOException{
        digestFormat(expectedInstallation);Objects.requireNonNull(expectedPlayer);
        if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||Files.size(source)>MAX_PAYLOAD+1024L)
            throw new IOException("Invalid session archive file");
        try(var in=new DataInputStream(Files.newInputStream(source,LinkOption.NOFOLLOW_LINKS))){
            if(in.readInt()!=MAGIC)throw new IOException("Wrong archive format");
            int version=in.readInt();
            if((version!=VERSION&&version!=VERSION_CONTEXT)||!GAME.equals(in.readUTF()))
                throw new IOException("Wrong archive format or Minecraft version");
            if(!expectedInstallation.equals(in.readUTF()))throw new IOException("Installation review mismatch");
            var id=new UUID(in.readLong(),in.readLong());
            if(!expectedPlayer.equals(id))throw new IOException("Archive profile mismatch");
            int length=in.readInt();
            if(length<1||length>MAX_PAYLOAD)throw new IOException("Invalid archive length");
            byte[] expectedHash=new byte[32];in.readFully(expectedHash);
            byte[] payload=new byte[length];in.readFully(payload);
            if(in.read()!=-1||!MessageDigest.isEqual(expectedHash,hash(payload)))
                throw new IOException("Incomplete, changed or trailing archive data");
            try(var frame=new DataInputStream(new ByteArrayInputStream(payload))){
                var session=FrozenSession.read(frame,expectedPlayer,version==VERSION_CONTEXT);
                if(frame.read()!=-1)throw new IOException("Trailing session payload");
                return session;
            }
        }
    }
}
