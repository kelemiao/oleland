package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.security.*;
import java.lang.reflect.Constructor;

/** Dev fixture only. Moves GAME DATA (never launch settings) between two distinct
 * test-owned native installations. The production stage remains online throughout. */
public final class SavedWorldFixture {
    private SavedWorldFixture(){}
    private static Properties settings(Path path)throws IOException{
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>65536)throw new IOException("Invalid synthetic properties");
        var out=new Properties();try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){out.load(in);}
        return out;
    }
    private static String digest(Path path)throws IOException{
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>65536)throw new IOException("Invalid synthetic launch settings");
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static Path exactChild(Path parent,String name)throws IOException{
        var requested=parent.resolve(name).toAbsolutePath().normalize();
        var real=requested.toRealPath();
        if(!requested.equals(real)||!real.getParent().equals(parent))throw new IOException("Linked or unexpected synthetic fixture child");
        return real;
    }

    /** Only the real synthetic GUI test can construct this already-offline stage.
     * It never alters or uses a production online stage as an offline server.
     * The two persisted images are compared byte-for-byte by the real bounded
     * SavedWorldImage manifest. The ordinary production Stage still performs its
     * normal full installation/runtime/settings/generated-file claim at launch.
     * A test-only reflective constructor is intentional: no production API may
     * admit arbitrary pre-existing worlds, downgrade online authentication, or
     * construct unreviewed offline game sessions. */
    public static ServerInstallation.Stage strictStage(Path lab,Path java,UUID expected)throws Exception{
        lab=lab.toRealPath();
        if(!lab.getFileName().toString().matches("fabric-fork-[0-9a-f]{32}")
                ||!Set.of("approve","reject","timeout").contains(Files.readString(lab.resolve("saved-admission")).trim())
                ||!Files.readAllLines(lab.resolve("source-result.txt")).getFirst().equals("PASS"))
            throw new IOException("Missing fresh completed synthetic source/admission variant");
        var source=exactChild(lab,"source");
        var receiver=exactChild(lab,"receiver");
        var pool=source.resolve("oleland/independent/runs").toRealPath();
        var online=Path.of(Files.readString(lab.resolve("tested-stage")).trim()).toRealPath();
        if(!online.getParent().equals(pool)||!online.getFileName().toString().matches("oleland-[0-9]+")
                ||!pool.startsWith(source))throw new IOException("Not the exact retired synthetic online stage");
        if(!"true".equals(settings(online.resolve("server.properties")).getProperty("online-mode")))throw new IOException("Source online stage was changed");
        var cfg=receiver.resolve("server.properties");var offline=settings(cfg);
        if(!"false".equals(offline.getProperty("online-mode"))||!"127.0.0.1".equals(offline.getProperty("server-ip"))
                ||!"world".equals(offline.getProperty("level-name"))||!"1".equals(offline.getProperty("max-players"))
                ||!"false".equals(offline.getProperty("enable-rcon"))||!"false".equals(offline.getProperty("enable-query"))
                ||!"false".equals(offline.getProperty("management-server-enabled")))throw new IOException("Not the isolated unprivileged test receiver");
        int port=Integer.parseInt(offline.getProperty("server-port"));
        if(port<1||port>65535||port!=Integer.parseInt(Files.readString(lab.resolve("port")).trim()))throw new IOException("Synthetic receiver endpoint differs");
        var template=Path.of(Files.readString(lab.resolve("fixture-template")).trim()).toRealPath();
        var bridge=Path.of(Files.readString(lab.resolve("fixture-bridge")).trim()).toRealPath();
        var approved=settings(source.resolve("oleland/independent/profile.properties"));
        var review=ServerInstallation.inspect(ServerInstallation.Kind.FABRIC,java,template,bridge,Integer.parseInt(approved.getProperty("heap")));
        if(!review.summary().digest().equals(approved.getProperty("sha256"))
                ||!template.equals(Path.of(approved.getProperty("template")).toRealPath())
                ||!bridge.equals(Path.of(approved.getProperty("bridge")).toRealPath()))
            throw new IOException("Synthetic replay runtime does not match the actual reviewed online stage");

        var origin=SavedWorldImage.capture(online,online.resolve("world"),lab.resolve("strict-audit-origin"),expected,()->false);
        try{
            var received=SavedWorldImage.capture(receiver,receiver.resolve("world"),lab.resolve("strict-audit-receiver"),expected,()->false);
            try{
                if(!origin.entries().equals(received.entries()))throw new IOException("Offline synthetic game manifest differs from retired native game data");
                var entryType=Class.forName(ServerInstallation.class.getName()+"$Entry");
                var entryCtor=entryType.getDeclaredConstructor(Path.class,long.class,String.class);entryCtor.setAccessible(true);
                var generated=new TreeMap<String,Object>();
                for(var item:received.entries()){
                    var rel="world/"+item.relative();
                    var file=receiver.resolve(rel).normalize();
                    if(!file.startsWith(receiver.resolve("world"))||generated.putIfAbsent(rel,entryCtor.newInstance(file,item.size(),item.sha256()))!=null)
                        throw new IOException("Invalid synthetic generated file entry");
                }
                Constructor<ServerInstallation.Stage> constructor=ServerInstallation.Stage.class.getDeclaredConstructor(ServerInstallation.class,
                        Path.class,int.class,String.class,String.class,List.class,StaticTerrainPlan.Landing.class,PlatformBackpack.class,
                        PlatformGameplay.class,PaperActivePlan.class,Map.class);
                constructor.setAccessible(true);
                var stage=constructor.newInstance(review,receiver,port,digest(cfg),null,List.of(),null,null,null,null,generated);
                if(!stage.savedWorld()||stage.profile().kind()!=ServerInstallation.Kind.FABRIC||!stage.terrain().isEmpty())
                    throw new IOException("Expected synthetic saved-only stage");
                return stage;
            }finally{received.discard();}
        }finally{origin.discard();}
    }
    public static int copyPersisted(Path lab,Path onlineStage,UUID expected)throws IOException{
        lab=lab.toRealPath();onlineStage=onlineStage.toRealPath();
        if(!lab.getFileName().toString().matches("fabric-fork-[0-9a-f]{32}")||!onlineStage.startsWith(lab.resolve("source/oleland/independent/runs"))
                ||!Files.readString(onlineStage.resolve("server.properties")).contains("online-mode=true"))throw new IOException("Not the synthetic online native stage");
        var receiver=lab.resolve("receiver").toRealPath();
        if(!Files.readString(receiver.resolve("server.properties")).contains("online-mode=false")||!receiver.getParent().equals(lab))throw new IOException("Not the separate offline fixture");
        var image=SavedWorldImage.capture(onlineStage,onlineStage.resolve("world"),lab.resolve("offline-game-data"),expected,()->false);
        try{image.install(receiver.resolve("world"));return image.entries().size();}finally{image.discard();}
    }
}