package io.github.kelemiao.oleland.sandbox;

import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;

/** A second, independent JVM probes the actual OS lock, not Java's same-JVM
 * OverlappingFileLockException. Only used with a disposable synthetic save. */
public final class ClosedVanillaLockProbe {
    private static boolean blocked(FileChannel channel)throws IOException{
        try(var lock=channel.tryLock()){return lock==null;}
    }
    public static void main(String[] args)throws Exception{
        String mode=args[0];Path file=Path.of(args[1]);Path signal=Path.of(args[2]);
        try(var channel=FileChannel.open(file,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
            if("free".equals(mode)){
                if(blocked(channel))throw new AssertionError("Native exclusive lock leaked after the source proof");
                System.out.println("PASS second independent JVM acquired released native source lock");
                return;
            }
            if(!"monitor".equals(mode))throw new IllegalArgumentException("monitor/free");
            int attempts=0;
            var stop=signal.resolve("stop");
            var ready=signal.resolve("ready");
            long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            do{
                if(!blocked(channel))throw new AssertionError("Independent native process acquired supposedly held source lock");
                if(attempts++==0)Files.writeString(ready,"blocked",StandardOpenOption.CREATE_NEW);
                if(Files.exists(stop))break;
                if(System.nanoTime()-until>=0)throw new AssertionError("Monitor timed out");
                Thread.sleep(10);
            }while(true);
            if(attempts<2)throw new AssertionError("Did not sample held lock twice");
            Files.writeString(signal.resolve("proof"),Integer.toString(attempts),StandardOpenOption.CREATE_NEW);
            System.out.println("PASS independent JVM denied native exclusive lock "+attempts+" times from first identity proof through final held boundary");
        }
    }
}
