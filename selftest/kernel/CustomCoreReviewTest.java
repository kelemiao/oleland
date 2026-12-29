import io.github.kelemiao.oleland.kernel.execution.*;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;

public final class CustomCoreReviewTest{
    private interface Attempt{void run()throws Exception;}
    private static void refuses(Attempt action)throws Exception{
        try{action.run();throw new AssertionError("Unsafe custom review accepted");}catch(IOException expected){}
    }
    public static CustomCoreReview verify(ServerInstallation nativeInstallation,Path javaExe,Path template,Path bridge,Path pool)throws Exception{
        Files.createDirectories(pool);
        var description="schema=1\nname=SelectedNeoForge\nadapter=NEOFORGE\ntemplate="+template.toRealPath()+"\nbridge="+bridge.toRealPath()
                +"\nheap="+nativeInstallation.summary().heapMiB()+"\ninstallation-sha256="+nativeInstallation.summary().digest()
                +"\nlaunch=neoforge-21.11.48-fixed-argfile-v1\ncapabilities=GLOBAL_CLOCK,REGION_OBSERVATION\n";
        var good=pool.resolve("reviewed-core.txt");Files.writeString(good,description,StandardOpenOption.CREATE_NEW);
        var selection=CustomCoreReview.inspect(good,javaExe);
        if(!selection.adapted()||!selection.name().equals("SelectedNeoForge")||selection.scheduling()!=ExecutionBackend.Scheduling.SINGLE
                ||!selection.capabilities().equals(Set.of(ExecutionBackend.Capability.GLOBAL_CLOCK,ExecutionBackend.Capability.REGION_OBSERVATION))
                ||!selection.installation().summary().equals(nativeInstallation.summary()))
            throw new AssertionError("Reviewed native core did not select exact adapter");
        var badPool=pool.resolve("must-not-exist");
        refuses(()->selection.stage(badPool,"0".repeat(64)));
        if(Files.exists(badPool))throw new AssertionError("Unapproved custom review staged");
        for(var wrong:List.of(
                description.replace("GLOBAL_CLOCK,REGION_OBSERVATION","GLOBAL_CLOCK,STATIC_TERRAIN_IMPORT"),
                description.replace("adapter=NEOFORGE","adapter=FOLIA").replace("launch=neoforge-21.11.48-fixed-argfile-v1","launch=java-jar-nogui-v1").replace("GLOBAL_CLOCK,REGION_OBSERVATION","REGION_OBSERVATION"),
                description.replace("adapter=NEOFORGE","adapter=FOLIA").replace("launch=neoforge-21.11.48-fixed-argfile-v1","launch=java-jar-nogui-v1"),
                description.replace("launch=neoforge-21.11.48-fixed-argfile-v1","launch=custom-shell-command"),
                description.replace(nativeInstallation.summary().digest(),"0".repeat(64)),description+"adapter=NEOFORGE\n")){
            var alternate=Files.createTempFile(pool,"denied-",".txt");Files.writeString(alternate,wrong,StandardOpenOption.TRUNCATE_EXISTING);
            refuses(()->CustomCoreReview.inspect(alternate,javaExe));
        }
        var unknown=pool.resolve("unadapted.txt");
        var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(bridge)));
        Files.writeString(unknown,"schema=1\nname=Unadapted\nadapter=none\nartifact="+bridge.toRealPath()+"\nartifact-sha256="+hash
                +"\nlaunch=diagnostic-only\ncapabilities=none\n",StandardOpenOption.CREATE_NEW);
        var diagnostic=CustomCoreReview.inspect(unknown,javaExe);
        if(diagnostic.adapted()||!diagnostic.capabilities().isEmpty()||!diagnostic.unadaptedArtifact().equals(bridge.toRealPath()))
            throw new AssertionError("Unknown binary invented a native adapter");
        refuses(()->diagnostic.stage(badPool,diagnostic.digest()));
        if(Files.exists(badPool))throw new AssertionError("Unadapted custom binary staged");
        System.out.println("PASS reviewed custom selection exact adapter; forged capability, Folia fake global clock, disguised kind, arbitrary recipe, wrong review, duplicate and unadapted execution refused");
        return selection;
    }
}
