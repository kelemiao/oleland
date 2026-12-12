package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.authlib.GameProfile;
import io.github.kelemiao.oleland.sandbox.RemoteSession;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.chat.ChatListener;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * The real server goes on talking while it is in the background: chat, titles, the action bar, the tab
 * list and boss bars. None of that belongs on the screen of the sandbox, so it is left out. It is not
 * shown later either: the player left the real world, and what was said there reads like history.
 *
 * <p>Derived from Simulatica's {@code WorkshopPlayListenerMixin} (MIT, Copyright (c) 2026 Ryan100C).
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientChatMixin {
    @WrapOperation(method = "handlePlayerChat", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/chat/ChatListener;handlePlayerChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lcom/mojang/authlib/GameProfile;Lnet/minecraft/network/chat/ChatType$Bound;)V"))
    private void oleland$playerChat(ChatListener chat, PlayerChatMessage message, GameProfile sender, ChatType.Bound type, Operation<Void> original) {
        if (SandboxSession.inWorldScope()) {
            dealWithHidden(message.signature());
        } else {
            original.call(chat, message, sender, type);
        }
    }

    @WrapOperation(method = "handlePlayerChat", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/chat/ChatListener;handleChatMessageError(Ljava/util/UUID;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/network/chat/ChatType$Bound;)V"))
    private void oleland$invalidPlayerChat(ChatListener chat, UUID sender, MessageSignature signature, ChatType.Bound type, Operation<Void> original) {
        if (SandboxSession.inWorldScope()) {
            dealWithHidden(signature);
        } else {
            original.call(chat, sender, signature, type);
        }
    }

    /** A message that is not shown counts as dealt with, so that it is not picked up later. */
    private void dealWithHidden(MessageSignature signature) {
        if (signature != null) {
            ((ClientPacketListener) (Object) this).markMessageAsProcessed(signature, false);
        }
    }

    /** The chat of the sandbox is not what the real server's queue holds back, so it is not flushed. */
    @WrapOperation(method = "handleConfigurationStart", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/chat/ChatListener;flushQueue()V"))
    private void oleland$noFlush(ChatListener chat, Operation<Void> original) {
        if (!SandboxSession.inWorldScope()) {
            original.call(chat);
        }
    }

    /** A message that was never shown cannot be deleted from the sandbox's chat. */
    @WrapOperation(method = "handleDeleteChat", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;deleteMessage(Lnet/minecraft/network/chat/MessageSignature;)V"))
    private void oleland$nothingToDelete(ChatComponent chat, MessageSignature signature, Operation<Void> original) {
        if (!SandboxSession.inWorldScope()) {
            original.call(chat, signature);
        }
    }

    /** What a game event has to say is shown the way chat is; the rest of the event is handled. */
    @WrapOperation(method = "handleGameEvent", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;displayClientMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private void oleland$noEventMessage(Player player, Component message, boolean overlay, Operation<Void> original) {
        if (!SandboxSession.inWorldScope()) {
            original.call(player, message, overlay);
        }
    }

    /** The chat screen is the sandbox's while a world of the real server loads, so it is not kept for it. */
    @WrapOperation(method = "startWaitingForNewLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;preserveCurrentChatScreen()V"))
    private void oleland$noScreenKept(ChatComponent chat, Operation<Void> original) {
        if (!SandboxSession.inWorldScope()) {
            original.call(chat);
        }
    }

    /**
     * When the real server has reloaded, the listener of its new world puts the chat of before back on
     * screen. On screen is the sandbox's chat, which stays.
     */
    @WrapOperation(method = "<init>(Lnet/minecraft/client/Minecraft;Lnet/minecraft/network/Connection;Lnet/minecraft/client/multiplayer/CommonListenerCookie;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;restoreState(Lnet/minecraft/client/gui/components/ChatComponent$State;)V"))
    private void oleland$chatStays(ChatComponent chat, ChatComponent.State state, Operation<Void> original) {
        if (!SandboxSession.inWorldScope()) {
            original.call(chat, state);
        }
    }

    @Inject(method = {"handleSystemChat", "handleDisguisedChat", "handleTitlesClear", "setActionBarText",
            "setTitleText", "setSubtitleText", "setTitlesAnimation", "handleTabListCustomisation", "handleBossUpdate"},
            at = @At("HEAD"), cancellable = true)
    private void oleland$keepOffTheScreen(CallbackInfo ci) {
        if (SandboxSession.inWorldScope()) {
            ci.cancel();
        }
    }

    @Inject(method = "handleRespawn", at = @At("RETURN"))
    private void oleland$respawned(CallbackInfo ci) {
        RemoteSession remote = SandboxSession.remote();
        if (remote != null && SandboxSession.inWorldScope()) {
            // The real player has a new body. A death screen on the way would only be in the way.
            remote.recordScreen(null);
            SandboxSession.notifyLocal(Component.translatable("oleland.message.remote_respawned"));
        }
    }
}
