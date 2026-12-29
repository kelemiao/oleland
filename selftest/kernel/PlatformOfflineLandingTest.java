package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

/** Explicitly isolated, opt-in offline synthetic login control. Production Stage stays
 * reviewed, sealed and online-mode=true; no credentials, public binding or user saves. */
public final class PlatformOfflineLandingTest {
    private static final String NAME="PlatformProbe";
    private static void check(boolean ok,String why)throws IOException{if(!ok)throw new IOException(why);}
    private static String digest(Path path)throws Exception{
        var hash=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(path)){var buf=new byte[8192];for(int n;(n=in.read(buf))>=0;)hash.update(buf,0,n);}
        return HexFormat.of().formatHex(hash.digest());
    }
    private static void stop(Process child)throws Exception{
        if(child==null||!child.isAlive())return;
        child.destroy();if(!child.waitFor(10,TimeUnit.SECONDS)){child.destroyForcibly();child.waitFor(10,TimeUnit.SECONDS);}
    }
    private static void graceful(Process child)throws IOException{
        child.getOutputStream().write("stop\n".getBytes(StandardCharsets.UTF_8));child.getOutputStream().flush();
    }
    private static String arg(String value)throws IOException{
        check(!value.contains("\"")&&!value.contains("\n")&&!value.contains("\r"),"Invalid test arg path");
        return "\""+value.replace('\\','/')+"\"";
    }

    /** Test-only explicit non-service: Authlib creates its optional public-key
     * loader even for offline Minecraft and explicitly bypasses JVM proxy settings.
     * Redirect all three official configurable service hosts to a local 503 sink,
     * never emulate authentication or leave the host machine. */
    private static final class LoopbackAuthFence implements AutoCloseable{
        private final ServerSocket listener=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
        private final Thread worker;
        private int denied;
        LoopbackAuthFence()throws IOException{
            worker=Thread.ofVirtual().name("Native synthetic Authlib deny-only sink").start(()->{
                while(!listener.isClosed()){
                    try(var socket=listener.accept()){
                        socket.setSoTimeout(2000);
                        var in=socket.getInputStream();int last=-1,matched=0;
                        byte[] ending={13,10,13,10};
                        for(int i=0;i<8192&&(last=in.read())>=0;i++){
                            if(last==ending[matched]){if(++matched==4)break;}else matched=last==13?1:0;
                        }
                        socket.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();denied++;
                    }catch(IOException refused){if(listener.isClosed())break;}
                }
            });
            System.out.println("NEOFORGE test-only Authlib HTTP 503 sink loopbackPort="+listener.getLocalPort());
        }
        java.util.List<String> options(){
            var target="http://127.0.0.1:"+listener.getLocalPort();
            return java.util.List.of("-Dminecraft.api.session.host="+target,"-Dminecraft.api.services.host="+target,
                    "-Dminecraft.api.profiles.host="+target);
        }
        public void close()throws IOException{
            listener.close();try{worker.join(3000);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            if(worker.isAlive())throw new IOException("Local deny-only sink not retired");
            System.out.println("NEOFORGE Authlib local deny-only sink retired: HTTP 503 count="+denied);
        }
    }

    public static void run(ServerInstallation installation,Path pool,StaticTerrainPlan plan,String javaExe)throws Exception{
        boolean fresh=plan==null;
        var landing=fresh?null:Objects.requireNonNull(plan.landing(),"Explicit landing test required");
        var kind=switch(installation.summary().kind()){
            case PAPER->PlatformWire.Kind.PAPER;case FOLIA->PlatformWire.Kind.FOLIA;case PURPUR->PlatformWire.Kind.PURPUR;case NEOFORGE->PlatformWire.Kind.NEOFORGE;
            default->throw new IOException("Not a reviewed native platform");
        };
        Files.createDirectories(pool);
        // Create and retain an intact generated *production* recipe as source of
        // exactly reviewed artifacts. Do not edit it or claim it for offline launch.
        boolean state=!fresh&&plan.gameplay()!=null,bag=state||!fresh&&plan.backpack()!=null;
        String name=bag?"OlelandProbe":NAME;
        var id=UUID.nameUUIDFromBytes(("OfflinePlayer:"+name).getBytes(StandardCharsets.UTF_8));
        if(bag)check(id.equals(state?plan.gameplay().profile():plan.backpack().profile()),"Synthetic target must use identical source UUID");
        var reviewed=fresh?installation.stageForProfile(pool,installation.summary().digest(),id,name):bag?installation.stageStaticTerrain(pool,installation.summary().digest(),plan,id,name)
                :installation.stageStaticTerrain(pool,installation.summary().digest(),plan);
        if(kind==PlatformWire.Kind.PURPUR||kind==PlatformWire.Kind.NEOFORGE){
            var profile=new PlatformProcessBackend(reviewed,System.out::println).profile();
            check(profile.id().startsWith(kind.name().toLowerCase(Locale.ROOT)+"-")&&profile.capabilities().contains(ExecutionBackend.Capability.GLOBAL_CLOCK)
                    &&!profile.capabilities().contains(ExecutionBackend.Capability.ACTIVE_PAPER_PHASE),"Misrepresented native single-owner profile");
        }
        if(fresh)check(Files.readString(reviewed.directory().resolve("whitelist.json")).contains(id.toString()),"Production fresh whitelist identity mismatch");
        if(bag)check(new PlatformProcessBackend(reviewed,System.out::println).profile().capabilities().contains(state?ExecutionBackend.Capability.VERIFIED_GAMEPLAY:ExecutionBackend.Capability.VERIFIED_BACKPACK)
                &&Files.readString(reviewed.directory().resolve("whitelist.json")).contains(id.toString()),"Production identity/capability mismatch");
        var root=Files.createTempDirectory(pool,"offline-synthetic-");
        var stage=Files.createDirectory(root.resolve("server"));
        for(var entry:installation.fileDigests().entrySet()){
            var from=reviewed.directory().resolve(entry.getKey()).normalize();
            var to=stage.resolve(entry.getKey()).normalize();
            check(from.startsWith(reviewed.directory())&&to.startsWith(stage)
                    &&Files.isRegularFile(from,LinkOption.NOFOLLOW_LINKS)&&entry.getValue().equals(digest(from)),
                    "Reviewed native artifact mismatch");
            Files.createDirectories(to.getParent());Files.copy(from,to);
            check(entry.getValue().equals(digest(to)),"Copied native artifact mismatch");
        }
        check(Files.readString(stage.resolve("eula.txt")).lines().anyMatch(line->line.equals("eula=true")),"Prior accepted EULA required");
        if(!fresh){var regions=Files.createDirectories(stage.resolve("world/region"));
            for(var region:plan.regions())Files.write(regions.resolve(region.name()),region.bytes(),StandardOpenOption.CREATE_NEW);}
        var props=new Properties();
        try(var in=Files.newInputStream(reviewed.directory().resolve("server.properties"))){props.load(in);}
        check("true".equals(props.getProperty("online-mode"))&&"true".equals(props.getProperty("white-list"))
                &&"true".equals(props.getProperty("enforce-whitelist")),"Production gating changed");
        int port;
        try(var game=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=game.getLocalPort();}
        props.setProperty("server-ip","127.0.0.1");props.setProperty("server-port",Integer.toString(port));
        props.setProperty("online-mode","false");props.setProperty("enforce-secure-profile","false");
        props.setProperty("max-players",(kind==PlatformWire.Kind.PURPUR||kind==PlatformWire.Kind.NEOFORGE)?"1":"2");props.setProperty("white-list","true");props.setProperty("enforce-whitelist","true");
        // Fresh synthetic offline profile only, no source profile, OP, playerdata or credentials.

        Files.writeString(stage.resolve("whitelist.json"),"[{\"uuid\":\""+id+"\",\"name\":\""+name+"\"}]",StandardOpenOption.CREATE_NEW);
        try(var out=Files.newOutputStream(stage.resolve("server.properties"),StandardOpenOption.CREATE_NEW)){props.store(out,null);}
        check(!Files.exists(stage.resolve("world/playerdata"))&&!Files.exists(stage.resolve("world/level.dat")),"Not a fresh offline synthetic control");

        var serverLog=root.resolve("server.log");var clientLog=root.resolve("client.log");
        var args=root.resolve("native-client.args");
        Files.writeString(args,"-Djava.awt.headless=true\n-Xmx1G\n-cp\n"+arg(System.getProperty("java.class.path"))
                +"\nOfflineLandingLogin\n"+port+"\n"+(fresh?0:landing.x())+"\n"+(fresh?0:landing.y())+"\n"+(fresh?0:landing.z())+"\n"+(fresh?"fresh\n":state?"gameplay\n":bag?"backpack\n":""),StandardOpenOption.CREATE_NEW);
        Process server=null,client=null;
        try(var listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));var authFence=kind==PlatformWire.Kind.NEOFORGE?new LoopbackAuthFence():null){
            listener.setSoTimeout(120000);var wire=fresh?PlatformWire.fresh(kind):state?PlatformWire.freshGameplay(kind):bag?PlatformWire.freshBackpack(kind):PlatformWire.fresh(kind,true,true);
            ProcessBuilder builder;
            if(kind==PlatformWire.Kind.NEOFORGE){
                var home=Files.createDirectory(stage.resolve("isolated-home"));var tmp=Files.createDirectory(stage.resolve("isolated-tmp"));
                var nativeCommand=new ArrayList<String>(List.of(javaExe,"-Djava.awt.headless=true","-Xmx2G","-Duser.home="+home,"-Djava.io.tmpdir="+tmp));
                nativeCommand.addAll(authFence.options());nativeCommand.add("@"+NeoForgeRelease.args());nativeCommand.add("nogui");
                builder=new ProcessBuilder(nativeCommand);
                var allowed=Set.of("SYSTEMROOT","WINDIR","OS","LANG","LC_ALL","TZ");
                builder.environment().keySet().removeIf(k->!allowed.contains(k.toUpperCase(Locale.ROOT)));
                for(var key:List.of("HOME","USERPROFILE","APPDATA","LOCALAPPDATA"))builder.environment().put(key,home.toString());
                for(var key:List.of("TEMP","TMP","TMPDIR"))builder.environment().put(key,tmp.toString());
            }else builder=new ProcessBuilder(javaExe,"-Djava.awt.headless=true","-Xmx2G","-jar","server.jar","--nogui");
            builder.directory(stage.toFile()).redirectErrorStream(true).redirectOutput(serverLog.toFile());
            builder.environment().put(PlatformWire.ENV,wire.ticket(listener.getLocalPort()));
            server=builder.start();System.out.println(kind+" synthetic offline fixture "+root+" exact server PID "+server.pid()+" gamePort="+port+" bridgePort="+listener.getLocalPort());
            try(var socket=listener.accept()){
                socket.setSoTimeout(45000);socket.setTcpNoDelay(true);
                var in=new DataInputStream(socket.getInputStream());var out=new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                wire.accept(in,out);check(wire.heartbeat(in,out),"Native owner scheduler unavailable");
                if(!fresh){for(var proof:plan.chunks()){
                    var actual=wire.verifyTerrain(in,out,proof);
                    check(actual.owned()&&actual.sha256().equals(proof.sha256()),"Actual offline control terrain mismatch");
                }
                check(wire.configureLanding(in,out,landing)&&(!bag||(state?wire.configureGameplay(in,out,plan.gameplay()):wire.configureBackpack(in,out,plan.backpack())))&&wire.confirmTerrain(in,out),"Native fresh spawn gate refused");}
                if(kind==PlatformWire.Kind.PURPUR||kind==PlatformWire.Kind.NEOFORGE){
                    if(kind==PlatformWire.Kind.NEOFORGE){
                        // Fixture setup uses actual isolated server console, not a production bridge command.
                        server.getOutputStream().write("forceload add 0 0\n".getBytes(StandardCharsets.UTF_8));server.getOutputStream().flush();
                        var mark=new SignalTrace.Point(3,64,3);long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                        while(!wire.observe(in,out,mark).sample().loaded()){
                            check(System.nanoTime()<limit,"NeoForge native test chunk did not load");Thread.sleep(100);
                        }
                        server.getOutputStream().write("setblock 3 64 3 minecraft:redstone_block\nsetblock 8 64 3 minecraft:redstone_lamp\n".getBytes(StandardCharsets.UTF_8));
                        server.getOutputStream().flush();
                        var other=new SignalTrace.Point(8,64,3);
                        for(;;){
                            var a=wire.observe(in,out,mark);var b=wire.observe(in,out,other);
                            if(a.owned()&&a.sample().block().equals("minecraft:redstone_block")&&a.sample().power()==15
                                    &&b.owned()&&b.sample().block().equals("minecraft:redstone_lamp")&&b.sample().power()==0)break;
                            check(System.nanoTime()<limit,"NeoForge actual owned markers missing");Thread.sleep(100);
                        }
                        System.out.println("NEOFORGE PASS actual runtime-owned redstone and lamp reads from native fixture commands");
                    }
                    if(!fresh){var a=wire.observe(in,out,new SignalTrace.Point(-524,64,676));
                    var b=wire.observe(in,out,new SignalTrace.Point(500,64,676));
                    check(a.owned()&&a.sample().block().equals("minecraft:gold_block")&&b.owned()&&b.sample().power()==15,"Actual Purpur owned terrain markers");}
                    var missing=wire.observe(in,out,new SignalTrace.Point(10000000,64,-10000000));
                    check(!missing.sample().loaded()&&missing.observedGameTime()==-1,"Native platform unexpectedly loaded a missing probe");
                    var clock=wire.clock(in,out,TickCommand.PAUSE);check(clock.accepted()&&clock.frozen(),"Native platform pause failed");
                    Thread.sleep(300);long gt=clock.gameTime();
                    check(wire.clock(in,out,null).gameTime()==gt,"Native platform frozen clock drift");
                    for(int n:new int[]{1,10,100}){
                        check(wire.clock(in,out,TickCommand.step(n)).accepted(),"Native platform step rejected");
                        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);PlatformWire.Clock read;
                        do{Thread.sleep(40);read=wire.clock(in,out,null);}while((read.stepping()||read.gameTime()!=gt+n)&&System.nanoTime()<until);
                        check(read.frozen()&&!read.stepping()&&read.gameTime()==gt+n,"Native platform exact step failed");gt+=n;
                    }
                    check(wire.clock(in,out,TickCommand.RESUME).accepted(),"Native platform resume refused");
                    Thread.sleep(250);check(wire.clock(in,out,null).gameTime()>gt,"Native platform did not resume");
                    System.out.println(kind+" PASS actual native scheduler "+(fresh&&kind!=PlatformWire.Kind.NEOFORGE?"unknown point":"owner/unknown point")+" and exact frozen 1/10/100 native steps and resume");
                }
                client=new ProcessBuilder(javaExe,"@"+args.toAbsolutePath()).directory(root.toFile())
                        .redirectErrorStream(true).redirectOutput(clientLog.toFile()).start();
                System.out.println(kind+" exact synthetic native client PID "+client.pid());
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(80);
                while(client.isAlive()&&System.nanoTime()<until){
                    check(wire.heartbeat(in,out),"Native platform heartbeat lost");client.waitFor(1,TimeUnit.SECONDS);
                }
                check(!client.isAlive()&&client.exitValue()==0,"Native login fixture failed; see "+clientLog);
                var observed=Files.readString(clientLog);
                check(observed.contains("PASS native fresh landing")&&observed.contains("PASS disconnected"),"Missing native login/client packet proof");
                // Native logs can mix platform-default JUL locale output and Log4J UTF-8.
                // Every asserted server marker is intentionally ASCII; a one-byte mapping
                // preserves exact native marker bytes without mistaking localized text for UTF-8.
                var nativeServer=kind==PlatformWire.Kind.NEOFORGE?Files.readString(serverLog,StandardCharsets.ISO_8859_1):Files.readString(serverLog);
                if(kind==PlatformWire.Kind.PURPUR)check(nativeServer.contains("OLELAND PLATFORM BRIDGE PURPUR authenticated")
                        &&nativeServer.contains("OLELAND native Purpur brand=Purpur")
                        &&nativeServer.contains("classOriginSHA256="+PurpurRelease.RUNTIME_SHA)
                        &&nativeServer.contains("OLELAND actual Purpur bStats disabled"),"Missing actual Purpur native runtime identity");
                if(kind==PlatformWire.Kind.NEOFORGE)check(nativeServer.lines().anyMatch(l->l.endsWith("OLELAND PLATFORM BRIDGE NEOFORGE authenticated"))
                        &&nativeServer.lines().anyMatch(l->l.endsWith("OLELAND native NeoForge actual loaded mod=21.11.48 brand=neoforge MC=1.21.11 universalSHA256="+NeoForgeRelease.UNIVERSAL_SHA))
                        &&nativeServer.lines().anyMatch(l->l.endsWith("OLELAND actual NeoForge version checker disabled; patched class SHA256="+NeoForgeRelease.SERVER_CLASS_SHA))
                        &&nativeServer.lines().anyMatch(l->l.contains("[minecraft/MinecraftServer]: ")&&l.endsWith(name+" joined the game")),
                        "Missing actual line-bounded NeoForge loader/class, disabled version checker, and native join identity");
                check((fresh||nativeServer.contains("OLELAND explicit fresh native login landing supplied"))
                        &&nativeServer.contains(name+" joined the game"),"Missing native fresh-player event/login");
                if(state){
                    var receipt=wire.gameplayReceipt(in,out);
                    check(receipt.state()==PlatformBackpack.State.VERIFIED&&receipt.digest().equals(plan.gameplay().proof())
                            &&nativeServer.contains("OLELAND native gameplay admission VERIFIED entityOwner=true")
                            &&observed.contains("PASS actual gameplay packets"),"Missing exact gameplay owner SHA or packet proof");
                    System.out.println(kind+" PASS actual gameplay owner readback SHA256="+receipt.digest()+" and independent native health, XP, mode/flight, effects and inventory packets");
                }else if(bag){
                    check(wire.backpackState(in,out)==PlatformBackpack.State.VERIFIED&&nativeServer.contains("OLELAND native backpack admission VERIFIED entityOwner=true")
                            &&observed.contains("PASS all 46 native window slots, exact label, armor, offhand and selected hotbar"),"Missing owner and wire proof");
                    System.out.println(kind+" PASS real native same-identity migration: all 46 slots, held slot, literal label, armor and offhand");
                }else System.out.println(kind+(fresh?" PASS bare fresh native player login, whitelist and empty inventory":" PASS actual native fresh-player event and packet, independently observed empty inventory"));
                if(state){
                    try{wire.configureGameplay(in,out,plan.gameplay());throw new AssertionError("Repeated native gameplay control accepted after admission");}
                    catch(IOException expected){System.out.println(kind+" PASS actual retired native gameplay control rejected");}
                }else graceful(server);
                check(server.waitFor(40,TimeUnit.SECONDS)&&server.exitValue()==0,"Native test process did not retire");
                System.out.println(kind+" PASS both exact offline synthetic server/client process exits 0");
            }
        }finally{
            stop(client);
            if(server!=null&&server.isAlive()){
                try{graceful(server);server.waitFor(30,TimeUnit.SECONDS);}catch(Exception ignored){}
                stop(server);
            }
        }
    }
}