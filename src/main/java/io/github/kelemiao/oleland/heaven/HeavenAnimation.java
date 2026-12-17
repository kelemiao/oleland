package io.github.kelemiao.oleland.heaven;

import io.github.kelemiao.oleland.OlelandClient;
import net.minecraft.client.Minecraft;

/**
 * 天堂制造（Made in Heaven）：进入 / 离开沙盒时，屏幕上的天空从原速慢慢变快，快到顶点后再慢慢慢下来。
 *
 * <p>做法照 jcraft-eoe 的时间加速（{@code TimeAccelStatePacket.applyAcceleration}）：速度沿
 * {@code 3x·√(1 − x²)} 走（x = 0 与 x = 1 处为 0，x = 1/√2 处最大），它的积分是
 * {@code (x² − 1)·√(1 − x²) + 1}；整段 {@link #DURATION_TICKS} 拍（15 秒，jcraft 的
 * {@code mih_time_acceleration_duration} 默认 300 拍）里天空多走 {@link #SPIN_TICKS} 个 tick ——
 * 24000（一昼夜）的 10 倍，所以播完时昼夜相位和开头一样，不会跳。
 *
 * <p>它只拨屏幕上的天空（{@code ClientLevel} 的 dayTime，客户端自己的时钟），不碰镜头，也不碰玩家。
 */
public final class HeavenAnimation {
    /** 整段加速的时长，拍：jcraft-eoe 的 mih_time_acceleration_duration 默认 300 拍（15 秒）。 */
    private static final int DURATION_TICKS = 300;
    /** 播完前天空走过的时间，tick：24000 的 10 倍（10 个昼夜，结束相位与开头相同）。 */
    private static final long SPIN_TICKS = 240_000L;

    private static boolean running;
    private static long startedNanos;
    /** 已经加到屏幕天空上的时间，tick。 */
    private static long offset;
    /** 诊断：上一次打过日志的进度（0..10）。 */
    private static int loggedStep = -1;
    /** 诊断：服务器对时之后补加的次数。 */
    private static int readded;

    private HeavenAnimation() {
    }

    public static boolean running() {
        return running;
    }

    /** 从此刻起让屏幕上的天空按曲线加速，到点时自己停下。 */
    public static void begin() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        startedNanos = System.nanoTime();
        offset = 0L;
        running = true;
        loggedStep = -1;
        readded = 0;
        OlelandClient.LOGGER.info("Heaven: the sky begins to spin; dayTime {} at the start", mc.level.getDayTime());
        spinTheSky(mc);
    }

    /** 停掉加速；已经加到天空上的那段时间留在原地（服务器下一次对时会把天空拨回原样）。 */
    public static void stop() {
        running = false;
        offset = 0L;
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

    private static void spinTheSky(Minecraft mc) {
        double x = Math.min(1.0, (System.nanoTime() - startedNanos) / (DURATION_TICKS * 50_000_000.0));
        long wanted = Math.round(spinCurve(x) * SPIN_TICKS);
        long extra = wanted - offset;
        int step = (int) Math.floor(x * 10.0);
        if (step != loggedStep) {
            loggedStep = step;
            OlelandClient.LOGGER.info("Heaven: spin x={} wanted={} offset={} extra={} dayTime={}",
                    String.format("%.3f", x), wanted, offset, extra, mc.level.getDayTime());
        }
        if (extra != 0L) {
            offset = wanted;
            mc.level.getLevelData().setDayTime(mc.level.getLevelData().getDayTime() + extra);
        }
        if (x >= 1.0) {
            OlelandClient.LOGGER.info("Heaven: the sky spin is over; dayTime {} now", mc.level.getDayTime());
            // 曲线走完：天空只多走了整十个昼夜，可以让服务器的时间重新说了算。
            running = false;
            offset = 0L;
        }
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
        readded++;
        if (readded <= 3 || readded % 20 == 0) {
            OlelandClient.LOGGER.info("Heaven: server time told again (#{}), re-adding offset {} to dayTime {}",
                    readded, offset, mc.level.getDayTime());
        }
        mc.level.getLevelData().setDayTime(mc.level.getLevelData().getDayTime() + offset);
    }
}
