package io.github.kelemiao.oleland.timestop;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.mixin.timestop.PostChainAccessor;
import io.github.kelemiao.oleland.mixin.timestop.PostPassAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

/**
 * 进入沙盒接管（冻结当前场景）时的仿 JOJO 时停表现：音效 + 去饱和/闪白/暗角后处理 + 屏幕标题与黑边。
 *
 * <p>效果只走时间轴（纳秒），不改动任何世界状态。后处理链在 {@code assets/oleland/post_effect/timestop.json}，
 * 四个 uniform 每帧通过替换 PostPass 的 uniform buffer（带 COPY_DST）写入。
 */
public final class TimeStopEffect {
    public static final Identifier SOUND_ID = Identifier.fromNamespaceAndPath(OlelandClient.MOD_ID, "the_world");
    public static final SoundEvent SOUND = SoundEvent.createVariableRangeEvent(SOUND_ID);

    private static final Identifier POST_CHAIN_ID = Identifier.fromNamespaceAndPath(OlelandClient.MOD_ID, "timestop");
    private static final String UNIFORM_BLOCK = "TimestopConfig";
    private static final int UNIFORM_SIZE = new Std140SizeCalculator()
            .putFloat().putFloat().putFloat().putFloat().get();

    private static final long FLASH_NANOS = 320_000_000L;
    private static final long FREEZE_IN_NANOS = 450_000_000L;
    private static final long HOLD_UNTIL_NANOS = 2_500_000_000L;
    private static final long FREEZE_OUT_ENDS_NANOS = 3_300_000_000L;
    private static final long DURATION_NANOS = 3_400_000_000L;

    private static final long TITLE_IN_NANOS = 80_000_000L;
    private static final long TITLE_OUT_START_NANOS = 2_200_000_000L;
    private static final long TITLE_OUT_END_NANOS = 2_700_000_000L;
    private static final double TITLE_POP_NANOS = 70_000_000.0;

    private static boolean active;
    private static long startNanos;

    /** 当前绑定了可写 uniform buffer 的 PostChain；资源重载换了链就重新绑定。 */
    private static PostChain boundChain;
    private static GpuBuffer uniformBuffer;
    private static CrossFrameResourcePool pool;

    private TimeStopEffect() {
    }

    /** 接管到沙盒的那一刻调用：配置打开时放音效并启动时间轴。默认关闭。 */
    public static void trigger() {
        if (!OlelandConfig.timeStopAnimation()) {
            return;
        }
        startNanos = System.nanoTime();
        active = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SOUND, 1.0F, 1.0F));
        }
    }

    public static boolean isActive() {
        return active;
    }

    // ------------------------------------------------------------------
    // 世界后处理（GameRenderer.renderLevel 的 RETURN 处调用，GUI 之前）
    // ------------------------------------------------------------------

    public static void renderWorld(Minecraft mc) {
        if (!active) {
            return;
        }
        long elapsed = System.nanoTime() - startNanos;
        if (elapsed >= DURATION_NANOS) {
            active = false;
            return;
        }
        ShaderManager shaders = mc.getShaderManager();
        if (shaders == null) {
            return;
        }
        PostChain chain = shaders.getPostChain(POST_CHAIN_ID, LevelTargetBundle.MAIN_TARGETS);
        if (chain == null) {
            return;
        }

        float frozen = frozen(elapsed);
        float saturation = 1.0F - 0.92F * frozen;
        float flash = flash(elapsed);
        float vignette = 0.85F * frozen;
        float tint = frozen;

        if (!bindUniforms(chain)) {
            return;
        }
        writeUniforms(saturation, flash, vignette, tint);

        if (pool == null) {
            pool = new CrossFrameResourcePool(3);
        }
        chain.process(mc.getMainRenderTarget(), pool);
        pool.endFrame();
    }

    /**
     * PostPass 在构造时把 JSON 里的 uniform 写进一个 USAGE_UNIFORM 的 GpuBuffer，不能原地更新。
     * 这里把它换成同样大小、带 USAGE_COPY_DST 的 buffer，之后每帧 writeToBuffer。
     */
    private static boolean bindUniforms(PostChain chain) {
        if (chain == boundChain && uniformBuffer != null) {
            return true;
        }
        boundChain = chain;
        uniformBuffer = null;
        List<PostPass> passes = ((PostChainAccessor) chain).oleland$getPasses();
        for (PostPass pass : passes) {
            Map<String, GpuBuffer> uniforms = ((PostPassAccessor) pass).oleland$getCustomUniforms();
            GpuBuffer old = uniforms.get(UNIFORM_BLOCK);
            if (old == null) {
                continue;
            }
            GpuDevice device = RenderSystem.getDevice();
            GpuBuffer replacement = device.createBuffer(
                    () -> "Oleland time stop uniforms",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                    UNIFORM_SIZE);
            uniforms.put(UNIFORM_BLOCK, replacement);
            old.close();
            uniformBuffer = replacement;
        }
        return uniformBuffer != null;
    }

    private static void writeUniforms(float saturation, float flash, float vignette, float tint) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, UNIFORM_SIZE)
                    .putFloat(saturation)
                    .putFloat(flash)
                    .putFloat(vignette)
                    .putFloat(tint)
                    .get();
            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
            encoder.writeToBuffer(uniformBuffer.slice(), data);
        }
    }

    // ------------------------------------------------------------------
    // 屏幕叠加（Gui.render 的 TAIL 处调用）
    // ------------------------------------------------------------------

    public static void renderOverlay(GuiGraphics graphics) {
        if (!active) {
            return;
        }
        long elapsed = System.nanoTime() - startNanos;
        if (elapsed >= DURATION_NANOS) {
            return;
        }
        float frozen = frozen(elapsed);
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();

        // 电影感上下黑边
        int bar = (int) (h * 0.09F * frozen);
        if (bar > 0) {
            graphics.fill(0, 0, w, bar, 0xB0000000);
            graphics.fill(0, h - bar, w, h, 0xB0000000);
        }

        float alpha;
        if (elapsed < TITLE_IN_NANOS) {
            alpha = elapsed / (float) TITLE_IN_NANOS;
        } else if (elapsed < TITLE_OUT_START_NANOS) {
            alpha = 1.0F;
        } else if (elapsed < TITLE_OUT_END_NANOS) {
            alpha = 1.0F - smooth((elapsed - TITLE_OUT_START_NANOS)
                    / (float) (TITLE_OUT_END_NANOS - TITLE_OUT_START_NANOS));
        } else {
            alpha = 0.0F;
        }
        if (alpha <= 0.0F) {
            return;
        }

        // 开头大字砸入：1.9 → 1.0
        float pop = (float) Math.exp(-(double) elapsed / TITLE_POP_NANOS);
        float scale = 1.0F + 0.9F * pop;

        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        int a = Math.max(0, Math.min(255, (int) (alpha * 255.0F)));
        int titleColor = (a << 24) | 0xFFFFFF;
        int subColor = (a << 24) | 0xBFD8FF;

        graphics.pose().pushMatrix();
        graphics.pose().translate(w / 2.0F, h / 2.0F);
        graphics.pose().scale(scale, scale);
        graphics.drawCenteredString(font, Component.translatable("oleland.timestop.title"), 0, -22, titleColor);
        graphics.drawCenteredString(font, Component.translatable("oleland.timestop.subtitle"), 0, 6, subColor);
        graphics.pose().popMatrix();
    }

    // ------------------------------------------------------------------
    // 时间轴
    // ------------------------------------------------------------------

    private static float frozen(long elapsed) {
        if (elapsed < FREEZE_IN_NANOS) {
            return smooth(elapsed / (float) FREEZE_IN_NANOS);
        }
        if (elapsed < HOLD_UNTIL_NANOS) {
            return 1.0F;
        }
        if (elapsed < FREEZE_OUT_ENDS_NANOS) {
            return 1.0F - smooth((elapsed - HOLD_UNTIL_NANOS)
                    / (float) (FREEZE_OUT_ENDS_NANOS - HOLD_UNTIL_NANOS));
        }
        return 0.0F;
    }

    private static float flash(long elapsed) {
        if (elapsed >= FLASH_NANOS) {
            return 0.0F;
        }
        float t = elapsed / (float) FLASH_NANOS;
        return (1.0F - t) * (1.0F - t);
    }

    private static float smooth(float t) {
        float clamped = Math.max(0.0F, Math.min(1.0F, t));
        return clamped * clamped * (3.0F - 2.0F * clamped);
    }
}
