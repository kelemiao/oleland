package io.github.kelemiao.oleland.compat;

import io.github.kelemiao.oleland.OlelandConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Oleland 设置界面：动画（关闭 / 时停 / GTA / 天堂制造）、四项真实服务器同步开关与攻击其他玩家开关。 */
public final class OlelandConfigScreen extends Screen {
    private final Screen parent;

    public OlelandConfigScreen(Screen parent) {
        super(Component.translatable("oleland.config.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = this.width / 2 - 100;
        int y = this.height / 2 - 106;
        this.addRenderableWidget(CycleButton.builder(OlelandConfigScreen::animationLabel, OlelandConfig.animation())
                .withValues(OlelandConfig.Animation.values())
                .create(x, y, 200, 20, Component.translatable("oleland.config.animation"),
                        (button, value) -> OlelandConfig.setAnimation(value)));
        this.addRenderableWidget(CycleButton.builder(OlelandConfigScreen::contentSourceLabel, OlelandConfig.contentSource())
                .withValues(OlelandConfig.ContentSource.values())
                .create(x, y + 20, 200, 20, Component.translatable("oleland.config.content_source"),
                        (button, value) -> OlelandConfig.setContentSource(value)));
        this.addRenderableWidget(toggle(x, y + 40, "oleland.config.chat_sync",
                OlelandConfig.chatSync(), OlelandConfig::setChatSync));
        this.addRenderableWidget(toggle(x, y + 60, "oleland.config.sync_other_players",
                OlelandConfig.syncOtherPlayers(), OlelandConfig::setSyncOtherPlayers));
        this.addRenderableWidget(toggle(x, y + 80, "oleland.config.sync_real_world_changes",
                OlelandConfig.syncRealWorldChanges(), OlelandConfig::setSyncRealWorldChanges));
        this.addRenderableWidget(toggle(x, y + 100, "oleland.config.sync_server_commands",
                OlelandConfig.syncServerCommands(), OlelandConfig::setSyncServerCommands));
        this.addRenderableWidget(toggle(x, y + 120, "oleland.config.attack_players",
                OlelandConfig.attackPlayers(), OlelandConfig::setAttackPlayers));
        this.addRenderableWidget(toggle(x, y + 140, "oleland.config.sandbox_hud",
                OlelandConfig.sandboxHud(), OlelandConfig::setSandboxHud));
        this.addRenderableWidget(toggle(x, y + 160, "oleland.config.leave_when_hurt",
                OlelandConfig.leaveWhenHurt(), OlelandConfig::setLeaveWhenHurt));
        this.addRenderableWidget(toggle(x, y + 180, "oleland.config.force_load_sandbox",
                OlelandConfig.forceLoadSandbox(), OlelandConfig::setForceLoadSandbox));
        this.addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> this.onClose())
                .bounds(x, y + 204, 200, 20)
                .build());
    }

    private CycleButton<Boolean> toggle(int x, int y, String labelKey, boolean initial,
                                        java.util.function.Consumer<Boolean> setter) {
        return CycleButton.builder(OlelandConfigScreen::onOffLabel, initial)
                .withValues(Boolean.FALSE, Boolean.TRUE)
                .create(x, y, 200, 20, Component.translatable(labelKey), (button, value) -> setter.accept(value));
    }

    private static Component animationLabel(OlelandConfig.Animation animation) {
        return Component.translatable(switch (animation) {
            case OFF -> "oleland.config.animation.off";
            case SURGE -> "oleland.config.animation.surge";
            case TIMESTOP -> "oleland.config.animation.timestop";
            case GTA -> "oleland.config.animation.gta";
            case HEAVEN -> "oleland.config.animation.heaven";
        });
    }

    private static Component contentSourceLabel(OlelandConfig.ContentSource source) {
        return Component.translatable(switch (source) {
            case WORLD -> "oleland.config.content_source.world";
            case LITEMATICA -> "oleland.config.content_source.litematica";
        });
    }

    static Component onOffLabel(boolean enabled) {
        return Component.translatable(enabled ? "oleland.config.on" : "oleland.config.off");
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 120, 0xFFFFFFFF);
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
