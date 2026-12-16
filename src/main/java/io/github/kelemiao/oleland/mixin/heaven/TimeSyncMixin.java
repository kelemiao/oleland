package io.github.kelemiao.oleland.mixin.heaven;

import io.github.kelemiao.oleland.heaven.HeavenAnimation;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 「天堂制造」把天空拨快的窗口里，服务器的对时会把它拨回去：每包对时之后再补上已经拨过的那段。 */
@Mixin(ClientPacketListener.class)
public abstract class TimeSyncMixin {
    @Inject(method = "handleSetTime", at = @At("TAIL"))
    private void oleland$keepTheSkySpinning(ClientboundSetTimePacket packet, CallbackInfo ci) {
        HeavenAnimation.afterServerTime();
    }
}
