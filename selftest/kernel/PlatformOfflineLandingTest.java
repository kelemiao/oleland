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

    public static void run(ServerInstallation installation,Path pool,StaticTerrainPlan plan,String javaExe)throws Exception{
        boolean fresh=plan==null;
        var landing=fresh?null:Objects.requireNonNull(plan.landing(),"Explicit landing test required");
        var kind=switch(installation.summary().kind()){
            case PAPER->PlatformWire.Kind.PAPER;case FOLIA->PlatformWire.Kind.FOLIA;case PURPUR->PlatformWire.Kind.PURPUR;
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
        if(kind==PlatformWire.Kind.PURPUR){
            var profile=new PlatformProcessBackend(reviewed,System.out::println).profile();
            check(profile.id().startsWith("purpur-")&&profile.capabilities().contains(ExecutionBackend.Capability.GLOBAL_CLOCK)
                    &&!profile.capabilities().contains(ExecutionBackend.Capability.ACTIVE_PAPER_PHASE),"Misrepresented Purpur profile");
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
        props.setProperty("max-players",kind==PlatformWire.Kind.PURPUR?"1":"2");props.setProperty("white-list","true");props.setProperty("enforce-whitelist","true");
        // Fresh synthetic offline profile only, no source profile, OP, playerdata or credentials.

        Files.writeString(stage.resolve("whitelist.json"),"[{\"uuid\":\""+id+"\",\"name\":\""+name+"\"}]",StandardOpenOption.CREATE_NEW);
        try(var out=Files.newOutputStream(stage.resolve("server.properties"),StandardOpenOption.CREATE_NEW)){props.store(out,null);}
        check(!Files.exists(stage.resolve("world/playerdata"))&&!Files.exists(stage.resolve("world/level.dat")),"Not a fresh offline synthetic control");

        var serverLog=root.resolve("server.log");var clientLog=root.resolve("client.log");
        var args=root.resolve("native-client.args");
        Files.writeString(args,"-Djava.awt.headless=true\n-Xmx1G\n-cp\n"+arg(System.getProperty("java.class.path"))
                +"\nOfflineLandingLogin\n"+port+"\n"+(fresh?0:landing.x())+"\n"+(fresh?0:landing.y())+"\n"+(fresh?0:landing.z())+"\n"+(fresh?"fresh\n":state?"gameplay\n":bag?"backpack\n":""),StandardOpenOption.CREATE_NEW);
        Process server=null,client=null;
        try(var listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
            listener.setSoTimeout(120000);var wire=fresh?PlatformWire.fresh(kind):state?PlatformWire.freshGameplay(kind):bag?PlatformWire.freshBackpack(kind):PlatformWire.fresh(kind,true,true);
            var builder=new ProcessBuilder(javaExe,"-Djava.awt.headless=true","-Xmx2G","-jar","server.jar","--nogui")
                    .directory(stage.toFile()).redirectErrorStream(true).redirectOutput(serverLog.toFile());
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
                if(kind==PlatformWire.Kind.PURPUR){
                    if(!fresh){var a=wire.observe(in,out,new SignalTrace.Point(-524,64,676));
                    var b=wire.observe(in,out,new SignalTrace.Point(500,64,676));
                    check(a.owned()&&a.sample().block().equals("minecraft:gold_block")&&b.owned()&&b.sample().power()==15,"Actual Purpur owned terrain markers");}
                    var missing=wire.observe(in,out,new SignalTrace.Point(10000000,64,-10000000));
                    check(!missing.sample().loaded()&&missing.observedGameTime()==-1,"Purpur unexpectedly loaded a missing probe");
                    var clock=wire.clock(in,out,TickCommand.PAUSE);check(clock.accepted()&&clock.frozen(),"Purpur native pause failed");
                    Thread.sleep(300);long gt=clock.gameTime();
                    check(wire.clock(in,out,null).gameTime()==gt,"Purpur frozen clock drift");
                    for(int n:new int[]{1,10,100}){
                        check(wire.clock(in,out,TickCommand.step(n)).accepted(),"Purpur native step rejected");
                        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);PlatformWire.Clock read;
                        do{Thread.sleep(40);read=wire.clock(in,out,null);}while((read.stepping()||read.gameTime()!=gt+n)&&System.nanoTime()<until);
                        check(read.frozen()&&!read.stepping()&&read.gameTime()==gt+n,"Purpur exact native step failed");gt+=n;
                    }
                    check(wire.clock(in,out,TickCommand.RESUME).accepted(),"Purpur resume refused");
                    Thread.sleep(250);check(wire.clock(in,out,null).gameTime()>gt,"Purpur did not resume");
                    System.out.println("PURPUR PASS actual native scheduler "+(fresh?"unknown point":"owner/unknown point")+" and exact frozen 1/10/100 native steps and resume");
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
                var nativeServer=Files.readString(serverLog);
                if(kind==PlatformWire.Kind.PURPUR)check(nativeServer.contains("OLELAND PLATFORM BRIDGE PURPUR authenticated")
                        &&nativeServer.contains("OLELAND native Purpur brand=Purpur")
                        &&nativeServer.contains("classOriginSHA256="+PurpurRelease.RUNTIME_SHA)
                        &&nativeServer.contains("OLELAND actual Purpur bStats disabled"),"Missing actual Purpur native runtime identity");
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