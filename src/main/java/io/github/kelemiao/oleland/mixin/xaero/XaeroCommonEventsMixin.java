package io.github.kelemiao.oleland.mixin.xaero;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps xaerolib from being told about the server of a sandbox.
 * <p>
 * {@code xaero.lib.common.event.CommonEvents.serverStarting} hands the starting server to every config
 * channel's {@code ServerConfigManager.setServer}, which throws {@code "Multiple servers running at
 * once is not supported!"} when the one it holds is still running. In a singleplayer world the server it
 * holds is the integrated server of that world, which is running all along; a sandbox's server is a
 * second one beside it (run 390: the sandbox server died on its start, {@code DidNotStart}, four times).
 * The sandbox's server is not one xaerolib has anything to do with: its players are the one player in a
 * throwaway copy, its config channels are not used. So it is not told of it, and the server it holds
 * stays the real world's one. A server of a dedicated or singleplayer world is passed on as before.
 */
@Pseudo
@Mixin(targets = "xaero.lib.common.event.CommonEventsFabric")
public abstract class XaeroCommonEventsMixin {
    @Inject(method = "serverStarting", at = @At("HEAD"), cancellable = true)
    private void oleland$notOurServer(MinecraftServer server, CallbackInfo ci) {
        if (server instanceof SandboxServer) {
            ci.cancel();
        }
    }
}
