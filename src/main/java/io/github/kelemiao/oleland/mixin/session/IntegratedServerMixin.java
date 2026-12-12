package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every tick, vanilla makes an integrated server take the client's render distance and simulation
 * distance. The sandbox's server says what the real server said instead: the client is to go on seeing
 * as far as it did, and the renderer is not to find its view changed under it.
 */
@Mixin(IntegratedServer.class)
public abstract class IntegratedServerMixin {
    @WrapOperation(method = "tickServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/OptionInstance;get()Ljava/lang/Object;"))
    private Object oleland$theRealServersDistances(OptionInstance<?> option, Operation<Object> original) {
        if ((Object) this instanceof SandboxServer sandbox) {
            Options options = Minecraft.getInstance().options;
            if (option == options.renderDistance()) {
                return sandbox.viewDistance();
            }
            if (option == options.simulationDistance()) {
                return sandbox.simulationDistance();
            }
        }
        return original.call(option);
    }
}
