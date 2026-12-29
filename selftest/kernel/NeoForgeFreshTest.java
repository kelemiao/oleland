import io.github.kelemiao.oleland.kernel.execution.*;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import java.util.concurrent.*;

public final class NeoForgeFreshTest{
    public static void main(String[] args)throws Exception{
        if(args.length!=4)throw new IllegalArgumentException("JAVA TEMPLATE BRIDGE RUN_POOL");
        var java=Path.of(args[0]);var template=Path.of(args[1]);var bridge=Path.of(args[2]);var pool=Path.of(args[3]);
        var installation=ServerInstallation.inspect(ServerInstallation.Kind.NEOFORGE,java,template,bridge,2048);
        try{ServerInstallation.inspect(ServerInstallation.Kind.FABRIC,java,template,bridge,2048);
            throw new AssertionError("NeoForge disguised as Fabric");}catch(IOException ok){}
        try{ServerInstallation.inspect(ServerInstallation.Kind.PURPUR,java,template,bridge,2048);
            throw new AssertionError("NeoForge disguised as Purpur");}catch(IOException ok){}
        verifyReleaseGate(template,pool);
        var review=installation.summary().digest();
        var noLogin=installation.stage(pool.resolve("closed-diagnostic"),review);
        var closed=new Properties();
        try(var input=Files.newInputStream(noLogin.directory().resolve("server.properties"))){closed.load(input);}
        if(!"true".equals(closed.getProperty("online-mode"))||!"true".equals(closed.getProperty("white-list"))
                ||!"true".equals(closed.getProperty("enforce-whitelist"))||!"[]".equals(Files.readString(noLogin.directory().resolve("whitelist.json"))))
            throw new AssertionError("Profile-less native diagnostic must be closed, never an open admission");
        System.out.println("PASS profile-less production NeoForge diagnostic empty whitelist + online-mode locked, no process launched");
        var custom=CustomCoreReviewTest.verify(installation,java,template,bridge,pool.resolve("custom-review"));
        var staged=custom.stageForProfile(pool,custom.digest(),UUID.randomUUID(),"NeverLogin");
        var backend=custom.backend(staged,System.out::println);
        if(backend.profile().scheduling()!=ExecutionBackend.Scheduling.SINGLE
                ||backend.profile().capabilities().contains(ExecutionBackend.Capability.FROZEN_SESSION)
                ||backend.profile().capabilities().contains(ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT))
            throw new AssertionError("NeoForge invented archive or regional capability");
        Files.writeString(staged.directory().resolve("whitelist.json"),"[]",StandardOpenOption.TRUNCATE_EXISTING);
        try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(backend,worker,ExecutionBackend.Capability.REGION_OBSERVATION);
            try(run){try{run.host();throw new AssertionError("Tampered NeoForge native profile launched");}catch(CompletionException rejected){}}
            finally{if(!run.awaitRetired(30000))throw new AssertionError("Rejected NeoForge stage did not retire");}
        }
        if(Files.exists(staged.directory().resolve("world")))throw new AssertionError("Tampered stage created native world");
        System.out.println("PASS actual reviewed NeoForge recipe whitelist tamper refused prior to launch");

        io.github.kelemiao.oleland.kernel.execution.PlatformOfflineLandingTest.run(custom.installation(),pool.resolve("fresh"),null,java.toString());
        var after=ServerInstallation.inspect(ServerInstallation.Kind.NEOFORGE,java,template,bridge,2048);
        if(!installation.summary().equals(after.summary())||!installation.fileDigests().equals(after.fileDigests()))throw new AssertionError("NeoForge source template changed");
        System.out.println("PASS NeoForge reviewed custom-selected native fresh actual runtime and login; source template unchanged");
    }
    private static void verifyReleaseGate(Path template,Path pool)throws Exception{
        var libs=new TreeMap<String,Path>();
        try(var paths=Files.walk(template.resolve("libraries"))){
            for(var path:paths.filter(Files::isRegularFile).toList())libs.put(template.relativize(path).toString().replace('\\','/'),path);
        }
        NeoForgeRelease.verifyLibraries(libs);
        var missing=new TreeMap<>(libs);missing.remove(NeoForgeRelease.PATCHED);
        try{NeoForgeRelease.verifyLibraries(missing);throw new AssertionError("Missing exact patched runtime accepted");}catch(IOException expected){}
        var substituted=new TreeMap<>(libs);substituted.put(NeoForgeRelease.UNIVERSAL,libs.get(NeoForgeRelease.PATCHED));
        try{NeoForgeRelease.verifyLibraries(substituted);throw new AssertionError("Wrong runtime substitution accepted");}catch(IOException expected){}
        var extra=new TreeMap<>(libs);extra.put("libraries/unreviewed.jar",libs.get(NeoForgeRelease.UNIVERSAL));
        try{NeoForgeRelease.verifyLibraries(extra);throw new AssertionError("Unknown library accepted");}catch(IOException expected){}
        Files.createDirectories(pool);var updater=pool.resolve("refused-fml.toml");
        Files.writeString(updater,"versionCheck = true\n",StandardOpenOption.CREATE_NEW);
        try{NeoForgeRelease.verifyConfig(updater);throw new AssertionError("Active updater config accepted");}catch(IOException expected){}
        System.out.println("PASS pinned 75 native libraries, missing/substituted/extra runtime and updater enabled config refused");
    }
}
