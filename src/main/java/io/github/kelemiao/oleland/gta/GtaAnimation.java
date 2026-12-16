package io.github.kelemiao.oleland.gta;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 进入 / 离开沙盒时的 GTA 风格镜头动画（仿 GrandTeleport，MIT，Copyright (c) hookuru）。
 *
 * <p>进入沙盒：镜头从玩家眼睛退到头顶 6 格，往上抬三级台阶（20 / 40 / 60 格）到正上方俯视；
 * 沙盒接管后再按原路一级级降下来回到玩家眼睛。上升与下降都在同一个位置、同一个人身上。
 *
 * <p>离开沙盒：镜头在沙盒里从玩家眼睛升到正上方，然后在高空平移到真实世界身体所在处（仍是沙盒
 * 画面在拍）；到地方后由 {@code SandboxManager} 真正切回真实世界，镜头再一级级降到那个人身上。
 *
 * <p>时间轴按纳秒走，镜头每帧在 {@code Camera.setup} 末尾被这里给出的位置与朝向盖掉。
 */
public final class GtaAnimation {
    /** 一帧的镜头位置与朝向。 */
    public record CameraFrame(Vec3 pos, float yaw, float pitch) {
    }

    private static final int BODY_TICKS = 12;
    private static final int BODY_HOLD_TICKS = 10;
    private static final int STAGE_TICKS = 13;
    private static final double[] STAGES = {20.0, 40.0, 60.0};
    private static final double GLIDE = 0.5;
    private static final int WAIT_TICKS = 10;
    private static final int TRAVEL_MIN_TICKS = 20;
    private static final int TRAVEL_MAX_TICKS = 60;
    private static final double TRAVEL_BLOCKS_PER_TICK = 30.0;
    private static final double BODY_HEIGHT = 6.0;
    private static final double TOP = STAGES[2] + GLIDE;
    private static final double TOP_DOWN_PITCH = 90.0;
    private static final int RISE_END_TICK = BODY_TICKS + BODY_HOLD_TICKS + STAGE_TICKS * 3;
    private static final int TRAVEL_START_TICK = RISE_END_TICK + WAIT_TICKS;
    private static final long TICK_NANOS = 50_000_000L;

    private static boolean running;
    private static boolean entering;
    private static long startNanos;
    private static Vec3 startFeet = Vec3.ZERO;
    private static Vec3 startEye = Vec3.ZERO;
    private static float startYaw;
    private static float startPitch;
    private static Vec3 travelTo = Vec3.ZERO;
    private static int travelTicks;
    private static int arrivalTick = -1;
    private static int lastPhase = -1;

    private GtaAnimation() {
    }

    /** 动画是否正走在时间轴上（镜头被接管、输入被挡住）。 */
    public static boolean running() {
        return running;
    }

    /** 玩家在真实世界按下快捷键、沙盒开始准备接管的那一刻。 */
    public static void beginEnter(LocalPlayer player) {
        start(player, true, null, 0);
    }

    /** 离开沙盒的那一刻：从沙盒里玩家站的地方飞到真实世界身体那里。 */
    public static void beginExit(LocalPlayer player, Vec3 bodyFeet) {
        double dx = bodyFeet.x - player.getX();
        double dz = bodyFeet.z - player.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        int ticks = Mth.clamp((int) Math.ceil(distance / TRAVEL_BLOCKS_PER_TICK), TRAVEL_MIN_TICKS, TRAVEL_MAX_TICKS);
        start(player, false, bodyFeet, ticks);
    }

    private static void start(LocalPlayer player, boolean enter, Vec3 to, int travel) {
        running = true;
        entering = enter;
        startNanos = System.nanoTime();
        startFeet = new Vec3(player.getX(), player.getY(), player.getZ());
        startEye = player.getEyePosition(1.0F);
        startYaw = player.getYRot();
        startPitch = player.getXRot();
        travelTo = to == null ? Vec3.ZERO : to;
        travelTicks = travel;
        arrivalTick = enter ? -1 : TRAVEL_START_TICK + travel;
        lastPhase = -1;
    }

    /** 沙盒刚刚接管（进入动画途中）：从此刻起数 WAIT_TICKS 拍开始下降。 */
    public static void noteInCharge() {
        if (!running || !entering || arrivalTick >= 0) {
            return;
        }
        arrivalTick = Math.max(RISE_END_TICK, (int) ticksNow());
    }

    /** 离开动画：镜头已经飞到真实世界身体的正上方，可以切回真实世界了。 */
    public static boolean arrived() {
        return running && !entering && arrivalTick >= 0 && ticksNow() >= arrivalTick;
    }

    /** 动画作罢（进入失败、退出失败、退出被打断）：镜头与输入立刻还给游戏。 */
    public static void stop() {
        running = false;
        arrivalTick = -1;
        lastPhase = -1;
    }

    private static double ticksNow() {
        return (System.nanoTime() - startNanos) / (double) TICK_NANOS;
    }

    private static double smooth(double p) {
        double x = Mth.clamp(p, 0.0, 1.0);
        return x * x * (3.0 - 2.0 * x);
    }

    public static CameraFrame frame(float partialTick) {
        if (!running) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            return null;
        }
        double t = ticksNow();
        double arrive = arrivalTick;
        double end = arrive + WAIT_TICKS + STAGE_TICKS * 3 + BODY_HOLD_TICKS + BODY_TICKS;
        if (arrive >= 0 && t >= end) {
            stop();
            return null;
        }
        Vec3 feet = new Vec3(player.getX(), player.getY(), player.getZ());
        // 下降时镜头对准的位置：进入沙盒用的是按下快捷键时站的地方，离开沙盒用的是身体所在处。
        Vec3 down = entering ? startFeet : travelTo;
        double yaw = startYaw;
        double pitch = TOP_DOWN_PITCH;
        Vec3 pos;

        if (t < BODY_TICKS) {
            double p = t / BODY_TICKS;
            pos = startEye.lerp(startFeet.add(0, BODY_HEIGHT, 0), p);
            pitch = Mth.lerp(p, startPitch, TOP_DOWN_PITCH);
        } else if (t < BODY_TICKS + BODY_HOLD_TICKS) {
            double p = (t - BODY_TICKS) / BODY_HOLD_TICKS;
            pos = startFeet.add(0, BODY_HEIGHT + p * GLIDE, 0);
        } else if (t < RISE_END_TICK) {
            double s = (t - BODY_TICKS - BODY_HOLD_TICKS) / STAGE_TICKS;
            int stage = Math.min(2, (int) s);
            double p = s - stage;
            pos = startFeet.add(0, STAGES[stage] + p * GLIDE, 0);
        } else if (t < TRAVEL_START_TICK) {
            pos = startFeet.add(0, TOP, 0);
        } else if (!entering && t < TRAVEL_START_TICK + travelTicks) {
            double p = (t - TRAVEL_START_TICK) / travelTicks;
            pos = startFeet.lerp(travelTo, smooth(p)).add(0, TOP, 0);
        } else if (arrive < 0 || t < arrive) {
            pos = (entering || arrive < 0 ? startFeet : travelTo).add(0, TOP, 0);
        } else if (t < arrive + WAIT_TICKS) {
            pos = down.add(0, TOP, 0);
        } else if (t < arrive + WAIT_TICKS + STAGE_TICKS * 3) {
            double s = (t - arrive - WAIT_TICKS) / STAGE_TICKS;
            int stage = Math.min(2, (int) s);
            double p = s - stage;
            pos = down.add(0, STAGES[2 - stage] + (1.0 - p) * GLIDE, 0);
        } else if (t < arrive + WAIT_TICKS + STAGE_TICKS * 3 + BODY_HOLD_TICKS) {
            double p = (t - arrive - WAIT_TICKS - STAGE_TICKS * 3) / BODY_HOLD_TICKS;
            pos = down.add(0, BODY_HEIGHT + (1.0 - p) * GLIDE, 0);
        } else {
            double p = (t - arrive - WAIT_TICKS - STAGE_TICKS * 3 - BODY_HOLD_TICKS) / BODY_TICKS;
            Vec3 eye = player.getEyePosition(partialTick);
            pos = down.add(0, BODY_HEIGHT, 0).lerp(eye, p);
            yaw = startYaw + Mth.wrapDegrees(player.getYRot() - startYaw) * p;
            pitch = Mth.lerp(p, TOP_DOWN_PITCH, player.getXRot());
        }
        return new CameraFrame(pos, (float) yaw, (float) pitch);
    }

    /** 每客户端 tick 一次（SandboxManager.tick 里叫）：到点了就放原版的晋升音效。 */
    public static void tick() {
        if (!running) {
            return;
        }
        int phase = phase(ticksNow());
        if (phase == lastPhase) {
            return;
        }
        lastPhase = phase;
        switch (phase) {
            case 1, 2, 3, 7, 8, 9, 10 -> play(SoundEvents.RESPAWN_ANCHOR_CHARGE, 1.0F, 0.86F);
            case 5 -> play(SoundEvents.PORTAL_TRIGGER, 1.0F, 0.48F);
            case 11 -> play(SoundEvents.UI_TOAST_OUT, 0.8F, 1.0F);
            default -> {
            }
        }
    }

    private static int phase(double t) {
        if (t < BODY_TICKS + BODY_HOLD_TICKS) {
            return 0;
        }
        if (t < RISE_END_TICK) {
            return 1 + (int) ((t - BODY_TICKS - BODY_HOLD_TICKS) / STAGE_TICKS);
        }
        if (t < TRAVEL_START_TICK) {
            return 4;
        }
        if (!entering && t < TRAVEL_START_TICK + travelTicks) {
            return 5;
        }
        double arrive = arrivalTick;
        if (arrive < 0 || t < arrive) {
            return 4;
        }
        if (t < arrive + WAIT_TICKS) {
            return 6;
        }
        double push = (t - arrive - WAIT_TICKS) / STAGE_TICKS;
        if (push < 3) {
            return 7 + (int) push;
        }
        if (t < arrive + WAIT_TICKS + STAGE_TICKS * 3 + BODY_HOLD_TICKS) {
            return 10;
        }
        if (t < arrive + WAIT_TICKS + STAGE_TICKS * 3 + BODY_HOLD_TICKS + BODY_TICKS) {
            return 11;
        }
        return 12;
    }

    private static void play(SoundEvent sound, float pitch, float volume) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
        }
    }
}
