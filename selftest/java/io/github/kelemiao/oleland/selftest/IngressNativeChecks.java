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