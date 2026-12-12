package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.network.Connection;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.PacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers which connection a listener belongs to, which is how packets find their owner. */
@Mixin(Connection.class)
public abstract class ConnectionMixin {
    @Inject(method = "setupInboundProtocol", at = @At("RETURN"))
    private void oleland$listener(ProtocolInfo<?> protocol, PacketListener listener, CallbackInfo ci) {
        SandboxSession.rememberListener((Connection) (Object) this, listener);
        if (SandboxSession.remote() != null) {
            SandboxSession.remote().listenerChanged((Connection) (Object) this, listener);
        }
    }
}
