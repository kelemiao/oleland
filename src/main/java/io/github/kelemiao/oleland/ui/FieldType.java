package io.github.kelemiao.oleland.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import icyllis.modernui.graphics.text.*;
import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Private Modern UI layout and density-aware glyph pages, following the Oleda adapter.
 * Only immutable font preparation runs on a worker. No vanilla font hooks or network access.
 */
public final class FieldType {
    private static final int EM = 48, SIDE = 2048, MAX_PAGES = 3;
    private static final List<Page> pages = new ArrayList<>();
    private static final Map<Key, Glyph> glyphs = new HashMap<>();
    private static final Map<String, ShapedText> runs = new LinkedHashMap<>(256, .75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, ShapedText> e) { return size() > 600; }
    };
    private static CompletableFuture<FontPaint> ready;
    private static FontPaint paint;
    private static boolean failed, full;
    private FieldType() {}

    public static void prepare() {
        ready = CompletableFuture.supplyAsync(() -> {
            FontPaint p = new FontPaint();
            p.setFont(new FontCollection(face("inter-frozen-medium"), face("source-han-sans-cn-medium"),
                    FontFamily.SANS_SERIF));
            p.setFontSize(EM);
            p.setLocale(Locale.SIMPLIFIED_CHINESE);
            p.setAntiAlias(true);
            p.setLinearMetrics(true);
            shape("Oleland 沙盒工具 红石调试设置同步离开 0123456789", p);
            return p;
        });
    }

    private static FontFamily face(String name) {
        try (var stream = FieldType.class.getResourceAsStream("/assets/oleland/type/" + name + ".otf")) {
            if (stream == null) throw new IOException(name);
            return FontFamily.createFamily(stream, false);
        } catch (Exception e) {
            throw new IllegalStateException(name, e);
        }
    }

    // Swap renderers and recycle pages only between frames, never midway through a label.
    public static void tick() {
        if (ready != null && ready.isDone()) {
            try {
                paint = ready.join();
                OlelandClient.LOGGER.info("Field Cut: Modern UI Core ready (Inter + Source Han Sans CN)");
            } catch (RuntimeException | LinkageError e) {
                fallback(e);
            }
            ready = null;
        }
        if (full) release();
    }

    private static void fallback(Throwable problem) {
        if (!failed) OlelandClient.LOGGER.warn("Field Cut: using the Minecraft font", problem);
        failed = true;
    }

    public static void release() {
        for (Page page : pages) Minecraft.getInstance().getTextureManager().release(page.id);
        pages.clear();
        glyphs.clear();
        runs.clear();
        full = false;
    }

    private static ShapedText shape(String text, FontPaint p) {
        char[] ch = text.toCharArray();
        return new ShapedText(ch, 0, ch.length, 0, ch.length, ShapedText.BIDI_DEFAULT_LTR, p);
    }

    private static ShapedText run(String text) {
        if (paint == null || failed || text.isEmpty()) return null;
        try {
            return runs.computeIfAbsent(text, key -> shape(key, paint));
        } catch (RuntimeException | LinkageError e) {
            fallback(e);
            return null;
        }
    }

    static float width(String text, float size) {
        var run = run(text);
        return run == null ? Minecraft.getInstance().font.width(text) * size / 9f : run.getAdvance() * size / EM;
    }

    static void draw(GuiGraphics g, String text, float x, float y, float size, int color, boolean strong) {
        // Vanilla's fallback font promotes tiny/zero alpha to opaque. Never submit
        // an invisible glyph; both font paths must respect the page crossover.
        if (text.isEmpty() || size <= 0 || (color >>> 24) <= 3) return;
        var layout = run(text);
        if (layout != null) {
            float physical = (float) Math.hypot(g.pose().m00(), g.pose().m01()) * size
                    * Minecraft.getInstance().getWindow().getGuiScale();
            int density = physical <= 30 ? 36 : physical <= 54 ? 56 : physical <= 92 ? 96 : 160;
            try {
                if (drawRun(g, layout, x, y, size, color, density, strong)) return;
            } catch (RuntimeException | LinkageError e) {
                fallback(e);
            }
        }
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(size / 9);
        g.drawString(Minecraft.getInstance().font, text, 0, 0, color, false);
        g.pose().popMatrix();
    }

    private static boolean drawRun(GuiGraphics g, ShapedText run, float x, float y, float size,
                                   int color, int density, boolean strong) {
        Glyph[] line = new Glyph[run.getGlyphCount()];
        for (int i = 0; i < line.length; i++) {
            if (!(run.getFont(i) instanceof OutlineFont font)) return false;
            var key = new Key(font, run.getGlyph(i), density, strong);
            line[i] = glyphs.computeIfAbsent(key, FieldType::upload);
            if (line[i] == null) return false;
        }
        for (int i = 0; i < line.length; i++) {
            var ch = line[i];
            if (ch.w <= 2 || ch.h <= 2) continue;
            g.pose().pushMatrix();
            try {
                g.pose().translate(x + run.getX(i) * size / EM, y + (.85f + run.getY(i) / EM) * size);
                g.pose().scale(size / density);
                g.blit(RenderPipelines.GUI_TEXTURED, ch.page.id, ch.left, ch.top,
                        ch.u, ch.v, ch.w, ch.h, SIDE, SIDE, color);
            } finally {
                g.pose().popMatrix();
            }
        }
        return true;
    }

    private record Key(OutlineFont face, int index, int density, boolean strong) {}
    private record Glyph(Page page, int u, int v, int w, int h, int left, int top) {}

    private static Glyph upload(Key key) {
        var font = key.face.chooseFont(paint).deriveFont(key.strong ? java.awt.Font.BOLD : java.awt.Font.PLAIN,
                (float) key.density);
        var context = OutlineFont.getFontRenderContext(paint);
        var vector = font.createGlyphVector(context, new int[]{key.index});
        var bounds = vector.getPixelBounds(context, 0, 0);
        int w = bounds.width + 2, h = bounds.height + 2;
        if (w >= SIDE || h >= SIDE) return null;
        var page = pages.isEmpty() ? null : pages.getLast();
        if (page != null && page.x + w >= SIDE) {
            page.x = 1;
            page.y += page.height + 1;
            page.height = 0;
        }
        if (page == null || page.y + h >= SIDE) {
            if (pages.size() >= MAX_PAGES) {
                full = true;
                return null;
            }
            page = new Page(pages.size());
            pages.add(page);
        }
        var raster = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        var pen = raster.createGraphics();
        try {
            pen.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            pen.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            pen.setColor(Color.WHITE);
            pen.drawGlyphVector(vector, 1 - bounds.x, 1 - bounds.y);
        } finally {
            pen.dispose();
        }
        try (var tile = new NativeImage(w, h, false)) {
            for (int row = 0; row < h; row++) for (int col = 0; col < w; col++) {
                tile.setPixel(col, row, raster.getRGB(col, row) | 0xffffff);
            }
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(page.getTexture(), tile,
                    0, 0, page.x, page.y, w, h, 0, 0);
        }
        var glyph = new Glyph(page, page.x, page.y, w, h, bounds.x - 1, bounds.y - 1);
        page.x += w + 1;
        page.height = Math.max(page.height, h);
        return glyph;
    }

    private static final class Page extends DynamicTexture {
        final Identifier id;
        int x = 1, y = 1, height;
        Page(int index) {
            super(() -> "Oleland Field Cut", new NativeImage(SIDE, SIDE, true));
            sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            id = Identifier.fromNamespaceAndPath("oleland", "field/glyphs_" + index);
            Minecraft.getInstance().getTextureManager().register(id, this);
        }
    }
}
