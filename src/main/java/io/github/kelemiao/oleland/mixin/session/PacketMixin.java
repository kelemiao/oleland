package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every packet is handled through here. Handling a packet of the real server runs with the real session
 * in the foreground, so that vanilla writes what it receives into the real world and not the sandbox.
 */
@Mixin(targets = "net.minecraft.network.PacketProcessor$ListenerAndPacket")
public abstract class PacketMixin {
    @WrapOperation(method = "handle", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"))
    private void oleland$handleAsOwner(Packet<?> packet, PacketListener listener, Operation<Void> original) {
        SandboxSession.runFor(listener, () -> original.call(packet, listener));
    }
}
