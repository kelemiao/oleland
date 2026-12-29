package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;

/** Test-only preflight; a disposable copy of previously generated synthetic
 * game data, never a real user save. Does NOT launch a native game process. */
public final class SavedFixtureStageCheck {
    public static void main(String[] args)throws Exception{
        if(args.length!=3)throw new IllegalArgumentException("SYNTHETIC_COPY JAVA UUID");
        var lab=Path.of(args[0]).toRealPath();
        var java=Path.of(args[1]).toRealPath();
        UUID expected=UUID.fromString(args[2]);
        var dir=lab.resolve("receiver");
        try{
            new DedicatedBackend(java,dir,System.out::println).prepare();
            throw new AssertionError("Unreviewed existing game directory accepted");
        }catch(IOException rejected){
            if(!rejected.getMessage().contains("unused test directory without a world"))throw rejected;
            System.out.println("PASS raw existing world refused: "+rejected.getMessage());
        }
        var staged=SavedWorldFixture.strictStage(lab,java,expected);
        new DedicatedBackend(staged,System.out::println).prepare();
        staged.claimForLaunch(); // consumes a single-use test handle, no native process is started
        System.out.println("PASS exact reviewed synthetic saved Stage prepared AND claimed by unchanged production manifest verification");
        // Mutation occurs only in this deliberately separate audit copy.
        var again=SavedWorldFixture.strictStage(lab,java,expected);
        var control=dir.resolve("world/level.dat");var bytes=Files.readAllBytes(control);
        try{
            bytes[bytes.length-1]^=1;
            Files.write(control,bytes);
            try{again.claimForLaunch();throw new AssertionError("Modified synthetic saved state accepted");}
            catch(IOException rejected){System.out.println("PASS post-review modified generated file refused: "+rejected.getMessage());}
        }finally{bytes[bytes.length-1]^=1;Files.write(control,bytes);}
    }
}
