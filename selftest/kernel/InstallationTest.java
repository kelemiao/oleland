package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static io.github.kelemiao.oleland.kernel.execution.ServerInstallation.Kind.*;

/** Only read locally supplied acceptance. All jars here are inert metadata fixtures. */
public final class InstallationTest {
    private static final Path JAVA = Path.of(ProcessHandle.current().info().command().orElseThrow());
    private static final String BRIDGE = "io/github/kelemiao/oleland/bridge/FabricBridge.class";
    private static final String FIXTURE = "io/github/kelemiao/oleland/bridge/FabricSnapshotFixture.class";
    private interface Attempt { void run() throws IOException; }

    private static void rejects(Attempt attempt) throws IOException {
        try { attempt.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Expected installation rejection");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    private static void jar(Path file, Map<String, String> entries) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    private static void bundler(Path file, String version) throws IOException {
        jar(file, Map.of("META-INF/versions.list", "dummy\t" + version + "\ts.jar\n",
                "META-INF/versions/s.jar", "dummy"));
    }

    public static void main(String[] args) throws Exception {
        Path output = Path.of(InstallationTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path template = Files.createTempDirectory(output, "sample-");
        Path pool = output.resolve("copies");
        Path launcher = template.resolve("server.jar");
        Path eula = template.resolve("eula.txt");
        bundler(launcher, "1.21.11");
        rejects(() -> ServerInstallation.inspect(VANILLA, JAVA, template, null, 1024));
        check(!Files.exists(eula));
        Files.writeString(eula, "eula=false");
        rejects(() -> ServerInstallation.inspect(VANILLA, JAVA, template, null, 1024));
        check(Files.readString(eula).equals("eula=false"));
        if (args.length == 0) {
            System.out.println("PASS missing/unaccepted licence. Staging skipped without local test EULA.");
            return;
        }
        Files.copy(Path.of(args[0]), eula, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.createDirectories(template.resolve("world"));
        Files.writeString(template.resolve("world/level.dat"), "private");
        Files.writeString(template.resolve("ops.json"), "private");
        Files.writeString(template.resolve("server.properties"), "server-ip=0.0.0.0\nenable-query=true");
        var profile = ServerInstallation.inspect(VANILLA, JAVA, template, null, 1024);
        String approved = profile.summary().digest();
        check(profile.fileDigests().keySet().equals(Set.of("eula.txt", "server.jar")));
        rejects(() -> profile.stage(pool, "wrong"));
        rejects(() -> profile.stage(template.resolve("copies"), approved));
        rejects(() -> ServerInstallation.inspect(VANILLA, JAVA, template, null, 1536).stage(pool, approved));
        check(!Files.exists(pool) && !Files.exists(template.resolve("copies")));
        var first = profile.stage(pool, approved);
        check(!Files.exists(first.directory().resolve("ops.json")) && !Files.exists(first.directory().resolve("world")));
        var settings = Files.readString(first.directory().resolve("server.properties"));
        check(settings.contains("server-ip=127.0.0.1") && settings.contains("server-port=" + first.port())
                && settings.contains("online-mode=true") && settings.contains("enable-query=false"));
        new DedicatedBackend(first, line -> {}).prepare();
        first.claimForLaunch();
        rejects(first::claimForLaunch);

        var second = profile.stage(pool, approved);
        check(!first.directory().equals(second.directory()));
        Files.writeString(second.directory().resolve("server.properties"), "server-ip=127.0.0.1\nonline-mode=false");
        rejects(second::claimForLaunch);
        var extra = profile.stage(pool, approved);
        Files.createFile(extra.directory().resolve("extra.jar"));
        rejects(extra::claimForLaunch);
        var corrupt = profile.stage(pool, approved);
        Path copy = corrupt.directory().resolve("server.jar");
        byte[] bytes = Files.readAllBytes(copy);
        bytes[0] ^= 1;
        Files.write(copy, bytes);
        rejects(corrupt::claimForLaunch);
        Files.writeString(eula, "\n# updated\n", java.nio.file.StandardOpenOption.APPEND);
        rejects(() -> profile.stage(output.resolve("changed"), approved));
        check(!Files.exists(output.resolve("changed")));
        bundler(launcher, "1.20.1");
        rejects(() -> ServerInstallation.inspect(VANILLA, JAVA, template, null, 1024));

        Path bridge = output.resolve("bridge.jar");
        jar(bridge, Map.of(BRIDGE, "dummy"));
        jar(launcher, Map.of("install.properties", "game-version=1.21.11\nfabric-loader-version=0.19.3"));
        rejects(() -> ServerInstallation.inspect(FABRIC, JAVA, template, null, 1024));
        rejects(() -> ServerInstallation.inspect(FABRIC, JAVA, template, bridge, 1024));
        Path server = Files.createDirectories(template.resolve(".fabric/server"));
        Files.createFile(server.resolve("1.21.11-server.jar"));
        Files.createFile(server.resolve("fabric-loader-server-0.19.3-minecraft-1.21.11.jar"));
        Path mod = Files.createDirectories(template.resolve("mods")).resolve("renamed.jar");
        jar(mod, Map.of(FIXTURE, "dummy"));
        rejects(() -> ServerInstallation.inspect(FABRIC, JAVA, template, bridge, 1024));
        jar(mod, Map.of(BRIDGE, "dummy"));
        rejects(() -> ServerInstallation.inspect(FABRIC, JAVA, template, bridge, 1024));
        jar(mod, Map.of("other", "dummy"));
        Path config = Files.createDirectories(template.resolve("config")).resolve("test.conf");
        Files.writeString(config, "a");
        var fabric = ServerInstallation.inspect(FABRIC, JAVA, template, bridge, 1024);
        var forkId=java.util.UUID.randomUUID();
        var fork=fabric.stageFabricFork(pool,fabric.summary().digest(),forkId,"OlelandSelfTest");
        var forkSettings=Files.readString(fork.directory().resolve("server.properties"));
        check(forkSettings.contains("online-mode=true")&&forkSettings.contains("server-ip=127.0.0.1")
                &&forkSettings.contains("white-list=true")&&forkSettings.contains("enforce-whitelist=true"));
        check(Files.readString(fork.directory().resolve("whitelist.json")).equals("[{\"uuid\":\""+forkId+"\",\"name\":\"OlelandSelfTest\"}]"));
        check(!Files.exists(fork.directory().resolve("world"))&&!Files.exists(fork.directory().resolve("ops.json")));
        fork.claimForLaunch();
        var tampered=fabric.stageFabricFork(pool,fabric.summary().digest(),forkId,"OlelandSelfTest");
        Files.writeString(tampered.directory().resolve("whitelist.json"),"[]");rejects(tampered::claimForLaunch);
        rejects(()->fabric.stageFabricFork(pool,fabric.summary().digest(),forkId,"other,profile"));
        rejects(()->profile.stageFabricFork(pool,approved,forkId,"OlelandSelfTest"));
        var stage = fabric.stage(pool, fabric.summary().digest());
        check(Files.mismatch(bridge, stage.directory().resolve("mods/oleland-fabric-bridge.jar")) == -1);
        Files.writeString(config, "b");
        rejects(() -> fabric.stage(pool, fabric.summary().digest()));
        check(Files.readString(stage.directory().resolve("config/test.conf")).equals("a"));
        stage.claimForLaunch();
        jar(bridge, Map.of(BRIDGE, "dummy", FIXTURE, "dummy"));
        rejects(() -> ServerInstallation.inspect(FABRIC, JAVA, template, bridge, 1024));
        String platformClass="io/github/kelemiao/oleland/platform/PlatformBridgePlugin.class";
        String fixtureClass="io/github/kelemiao/oleland/platform/PlatformFixturePlugin.class";
        Path platformBridge=output.resolve("platform.jar");
        jar(platformBridge,Map.of(platformClass,"inert","plugin.yml","inert"));
        for(var kind:java.util.List.of(PAPER,FOLIA)) {
            String stem=kind.name().toLowerCase(java.util.Locale.ROOT);
            String api=kind==PAPER?"io/papermc/paper/paper-api":"dev/folia/folia-api";
            Path platform=Files.createTempDirectory(output,stem+"-sample-");
            Files.copy(Path.of(args[0]),platform.resolve("eula.txt"));
            jar(platform.resolve("server.jar"),Map.of(
                    "META-INF/versions.list","dummy\t1.21.11\t1.21.11/"+stem+"-1.21.11.jar\n",
                    "META-INF/MANIFEST.MF","Main-Class: io.papermc.paperclip.Main",
                    "META-INF/libraries/"+api+"/1.21.11-R0.1-SNAPSHOT/"+stem+"-api-1.21.11-R0.1-SNAPSHOT.jar","inert"));
            Files.createDirectory(platform.resolve("world"));
            Files.writeString(platform.resolve("world/level.dat"),"private");
            Path localCache=Files.createDirectory(platform.resolve("cache"));
            Files.writeString(localCache.resolve("reviewed.jar"),"inert");
            rejects(()->ServerInstallation.inspect(kind==PAPER?FOLIA:PAPER,JAVA,platform,platformBridge,1024));
            rejects(()->ServerInstallation.inspect(kind,JAVA,platform,null,1024));
            var reviewed=ServerInstallation.inspect(kind,JAVA,platform,platformBridge,1024);
            var platformStage=reviewed.stage(pool,reviewed.summary().digest());
            check(!Files.exists(platformStage.directory().resolve("world")) &&
                    Files.mismatch(platformBridge,platformStage.directory().resolve("plugins/oleland-platform-bridge.jar"))==-1);
            var id=java.util.UUID.fromString("12345678-1234-4912-9876-123456789abc");
            var admitted=reviewed.stageForProfile(pool,reviewed.summary().digest(),id,"OlelandSelfTest");
            var launch=Files.readString(admitted.directory().resolve("server.properties"));
            check(launch.contains("max-players="+(kind==FOLIA?2:1))
                    &&launch.contains("white-list=true")&&launch.contains("enforce-whitelist=true")&&launch.contains("online-mode=true"));
            var allowed=admitted.directory().resolve("whitelist.json");
            check(Files.readString(allowed).equals("[{\"uuid\":\""+id+"\",\"name\":\"OlelandSelfTest\"}]"));
            admitted.claimForLaunch();
            var changedAdmission=reviewed.stageForProfile(pool,reviewed.summary().digest(),id,"OlelandSelfTest");
            Files.writeString(changedAdmission.directory().resolve("whitelist.json"),"[]");
            rejects(changedAdmission::claimForLaunch);
            rejects(()->reviewed.stageForProfile(pool,reviewed.summary().digest(),id,"bad\\name"));
            var target=new PlatformProcessBackend(platformStage,line->{});
            check(target.profile().scheduling()==(kind==PAPER?ExecutionBackend.Scheduling.SINGLE:ExecutionBackend.Scheduling.REGIONS));
            check(target.profile().capabilities().contains(ExecutionBackend.Capability.GLOBAL_CLOCK)==(kind==PAPER));
            try {new DedicatedBackend(platformStage,line->{});throw new AssertionError("console platform bypass");}
            catch(IllegalArgumentException expected){}
            Files.writeString(platformStage.directory().resolve("cache/reviewed.jar"),"changed");
            rejects(platformStage::claimForLaunch);
            jar(platformBridge,Map.of(platformClass,"inert",fixtureClass,"inert","plugin.yml","inert"));
            rejects(()->ServerInstallation.inspect(kind,JAVA,platform,platformBridge,1024));
            jar(platformBridge,Map.of(platformClass,"inert","plugin.yml","inert"));
        }
        System.out.println("PASS vanilla, Fabric, Paper and Folia installation review, isolation, tamper and duplicate launch checks");
    }
}
