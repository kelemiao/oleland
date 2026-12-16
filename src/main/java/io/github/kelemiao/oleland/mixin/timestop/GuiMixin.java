package io.github.kelemiao.oleland.mixin.timestop;

import io.github.kelemiao.oleland.gta.GtaAnimation;
import io.github.kelemiao.oleland.sandbox.SandboxHud;
import io.github.kelemiao.oleland.timestop.TimeStopEffect;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 时停的屏幕叠加：标题、副标题、上下黑边。 */
@Mixin(Gui.class)
public abstract class GuiMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void oleland$renderTimeStopOverlay(GuiGraphics guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        TimeStopEffect.renderOverlay(guiGraphics);
        GtaAnimation.renderOverlay(guiGraphics);
        SandboxHud.render(guiGraphics);
    }
}
