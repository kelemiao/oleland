package io.github.kelemiao.oleland.selftest;

import io.netty.channel.*;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Read-only observation of actual native writes on the two isolated game sockets.
 * Exact test object identity only; never alter, cancel, insert or decode a real packet body.
 * Self-test-only class, independent of obfuscated field names. */
final class NativeWireTap implements AutoCloseable {
    private static final AtomicInteger serial=new AtomicInteger();
    private final Map<Connection,Channel> channels=new IdentityHashMap<>();
    private final Map<Connection,Map<Packet<?>,AtomicInteger>> watched=new IdentityHashMap<>();
    private final String name="oleland-outbound-proof-"+serial.incrementAndGet();
    NativeWireTap(Connection... connections) {
        try{
            for(Connection connection:connections){
                Channel channel=channel(connection);channels.put(connection,channel);
                watched.put(connection,new IdentityHashMap<>());
                var tap=new ChannelOutboundHandlerAdapter(){
                    @Override public void write(ChannelHandlerContext ctx,Object message,ChannelPromise promise)throws Exception{
                        if(message instanceof Packet<?> packet){
                            synchronized(NativeWireTap.this){var counter=watched.get(connection).get(packet);if(counter!=null)counter.incrementAndGet();}
                        }
                        ctx.write(message,promise);
                    }
                };
                onLoop(channel,()->channel.pipeline().addLast(name,tap));
            }
        }catch(RuntimeException failure){close();throw failure;}
    }
    private static Channel channel(Connection connection) {
        try{
            Field chosen=null;
            for(var field:Connection.class.getDeclaredFields())if(Channel.class.isAssignableFrom(field.getType())){
                if(chosen!=null)throw new IllegalStateException("Ambiguous native channel field");chosen=field;
            }
            if(chosen==null)throw new IllegalStateException("No actual native channel field");
            chosen.setAccessible(true);
            return Objects.requireNonNull((Channel)chosen.get(connection));
        }catch(ReflectiveOperationException e){throw new IllegalStateException("Actual native channel unavailable",e);}
    }
    synchronized <P extends Packet<?>> P watch(P packet) {
        for(var entries:watched.values())entries.put(packet,new AtomicInteger());
        return packet;
    }
    synchronized int writes(Connection wire,Packet<?> packet){return watched.get(wire).get(packet).get();}
    void flush(){for(var channel:channels.values())if(!channel.eventLoop().isShuttingDown())onLoop(channel,()->{});}
    private static void onLoop(Channel channel,Runnable work){
        try{if(channel.eventLoop().inEventLoop())work.run();else channel.eventLoop().submit(work).get(5,TimeUnit.SECONDS);}
        catch(Exception e){throw new IllegalStateException("Native test event-loop barrier did not finish",e);}
    }
    public void close(){
        for(var channel:channels.values())if(!channel.eventLoop().isShuttingDown())onLoop(channel,()->{
            if(channel.pipeline().get(name)!=null)channel.pipeline().remove(name);
        });
    }
}