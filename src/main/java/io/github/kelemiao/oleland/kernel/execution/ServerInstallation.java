package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.ZipFile;

/**
 * Inventory and stage an explicitly trusted local template. The inventory is not a signature
 * or a sandbox. Inspecting it never launches a program, creates a world, or accepts a licence.
 */
public final class ServerInstallation {
    public static final String GAME = "1.21.11";
    private static final String BRIDGE = "mods/oleland-fabric-bridge.jar";
    private static final String BRIDGE_CLASS = "io/github/kelemiao/oleland/bridge/FabricBridge.class";
    private static final String NEO_BRIDGE="mods/oleland-neoforge-bridge.jar";
    private static final String NEO_CLASS="io/github/kelemiao/oleland/neoforge/NeoForgeNativeBridge.class";
    private static final String PLATFORM_BRIDGE = "plugins/oleland-platform-bridge.jar";
    private static final String PLATFORM_CLASS = "io/github/kelemiao/oleland/platform/PlatformBridgePlugin.class";
    private static final String PLATFORM_FIXTURE = "io/github/kelemiao/oleland/platform/PlatformFixturePlugin.class";
    private static final List<String> PLATFORM = List.of("cache", "libraries", "versions", "plugins", "config");
    private static final String FIXTURE_CLASS = "io/github/kelemiao/oleland/bridge/FabricSnapshotFixture.class";
    private static final int MAX_FILES = 20000;
    private static final long MAX_BYTES = 8L << 30;
    private static final List<String> BASE = List.of("server.jar", "eula.txt");
    private static final List<String> FABRIC = List.of("libraries", "versions", ".fabric", "mods", "config");

    public enum Kind { VANILLA, FABRIC, PAPER, FOLIA, PURPUR, NEOFORGE;
        public boolean bukkit(){return this==PAPER||this==FOLIA||this==PURPUR;}
        public boolean platform(){return bukkit()||this==NEOFORGE;}
    }

    public record Summary(Kind kind, String game, String loader, Path executable, int heapMiB,
                          int fileCount, long bytes, String digest) {}

    private record Entry(Path source, long size, String digest) {}
    private final Summary summary;
    private final Path template, bridge;
    private final String javaDigest;
    private final SortedMap<String, Entry> files;

    private ServerInstallation(Summary summary, Path template, Path bridge, String javaDigest, SortedMap<String, Entry> files) {
        this.javaDigest = javaDigest;
        this.summary = summary;
        this.template = template;
        this.bridge = bridge;
        this.files = Collections.unmodifiableSortedMap(files);
    }

    public Summary summary() { return summary; }

    public Map<String, String> fileDigests() {
        var result = new TreeMap<String, String>();
        files.forEach((name, entry) -> result.put(name, entry.digest()));
        return Collections.unmodifiableMap(result);
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String digest(Path path) throws IOException {
        var hash = sha256();
        try (var in = new DigestInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS), hash)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    private static String metadata(ZipFile jar, String name) throws IOException {
        var entry = jar.getEntry(name);
        if (entry == null || entry.getSize() < 0 || entry.getSize() > 65536)
            throw new IOException("Missing or unsupported " + name);
        try (var stream = jar.getInputStream(entry)) {
            var bytes = stream.readNBytes(65537);
            if (bytes.length != entry.getSize()) throw new IOException("Incomplete " + name);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static String version(Kind kind, Path launcher) throws IOException {
        try (var jar = new ZipFile(launcher.toFile())) {
            if (kind == Kind.VANILLA) {
                String[] fields = metadata(jar, "META-INF/versions.list").strip().split("\\t");
                if (fields.length != 3 || !GAME.equals(fields[1]) || jar.getEntry("META-INF/versions/" + fields[2]) == null)
                    throw new IOException("Expected vanilla " + GAME + " bundler");
                return "vanilla";
            }
            if (kind.bukkit()) {
                String stem = kind.name().toLowerCase(Locale.ROOT);
                String[] fields = metadata(jar, "META-INF/versions.list").strip().split("\\t");
                String api = switch(kind){case PAPER -> "io/papermc/paper/paper-api";case FOLIA -> "dev/folia/folia-api";case PURPUR -> "org/purpurmc/purpur/purpur-api";default -> throw new IOException("Unexpected platform");};
                String artifact = stem + "-api";
                if (fields.length != 3 || !GAME.equals(fields[1])
                        || !fields[2].equals(GAME + "/" + stem + "-" + GAME + ".jar")
                        || jar.getEntry("META-INF/libraries/" + api + "/" + GAME + "-R0.1-SNAPSHOT/"
                                + artifact + "-" + GAME + "-R0.1-SNAPSHOT.jar") == null
                        || !metadata(jar,"META-INF/MANIFEST.MF").contains("io.papermc.paperclip.Main"))
                    throw new IOException("Expected " + stem + " " + GAME + " launcher metadata");
                if(kind==Kind.PURPUR){
                    PurpurRelease.verify(launcher,PurpurRelease.LAUNCHER_SHA);
                    if(!PurpurRelease.RUNTIME_SHA.equals(fields[0]))throw new IOException("Purpur runtime manifest differs from reviewed official build");
                    String[] base=metadata(jar,"META-INF/download-context").strip().split("\\t");
                    if(base.length!=3||!PurpurRelease.MOJANG_SHA.equals(base[0])||!base[2].equals("mojang_1.21.11.jar"))
                        throw new IOException("Purpur base Minecraft manifest differs");
                    return stem+"-"+PurpurRelease.BUILD;
                }
                return stem;
            }
            Properties properties = new Properties();
            properties.load(new StringReader(metadata(jar, "install.properties")));
            String loader = properties.getProperty("fabric-loader-version", "");
            if (!GAME.equals(properties.getProperty("game-version")) || !loader.matches("[0-9]+[.][0-9]+[.][0-9]+"))
                throw new IOException("Expected installed Fabric server for " + GAME);
            return loader;
        }
    }

    private static void regular(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path))
            throw new IOException("Expected a regular file: " + path.getFileName());
    }

    private static void tree(SortedMap<String, Path> paths, Path base, Path root) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsupported directory " + root);
        try (var walk = Files.walk(root)) {
            for (var iterator = walk.iterator(); iterator.hasNext();) {
                var path = iterator.next();
                if (Files.isSymbolicLink(path) || !path.toRealPath().startsWith(base))
                    throw new IOException("Linked installation entry");
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                regular(path);
                String name = base.relativize(path).toString().replace(File.separatorChar, '/');
                // A staged tree may also contain generated server.properties and whitelist.json.
                if (paths.putIfAbsent(name, path) != null || paths.size() > MAX_FILES + 2)
                    throw new IOException("Invalid installation layout");
            }
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    public static ServerInstallation inspect(Kind kind, Path executable, Path template, Path bridge, int heapMiB)
            throws IOException {
        Objects.requireNonNull(kind);
        if (heapMiB < 512 || heapMiB > 16384) throw new IllegalArgumentException("Heap must be 512..16384 MiB");
        Path java = executable.toRealPath();
        Path root = template.toRealPath();
        regular(java);
        if (!Files.isExecutable(java)) throw new IOException("Java executable unavailable");
        var input = new TreeMap<String, Path>();
        for (String name : kind==Kind.NEOFORGE?List.of("eula.txt"):BASE) {
            regular(root.resolve(name));
            input.put(name, root.resolve(name));
        }
        var eula = new Properties();
        try (var stream = Files.newInputStream(input.get("eula.txt"))) { eula.load(stream); }
        if (!"true".equals(eula.getProperty("eula"))) throw new IOException("Missing prior EULA acceptance");
        String loader = kind==Kind.NEOFORGE?"neoforge-"+NeoForgeRelease.VERSION:version(kind,input.get("server.jar"));
        if(kind==Kind.NEOFORGE){
            if(bridge==null)throw new IOException("Explicit reviewed NeoForge server-only bridge required");
            try(var entries=Files.list(root)){
                if(!Set.copyOf(entries.map(p->p.getFileName().toString()).toList()).equals(Set.of("eula.txt","libraries","config")))
                    throw new IOException("NeoForge template must contain only fixed installed libraries, prior EULA and disabled version check config");
            }
            tree(input,root,root.resolve("libraries"));tree(input,root,root.resolve("config"));
            if(!input.keySet().stream().filter(p->p.startsWith("config/")).toList().equals(List.of(NeoForgeRelease.CONFIG)))
                throw new IOException("Only fixed NeoForge version checker config is allowed");
            NeoForgeRelease.verifyConfig(input.get(NeoForgeRelease.CONFIG));NeoForgeRelease.verifyLibraries(input);
            bridge=bridge.toAbsolutePath().normalize();regular(bridge);
            try(var jar=new ZipFile(bridge.toFile())){
                if(jar.getEntry(NEO_CLASS)==null||jar.getEntry(BRIDGE_CLASS)!=null||jar.getEntry(PLATFORM_CLASS)!=null
                        ||!metadata(jar,"META-INF/neoforge.mods.toml").contains("modId=\"oleland_neoforge_bridge\""))
                    throw new IOException("Expected exact server-only NeoForge bridge, never substitute Fabric or Bukkit");
            }
            input.put(NEO_BRIDGE,bridge);
        }else if (kind == Kind.FABRIC) {
            if (bridge == null) throw new IOException("Explicit Fabric bridge required");
            bridge = bridge.toAbsolutePath().normalize();
            regular(bridge);
            try (var jar = new ZipFile(bridge.toFile())) {
                if (jar.getEntry(BRIDGE_CLASS) == null || jar.getEntry(FIXTURE_CLASS) != null)
                    throw new IOException("Expected the dedicated Oleland bridge");
            }
            for (String name : FABRIC) {
                Path path = root.resolve(name);
                if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) tree(input, root, path);
            }
            if (!input.containsKey(".fabric/server/" + GAME + "-server.jar")
                    || !input.containsKey(".fabric/server/fabric-loader-server-" + loader + "-minecraft-" + GAME + ".jar"))
                throw new IOException("Expected a preinstalled offline Fabric runtime");
            for (var entry : input.entrySet()) {
                String name = entry.getKey();
                if (name.equalsIgnoreCase(BRIDGE)) throw new IOException("Bridge path already occupied");
                if (!name.startsWith("mods/") || !name.toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
                try (var jar = new ZipFile(entry.getValue().toFile())) {
                    if (jar.getEntry(BRIDGE_CLASS) != null || jar.getEntry(FIXTURE_CLASS) != null)
                        throw new IOException("Remove existing bridge or test fixture from template mods");
                }
            }
            input.put(BRIDGE, bridge);
        } else if (kind.bukkit()) {
            if (bridge == null) throw new IOException("Explicit Paper/Folia bridge required");
            bridge = bridge.toAbsolutePath().normalize();
            regular(bridge);
            try (var jar = new ZipFile(bridge.toFile())) {
                if (jar.getEntry(PLATFORM_CLASS) == null || jar.getEntry(PLATFORM_FIXTURE) != null
                        || jar.getEntry("plugin.yml") == null)
                    throw new IOException("Expected the dedicated Oleland platform bridge");
            }
            for (String name : PLATFORM) {
                Path path = root.resolve(name);
                if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) tree(input,root,path);
            }
            for (var entry : input.entrySet()) {
                String name=entry.getKey();
                if (name.equalsIgnoreCase(PLATFORM_BRIDGE)) throw new IOException("Platform bridge path occupied");
                if (!name.startsWith("plugins/") || !name.toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
                try(var jar=new ZipFile(entry.getValue().toFile())) {
                    if (jar.getEntry(PLATFORM_CLASS)!=null) throw new IOException("Existing platform bridge in template");
                }
            }
            if(kind==Kind.PURPUR){
                // Only a new, default official installation, with bStats disabled.
                // No arbitrary plugin, runtime, config or supplied save is admitted.
                try(var entries=Files.list(root)){
                    if(!Set.copyOf(entries.map(p->p.getFileName().toString()).toList()).equals(Set.of("server.jar","eula.txt","cache","plugins")))
                        throw new IOException("Purpur template must not be a previous or live server directory");
                }
                if(!input.keySet().equals(Set.of("server.jar","eula.txt","cache/mojang_1.21.11.jar",PurpurRelease.BSTATS_PATH)))
                    throw new IOException("Purpur requires clean fixed launcher, reviewed Mojang cache and disabled bStats");
                PurpurRelease.verify(input.get("cache/mojang_1.21.11.jar"),PurpurRelease.MOJANG_SHA);
                PurpurRelease.verifyTelemetry(input.get(PurpurRelease.BSTATS_PATH));
            }
            input.put(PLATFORM_BRIDGE, bridge);
        } else if (bridge != null) throw new IOException("Unexpected bridge for vanilla");
        if (input.size() > MAX_FILES) throw new IOException("Too many installation files");
        long size = 0;
        var files = new TreeMap<String, Entry>();
        String javaDigest = digest(java);
        var identity = sha256();
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), identity))) {
            out.writeUTF(kind.name());
            out.writeUTF(GAME);
            out.writeUTF(loader);
            out.writeUTF(java.toString());
            out.writeUTF(javaDigest);
            out.writeInt(heapMiB);
            for (var file : input.entrySet()) {
                long length = Files.size(file.getValue());
                if (length > MAX_BYTES - size) throw new IOException("Installation too large");
                size += length;
                var entry = new Entry(file.getValue(), length, digest(file.getValue()));
                files.put(file.getKey(), entry);
                out.writeUTF(file.getKey());
                out.writeLong(length);
                out.writeUTF(entry.digest());
            }
        }
        var summary = new Summary(kind, GAME, loader, java, heapMiB, files.size(), size, HexFormat.of().formatHex(identity.digest()));
        return new ServerInstallation(summary, root, bridge, javaDigest, files);
    }

    /** The reviewed digest must come from the approved configuration, not from an automatic refresh. */
    public Stage stage(Path pool, String approvedDigest) throws IOException {
        return stage(pool,approvedDigest,null,null,null,null);
    }

    /** A real second client authenticates normally; the native whitelist and the
     * transfer bridge both admit only the one explicitly reviewed source profile. */
    public Stage stageFabricFork(Path pool,String approvedDigest,UUID profile,String name)throws IOException{
        if(summary.kind()!=Kind.FABRIC||profile==null||name==null||!name.matches("[A-Za-z0-9_]{1,16}"))
            throw new IOException("A named native Fabric profile is required");
        return stage(pool,approvedDigest,profile,name,null,null);
    }

    /** Only already-reviewed native game data enters the already-isolated stage.
     * Its full content inventory is checked again immediately before process launch. */
    public Stage stageSavedFabricFork(Path pool,String review,SavedWorldImage image,String name)throws IOException{
        var fresh=stageFabricFork(pool,review,image.profile(),name);
        var files=image.install(fresh.root.resolve("world"));
        var generated=new TreeMap<String,Entry>(fresh.generated);
        for(var row:files.entrySet()){
            var value=row.getValue();
            if(generated.putIfAbsent(row.getKey(),new Entry(fresh.root.resolve(row.getKey()),value.size(),value.sha256()))!=null)
                throw new IOException("Saved file would replace a reviewed staged entry");
        }
        return new Stage(fresh.root,fresh.port,fresh.settings,fresh.whitelist,fresh.terrain,
                fresh.landing,fresh.backpack,fresh.gameplay,fresh.active,generated);
    }

    /** Exact official original server runtime for the product modes. */
    public static final String OFFICIAL_VANILLA_1_21_11_SHA256="f83b8e093865806f931c7e34aae41b177d4c076335263dd124c75d6d65dd1726";
    public void requireOfficialVanilla()throws IOException{
        if(summary.kind()!=Kind.VANILLA||!OFFICIAL_VANILLA_1_21_11_SHA256.equals(files.get("server.jar").digest())||bridge!=null)
            throw new IOException("Vanilla user mode requires the exact reviewed official unmodified 1.21.11 bundler");
    }
    public Stage stageVanillaProfile(Path pool,String review,UUID profile,String name)throws IOException{
        requireOfficialVanilla();
        if(profile==null||name==null||!name.matches("[A-Za-z0-9_]{1,16}"))throw new IOException("Expected named online profile");
        return stage(pool,review,profile,name,null,null);
    }
    public Stage stageSavedVanilla(Path pool,String review,SavedWorldImage image,String name)throws IOException{
        var fresh=stageVanillaProfile(pool,review,image.profile(),name);
        try{
            var generated=new TreeMap<String,Entry>(fresh.generated);
            for(var row:image.install(fresh.root.resolve("world")).entrySet()){
                var value=row.getValue();
                if(generated.putIfAbsent(row.getKey(),new Entry(fresh.root.resolve(row.getKey()),value.size(),value.sha256()))!=null)
                    throw new IOException("Saved file would replace a reviewed staged entry");
            }
            return new Stage(fresh.root,fresh.port,fresh.settings,fresh.whitelist,fresh.terrain,
                    fresh.landing,fresh.backpack,fresh.gameplay,fresh.active,generated);
        }catch(IOException|RuntimeException failure){
            throw failure; // image.install deletes its own partial world; no arbitrary sibling deletion
        }
    }
    /** Native online-only admission for the explicit fresh platform UI. Folia
     * 1.21.11 counts one connection in login and configuration separately, so
     * max-players=1 rejects the first connection. Permit two reservations only
     * with a pinned vanilla whitelist containing exactly the selected profile. */
    public Stage stageForProfile(Path pool,String approvedDigest,UUID profile,String name)throws IOException{
        if(!summary.kind().platform())
            throw new IOException("Expected a fresh platform installation");
        if(profile==null||name==null||!name.matches("[A-Za-z0-9_]{1,16}"))
            throw new IOException("A named native online profile is required");
        return stage(pool,approvedDigest,profile,name,null,null);
    }

    /** Fresh, explicit terrain-only import. No native player or world phase
     * is transferred; without a separately chosen profile the whitelist is empty. */
    public Stage stageStaticTerrain(Path pool,String approvedDigest,StaticTerrainPlan terrain)throws IOException{
        return stageStaticTerrain(pool,approvedDigest,terrain,null,null);
    }

    public Stage stageStaticTerrain(Path pool,String approvedDigest,StaticTerrainPlan terrain,UUID profile,String name)throws IOException{
        if(!summary.kind().bukkit())
            throw new IOException("Static archive unsupported on this platform; only fresh NeoForge native execution is available");
        if(terrain==null||terrain.sourceReview().equals(approvedDigest))
            throw new IOException("Explicit terrain-only scope and distinct source/target review required");
        if((profile==null)!=(name==null)||(name!=null&&!name.matches("[A-Za-z0-9_]{1,16}")))
            throw new IOException("Expected a separately chosen native profile or no login");
        if(terrain.backpack()!=null||terrain.gameplay()!=null){
            String launcher=switch(summary.kind()){
                case PAPER -> PaperActivePlan.VERIFIED_PAPER_SHA256;
                case FOLIA -> "f52c408490a0225611e67907a3ca19f7e6da2c6bc899e715d5f46844e7103c39";
                case PURPUR -> PurpurRelease.LAUNCHER_SHA;
                default -> throw new IOException("Unexpected gameplay platform");
            };
            if(!(terrain.backpack()!=null?terrain.backpack().profile():terrain.gameplay().profile()).equals(profile)||!launcher.equals(files.get("server.jar").digest()))
                throw new IOException("Native player handoff requires archived profile and exact reviewed platform build");
            if(terrain.gameplay()!=null&&terrain.gameplay().proof().equals("0".repeat(64)))
                throw new IOException("Missing canonical native gameplay proof");
            if(terrain.gameplay()!=null&&files.keySet().stream().anyMatch(path->path.startsWith("plugins/")&&!path.equals(PLATFORM_BRIDGE)&&!(summary.kind()==Kind.PURPUR&&path.equals(PurpurRelease.BSTATS_PATH))))
                throw new IOException("Native gameplay migration requires a clean platform template (only reviewed Oleland plugin)");
            if(terrain.gameplay()!=null)try(var plugin=new ZipFile(bridge.toFile())){
                if(plugin.getEntry("io/github/kelemiao/oleland/platform/NativeGameplayAdmission.class")==null)
                    throw new IOException("Missing exact native gameplay adapter");
            }
        }
        return stage(pool,approvedDigest,profile,name,terrain,null);
    }

    /** No player is admitted; explicit bounded active Paper phase, separate from terrain-only. */
    public Stage stageActivePaper(Path pool,String approvedDigest,PaperActivePlan active)throws IOException{
        if(summary.kind()!=Kind.PAPER||active==null||active.sourceReview().equals(approvedDigest)
                ||active.scope()!=PaperActivePlan.Scope.FROZEN_SINGLE_CHUNK_BLOCK_PHASE_DISCARD_PLAYER)
            throw new IOException("Explicit bounded active Paper source/target review required");
        if(!PaperActivePlan.VERIFIED_PAPER_SHA256.equals(files.get("server.jar").digest()))
            throw new IOException("Active native adapter is verified only for official Paper 1.21.11 #133");
        try(var plugin=new ZipFile(bridge.toFile())){
            if(plugin.getEntry("io/github/kelemiao/oleland/platform/PaperActiveNativeBridge.class")==null)
                throw new IOException("Reviewed platform bridge has no exact native Paper adapter");
        }
        return stage(pool,approvedDigest,null,null,null,active);
    }
    private Stage stage(Path pool,String approvedDigest,UUID profile,String name,StaticTerrainPlan terrain,PaperActivePlan active)throws IOException{
        if (!summary.digest().equals(approvedDigest)) throw new IOException("Installation has not been approved");
        if (pool.toAbsolutePath().normalize().startsWith(template)) throw new IOException("Cannot stage inside a template");
        var current = inspect(summary.kind(), summary.executable(), template, bridge, summary.heapMiB());
        if (!summary.equals(current.summary)) throw new IOException("Installation changed after review");
        Path destination = Files.createDirectories(pool).toRealPath();
        if (destination.startsWith(template)) throw new IOException("Cannot stage inside a template");
        var root = Files.createTempDirectory(destination, "oleland-");
        for (var file : files.entrySet()) {
            Path path = root.resolve(file.getKey()).normalize();
            if (!path.startsWith(root)) throw new IOException("Invalid installation path");
            Files.createDirectories(path.getParent());
            Files.copy(file.getValue().source(), path, LinkOption.NOFOLLOW_LINKS);
            regular(path);
        }
        int port;
        try (var listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = listener.getLocalPort();
        }
        var settings = root.resolve("server.properties");
        // A fresh NeoForge diagnostic without a chosen online profile must stay closed.
        boolean admissionRequired=profile!=null||terrain!=null||active!=null||summary.kind()==Kind.NEOFORGE;
        Files.writeString(settings, """
                server-ip=127.0.0.1
                server-port=%d
                level-name=world
                level-type=minecraft:flat
                generator-settings={"biome":"minecraft:plains","layers":[{"height":1,"block":"minecraft:bedrock"},{"height":3,"block":"minecraft:dirt"}]}
                enable-rcon=false
                enable-query=false
                management-server-enabled=false
                view-distance=3
                simulation-distance=3
                max-players=%d
                online-mode=true
                white-list=%s
                enforce-whitelist=%s
                """.formatted(port,profile!=null&&summary.kind()==Kind.FOLIA?2:1,
                        admissionRequired,admissionRequired)+((active!=null||summary.kind()==Kind.VANILLA&&profile!=null)?"pause-when-empty-seconds=-1\n":""), StandardOpenOption.CREATE_NEW);
        String admission=null;
        if(admissionRequired){
            var whitelist=root.resolve("whitelist.json");
            Files.writeString(whitelist,profile==null?"[]":"[{\"uuid\":\""+profile+"\",\"name\":\""+name+"\"}]",
                    StandardOpenOption.CREATE_NEW);
            admission=digest(whitelist);
        }
        var generated=new TreeMap<String,Entry>();
        if(terrain!=null||active!=null){
            var regionDir=Files.createDirectories(root.resolve("world/region"));
            for(var region:terrain!=null?terrain.regions():List.of(active.region())){
                var path=regionDir.resolve(region.name()).normalize();
                if(!path.getParent().equals(regionDir))throw new IOException("Unsafe region path");
                Files.write(path,region.bytes(),StandardOpenOption.CREATE_NEW);
                regular(path);
                generated.put("world/region/"+region.name(),new Entry(path,Files.size(path),digest(path)));
            }
        }
        return new Stage(root, port, digest(settings),admission,terrain==null?List.of():terrain.chunks(),terrain==null?null:terrain.landing(),terrain==null?null:terrain.backpack(),terrain==null?null:terrain.gameplay(),active,generated);
    }

    /** Opaque per-run handle. Never point a launch at the original template. */
    public final class Stage {
        private final Path root;
        private final int port;
        private final String settings, whitelist;
        private final List<StaticTerrainPlan.ChunkProof> terrain;
        private final StaticTerrainPlan.Landing landing;
        private final PlatformGameplay gameplay;
        public PlatformGameplay gameplay(){return gameplay;}
        private final PlatformBackpack backpack;
        public PlatformBackpack backpack(){return backpack;}
        private final PaperActivePlan active;
        private final Map<String,Entry> generated;
        private boolean claimed;

        private Stage(Path root, int port, String settings,String whitelist,List<StaticTerrainPlan.ChunkProof> terrain,StaticTerrainPlan.Landing landing,PlatformBackpack backpack,PlatformGameplay gameplay,PaperActivePlan active,Map<String,Entry> generated) {
            this.root = root;
            this.port = port;
            this.settings = settings;
            this.whitelist=whitelist;
            this.terrain=List.copyOf(terrain);this.landing=landing;this.backpack=backpack;this.gameplay=gameplay;this.active=active;this.generated=Map.copyOf(generated);
        }

        public Summary profile() { return summary; }
        public int port() { return port; }
        public Path directory() { return root; }
        public List<StaticTerrainPlan.ChunkProof> terrain(){return terrain;}
        public StaticTerrainPlan.Landing landing(){return landing;}
        public PaperActivePlan active(){return active;}
        public boolean savedWorld(){return (profile().kind()==Kind.FABRIC||profile().kind()==Kind.VANILLA)&&generated.containsKey("world/level.dat");}

        /** Only after the owner proves this child has never launched or is retired. */
        public void discardSavedForkData()throws IOException{
            if(!savedWorld()||!root.getFileName().toString().startsWith("oleland-"))throw new IOException("Not a saved-world stage");
            SavedWorldImage.deleteNewTree(root.resolve("world"),root);
        }

        synchronized void claimForLaunch() throws IOException {
            if (claimed) throw new IOException("Staged installation already used");
            claimed = true;
            if (!javaDigest.equals(digest(summary.executable()))) throw new IOException("Java changed before launch");
            var found = new TreeMap<String, Path>();
            tree(found, root, root);
            Path config = found.remove("server.properties");
            if(whitelist!=null){
                Path admission=found.remove("whitelist.json");
                if(admission==null||!whitelist.equals(digest(admission)))
                    throw new IOException("Staged native profile whitelist changed");
            }
            for(var entry:generated.entrySet()){
                Path path=found.remove(entry.getKey());
                var expected=entry.getValue();
                if(path==null||Files.size(path)!=expected.size()||!digest(path).equals(expected.digest()))
                    throw new IOException("Staged native region changed");
            }
            if (config == null || !settings.equals(digest(config)) || !files.keySet().equals(found.keySet()))
                throw new IOException("Staged file list or launch settings changed");
            for (var file : found.entrySet()) {
                var pinned = files.get(file.getKey());
                if (Files.size(file.getValue()) != pinned.size() || !pinned.digest().equals(digest(file.getValue())))
                    throw new IOException("Staged file changed: " + file.getKey());
            }
        }
    }
}
