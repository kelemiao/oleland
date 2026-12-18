package io.github.kelemiao.oleland.compat;

import io.github.kelemiao.oleland.OlelandConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 沙盒期间真实世界的本体挨打、被击退或被打死时弹出的显著警告。
 *
 * <p>沙盒里屏幕上是沙盒的世界，本体在真实世界的遭遇看不见，所以单独弹出来。可以立刻离开沙盒
 * （走那个熟悉的离开窗口），也可以把「以后受伤时自动离开沙盒」打开。这个窗口不暂停游戏，也不
 * 冻住沙盒的服务端。</p>
 */
public final class OlelandHurtScreen extends Screen {
    private final Screen parent;
    private final Component reason;

    public OlelandHurtScreen(Screen parent, Component reason) {
        super(Component.translatable("oleland.hurt.title"));
        this.parent = parent;
        this.reason = reason;
    }

    @Override
    protected void init() {
        int x = this.width / 2 - 100;
        int y = this.height / 2 - 30;
        this.addRenderableWidget(Button.builder(Component.translatable("oleland.hurt.leave"),
                button -> this.minecraft.setScreen(new OlelandExitScreen(null))).bounds(x, y, 200, 20).build());
        this.addRenderableWidget(Button.builder(Component.translatable("oleland.hurt.stay"),
                button -> this.onClose()).bounds(x, y + 24, 200, 20).build());
        this.addRenderableWidget(CycleButton.builder(OlelandConfigScreen::onOffLabel, OlelandConfig.leaveWhenHurt())
                .withValues(Boolean.FALSE, Boolean.TRUE)
                .create(x, y + 48, 200, 20, Component.translatable("oleland.hurt.auto"),
                        (button, value) -> OlelandConfig.setLeaveWhenHurt(value)));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 78, 0xFFFF5555);
        graphics.drawCenteredString(this.font, this.reason, this.width / 2, this.height / 2 - 58, 0xFFFFFFFF);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    /** 警告窗在单人世界里打开也不暂停：暂停会连带把沙盒的服务端一起冻住。 */
    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
