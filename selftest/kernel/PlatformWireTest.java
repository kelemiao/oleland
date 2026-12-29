package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.Base64;

public final class PlatformWireTest {
    interface Attempt {void run()throws Exception;}
    static void rejects(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("malformed frame accepted");}
        catch(IOException expected){}
    }
    static DataInputStream hello(long session,byte[] secret,int kind)throws IOException{return hello(session,secret,kind,1);}
    static DataInputStream hello(long session,byte[] secret,int kind,int version)throws IOException{
        var b=new ByteArrayOutputStream();var o=new DataOutputStream(b);
        o.writeInt(0x4f4c5042);o.writeInt(version);o.writeLong(session);o.write(secret);o.writeByte(kind);
        return new DataInputStream(new ByteArrayInputStream(b.toByteArray()));
    }
    static DataInputStream sample(long session,long seq,int x,boolean owned)throws IOException{
        var b=new ByteArrayOutputStream();var o=new DataOutputStream(b);
        o.writeLong(session);o.writeLong(seq);o.writeInt(x);o.writeInt(64);o.writeInt(0);
        o.writeLong(10);o.writeUTF("minecraft:redstone_block");o.writeByte(15);o.writeBoolean(owned);
        return new DataInputStream(new ByteArrayInputStream(b.toByteArray()));
    }
    public static void main(String[] args)throws Exception{
        var protocol=PlatformWire.fresh(PlatformWire.Kind.FOLIA);
        String[] ticket=protocol.ticket(1).split(":");
        long id=Long.parseLong(ticket[1]);byte[] key=Base64.getUrlDecoder().decode(ticket[2]);
        var out=new DataOutputStream(OutputStream.nullOutputStream());
        byte[] wrong=key.clone();wrong[0]^=1;
        rejects(()->protocol.accept(hello(id,wrong,1),out));
        rejects(()->protocol.accept(hello(id,key,0),out));
        protocol.accept(hello(id,key,1),out);
        rejects(()->protocol.clock(new DataInputStream(InputStream.nullInputStream()),out,TickCommand.PAUSE));
        var point=new SignalTrace.Point(1,64,0);
        if(!protocol.observe(sample(id,1,1,true),out,point).owned())throw new AssertionError("ownership");
        rejects(()->protocol.observe(sample(id,1,1,true),out,point));
        rejects(()->protocol.observe(sample(id,3,2,true),out,point));
        rejects(()->protocol.observe(sample(id,4,1,false),out,point));
        var terrain=PlatformWire.fresh(PlatformWire.Kind.PAPER,true);
        String[] terrainTicket=terrain.ticket(1).split(":");
        if(terrainTicket.length!=4||!terrainTicket[3].equals("terrain2"))throw new AssertionError("Terrain wire not explicitly tagged");
        long terrainId=Long.parseLong(terrainTicket[1]);byte[] terrainKey=Base64.getUrlDecoder().decode(terrainTicket[2]);
        rejects(()->terrain.accept(hello(terrainId,terrainKey,0,1),out));
        rejects(()->protocol.accept(hello(id,key,1,2),out));
        terrain.accept(hello(terrainId,terrainKey,0,2),out);
        var expected=new StaticTerrainPlan.ChunkProof(3,-4,"a".repeat(64));
        rejects(()->protocol.verifyTerrain(new DataInputStream(InputStream.nullInputStream()),out,expected));
        var bytes=new ByteArrayOutputStream();var rd=new DataOutputStream(bytes);
        rd.writeLong(terrainId);rd.writeLong(1);rd.writeInt(3);rd.writeInt(-4);rd.writeLong(42);rd.writeBoolean(true);rd.writeUTF(expected.sha256());
        var verified=terrain.verifyTerrain(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),out,expected);
        if(!verified.owned()||!verified.sha256().equals(expected.sha256()))throw new AssertionError("Terrain digest receipt");
        var landing=PlatformWire.fresh(PlatformWire.Kind.PAPER,true,true);
        String[] landingTicket=landing.ticket(1).split(":");
        if(!landingTicket[3].equals("terrain3"))throw new AssertionError("Landing wire downgrade");
        long landingId=Long.parseLong(landingTicket[1]);byte[] landingKey=Base64.getUrlDecoder().decode(landingTicket[2]);
        rejects(()->landing.accept(hello(landingId,landingKey,0,2),out));
        rejects(()->terrain.accept(hello(terrainId,terrainKey,0,3),out));
        landing.accept(hello(landingId,landingKey,0,3),out);
        var freshPoint=new StaticTerrainPlan.Landing(3,64,4);
        var landingFrame=new ByteArrayOutputStream();var landingResponse=new DataOutputStream(landingFrame);
        landingResponse.writeLong(landingId);landingResponse.writeLong(1);landingResponse.writeBoolean(true);
        landingResponse.writeInt(3);landingResponse.writeInt(64);landingResponse.writeInt(4);
        if(!landing.configureLanding(new DataInputStream(new ByteArrayInputStream(landingFrame.toByteArray())),out,freshPoint))
            throw new AssertionError("Landing acknowledgement refused");
        rejects(()->terrain.configureLanding(new DataInputStream(InputStream.nullInputStream()),out,freshPoint));
        try{new StaticTerrainPlan.Landing(3,Integer.MAX_VALUE,4);throw new AssertionError("Landing y overflow");}catch(IllegalArgumentException expectedFailure){}
        for(var kind:PlatformWire.Kind.values()){
            if(kind==PlatformWire.Kind.NEOFORGE)continue;
            var bags=PlatformWire.freshBackpack(kind);var parts=bags.ticket(1).split(":");
            if(!"backpack5".equals(parts[3]))throw new AssertionError("Backpack wire downgraded");
            long owner=Long.parseLong(parts[1]);var auth=Base64.getUrlDecoder().decode(parts[2]);
            bags.accept(hello(owner,auth,kind.ordinal(),5),out);
            rejects(()->bags.accept(hello(owner,auth,kind.ordinal(),3),out));
            rejects(()->landing.accept(hello(landingId,landingKey,0,5),out));
            var valid=new PlatformBackpack(java.util.UUID.randomUUID(),3,java.util.List.of(new PlatformBackpack.Slot(40,"minecraft:redstone",6,null)));
            rejects(()->landing.configureBackpack(new DataInputStream(InputStream.nullInputStream()),out,valid));
            var encoded=new ByteArrayOutputStream();valid.write(new DataOutputStream(encoded));
            if(!valid.equals(PlatformBackpack.read(new DataInputStream(new ByteArrayInputStream(encoded.toByteArray())))))throw new AssertionError("Backpack codec");
            try{new PlatformBackpack(valid.profile(),0,java.util.List.of(valid.slots().get(0),valid.slots().get(0)));throw new AssertionError("Duplicate slot");}catch(IllegalArgumentException ok){}
            try{new PlatformBackpack.Slot(0,"minecraft:command_block",1,null);throw new AssertionError("Invalid item");}catch(IllegalArgumentException ok){}
            try{new PlatformBackpack.Slot(41,"minecraft:redstone",1,null);throw new AssertionError("Slot overflow");}catch(IllegalArgumentException ok){}
            try{new PlatformBackpack.Slot(0,"minecraft:redstone",65,null);throw new AssertionError("Count overflow");}catch(IllegalArgumentException ok){}
        }
        for(var kind:PlatformWire.Kind.values()){
            if(kind==PlatformWire.Kind.NEOFORGE)continue;
            var gameplay=PlatformWire.freshGameplay(kind);var parts=gameplay.ticket(1).split(":");
            if(!"gameplay6".equals(parts[3]))throw new AssertionError("Gameplay wire downgraded");
            long owner=Long.parseLong(parts[1]);var auth=Base64.getUrlDecoder().decode(parts[2]);
            gameplay.accept(hello(owner,auth,kind.ordinal(),6),out);
            rejects(()->gameplay.accept(hello(owner,auth,kind.ordinal(),5),out));
            var pack=new PlatformGameplay(java.util.UUID.randomUUID(),7,new byte[]{1,2,3});
            var bytes6=new ByteArrayOutputStream();pack.write(new DataOutputStream(bytes6));
            var encoded=bytes6.toByteArray();
            if(!PlatformGameplay.read(new DataInputStream(new ByteArrayInputStream(encoded))).digest().equals(pack.digest()))throw new AssertionError("Gameplay codec");
            encoded[encoded.length-1]^=1;
            rejects(()->PlatformGameplay.read(new DataInputStream(new ByteArrayInputStream(encoded))));
            encoded[encoded.length-1]^=1;encoded[0]^=1;
            rejects(()->PlatformGameplay.read(new DataInputStream(new ByteArrayInputStream(encoded))));
            encoded[0]^=1;encoded[16]^=1;
            rejects(()->PlatformGameplay.read(new DataInputStream(new ByteArrayInputStream(encoded))));
            rejects(()->landing.configureGameplay(new DataInputStream(InputStream.nullInputStream()),out,pack));
        }
        var purpur=PlatformWire.fresh(PlatformWire.Kind.PURPUR);
        String[] pt=purpur.ticket(1).split(":");long pid=Long.parseLong(pt[1]);var pk=Base64.getUrlDecoder().decode(pt[2]);
        purpur.accept(hello(pid,pk,PlatformWire.Kind.PURPUR.ordinal()),out);
        rejects(()->purpur.accept(hello(pid,pk,PlatformWire.Kind.PAPER.ordinal()),out));
        rejects(()->purpur.accept(hello(pid,pk,PlatformWire.Kind.FOLIA.ordinal()),out));
        var neo=PlatformWire.fresh(PlatformWire.Kind.NEOFORGE);
        String[] nt=neo.ticket(1).split(":");long nid=Long.parseLong(nt[1]);var nk=Base64.getUrlDecoder().decode(nt[2]);
        neo.accept(hello(nid,nk,PlatformWire.Kind.NEOFORGE.ordinal()),out);
        rejects(()->neo.accept(hello(nid,nk,PlatformWire.Kind.PURPUR.ordinal()),out));
        try{PlatformWire.freshGameplay(PlatformWire.Kind.NEOFORGE);throw new AssertionError("NeoForge advertised unsupported gameplay");}catch(IllegalArgumentException expectedNeo){}
        try{PlatformWire.fresh(PlatformWire.Kind.NEOFORGE,true);throw new AssertionError("NeoForge advertised unsupported terrain");}catch(IllegalArgumentException expectedNeo){}
        System.out.println("PASS distinct NeoForge native v1 kind, wrong brand and unsupported archive negotiation refused");
        var active=PlatformWire.freshActivePaper();
        String[] activeTicket=active.ticket(1).split(":");
        if(!activeTicket[3].equals("paperphase4"))throw new AssertionError("Active Paper wire downgrade");
        long activeId=Long.parseLong(activeTicket[1]);byte[] activeKey=Base64.getUrlDecoder().decode(activeTicket[2]);
        rejects(()->active.accept(hello(activeId,activeKey,0,3),out));
        rejects(()->active.accept(hello(activeId,activeKey,1,4),out));
        rejects(()->landing.accept(hello(landingId,landingKey,0,4),out));
        active.accept(hello(activeId,activeKey,0,4),out);
        var ctx=new WorldContext(7,17,2,false,false,new WorldContext.Weather(false,false,1,2,3,0,0,0,0),
                new WorldContext.Border(0,0,1000,29999984,0.2,5,5,15),java.util.List.of(
                new WorldContext.Rule("minecraft:advance_weather",false,0),new WorldContext.Rule("minecraft:random_tick_speed",true,0),
                new WorldContext.Rule("minecraft:spawn_mobs",false,0),new WorldContext.Rule("minecraft:spawn_monsters",false,0)));
        var activeProof=new PaperActivePlan.Reading(new PaperActivePlan.Proof(-33,42,7,"b".repeat(64),1,1,0),ctx);
        var activeFrame=new ByteArrayOutputStream();var activeResponse=new DataOutputStream(activeFrame);
        activeResponse.writeLong(activeId);activeResponse.writeLong(1);activeProof.write(activeResponse);
        if(!active.readActive(new DataInputStream(new ByteArrayInputStream(activeFrame.toByteArray())),out).equals(activeProof))throw new AssertionError("Active phase receipt");
        rejects(()->landing.readActive(new DataInputStream(InputStream.nullInputStream()),out));
        try{new PaperActivePlan.Event(-522,64,678,"minecraft:piston",0,1);throw new AssertionError("Vertical event admitted");}catch(IllegalArgumentException expectedFailure){}
        System.out.println("PASS platform wire kind, token, Folia clock rejection, stale/wrong point, unowned reading, exact terrain/landing/active Paper versions and old peer refusal");
    }
}
