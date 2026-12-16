package io.github.kelemiao.oleland.compat;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.export.LitematicExport;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;

/**
 * 离开沙盒时的窗口：导出改动 / 导出整个快照区域 / 放弃 / 继续编辑。
 */
public final class OlelandExitScreen extends Screen {
    private final Screen parent;
    private boolean working;

    public OlelandExitScreen(Screen parent) {
        super(Component.translatable("oleland.exit.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = this.width / 2 - 100;
        int y = this.height / 2 - 40;
        this.addRenderableWidget(Button.builder(Component.translatable("oleland.exit.export_changes"),
                button -> this.exportAndLeave(false)).bounds(x, y, 200, 20).build());
        this.addRenderableWidget(Button.builder(Component.translatable("oleland.exit.export_whole"),
                button -> this.exportAndLeave(true)).bounds(x, y + 24, 200, 20).build());
        this.addRenderableWidget(Button.builder(Component.translatable("oleland.exit.discard"),
                button -> SandboxManager.requestReturn()).bounds(x, y + 48, 200, 20).build());
        this.addRenderableWidget(Button.builder(Component.translatable("oleland.exit.keep_editing"),
                button -> this.onClose()).bounds(x, y + 72, 200, 20).build());
    }

    private void exportAndLeave(boolean whole) {
        if (this.working) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        SandboxSession session = SandboxSession.current();
        SandboxServer server = session == null ? null : session.server();
        if (server == null) {
            this.onClose();
            return;
        }
        this.working = true;
        BlockPos centre = mc.player == null ? BlockPos.ZERO : mc.player.blockPosition();
        this.minecraft.setScreen(null);
        server.execute(() -> {
            Path file = null;
            String error = null;
            try {
                file = LitematicExport.write(session, whole, centre);
            } catch (Throwable failure) {
                OlelandClient.LOGGER.error("Oleland: the sandbox could not be exported", failure);
                error = failure.toString();
            }
            Path written = file;
            String failed = error;
            mc.execute(() -> {
                if (written != null) {
                    announce(Component.translatable("oleland.message.exported", written.toAbsolutePath().toString()));
                    SandboxManager.requestReturn();
                } else if (failed != null) {
                    announce(Component.translatable("oleland.message.export_failed", failed));
                    SandboxManager.requestReturn();
                } else {
                    announce(Component.translatable("oleland.message.export_nothing"));
                }
            });
        });
    }

    private static void announce(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui != null && mc.gui.getChat() != null) {
            mc.gui.getChat().addMessage(message);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 62, 0xFFFFFFFF);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    /** 单人世界里打开这个窗口也不暂停：暂停会连带把沙盒的服务端一起冻住，导出就等不到结果了。 */
    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
