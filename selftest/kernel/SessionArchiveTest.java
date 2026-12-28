package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class SessionArchiveTest {
    interface Attempt {void run()throws IOException;}
    static void reject(Attempt run)throws Exception{try{run.run();throw new AssertionError("accepted invalid archive");}catch(IOException expected){}}
    public static void main(String[]args)throws Exception{
        var dir=Path.of(args[0]);var file=dir.resolve("archive.valid");
        var id=UUID.fromString("11111111-2222-3333-4444-555555555555");
        String review="a".repeat(64);
        var player=new PlayerSnapshot(id,71,-7,-60,5,90,0,3,new byte[]{2,4,6});
        var frame=FrozenSession.capture(player,List.of(new ChunkBatch.Position(-1,0)),
                (x,z)->new ChunkSnapshot(x,z,71,new byte[]{1,3,5}));
        SessionArchive.writeNew(file,review,frame);
        byte[] original=Files.readAllBytes(file);
        var opened=SessionArchive.read(file,review,id);
        if(opened.player().gameTime()!=71||!Arrays.equals(player.inventory(),opened.player().inventory())
                ||!Arrays.equals(opened.chunks().frames().getFirst().nbt(),new byte[]{1,3,5}))
            throw new AssertionError("archive frame changed");
        reject(()->SessionArchive.writeNew(file,review,frame));
        if(!Arrays.equals(Files.readAllBytes(file),original))throw new AssertionError("overwrote existing archive");
        reject(()->SessionArchive.read(file,"b".repeat(64),id));
        reject(()->SessionArchive.read(file,review,UUID.randomUUID()));
        byte[] broken=original.clone();broken[broken.length-1]^=1;
        var changed=dir.resolve("archive.changed");Files.write(changed,broken);reject(()->SessionArchive.read(changed,review,id));
        var shortFile=dir.resolve("archive.short");Files.write(shortFile,Arrays.copyOf(original,original.length-1));reject(()->SessionArchive.read(shortFile,review,id));
        var trailing=dir.resolve("archive.trailing");Files.write(trailing,Arrays.copyOf(original,original.length+1));reject(()->SessionArchive.read(trailing,review,id));
        System.out.println("PASS archive native-frame envelope, installation/profile, digest, truncation, trailing bytes and no overwrite");
    }
}
