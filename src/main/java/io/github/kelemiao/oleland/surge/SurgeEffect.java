package io.github.kelemiao.oleland.surge;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.mixin.timestop.PostChainAccessor;
import io.github.kelemiao.oleland.mixin.timestop.PostPassAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;

import java.lang.ref.WeakReference;

/** A camera-relative pressure front. No changes to the camera, simulation or player input. */
public final class SurgeEffect {
    private static final Identifier CHAIN = Identifier.fromNamespaceAndPath("oleland", "surge");
    private static final SoundEvent IN = sound("surge_in"), OUT = sound("surge_out");
    private static final int BYTES = 32;
    private static final CrossFrameResourcePool POOL = new CrossFrameResourcePool(2);
    private static WeakReference<ClientLevel> world;
    private static PostChain bound;
    private static GpuBuffer params;
    private static boolean returning;
    private static long start;
    private static boolean warned;

    private static SoundEvent sound(String name) {
        return SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("oleland", name));
    }

    public static void registerSounds() {
        Registry.register(BuiltInRegistries.SOUND_EVENT, IN.location(), IN);
        Registry.register(BuiltInRegistries.SOUND_EVENT, OUT.location(), OUT);
    }

    public static void begin(boolean exit) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        world = new WeakReference<>(mc.level);
        returning = exit;
        start = 0;
    }

    public static void warm(Minecraft mc) {
        try {
            prepare(mc);
        } catch (RuntimeException ex) {
            failed(ex);
        }
    }

    private static boolean prepare(Minecraft mc) {
        PostChain chain = mc.getShaderManager().getPostChain(CHAIN, LevelTargetBundle.MAIN_TARGETS);
        if (chain == null) return false;
        if (chain == bound && params != null) return true;
        for (var pass : ((PostChainAccessor) chain).oleland$getPasses()) {
            var uniforms = ((PostPassAccessor) pass).oleland$getCustomUniforms();
            if (!uniforms.containsKey("SurgeConfig")) continue;
            // The pass owns this replacement and closes it on a resource reload.
            params = RenderSystem.getDevice().createBuffer(() -> "Oleland depth wave",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, BYTES);
            uniforms.put("SurgeConfig", params).close();
            bound = chain;
            return true;
        }
        return false;
    }

    private static void finish() {
        world = null;
        POOL.clear();
    }

    // Monotone Hermite segments. Slopes are in wave units per normalized second,
    // shared across the knots so the front never visibly stops between phases.
    private static float arc(float t, float a, float b, float from, float to, float v0, float v1) {
        float x = (t - a) / (b - a);
        float y = 1f - x;
        return from + (to - from) * x * x * (3f - 2f * x)
                + (b - a) * x * y * (y * v0 - x * v1);
    }

    static float travel(float t, boolean exit) {
        if (exit) {
            if (t < .36f) return arc(t, 0, .36f, 1.17f, .73f, 0, -1.04f);
            if (t < .59f) return arc(t, .36f, .59f, .73f, .28f, -1.04f, -3.55f);
            if (t < .83f) return arc(t, .59f, .83f, .28f, -.14f, -3.55f, 0);
            return -.14f;
        }
        if (t < .09f) return arc(t, 0, .09f, -.14f, -.075f, 0, 1.6f);
        if (t < .215f) return arc(t, .09f, .215f, -.075f, .32f, 1.6f, 2.05f);
        if (t < .37f) return arc(t, .215f, .37f, .32f, .48f, 2.05f, .77f);
        if (t < .565f) return arc(t, .37f, .565f, .48f, .91f, .77f, 1.75f);
        if (t < .81f) return arc(t, .565f, .81f, .91f, 1.19f, 1.75f, 0);
        return 1.19f;
    }

    public static void render(Minecraft mc, Matrix4f projection) {
        if (world == null) return;
        if (mc.level == null || mc.level != world.get() || OlelandConfig.animation() != OlelandConfig.Animation.SURGE) {
            finish();
            return;
        }
        try {
            if (!prepare(mc)) {
                finish();
                return;
            }
            long now = System.nanoTime();
            if (start == 0) {
                start = now;
                mc.getSoundManager().play(SimpleSoundInstance.forUI(returning ? OUT : IN, 1f, .68f));
            }
            float progress = (now - start) / (returning ? 940_000_000f : 1_120_000_000f);
            if (progress >= 1) {
                finish();
                return;
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                float front = travel(progress, returning);
                float speed = Math.abs(front - travel(Math.max(0, progress - .01f), returning)) * 100;
                var bytes = Std140Builder.onStack(stack, BYTES)
                        .putVec2(1f / projection.m00(), 1f / projection.m11())
                        .putFloat(projection.m22()).putFloat(projection.m32())
                        .putFloat(progress).putFloat(returning ? 1f : 0f)
                        .putFloat(front).putFloat(speed).get();
                RenderSystem.getDevice().createCommandEncoder().writeToBuffer(params.slice(), bytes);
            }
            bound.process(mc.getMainRenderTarget(), POOL);
            POOL.endFrame();
        } catch (RuntimeException ex) {
            failed(ex);
        }
    }

    private static void failed(RuntimeException ex) {
        finish();
        if (!warned) OlelandClient.LOGGER.warn("Could not draw Rift Tide", ex);
        warned = true;
    }
}
