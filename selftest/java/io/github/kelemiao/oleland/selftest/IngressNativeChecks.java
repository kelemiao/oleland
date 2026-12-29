package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.FabricNetworking;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.Servux;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercises actual installed Fabric addons, not a stand-in for the dispatch mixin. */
final class IngressNativeChecks {
    private static final CustomPacketPayload PROBE = new DiscardedPayload(Identifier.parse("oleland:selftest_ingress"));

    static ClientPlayNetworkAddon addon(ClientPacketListener listener) {
        return ClientNetworkingImpl.getAddon(listener);
    }

    private static void receive(ClientPlayNetworkAddon addon, CustomPacketPayload payload,
                                ClientPlayNetworking.PlayPayloadHandler<CustomPacketPayload> receiver) {
        try {
            var method = ClientPlayNetworkAddon.class.getDeclaredMethod("receive",
                    ClientPlayNetworking.PlayPayloadHandler.class, CustomPacketPayload.class);
            method.setAccessible(true);
            method.invoke(addon, receiver, payload);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException nativeFailure) throw nativeFailure;
            if (failure.getCause() instanceof Error nativeFailure) throw nativeFailure;
            throw new IllegalStateException("Actual Fabric receive failed", failure.getCause());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Actual Fabric receive unavailable", failure);
        }
    }

    static void routes(SelfTestRun run, SandboxSession owner, ClientPacketListener real, String phase) {
        var installed = owner.sandboxListener();
        run.check("native-resource-"+phase+"-owned-and-selected-pack",owner.ownsNativeRegistryPack()
                        && owner.server().getPackRepository().getSelectedIds().contains("file/oleland-real-registries"),
                "the real running server selected the generated source pack and the world still holds its lease");
        // The actual source listener is a valid native PLAY endpoint, but it can never authenticate
        // this session's secondary login. Null payload is deliberately unreadable if wrongly admitted.
        owner.loginArrived(real, null);
        run.check("native-link-"+phase+"-source-cannot-log-in-secondary",
                owner.isReady() && installed!=null && installed==owner.sandboxListener()
                        && installed.getConnection().getPacketListener()==installed && !owner.ownsLocal(real.getConnection()),
                "foreign native login rejected; exact installed secondary play link retained");
        run.check("native-tags-"+phase+"-server-registry-owned",
                io.github.kelemiao.oleland.sandbox.TagsApart.ownsEncoder(owner.server().registryAccess())
                        && !io.github.kelemiao.oleland.sandbox.TagsApart.ownsEncoder(net.minecraft.client.Minecraft.getInstance().level.registryAccess()),
                "actual private server codec has a source-specific tag scope; original world registry has none");
        run.check("native-tags-"+phase+"-cross-generation-codec",io.github.kelemiao.oleland.sandbox.TagCodecNativeProof.separate(),
                "real buffer same tag object: private missing=inline, known=by name, unowned=by name, missing again=inline");
        // On the actual source PLAY wire this is a vanilla ping; the same value on the
        // secondary wire is a refresh fence. Warm or already-ready only: never satisfy an in-flight fence.
        if ("warm".equals(phase) || owner.entryReady()) {
            var probe=new net.minecraft.network.protocol.common.ClientboundPingPacket(0x4F4C4E45);
            var localPing=new AtomicInteger();var sourcePing=new AtomicInteger();
            SandboxSession.dispatch(installed,probe,localPing::incrementAndGet);
            SandboxSession.dispatch(real,probe,sourcePing::incrementAndGet);
            run.check("native-packet-"+phase+"-same-ping-different-authority",localPing.get()==0 && sourcePing.get()==1,
                    "the same real Minecraft packet class/id, distinct installed native PLAY wire");
        }
        if ("active".equals(phase)) {
            run.check("native-packet-initial-secondary-tickets-used",owner.completedSecondaryFlights()>0,
                    "real secondary packets from capture/backlog passed their wire and PLAY-generation check: "+owner.completedSecondaryFlights());
            var mc=net.minecraft.client.Minecraft.getInstance();
            var previous=mc.gameMode;
            var replacement=new net.minecraft.client.multiplayer.MultiPlayerGameMode(mc,real);
            var localWhileReplaced=new AtomicInteger(); var realWhileReplaced=new AtomicInteger();
            var harmless=new net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket(
                    net.minecraft.network.chat.Component.literal("view-proof"));
            try {
                mc.gameMode=replacement; // two actual controllers; same native world, listener and player
                SandboxSession.dispatch(installed,harmless,localWhileReplaced::incrementAndGet);
                SandboxSession.dispatch(real,harmless,realWhileReplaced::incrementAndGet);
            } finally { mc.gameMode=previous; }
            run.check("native-view-replacement-does-not-receive-sandbox-display",localWhileReplaced.get()==0
                            && realWhileReplaced.get()==1 && owner.inCharge() && mc.gameMode==previous,
                    "same physical world: replacement native controller rejects sandbox render; current source handled as native");
        }
        var origin = addon(real);
        var local = addon(owner.sandboxListener());
        run.check("ingress-"+phase+"-native-addons",origin!=null && local!=null && origin!=local,
                "actual distinct installed source/local Fabric addons");
        var before = FabricNetworking.currentAddon().addon();
        var nativeCalls = new AtomicInteger();
        receive(local, PROBE,(payload,context)->{
            run.check("ingress-"+phase+"-local",payload==PROBE
                            && context.responseSender()==local && FabricNetworking.currentAddon().addon()==local
                            && SandboxSession.speakingForMods()==owner,
                    "native local addon, exact reply owner and untouched payload");
            nativeCalls.incrementAndGet();
            receive(origin,PROBE,(inner,innerContext)->{
                run.check("ingress-"+phase+"-nested-source",inner==PROBE
                                && innerContext.responseSender()==origin && FabricNetworking.currentAddon().addon()==origin
                                && SandboxSession.speakingForMods()==null,
                        "native source addon overrides intermediate local callback");
                nativeCalls.incrementAndGet();
            });
            run.check("ingress-"+phase+"-nested-unwind",FabricNetworking.currentAddon().addon()==local
                            && SandboxSession.speakingForMods()==owner,
                    "local native addon/authority restored after source callback");
        });
        run.check("ingress-"+phase+"-outside",nativeCalls.get()==2
                        && FabricNetworking.currentAddon().addon()==before && SandboxSession.speakingForMods()==null,
                "exact two native callbacks and no lingering ingress/reply scope");
    }

    static void warmMetadata(SelfTestRun run, SandboxSession owner) {
        var prior = Servux.telling();
        int version = Servux.version();
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        byte[] bytes;
        try {
            var tag = new CompoundTag();
            tag.putString("name","entity_data");
            tag.putInt("version",2);
            buf.writeVarInt(1);
            buf.writeNbt(tag);
            bytes = new byte[buf.readableBytes()];
            buf.readBytes(bytes);
        } finally {buf.release();}
        var answer = new Servux.Answered(bytes,new DiscardedPayload(Servux.CHANNEL));
        var calls = new AtomicInteger();
        receive(addon(owner.sandboxListener()),answer,(payload,context)->calls.incrementAndGet());
        run.check("ingress-warm-cannot-learn-real-servux",prior!=Servux.Telling.TELLS
                        && Servux.telling()==prior && Servux.version()==version && calls.get()==0,
                "valid local metadata discarded; real metadata unchanged "+prior+"/"+version);
    }

    static boolean sourceReply(ClientPacketListener real, net.minecraft.core.BlockPos block, CustomPacketPayload decoded) {
        var owner = SandboxSession.current();
        Object ticket = pendingTicket(owner,block);
        receive(addon(real), decoded, (payload,context)->{
            throw new AssertionError("A source Servux answer claimed by Oleland escaped to another receiver");
        });
        if (ticket == null) return false; // Native retry may also deliver a harmless duplicate.
        if (pendingTicket(owner,block)==ticket) throw new AssertionError("Actual source reply did not retire its exact request ticket");
        return true;
    }

    /** Client-thread request ticket, not the aggregate server-thread answer counter. */
    static Object pendingTicket(SandboxSession owner, net.minecraft.core.BlockPos block) {
        if (owner == null) return null;
        try {
            var held = SandboxSession.class.getDeclaredField("told");
            held.setAccessible(true);
            Object told = held.get(owner);
            if (told == null) return null;
            var sent = told.getClass().getDeclaredField("sentOfBlocks");
            sent.setAccessible(true);
            return ((java.util.Map<?,?>) sent.get(told)).get(block.asLong());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Actual pending Servux wire request unavailable",failure);
        }
    }

    static void wrongReply(SelfTestRun run, SandboxSession owner, net.minecraft.core.BlockPos block,
                           Servux.Answered actualFixtureAnswer) {
        var before = owner.blockEvidence(block);
        var ticket = pendingTicket(owner,block);
        var called = new AtomicInteger();
        receive(addon(owner.sandboxListener()),actualFixtureAnswer,(payload,context)->called.incrementAndGet());
        var after = owner.blockEvidence(block);
        run.check("ingress-local-cannot-satisfy-pending-source-servux",
                before==io.github.kelemiao.oleland.kernel.InputEvidence.Outcome.PENDING && before==after
                        && ticket!=null && pendingTicket(owner,block)==ticket && called.get()==0,
                "same native-decoded pending reply via actual local addon, "+before+"→"+after
                        +"; exact client-thread in-flight wire ticket unchanged");
    }

    static void retired(SelfTestRun run, ClientPlayNetworkAddon old, ClientPacketListener real) {
        var called = new AtomicInteger();
        receive(old, PROBE,(payload,context)->called.incrementAndGet());
        run.check("ingress-retired-addon-refused",called.get()==0
                        && FabricNetworking.currentAddon().addon()==addon(real)
                        && SandboxSession.speakingForMods()==null,
                "retired actual Fabric callback cannot reach mods or acquire replacement source");
    }
}