package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;

/** An explicitly reviewed named diagnostic adapter descriptor. Unknown binaries
 * are only fingerprinted, never loaded. A name cannot create a native ABI,
 * choose arbitrary JVM arguments, or grant a capability not proved by the adapter. */
public final class CustomCoreReview {
    private static final Set<String> KNOWN=Set.of("schema","name","adapter","template","bridge","heap","installation-sha256","launch","capabilities");
    private static final Set<String> UNADAPTED=Set.of("schema","name","adapter","artifact","artifact-sha256","launch","capabilities");
    private static final int MAX_DESCRIPTOR=8192;
    private final String name, digest, launch;
    private final ServerInstallation installation;
    private final Path artifact, template;
    private final Set<ExecutionBackend.Capability> capabilities;
    private final ExecutionBackend.Scheduling scheduling;
    private CustomCoreReview(String name,String digest,String launch,ServerInstallation installation,Path artifact,
            Set<ExecutionBackend.Capability> capabilities,ExecutionBackend.Scheduling scheduling,Path template){
        this.name=name;this.digest=digest;this.launch=launch;this.installation=installation;this.artifact=artifact;
        this.capabilities=Set.copyOf(capabilities);this.scheduling=scheduling;this.template=template;
    }
    public String name(){return name;}
    public String digest(){return digest;}
    public String launch(){return launch;}
    public boolean adapted(){return installation!=null;}
    public Set<ExecutionBackend.Capability> capabilities(){return capabilities;}
    public ExecutionBackend.Scheduling scheduling(){return scheduling;}
    public Path unadaptedArtifact(){return artifact;}
    public ServerInstallation installation()throws IOException{
        if(installation==null)throw new IOException("No proven native adapter; static diagnostic only");
        return installation;
    }
    private static MessageDigest sha256(){
        try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private static String hash(byte[] bytes){return HexFormat.of().formatHex(sha256().digest(bytes));}
    private static String hashFile(Path path)throws IOException{
        var d=sha256();
        try(var input=new DigestInputStream(Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS),d)){input.transferTo(OutputStream.nullOutputStream());}
        return HexFormat.of().formatHex(d.digest());
    }
    private static Path absolute(String text)throws IOException{
        try{
            var path=Path.of(text);
            if(!path.isAbsolute()||!path.normalize().equals(path))throw new IOException("Expected explicit normalized absolute path");
            var real=path.toRealPath();
            if(!real.equals(path)||Files.isSymbolicLink(path))throw new IOException("Linked/aliased custom input refused");
            return path;
        }catch(InvalidPathException invalid){throw new IOException("Invalid custom input path",invalid);}
    }
    private static void pinned(String sha)throws IOException{
        if(!sha.matches("[a-f0-9]{64}"))throw new IOException("Expected explicit lowercase SHA-256 review");
    }
    public static String launchRecipe(ServerInstallation.Kind kind)throws IOException{
        if(!kind.platform())throw new IOException("No reviewed custom diagnostic adapter for "+kind);
        return kind==ServerInstallation.Kind.NEOFORGE?"neoforge-21.11.48-fixed-argfile-v1":"java-jar-nogui-v1";
    }
    private static ExecutionBackend.Scheduling owner(ServerInstallation.Kind kind){
        return kind==ServerInstallation.Kind.FOLIA?ExecutionBackend.Scheduling.REGIONS:ExecutionBackend.Scheduling.SINGLE;
    }
    private static Set<ExecutionBackend.Capability> capabilitySet(ServerInstallation.Kind kind){
        return kind==ServerInstallation.Kind.FOLIA?Set.of(ExecutionBackend.Capability.REGION_OBSERVATION):
                Set.of(ExecutionBackend.Capability.REGION_OBSERVATION,ExecutionBackend.Capability.GLOBAL_CLOCK);
    }
    private static Set<ExecutionBackend.Capability> parsedCapabilities(String text)throws IOException{
        var result=EnumSet.noneOf(ExecutionBackend.Capability.class);
        if(text.equals("none"))return result;
        try{for(String value:text.split(",",-1))if(!result.add(ExecutionBackend.Capability.valueOf(value)))
            throw new IOException("Duplicate capability");}
        catch(IllegalArgumentException invalid){throw new IOException("Unknown requested capability",invalid);}
        return result;
    }
    public static CustomCoreReview inspect(Path descriptor,Path javaExe)throws IOException{
        descriptor=descriptor.toAbsolutePath().normalize();
        if(Files.isSymbolicLink(descriptor)||!Files.isRegularFile(descriptor,LinkOption.NOFOLLOW_LINKS)||!descriptor.equals(descriptor.toRealPath()))
            throw new IOException("Expected standalone unlinked descriptor");
        byte[] bytes;try(var input=Files.newInputStream(descriptor,LinkOption.NOFOLLOW_LINKS)){bytes=input.readNBytes(MAX_DESCRIPTOR+1);}
        if(bytes.length==0||bytes.length>MAX_DESCRIPTOR)throw new IOException("Custom descriptor exceeds bounded input");
        String content=new String(bytes,StandardCharsets.UTF_8);
        if(content.indexOf('\ufffd')>=0)throw new IOException("Invalid descriptor UTF-8");
        var data=new TreeMap<String,String>();
        for(var line:content.lines().toList()){
            if(line.isEmpty())continue;
            int equals=line.indexOf('=');
            if(equals<1||line.chars().anyMatch(Character::isISOControl)
                    ||!line.substring(0,equals).matches("[a-z0-9-]+")
                    ||data.putIfAbsent(line.substring(0,equals),line.substring(equals+1))!=null)
                throw new IOException("Invalid/duplicate custom descriptor field");
        }
        if(!"1".equals(data.get("schema"))||data.get("name")==null||!data.get("name").matches("[A-Za-z0-9_-]{1,48}")||data.get("adapter")==null)
            throw new IOException("Unknown custom descriptor schema/name/adapter");
        String alias=data.get("name"),approval=hash(bytes);
        if(data.get("adapter").equals("none")){
            if(!data.keySet().equals(UNADAPTED)||!"diagnostic-only".equals(data.get("launch"))||!"none".equals(data.get("capabilities")))
                throw new IOException("Unadapted core may only be fingerprinted; no arbitrary launch or claimed capability");
            var artifact=absolute(data.get("artifact"));pinned(data.get("artifact-sha256"));
            if(!Files.isRegularFile(artifact,LinkOption.NOFOLLOW_LINKS)||Files.size(artifact)<1||Files.size(artifact)>1_073_741_824L
                    ||!hashFile(artifact).equals(data.get("artifact-sha256")))throw new IOException("Unadapted artifact review mismatch");
            return new CustomCoreReview(alias,approval,"diagnostic-only",null,artifact,Set.of(),null,null);
        }
        if(!data.keySet().equals(KNOWN))throw new IOException("Unknown/missing adapted custom descriptor field");
        ServerInstallation.Kind kind;
        try{kind=ServerInstallation.Kind.valueOf(data.get("adapter"));}catch(IllegalArgumentException unknown){throw new IOException("No reviewed native custom adapter",unknown);}
        var recipe=launchRecipe(kind);
        if(!recipe.equals(data.get("launch")))throw new IOException("Unreviewed launch recipe; arbitrary executable arguments refused");
        var required=parsedCapabilities(data.get("capabilities"));
        if(!required.equals(capabilitySet(kind)))throw new IOException("Exact native fresh diagnostic capability contract required");
        int heap;
        try{heap=Integer.parseInt(data.get("heap"));}catch(NumberFormatException invalid){throw new IOException("Invalid approved heap",invalid);}
        pinned(data.get("installation-sha256"));
        Path template=absolute(data.get("template")),bridge=absolute(data.get("bridge"));
        if(kind.bukkit())try(var roots=Files.list(template)){
            if(roots.anyMatch(path->!Set.of("server.jar","eula.txt","libraries","versions","cache","plugins").contains(path.getFileName().toString())))
                throw new IOException("Use a clean custom diagnostic template; no source worlds or unrelated configuration");
        }
        var reviewed=ServerInstallation.inspect(kind,javaExe,template,bridge,heap);
        if(!reviewed.summary().digest().equals(data.get("installation-sha256")))throw new IOException("Pinned custom installation review mismatch");
        if(kind.bukkit()){
            var expected=switch(kind){
                case PAPER->PaperActivePlan.VERIFIED_PAPER_SHA256;
                case FOLIA->"f52c408490a0225611e67907a3ca19f7e6da2c6bc899e715d5f46844e7103c39";
                case PURPUR->PurpurRelease.LAUNCHER_SHA;
                default->throw new IOException("No custom Bukkit release review");
            };
            var files=reviewed.fileDigests();
            if(!expected.equals(files.get("server.jar"))||files.keySet().stream().anyMatch(path->path.startsWith("plugins/")
                    &&!path.equals("plugins/oleland-platform-bridge.jar")&&!(kind==ServerInstallation.Kind.PURPUR&&path.equals(PurpurRelease.BSTATS_PATH))))
                throw new IOException("Custom diagnostic requires exact known runtime and no additional plugin");
        }
        return new CustomCoreReview(alias,approval,recipe,reviewed,null,required,owner(kind),template);
    }
    /** Separate explicit descriptor approval. A production probe needs no account:
     * it stages only a unique synthetic non-login whitelist, and does not join. */
    public ServerInstallation.Stage stage(Path pool,String approvedReview)throws IOException{
        return stageForProfile(pool,approvedReview,UUID.randomUUID(),"NoCustomLogin");
    }
    public void requireIndependentOf(Path gameDirectory)throws IOException{
        if(template==null)return;
        var game=gameDirectory.toRealPath();
        if(template.startsWith(game)||game.startsWith(template))
            throw new IOException("Custom runtime must be a dedicated template outside the game and saves directory");
    }
    public ServerInstallation.Stage stageForProfile(Path pool,String approvedReview,UUID profile,String playerName)throws IOException{
        var reviewed=installation();
        pinned(approvedReview);
        if(!digest.equals(approvedReview))throw new IOException("Custom diagnostic descriptor was not approved");
        // Native ServerInstallation.stage re-inspects the complete installation digest.
        return reviewed.stageForProfile(pool,reviewed.summary().digest(),profile,playerName);
    }
    public PlatformProcessBackend backend(ServerInstallation.Stage stage,Consumer<String> log)throws IOException{
        var reviewed=installation();
        if(!stage.profile().equals(reviewed.summary()))throw new IOException("Custom native stage mismatch");
        var backend=new PlatformProcessBackend(stage,log);
        if(!backend.profile().id().equals(reviewed.summary().kind().name().toLowerCase(Locale.ROOT)+"-platform-probe")
                ||backend.profile().scheduling()!=scheduling||!backend.profile().capabilities().equals(capabilities)
                ||backend.profile().deployment()!=ExecutionBackend.Deployment.PROCESS)
            throw new IOException("Actual adapter cannot satisfy declared fresh custom capability contract");
        return backend;
    }
}
