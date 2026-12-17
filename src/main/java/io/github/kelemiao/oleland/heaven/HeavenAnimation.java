package io.github.kelemiao.oleland.heaven;

import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/**
 * 天堂制造（Made in Heaven）：进入 / 离开沙盒时，屏幕上的天空从原速慢慢变快，快到顶点后再慢慢慢下来。
 *
 * <p>做法照 jcraft-eoe 的时间加速（{@code TimeAccelStatePacket.applyAcceleration}）：速度沿
 * {@code 3x·√(1 − x²)} 走（x = 0 与 x = 1 处为 0，x = 1/√2 处最大），它的积分是
 * {@code (x² − 1)·√(1 − x²) + 1}；进入时整段 {@link #DURATION_TICKS_ENTERING} 拍（15 秒，jcraft 的
 * {@code mih_time_acceleration_duration} 默认 300 拍），离开时整段 {@link #DURATION_TICKS_LEAVING} 拍
 * （7.5 秒，更快）；每段里天空多走整数个昼夜，所以播完时昼夜相位
 * 和开头一样，不会跳。进入时走 10 个昼夜（{@link #SPIN_TICKS_ENTERING}），离开时只走 1 个昼夜
 * （{@link #SPIN_TICKS_LEAVING}）。
 *
 * <p>它只拨屏幕上的天空（{@code ClientLevel} 的 dayTime，客户端自己的时钟），不碰镜头，也不碰玩家。
 * 进入时顺带放 BGM（{@code oleland:heaven_crucified}，Army of Lovers 的 Crucified 的 15 秒片段，
 * 片段正好在拍点上收住），加速走到头时同时停掉。
 */
public final class HeavenAnimation {
    /** 进入时整段加速的时长，拍：jcraft-eoe 的 mih_time_acceleration_duration 默认 300 拍（15 秒）。 */
    private static final int DURATION_TICKS_ENTERING = 300;
    /** 离开时整段加速的时长，拍：150（7.5 秒），比进入快一倍。 */
    private static final int DURATION_TICKS_LEAVING = 150;
    /** 进入时天空走过的时间，tick：24000 的 10 倍（10 个昼夜，结束相位与开头相同）。 */
    private static final long SPIN_TICKS_ENTERING = 240_000L;
    /** 离开时天空走过的时间，tick：24000（1 个昼夜，结束相位与开头相同）。 */
    private static final long SPIN_TICKS_LEAVING = 24_000L;
    /** BGM 在加速走完前的最后多少拍淡出，tick：40（2 秒）。 */
    private static final int FADE_TICKS = 40;

    /** 进入沙盒时放的 BGM（Crucified）。 */
    public static final Identifier MUSIC_ID = Identifier.fromNamespaceAndPath(OlelandClient.MOD_ID, "heaven_crucified");
    public static final SoundEvent MUSIC = SoundEvent.createVariableRangeEvent(MUSIC_ID);

    private static boolean running;
    private static long startedNanos;
    /** 已经加到屏幕天空上的时间，tick。 */
    private static long offset;
    /** 这一次加速里天空总共要走的时间，tick。 */
    private static long spinTicks = SPIN_TICKS_ENTERING;
    /** 这一次加速整段的时长，拍。 */
    private static int durationTicks = DURATION_TICKS_ENTERING;
    /** 正在放的 BGM；没放时为 null。 */
    private static HeavenMusic music;

    private HeavenAnimation() {
    }

    public static boolean running() {
        return running;
    }

    /**
     * 从此刻起让屏幕上的天空按曲线加速，到点时自己停下。
     *
     * @param entering true：进入沙盒（放 BGM，天空走 10 个昼夜）；false：离开沙盒（只走 1 个昼夜）
     */
    public static void begin(boolean entering) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        startedNanos = System.nanoTime();
        offset = 0L;
        spinTicks = entering ? SPIN_TICKS_ENTERING : SPIN_TICKS_LEAVING;
        durationTicks = entering ? DURATION_TICKS_ENTERING : DURATION_TICKS_LEAVING;
        running = true;
        if (entering) {
            playMusic(mc);
        }
        spinTheSky(mc);
    }

    /** 停掉加速；已经加到天空上的那段时间留在原地（服务器下一次对时会把天空拨回原样）。 */
    public static void stop() {
        running = false;
        offset = 0L;
        stopMusic(Minecraft.getInstance());
    }

    /** 每客户端 tick 都调（不管沙盒开没开）。 */
    public static void tickEveryTick() {
        if (!running) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            stop();
            return;
        }
        spinTheSky(mc);
    }

    private static void playMusic(Minecraft mc) {
        stopMusic(mc);
        if (mc.getSoundManager() == null) {
            return;
        }
        // 走“唱片机 / 音符盒”一栏（SoundSource.RECORDS）而不是 forUI 的“用户界面”一栏：
        // 玩家把“音乐”关掉时也要听得见。响度与位置 = 相对、无衰减（和 forUI 的写法一样，只换栏目）。
        music = new HeavenMusic();
        SoundEngine.PlayResult played = mc.getSoundManager().play(music);
        OlelandClient.LOGGER.info("Heaven: the BGM begins to play: {}", played);
    }

    private static void stopMusic(Minecraft mc) {
        if (music == null) {
            return;
        }
        music.stopNow();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().stop(music);
        }
        music = null;
    }

    private static void spinTheSky(Minecraft mc) {
        double x = Math.min(1.0, (System.nanoTime() - startedNanos) / (durationTicks * 50_000_000.0));
        long wanted = Math.round(spinCurve(x) * spinTicks);
        long extra = wanted - offset;
        if (extra != 0L) {
            offset = wanted;
            mc.level.getLevelData().setDayTime(mc.level.getLevelData().getDayTime() + extra);
        }
        fadeMusic(x);
        if (x >= 1.0) {
            // 曲线走完：天空只多走了整数个昼夜，可以让服务器的时间重新说了算；BGM 这时候也已经淡到没声了。
            running = false;
            offset = 0L;
            stopMusic(mc);
        }
    }

    /** 加速的最后 {@link #FADE_TICKS} 拍把 BGM 音量从 1 淡到 0（平方曲线，尾巴收得更缓）。 */
    private static void fadeMusic(double x) {
        if (music == null) {
            return;
        }
        double left = (1.0 - x) * durationTicks;
        double r = Math.min(1.0, left / FADE_TICKS);
        music.fadeTo((float) (r * r));
    }

    /** 加速曲线（速度 3x·√(1 − x²) 的积分，0→1）：两头慢，中间快；与 jcraft-eoe 的积分式相同。 */
    private static double spinCurve(double x) {
        double x2 = x * x;
        return (x2 - 1.0) * Math.sqrt(Math.max(0.0, 1.0 - x2)) + 1.0;
    }

    /** 服务器的时间包刚把天空拨回原样：加速窗口里就再补上已经拨过的那段。 */
    public static void afterServerTime() {
        if (!running || offset == 0L) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        mc.level.getLevelData().setDayTime(mc.level.getLevelData().getDayTime() + offset);
    }
}
