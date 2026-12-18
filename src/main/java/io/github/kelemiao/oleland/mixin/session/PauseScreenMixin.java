package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.compat.OlelandExitScreen;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 沙盒中按 Esc 弹出的暂停菜单底部多一个「离开沙盒…」按钮，与快捷键是同一个窗口
 * （导出改动 / 导出整个快照区域 / 放弃 / 继续编辑），README 的 M7。
 */
@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin extends Screen {
    protected PauseScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void oleland$leaveTheSandboxButton(CallbackInfo ci) {
        if (!((PauseScreen) (Object) this).showsPauseMenu()) {
            return;
        }
        if (SandboxManager.state() != SandboxManager.State.ACTIVE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        this.addRenderableWidget(Button.builder(Component.translatable("oleland.pause.leave"),
                        button -> mc.setScreen(new OlelandExitScreen(mc.screen)))
                .bounds(this.width / 2 - 100, this.height - 30, 200, 20).build());
    }
}
