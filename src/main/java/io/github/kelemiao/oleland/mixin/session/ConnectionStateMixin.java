package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;

/** Notices when the connection to the sandbox closes on its own. */
@Mixin(Connection.class)
public abstract class ConnectionStateMixin {
    @WrapMethod(method = "handleDisconnection")
    private void oleland$closed(Operation<Void> original) {
        SandboxSession.localConnectionFailed((Connection) (Object) this);
        original.call();
    }
}
