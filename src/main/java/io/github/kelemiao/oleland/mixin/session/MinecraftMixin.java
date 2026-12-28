package io.github.kelemiao.oleland.mixin.session;

import com.mojang.blaze3d.TracyFrameCapture;
import com.mojang.blaze3d.platform.Window;
import com.llamalad7.mixinextras.injector.WrapWithCondition;
import io.github.kelemiao.oleland.sandbox.FrameClock;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.CrashReport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Entering and leaving the sandbox are nothing the game shows a screen for, and nothing it is
 * disconnected by: the world on the screen is the real one throughout.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    /** Closing the window must not wait for anything, so the sandbox is stopped without showing anything. */
    @Inject(method = "destroy", at = @At("HEAD"))
    private void oleland$closing(CallbackInfo ci) {
        SandboxSession.shutdown();
    }

    /**
     * A crash ends the game without going through {@link Minecraft#destroy()}. The sandboxes are stopped
     * and their worlds removed here, before the crash report is written and the game exits.
     */
    @Inject(method = "crash", at = @At("HEAD"))
    private static void oleland$crashing(Minecraft minecraft, java.io.File gameDirectory, CrashReport report, CallbackInfo ci) {
        SandboxSession.shutdown();
    }

    /** Each frame that is handed to the screen is one tick of the clock that measures pauses, see {@link FrameClock}. */
    @WrapWithCondition(method = "runTick", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
    private boolean oleland$frame(Window window, TracyFrameCapture capture) {
        SandboxSession.frame();
        FrameClock.presented();
        return true;
    }

    /**
     * While the sandbox's connection logs in, what it has to say is vanilla's to handle; a screen it
     * wants to show, a code of conduct or a dialog, would come up over the real world. It is left out.
     */
    @Inject(method = {"setScreenAndShow", "setScreen"}, at = @At("HEAD"), cancellable = true)
    private void oleland$noScreenFromTheSandbox(Screen screen, CallbackInfo ci) {
        if (SandboxSession.keepScreensOff()) {
            ci.cancel();
        }
    }

    /** The integrated-world exit helper first disconnects ClientLevel, then calls disconnect().
     * Retire a parked host while the source server and its mod lifecycle are still intact. */
    @Inject(method = "disconnectFromWorld", at = @At("HEAD"))
    private void oleland$beforeLevelDisconnect(Component reason, CallbackInfo ci) {
        SandboxSession session = SandboxSession.current();
        if (((Minecraft) (Object) this).hasSingleplayerServer() && (session == null || session.isReturning()))
            SandboxSession.beforeRealWorldDisconnect();
    }

    /**
     * The pause menu's disconnect button, and what vanilla does when a play connection drops, both end
     * here. Either would also drop the real server, so while the sandbox is open the player is only
     * taken back to the real world.
     */
    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"), cancellable = true)
    private void oleland$disconnect(Screen screen, boolean keepPacks, boolean stopSound, CallbackInfo ci) {
        SandboxSession session = SandboxSession.current();
        if (session != null && !session.isReturning()) {
            Minecraft mc = (Minecraft) (Object) this;
            if (!mc.isRunning()) {
                SandboxSession.shutdown();
                ci.cancel();
                return;
            }
            if (session.inCharge()) {
                session.sandboxDisconnected(null);
                ci.cancel();
                return;
            }
            // The real server is going away before the sandbox took over: nothing of the sandbox reached
            // the screen, and there is no real world to go back to. It is given up, and vanilla's
            // disconnect goes on to clear the world and show why (run 1243).
            SandboxManager.abandonTheEntry();
        }
        // Vanilla is actually about to unload its world. Retire any pending warmup
        // before it can finish login against the world being disconnected.
        SandboxSession.beforeRealWorldDisconnect();
    }
}
