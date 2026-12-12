package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.TracyFrameCapture;
import com.mojang.blaze3d.platform.Window;
import io.github.kelemiao.oleland.sandbox.FrameHold;
import io.github.kelemiao.oleland.sandbox.LevelHandover;
import io.github.kelemiao.oleland.sandbox.RemoteSession;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While the sandbox is shown, the client's world, player and screen are the sandbox's. What the real
 * server asks for is kept by the real session instead, and shown when the player returns to it.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    /** Closing the window must not wait for anything, so the sandbox is stopped without showing a screen. */
    @Inject(method = "destroy", at = @At("HEAD"))
    private void oleland$closing(CallbackInfo ci) {
        SandboxSession.shutdown();
    }

    /**
     * The one place where a frame the client has drawn is handed to the screen. While a picture is kept,
     * it stays as it is, see {@link FrameHold}.
     */
    @WrapWithCondition(method = "runTick", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
    private boolean oleland$keepPicture(Window window, TracyFrameCapture capture) {
        return !FrameHold.withhold();
    }

    /**
     * Vanilla's key handling takes a player for granted. Between the real world leaving and the sandbox
     * arriving there is none, and nothing for it to handle.
     */
    @Inject(method = "handleKeybinds", at = @At("HEAD"), cancellable = true)
    private void oleland$noPlayerYet(CallbackInfo ci) {
        if (((Minecraft) (Object) this).player == null && SandboxSession.current() != null) {
            ci.cancel();
        }
    }

    /**
     * The title of the window says how the game is connected, and the sandbox's server counts as a
     * singleplayer one. While a sandbox is on its way or on the screen the title is to go on saying what
     * the real session is: the window shows its title at once, whether or not a new frame is handed to it.
     * So the title asks the real session for its connection, and sees no local server.
     */
    @WrapOperation(method = "createTitle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;getConnection()Lnet/minecraft/client/multiplayer/ClientPacketListener;"))
    private ClientPacketListener oleland$titleOfTheRealSession(Minecraft mc, Operation<ClientPacketListener> original) {
        RemoteSession remote = SandboxSession.remote();
        ClientPacketListener real = remote == null ? null : remote.playListener();
        return real != null ? real : original.call(mc);
    }

    @WrapOperation(method = "createTitle", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/Minecraft;singleplayerServer:Lnet/minecraft/client/server/IntegratedServer;"))
    private IntegratedServer oleland$titleSeesNoLocalServer(Minecraft mc, Operation<IntegratedServer> original) {
        return SandboxSession.current() != null ? null : original.call(mc);
    }

    /**
     * Vanilla stops the music when another world comes on the screen. The sandbox is the same world to
     * the ear as long as it is handed over, so the sounds go on.
     */
    @WrapWithCondition(method = "updateLevelInEngines(Lnet/minecraft/client/multiplayer/ClientLevel;Z)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/sounds/SoundManager;stop()V"))
    private boolean oleland$soundsGoOn(SoundManager sounds) {
        return !LevelHandover.underWay();
    }

    @Inject(method = "setLevel", at = @At("HEAD"), cancellable = true)
    private void oleland$backgroundLevel(ClientLevel level, CallbackInfo ci) {
        if (!SandboxSession.inRemoteScope()) {
            return;
        }
        ((Minecraft) (Object) this).level = level;
        SandboxSession.remote().setLevel(level);
        ci.cancel();
    }

    /** The real server starts a new configuration, for example after {@code /reload}. */
    @Inject(method = "clearClientLevel", at = @At("HEAD"), cancellable = true)
    private void oleland$configuration(Screen screen, CallbackInfo ci) {
        if (!SandboxSession.inRemoteScope()) {
            return;
        }
        Minecraft mc = (Minecraft) (Object) this;
        ClientPacketListener play = mc.getConnection();
        if (play != null) {
            play.clearLevel();
        }
        mc.player = null;
        mc.level = null;
        mc.gameMode = null;
        SandboxSession.remote().clearLevel();
        SandboxSession.notifyLocal(Component.translatable("oleland.message.remote_reconfiguring"));
        ci.cancel();
    }

    @Inject(method = "setCameraEntity", at = @At("HEAD"), cancellable = true)
    private void oleland$camera(Entity camera, CallbackInfo ci) {
        if (SandboxSession.inRemoteScope()) {
            SandboxSession.remote().setCamera(camera);
            ci.cancel();
        }
    }

    @Inject(method = {"setScreenAndShow", "setScreen"}, at = @At("HEAD"), cancellable = true)
    private void oleland$screen(Screen screen, CallbackInfo ci) {
        if (SandboxSession.inRemoteScope()) {
            SandboxSession.queueRemoteScreen(screen);
            ci.cancel();
        }
    }

    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"), cancellable = true)
    private void oleland$disconnect(Screen screen, boolean keepPacks, boolean stopSound, CallbackInfo ci) {
        if (SandboxSession.inRemoteScope()) {
            ci.cancel();
            return;
        }
        SandboxSession session = SandboxSession.current();
        if (session != null && !session.isReturning()) {
            if (!((Minecraft) (Object) this).isRunning()) {
                SandboxSession.shutdown();
                return;
            }
            // This is how vanilla reacts to the sandbox dropping its player, and what the pause menu's
            // disconnect button asks for. Either would also drop the real server, so the player is only
            // taken back to the real world.
            session.sandboxDisconnected(null);
            ci.cancel();
        }
    }
}
