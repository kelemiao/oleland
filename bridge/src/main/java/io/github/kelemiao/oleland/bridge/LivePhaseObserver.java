package io.github.kelemiao.oleland.bridge;

import io.github.kelemiao.oleland.bridge.mixin.PendingBlockEventsAccessor;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire;
import static io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.ticks.*;

/** Disabled by default. First reviewed deployment only: explicit synthetic profile on a
 * loopback ordinary Fabric server, no control-channel ticket, no mutation of game state. */
final class LivePhaseObserver {
    private static final Path OPT_IN=Path.of("oleland-phase-observe.uuid");
    private static final int WINDOW=40;
    private final UUID allowed;
    private final IdentityHashMap<ServerPlayer,Long> last=new IdentityHashMap<>();
    private final IdentityHashMap<ServerPlayer,Pending> pending=new IdentityHashMap<>();
    private boolean enabled;
    private record Pending(long nonce,ServerPlayer player,ServerGamePacketListenerImpl handler,
                           ServerLevel level,ChunkPos center){}
    private LivePhaseObserver(UUID allowed){this.allowed=allowed;}

    static void register(){
        final UUID id;
        try{
            if(!Files.isRegularFile(OPT_IN,LinkOption.NOFOLLOW_LINKS)||Files.size(OPT_IN)>64)return;
            var text=Files.readString(OPT_IN).strip();
            id=UUID.fromString(text);
            if(!id.toString().equals(text))return;
        }catch(IOException|IllegalArgumentException invalid){return;}
        var observer=new LivePhaseObserver(id);
        PayloadTypeRegistry.playC2S().register(Request.TYPE,Request.CODEC);
        PayloadTypeRegistry.playS2C().register(Reply.TYPE,Reply.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            observer.enabled="127.0.0.1".equals(server.getLocalIp());
            System.out.println("Oleland opt-in native phase observer "+(observer.enabled?"ready (reviewed loopback scope)":"disabled (non-loopback)"));
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{observer.enabled=false;observer.pending.clear();observer.last.clear();});
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->{observer.pending.remove(handler.player);observer.last.remove(handler.player);});
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE,(request,ctx)->observer.enqueue(ctx.server(),ctx.player(),request));
        ServerTickEvents.END_SERVER_TICK.register(observer::flush);
    }
    private boolean authorized(ServerPlayer p){
        return enabled&&allowed.equals(p.getUUID())&&p.connection.getRemoteAddress() instanceof InetSocketAddress addr
                &&addr.getAddress()!=null&&addr.getAddress().isLoopbackAddress();
    }
    private void enqueue(MinecraftServer server,ServerPlayer p,Request r){
        if(!server.isSameThread()||!p.connection.isAcceptingMessages())return;
        long now=server.getTickCount();
        Long previous=last.get(p);
        if(previous!=null&&now-previous<WINDOW)return; // do not amplify a flooding client
        last.put(p,now);
        if(!ServerPlayNetworking.canSend(p,Reply.TYPE))return;
        if(!authorized(p)){
            ServerPlayNetworking.send(p,Reply.denied(r.nonce(),Status.NOT_ALLOWED));return;
        }
        pending.putIfAbsent(p,new Pending(r.nonce(),p,p.connection,p.level(),p.chunkPosition()));
    }
    private void flush(MinecraftServer server){
        if(pending.isEmpty())return;
        var work=List.copyOf(pending.values());pending.clear();
        for(var req:work){
            var p=req.player;
            if(p.connection!=req.handler||server.getPlayerList().getPlayer(p.getUUID())!=p
                    ||!p.connection.isAcceptingMessages()||!authorized(p))continue;
            var result=p.level()!=req.level||!p.chunkPosition().equals(req.center)
                    ?Reply.denied(req.nonce,Status.NOT_READY):observe(req);
            if(ServerPlayNetworking.canSend(p,Reply.TYPE))ServerPlayNetworking.send(p,result);
        }
    }

    private record Row(String kind,String type,BlockPos pos,long trigger,int priority,long order){}
    private record Tie(String kind,long due,int priority,long order){}
    private static final class ReadFailure extends Exception{
        final Status status;ReadFailure(Status status){this.status=status;}
    }
    private static void require(boolean ok,Status status)throws ReadFailure{if(!ok)throw new ReadFailure(status);}
    private static <T> void read(List<Row> rows,String kind,TickContainerAccess<T> access,Registry<T> reg,ChunkPos owner)throws ReadFailure{
        require(access instanceof LevelChunkTicks<?>,Status.UNAVAILABLE);
        @SuppressWarnings("unchecked") var queue=(LevelChunkTicks<T>)access;
        require(queue.count()>=0&&queue.count()+rows.size()<=LIMIT,Status.BUDGET);
        int before=rows.size();
        for(var it=queue.getAll().iterator();it.hasNext();){
            var tick=it.next();var id=reg.getKey(tick.type());
            require(id!=null&&reg.getValue(id)==tick.type()&&id.toString().length()<=128&&new ChunkPos(tick.pos()).equals(owner),Status.UNAVAILABLE);
            rows.add(new Row(kind,id.toString(),tick.pos().immutable(),tick.triggerTick(),tick.priority().getValue(),tick.subTickOrder()));
        }
        require(rows.size()-before==queue.count(),Status.UNAVAILABLE);
    }
    private static Reply observe(Pending req){
        var l=req.level;var center=req.center;long gt=l.getGameTime();var dim=l.dimension().identifier().toString();
        if(!l.getServer().isSameThread()||l.isHandlingTick()||dim.length()>128)return Reply.denied(req.nonce,Status.NOT_READY);
        var rows=new ArrayList<Row>();var owners=new HashSet<ChunkPos>();int missing=0,inactive=0;
        for(int x=center.x-1;x<=center.x+1;x++)for(int z=center.z-1;z<=center.z+1;z++){
            var owner=new ChunkPos(x,z);owners.add(owner);
            var chunk=l.getChunkSource().getChunkNow(x,z);
            if(chunk==null){missing++;continue;}
            if(!l.getChunkSource().isPositionTicking(owner.toLong()))inactive++;
        }
        if(missing!=0||inactive!=0)return new Reply(req.nonce,Status.UNAVAILABLE,gt,dim,center.x,center.z,missing,inactive,0,0,0,"");
        try{
            for(var owner:owners){
                var c=l.getChunkSource().getChunkNow(owner.x,owner.z);require(c!=null,Status.UNAVAILABLE);
                read(rows,"block",c.getBlockTicks(),BuiltInRegistries.BLOCK,owner);
                read(rows,"fluid",c.getFluidTicks(),BuiltInRegistries.FLUID,owner);
            }
            var events=((PendingBlockEventsAccessor)l).olelandBridge$pendingEvents();
            require(events.size()<=LIMIT,Status.BUDGET);
            var inScope=new ArrayList<Row>();long rank=0;
            for(var event:events){
                if(owners.contains(new ChunkPos(event.pos()))){
                    var id=BuiltInRegistries.BLOCK.getKey(event.block());
                    require(id!=null&&BuiltInRegistries.BLOCK.getValue(id)==event.block()&&id.toString().length()<=128,Status.UNAVAILABLE);
                    inScope.add(new Row("event",id.toString(),event.pos().immutable(),event.paramA(),event.paramB(),rank));
                }
                rank++;
            }
            require(rows.size()+inScope.size()<=LIMIT,Status.BUDGET);
            var ties=new HashSet<Tie>();
            for(var row:rows) require(ties.add(new Tie(row.kind,Math.max(gt+1,row.trigger),row.priority,row.order)),Status.AMBIGUOUS);
            // Hash the actual ordered queue; no positions or entity/container content sent to client.
            // This is an evidence digest only, not a restorable archive or RNG fingerprint.
            rows.sort(Comparator.comparing(Row::kind).thenComparingLong(Row::trigger).thenComparingInt(Row::priority).thenComparingLong(Row::order)
                    .thenComparingLong(r->r.pos.asLong()).thenComparing(Row::type));
            int b=0,f=0;for(var row:rows)if(row.kind.equals("block"))b++;else f++;
            rows.addAll(inScope);
            var hash=MessageDigest.getInstance("SHA-256");
            try(var output=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),hash))){
                output.writeUTF("oleland-live-phase-v1");output.writeLong(gt);output.writeUTF(dim);output.writeInt(center.x);output.writeInt(center.z);
                for(var row:rows){output.writeUTF(row.kind);output.writeUTF(row.type);output.writeLong(row.pos.asLong());output.writeLong(row.trigger);output.writeInt(row.priority);output.writeLong(row.order);}
            }
            return new Reply(req.nonce,Status.OK,gt,dim,center.x,center.z,0,0,b,f,inScope.size(),HexFormat.of().formatHex(hash.digest()));
        }catch(ReadFailure fail){return new Reply(req.nonce,fail.status,gt,dim,center.x,center.z,0,0,0,0,0,"");}
        catch(IOException|NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
