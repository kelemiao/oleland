package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.Base64;

public final class PlatformWireTest {
    interface Attempt {void run()throws Exception;}
    static void rejects(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("malformed frame accepted");}
        catch(IOException expected){}
    }
    static DataInputStream hello(long session,byte[] secret,int kind)throws IOException{
        var b=new ByteArrayOutputStream();var o=new DataOutputStream(b);
        o.writeInt(0x4f4c5042);o.writeInt(1);o.writeLong(session);o.write(secret);o.writeByte(kind);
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
        System.out.println("PASS platform wire kind, token, Folia clock rejection, stale/wrong point and unowned reading");
    }
}
