package io.github.kelemiao.oleland.compat;

import io.github.kelemiao.oleland.OlelandConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Oleland 在模组菜单里的设置界面：动画（关闭 / 时停动画 / GTA 动画 / 天堂制造）与沙盒里的聊天同步。 */
public final class OlelandConfigScreen extends Screen {
    private final Screen parent;

    public OlelandConfigScreen(Screen parent) {
        super(Component.translatable("oleland.config.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        this.addRenderableWidget(CycleButton.builder(OlelandConfigScreen::label, OlelandConfig.animation())
                .withValues(OlelandConfig.Animation.values())
                .create(this.width / 2 - 100, this.height / 2 - 24, 200, 20,
                        Component.translatable("oleland.config.animation"),
                        (button, value) -> OlelandConfig.setAnimation(value)));
        this.addRenderableWidget(CycleButton.builder(OlelandConfigScreen::syncLabel, OlelandConfig.chatSync())
                .withValues(Boolean.FALSE, Boolean.TRUE)
                .create(this.width / 2 - 100, this.height / 2, 200, 20,
                        Component.translatable("oleland.config.chat_sync"),
                        (button, value) -> OlelandConfig.setChatSync(value)));
        this.addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> this.onClose())
                .bounds(this.width / 2 - 100, this.height / 2 + 28, 200, 20)
                .build());
    }

    private static Component label(OlelandConfig.Animation animation) {
        return Component.translatable(switch (animation) {
            case OFF -> "oleland.config.animation.off";
            case TIMESTOP -> "oleland.config.animation.timestop";
            case GTA -> "oleland.config.animation.gta";
            case HEAVEN -> "oleland.config.animation.heaven";
        });
    }

    private static Component syncLabel(boolean on) {
        return Component.translatable(on ? "options.on" : "options.off");
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 44, 0xFFFFFFFF);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    /** 设置窗口在单人世界打开时也不暂停游戏（也不冻住沙盒的服务端）。 */
    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
