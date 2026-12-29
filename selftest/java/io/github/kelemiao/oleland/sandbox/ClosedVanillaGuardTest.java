package io.github.kelemiao.oleland.sandbox;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.UUID;
import java.time.*;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;

/** No Minecraft process, no real folders. Actual lock, reparse link and
 * real previously generated Fabric synthetic world negative fixtures. */
public final class ClosedVanillaGuardTest {
    @FunctionalInterface private interface Attempt {void call()throws Exception;}
    private static void rejects(String label,String text,Attempt attempt)throws Exception{
        try{attempt.call();throw new AssertionError("Accepted "+label);}
        catch(IOException denied){
            if(text!=null&&!denied.getMessage().contains(text))throw new AssertionError(label+": unexpected rejection "+denied,denied);
            System.out.println("PASS "+label+": "+denied.getMessage());
        }
    }
    private static byte[] digest(Path f)throws Exception{return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f));}
    private static final class NativeWitness implements ClosedVanillaWorld.LockWitness{
        final Path source,signals;Process monitor;
        NativeWitness(Path source,Path pool)throws IOException{
            this.source=source;
            signals=Files.createTempDirectory(pool,"native-lock-witness-");
        }
        private static String q(String value){return "\""+value.replace('\\','/')+"\"";}
        Process launch(String mode)throws IOException{
            var javaBin=Path.of(System.getProperty("java.home"),"bin",
                    System.getProperty("os.name","").startsWith("Windows")?"java.exe":"java");
            var argfile=signals.resolve(mode+".args");
            Files.writeString(argfile,String.join("\n","-Xmx128m","-XX:ActiveProcessorCount=1","-cp",q(System.getProperty("java.class.path")),
                    ClosedVanillaLockProbe.class.getName(),mode,q(source.toString()),q(signals.toString())),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
            return new ProcessBuilder(javaBin.toString(),"@"+argfile).redirectErrorStream(true).redirectOutput(signals.resolve(mode+".log").toFile()).start();
        }
        private static void waitExit(Process p)throws Exception{
            if(!p.waitFor(15,TimeUnit.SECONDS)){p.destroyForcibly().waitFor();throw new AssertionError("Independent native lock probe timed out");}
            if(p.exitValue()!=0)throw new AssertionError("Independent native lock probe exit "+p.exitValue());
        }
        public void checked(boolean begin)throws IOException{
            try{
                if(begin){
                    monitor=launch("monitor");
                    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
                    while(!Files.exists(signals.resolve("ready"))){
                        if(!monitor.isAlive()||System.nanoTime()-until>=0)throw new AssertionError("Native lock monitor did not observe actual denial");
                        Thread.sleep(10);
                    }
                }else{
                    Thread.sleep(50); // ensure at least one repeated OS probe at this final held boundary
                    Files.writeString(signals.resolve("stop"),"held",StandardOpenOption.CREATE_NEW);
                    waitExit(monitor);
                    int denied=Integer.parseInt(Files.readString(signals.resolve("proof")));
                    if(denied<2)throw new AssertionError("Missing repeated cross-process native lock denial");
                    System.out.println(Files.readString(signals.resolve("monitor.log")).trim());
                    monitor=null;
                }
            }catch(IOException e){throw e;}catch(Exception e){throw new IOException("Native independent lock probe failure",e);}
            finally{
                if(monitor!=null&&(!begin||!Files.exists(signals.resolve("ready")))){
                    if(monitor.isAlive())monitor.destroyForcibly();
                }
            }
        }
        void released()throws Exception{
            var process=launch("free");waitExit(process);
            System.out.println(Files.readString(signals.resolve("free.log")).trim());
        }
    }
    public static void main(String[] args)throws Exception{
        var game=Path.of(args[0]).toRealPath();var independent=Path.of(args[1]).toRealPath();var owner=UUID.fromString(args[2]);
        var saves=game.resolve("saves");var locked=saves.resolve("locked").resolve("session.lock");
        var original=digest(locked);var packData=saves.resolve("fabric-origin").resolve("level.dat");var dataHash=digest(packData);
        var packLock=saves.resolve("fabric-origin/session.lock");var packLockHash=digest(packLock);
        var dataMtime=Files.getLastModifiedTime(packData);var lockMtime=Files.getLastModifiedTime(packLock);
        for(String wrong:new String[]{"../fabric-origin","C:\\Windows","sub/world","sub\\world",".","..","CON","trailing."," trailing"})
            rejects("unsafe folder "+wrong,"目录名",()->ClosedVanillaWorld.capture(game,wrong,independent,owner,()->false));
        try(var channel=FileChannel.open(locked,StandardOpenOption.READ,StandardOpenOption.WRITE);var lock=channel.tryLock()){
            if(lock==null||lock.isShared())throw new AssertionError("Fixture expected actual exclusive lock");
            rejects("existing native exclusive lock","currently open",()->ClosedVanillaWorld.capture(game,"locked",independent,owner,()->false));
        }
        rejects("failed closed copy releases native lock",null,()->ClosedVanillaWorld.capture(game,"locked",independent,owner,()->false));
        try(var channel=FileChannel.open(locked,StandardOpenOption.READ,StandardOpenOption.WRITE);var lock=channel.tryLock()){
            if(lock==null||lock.isShared())throw new AssertionError("Native lock leaked after rejection");
        }
        rejects("junction/reparse source",null,()->ClosedVanillaWorld.capture(game,"linked",independent,owner,()->false));
        rejects("other existing player UUID","Unsupported file",()->ClosedVanillaWorld.capture(game,"fabric-origin",independent,UUID.randomUUID(),()->false));
        var witness=new NativeWitness(packLock,independent);
        rejects("actual native Fabric-enabled source pack", "no external/Fabric data packs",()->ClosedVanillaWorld.capture(game,"fabric-origin",independent,owner,()->false,witness));
        witness.released();
        if(!java.util.Arrays.equals(packLockHash,digest(packLock))||!dataMtime.equals(Files.getLastModifiedTime(packData))
                ||!lockMtime.equals(Files.getLastModifiedTime(packLock)))throw new AssertionError("Native lock/image proof changed original bytes or mtime");
        if(!java.util.Arrays.equals(original,digest(locked))||!java.util.Arrays.equals(dataHash,digest(packData)))throw new AssertionError("Read-only rejection changed source bytes");
        System.out.println("PASS rejected existing lock and real synthetic world bytes unchanged");
    }
}
