package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire;
import static io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire.*;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.impl.networking.client.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.world.level.ChunkPos;

/** A manually requested observation; never authorizes machine migration or modifies a source. */
public final class PhaseProbeClient {
    private PhaseProbeClient(){}
    private static final long TIMEOUT=5_000_000_000L,COOLDOWN=2_500_000_000L,OBSERVATION_LIFE=30_000_000_000L;
    private record Endpoint(ClientPacketListener listener,Connection wire,ClientPlayNetworkAddon addon,
                            String dimension,ChunkPos center) {
        boolean same(Minecraft mc){
            return mc.player!=null&&mc.level!=null&&!mc.hasSingleplayerServer()
                    &&SandboxManager.state()==SandboxManager.State.IDLE&&SandboxSession.current()==null
                    &&mc.getConnection()==listener&&wire.isConnected()&&wire.getPacketListener()==listener
                    &&SandboxSession.ownerOf(listener)==wire&&ClientNetworkingImpl.getAddon(listener)==addon
                    &&mc.level.dimension().identifier().toString().equals(dimension)&&mc.player.chunkPosition().equals(center);
        }
    }
    private record Pending(Endpoint endpoint,long nonce,long deadline){}
    private record Observation(Endpoint endpoint,Reply report,long at){}
    private static Pending pending;
    private static Observation observed;
    private static Endpoint lastEndpoint;
    private static long lastSent;

    public static void init(){
        PayloadTypeRegistry.playC2S().register(Request.TYPE,Request.CODEC);
        PayloadTypeRegistry.playS2C().register(Reply.TYPE,Reply.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(Reply.TYPE,(reply,context)->{
            var request=pending;
            if(request==null||request.nonce!=reply.nonce()||System.nanoTime()>request.deadline
                    ||context.responseSender()!=request.endpoint.addon||!request.endpoint.same(context.client()))return;
            if(reply.gameTime()>=0&&(!reply.dimension().equals(request.endpoint.dimension)
                    ||reply.centerX()!=request.endpoint.center.x||reply.centerZ()!=request.endpoint.center.z))return;
            pending=null;observed=new Observation(request.endpoint,reply,System.nanoTime());
            feedback(context.client(),localized(reply));
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            if(pending!=null&&(!pending.endpoint.same(mc)||System.nanoTime()>pending.deadline)){
                if(pending.endpoint.same(mc))feedback(mc,Component.translatable("oleland.kernel.phase.probe.timeout"));
                pending=null;
            }
            if(observed!=null&&(!observed.endpoint.same(mc)||System.nanoTime()-observed.at>OBSERVATION_LIFE))observed=null;
            if(lastEndpoint!=null&&mc.getConnection()!=lastEndpoint.listener)lastEndpoint=null;
        });
    }
    public static int request(){
        var mc=Minecraft.getInstance();var l=mc.getConnection();
        if(mc.player==null||mc.level==null||l==null||mc.hasSingleplayerServer()||SandboxManager.state()!=SandboxManager.State.IDLE
                ||SandboxSession.current()!=null){feedback(mc,Component.translatable("oleland.kernel.phase.probe.leave"));return 0;}
        var addon=ClientNetworkingImpl.getAddon(l);if(addon==null){feedback(mc,Component.translatable("oleland.kernel.phase.probe.unavailable"));return 0;}
        var endpoint=new Endpoint(l,l.getConnection(),addon,mc.level.dimension().identifier().toString(),mc.player.chunkPosition());
        if(!endpoint.same(mc)||!ClientPlayNetworking.canSend(Request.TYPE)){
            feedback(mc,Component.translatable("oleland.kernel.phase.probe.noopt"));return 0;}
        var now=System.nanoTime();
        if(pending!=null||lastEndpoint!=null&&lastEndpoint.wire==endpoint.wire&&now-lastSent<COOLDOWN){
            feedback(mc,Component.translatable("oleland.kernel.phase.probe.wait"));return 0;
        }
        long nonce=ThreadLocalRandom.current().nextLong();pending=new Pending(endpoint,nonce,now+TIMEOUT);
        lastEndpoint=endpoint;lastSent=now;observed=null;
        l.send(new ServerboundCustomPayloadPacket(new Request(nonce)));
        feedback(mc,Component.translatable("oleland.kernel.phase.probe.requested"));return 1;
    }
    public static Reply observation(){
        var v=observed;return v==null||System.nanoTime()-v.at>OBSERVATION_LIFE||!v.endpoint.same(Minecraft.getInstance())?null:v.report;
    }
    /** Existing kernel diagnostics may consume only this identity- and freshness-checked
     * report. A queue digest provides no authority to synthesize or migrate missing state. */
    public static Component diagnostic(){
        var r=observation();
        return r==null?Component.translatable("oleland.kernel.phase.probe.none"):localized(r);
    }
    private static Component localized(Reply r){
        if(r.status()!=Status.OK)return Component.translatable("oleland.kernel.phase.probe.denied",r.status().name(),r.missing(),r.inactive());
        return Component.translatable("oleland.kernel.phase.probe.observed",r.gameTime(),r.dimension(),r.centerX(),r.centerZ(),r.blocks(),r.fluids(),r.events(),r.digest());
    }
    public static String describe(Reply r){
        if(r.status()!=Status.OK)return "Native phase probe: "+r.status()+"; missing="+r.missing()+" inactive="+r.inactive()+", no exact queue digest";
        return "Native phase probe @ server GT "+r.gameTime()+" "+r.dimension()+" center="+r.centerX()+","+r.centerZ()
                +" [3x3] blocks="+r.blocks()+" fluids="+r.fluids()+" events="+r.events()+" SHA256="+r.digest()
                +" (read-only queue evidence, not a restorable frame or RNG)";
    }
    private static void feedback(Minecraft mc,Component text){if(mc.player!=null)mc.player.displayClientMessage(text,false);}
}
