package io.github.kelemiao.oleland.sandbox;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import io.github.kelemiao.oleland.OlelandConfig;

/** 沙盒里屏幕上的「沙盒中」标识。 */
public final class SandboxHud {
    private SandboxHud() {
    }

    public static void render(GuiGraphics graphics) {
        if (!OlelandConfig.sandboxHud()) {
            return;
        }
        if (SandboxManager.state() != SandboxManager.State.ACTIVE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        Font font = mc.font;
        if (font == null) {
            return;
        }
        Component label = Component.translatable("oleland.hud.in_sandbox");
        int w = font.width(label);
        int x = 6;
        int y = 6;
        graphics.fill(x - 3, y - 3, x + w + 3, y + font.lineHeight + 3, 0x88000000);
        graphics.drawString(font, label, x, y, 0xFF7FD8FF);
        int w2 = graphics.guiWidth();
        Component version = Component.literal("Oleland " + io.github.kelemiao.oleland.OlelandClient.VERSION);
        graphics.drawString(font, version, w2 - font.width(version) - 6, 6, 0xAAFFFFFF);
    }
}
