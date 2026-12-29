package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientAdvancements;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.client.multiplayer.CommonListenerCookie;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The listener of the sandbox's connection. Vanilla has a play listener make a world, a player and a
 * game mode from the server's first packet and put them in place of whatever is there; that is the one
 * thing the sandbox must not do, for its whole point is that the world on the screen stays. So the
 * login packet is kept from this listener, which is bound to the world that is already there,
 * see {@code SandboxSession.rememberListener}. It makes no difference whether the sandbox is the one
 * asked for or the one made ready in the background: neither may make a world.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method="handleUpdateTags")
    private void oleland$ownTagPublication(net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket packet,
                                           Operation<Void> nativeApply) {
        io.github.kelemiao.oleland.sandbox.NativeWorldHandle.applyTags((ClientPacketListener)(Object)this,
                ()->nativeApply.call(packet));
    }

    @Inject(method = "getAdvancements", at = @At("HEAD"), cancellable = true)
    private void oleland$advancementView(CallbackInfoReturnable<ClientAdvancements> cir) {
        SandboxSession session = SandboxSession.current();
        if (session != null) {
            ClientAdvancements view = session.advancementView((ClientPacketListener) (Object) this);
            if (view != null) cir.setReturnValue(view);
        }
    }

    @Inject(method = "handleLogin", at = @At("HEAD"), cancellable = true)
    private void oleland$keepTheWorld(ClientboundLoginPacket packet, CallbackInfo ci) {
        SandboxSession session = SandboxSession.owning(((SandboxSession.ConnectionOwner) this).oleland$connection());
        if (session == null) {
            return;
        }
        // This runs where the packet arrives, which may be a network thread; vanilla's own first line
        // would have moved it to the client's from there.
        PacketUtils.ensureRunningOnSameThread(packet, (ClientPacketListener) (Object) this, Minecraft.getInstance().packetProcessor());
        session.loginArrived((ClientPacketListener)(Object)this, packet);
        ci.cancel();
    }

    /**
     * The members of a bundle are handed to the listener from here, and not by the packet processor.
     * They get the sandbox's say on what becomes of them as every other packet does.
     */
    @WrapOperation(method = "handleBundlePacket", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"))
    private void oleland$routeTheMembers(Packet<?> packet, PacketListener listener, Operation<Void> original) {
        SandboxSession.dispatch(listener, packet, () -> original.call(packet, listener));
    }

    /**
     * A new play listener puts the chat back as it was when its connection began. For the sandbox's
     * listener that would wipe what arrived since; the chat goes on as it is.
     */
    @WrapOperation(method = "<init>(Lnet/minecraft/client/Minecraft;Lnet/minecraft/network/Connection;Lnet/minecraft/client/multiplayer/CommonListenerCookie;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;restoreState(Lnet/minecraft/client/gui/components/ChatComponent$State;)V"))
    private void oleland$chatGoesOn(ChatComponent chat, ChatComponent.State state, Operation<Void> original,
                                    Minecraft minecraft, Connection connection, CommonListenerCookie cookie) {
        SandboxSession session = SandboxSession.owning(connection);
        if (session == null) {
            original.call(chat, state);
        }
    }

    /** What the player says in the sandbox is said to the sandbox, unsigned; the real server's signatures are not spent on it. */
    @Inject(method = "sendChat(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
    private void oleland$chatToTheSandbox(String message, CallbackInfo ci) {
        if (SandboxSession.chatToTheSandbox((ClientPacketListener) (Object) this, message)) {
            ci.cancel();
        }
    }

    /** The same for commands, which vanilla signs where they take words to sign. */
    @Inject(method = "sendCommand(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
    private void oleland$commandToTheSandbox(String command, CallbackInfo ci) {
        // Reserved local Oleland actions must never become network commands simply
        // because this Mixin's HEAD callback ran before Fabric's own interceptor.
        if (io.github.kelemiao.oleland.OlelandClient.executeLocalCommand((ClientPacketListener)(Object)this,command)){
            ci.cancel();return;
        }
        if (SandboxSession.commandToTheSandbox((ClientPacketListener) (Object) this, command)) {
            ci.cancel();
        }
    }
}
