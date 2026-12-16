package io.github.kelemiao.oleland.gta;

import net.minecraft.client.CameraType;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import io.github.kelemiao.oleland.OlelandConfig;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * GTA 动画：进入 / 离开沙盒时镜头升到高空、俯视、再降回玩家眼睛的那套转场，
 * 时间轴与曲线移植自 Oleda 的飞行镜头（FlightCameraDirector / CineMath）。
 * 进入时起终点同一个位置；离开时从沙盒里的位置起飞降落到真实世界的位置。
 */
public final class GtaAnimation {
    public record CameraFrame(Vec3 pos, float yaw, float pitch) {
    }

    private enum Phase {
        IDLE, EXIT_BODY, EXIT_HOLD, PULL, TRAVEL, ARRIVE_MASK, PUSH, ENTER_HOLD, ENTER
    }

    private static final int EXIT_BODY_TICKS = 12;
    private static final int BODY_HOLD_TICKS = 10;
    private static final int PULL_TICKS = 49;
    private static final int PULL_STAGE_1 = 13;
    private static final int PULL_STAGE_2 = 26;
    private static final int PUSH_TICKS = 49;
    private static final int PUSH_STAGE_1 = 23;
    private static final int PUSH_STAGE_2 = 36;
    private static final int ENTER_BODY_TICKS = 12;
    private static final long ARRIVE_MASK_NANOS = 350_000_000L;

    private static final float BODY_HEIGHT = 6.0F;
    private static final float GLIDE_HEIGHT = 0.5F;
    private static final float TOP_ALTITUDE = 60.5F;
    private static final float PITCH_DOWN = 90.0F;
    private static final int TRAVEL_MIN_TICKS = 20;
    private static final int TRAVEL_MAX_TICKS = 60;
    private static final double TRAVEL_BLOCKS_PER_TICK = 30.0;
    private static final int HUD_HIDE_TICK = 8;
    /** 「天堂制造」整段加速里天空走过的 tick 数：24000 的整数倍，结束时昼夜相位与开头一样。 */
    private static final long HEAVEN_SPIN_TICKS = 48_000L;

    private static final float SHAKE_PULL_FROM = 22.0F;
    private static final float SHAKE_PUSH_FROM = 111.0F;
    private static final float SHAKE_TRAVEL = 71.0F;

    private static final int[] PULL_STEP_SOUND_TICKS = {1, 14, 27};
    private static final int[] PUSH_STEP_SOUND_TICKS = {24, 37};

    private static Phase phase = Phase.IDLE;
    private static int phaseTicks;
    private static long phaseEnteredNanos;

    private static boolean entering;
    private static boolean inCharge;
    private static int travelTicks;

    private static Vec3 anchorFeet = Vec3.ZERO;
    private static Vec3 anchorEye = Vec3.ZERO;
    private static float anchorYaw;
    private static float anchorPitch;
    private static Vec3 destFeet = Vec3.ZERO;
    private static Vec3 enterEye;
    private static float enterYaw;
    private static float enterPitch;

    private static CameraType savedCameraType;
    private static InactivityFpsLimit savedInactivityLimit;
    private static boolean savedSmartCull;
    private static boolean savedHideGui;
    private static boolean lensSaved;

    private static boolean heaven;
    private static int totalTicks;
    private static int heavenWindow;
    private static long heavenOffset;

    private GtaAnimation() {
    }

    public static boolean running() {
        return phase != Phase.IDLE;
    }

    /** 从玩家当前的位置和朝向开始播「进入沙盒」动画：起终点同一个位置。 */
    public static void beginEnter(LocalPlayer player) {
        begin(player, true, player.position(), 0);
    }

    /** 从玩家当前（沙盒里）的位置开始播「离开沙盒」动画，降落到真实世界本体的位置。 */
    public static void beginExit(LocalPlayer player, Vec3 bodyFeet) {
        double distance = Math.sqrt(Math.pow(bodyFeet.x - player.getX(), 2.0) + Math.pow(bodyFeet.z - player.getZ(), 2.0));
        int ticks = Mth.clamp(Mth.ceil(distance / TRAVEL_BLOCKS_PER_TICK), TRAVEL_MIN_TICKS, TRAVEL_MAX_TICKS);
        begin(player, false, bodyFeet, ticks);
    }

    private static void begin(LocalPlayer player, boolean isEntering, Vec3 destination, int travel) {
        Minecraft mc = Minecraft.getInstance();
        entering = isEntering;
        inCharge = !isEntering;
        travelTicks = travel;
        anchorFeet = player.position();
        anchorEye = player.getEyePosition();
        anchorYaw = player.getYRot();
        anchorPitch = player.getXRot();
        destFeet = destination;
        enterEye = null;
        enterYaw = anchorYaw;
        enterPitch = 0.0F;
        saveLens(mc);
        heaven = OlelandConfig.animation() == OlelandConfig.Animation.HEAVEN;
        totalTicks = 0;
        heavenOffset = 0;
        heavenWindow = EXIT_BODY_TICKS + BODY_HOLD_TICKS + PULL_TICKS + (isEntering ? 0 : travel);
        phaseTicks = 0;
        phaseEnteredNanos = System.nanoTime();
        phase = Phase.EXIT_BODY;
    }

    /** 进入沙盒时沙盒server已经接管（inCharge）：这才是开始往下降的时机。 */
    public static void noteInCharge() {
        inCharge = true;
    }

    /** 沙盒那边已经换好世界：正式开始降落。 */
    public static void startArrival(LocalPlayer player) {
        if (phase != Phase.TRAVEL) {
            return;
        }
        if (player != null) {
            destFeet = player.position();
            anchorYaw = player.getYRot();
        }
        enterPhase(Phase.ARRIVE_MASK);
    }

    public static boolean arrived() {
        return phase == Phase.TRAVEL && phaseTicks >= travelTicks;
    }

    public static void stop() {
        if (phase == Phase.IDLE) {
            return;
        }
        phase = Phase.IDLE;
        heaven = false;
        heavenOffset = 0;
        totalTicks = 0;
        Minecraft mc = Minecraft.getInstance();
        restoreLens(mc);
    }

    public static boolean shouldPinPlayerModel() {
        if (phase == Phase.EXIT_HOLD || phase == Phase.PULL || phase == Phase.TRAVEL) {
            return true;
        }
        return phase == Phase.EXIT_BODY && phaseTicks >= 4;
    }

    public static Vec3 pinnedPlayerPos() {
        return anchorFeet;
    }

    public static float pinnedPlayerYaw() {
        return anchorYaw;
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (phase == Phase.IDLE) {
            return;
        }
        ++phaseTicks;
        ++totalTicks;
        if (heaven) {
            spinTheSky(mc);
        }
        switch (phase) {
            case EXIT_BODY -> {
                if (phaseTicks == 1) {
                    playBodySound(mc);
                }
                if (phaseTicks == HUD_HIDE_TICK) {
                    mc.options.hideGui = true;
                }
                if (phaseTicks >= EXIT_BODY_TICKS) {
                    enterPhase(Phase.EXIT_HOLD);
                }
            }
            case EXIT_HOLD -> {
                if (phaseTicks >= BODY_HOLD_TICKS) {
                    enterPhase(Phase.PULL);
                }
            }
            case PULL -> {
                playStepSound(mc, PULL_STEP_SOUND_TICKS);
                if (phaseTicks >= PULL_TICKS) {
                    if (entering) {
                        // 进入：等到沙盒接管（inCharge）才往下落，别在半空里等太久
                        if (inCharge) {
                            enterPhase(Phase.ARRIVE_MASK);
                        }
                    } else {
                        enterPhase(Phase.TRAVEL);
                        playTravelSound(mc);
                    }
                }
            }
            case TRAVEL -> {
                // 等沙盒那边叫 startArrival
            }
            case ARRIVE_MASK -> {
                if (System.nanoTime() - phaseEnteredNanos >= ARRIVE_MASK_NANOS) {
                    enterPhase(Phase.PUSH);
                }
            }
            case PUSH -> {
                playStepSound(mc, PUSH_STEP_SOUND_TICKS);
                if (phaseTicks >= PUSH_TICKS) {
                    snapshotEnterTarget(mc);
                    enterPhase(Phase.ENTER_HOLD);
                }
            }
            case ENTER_HOLD -> {
                if (phaseTicks == 1) {
                    playStepSound(mc, PULL_STEP_SOUND_TICKS);
                }
                if (phaseTicks >= BODY_HOLD_TICKS) {
                    enterPhase(Phase.ENTER);
                }
            }
            case ENTER -> {
                if (phaseTicks == 1) {
                    playBodySound(mc);
                }
                if (phaseTicks >= ENTER_BODY_TICKS) {
                    stop();
                }
            }
            default -> {
            }
        }
    }

    /** 每客户端 tick 都调（不只动画里）：EMF 的本地玩家模型锁还挂在落地后的几拍里。 */
    public static void tickEveryTick() {
        EmfGuard.tick(Minecraft.getInstance());
    }

    /** 「天堂制造」：天空的时间沿一条两头慢、中间快的曲线多走 HEAVEN_SPIN_TICKS 个 tick。 */
    private static void spinTheSky(Minecraft mc) {
        if (mc.level == null || heavenWindow <= 0) {
            return;
        }
        double x = Math.min(1.0, (double) totalTicks / heavenWindow);
        long wanted = Math.round(HEAVEN_SPIN_TICKS * heavenCurve(x));
        long extra = wanted - heavenOffset;
        if (extra != 0) {
            heavenOffset = wanted;
            mc.level.getLevelData().setDayTime(mc.level.getLevelData().getDayTime() + extra);
        }
    }

    /** 加速曲线的积分（0→1，0.2.13 的 jcraft-eoe 时间加速同款）：速度从 0 平滑升到最大再落回 0。 */
    private static double heavenCurve(double x) {
        double x2 = x * x;
        return (x2 - 1.0) * Math.sqrt(Math.max(0.0, 1.0 - x2)) + 1.0;
    }

    /** 服务器的时间包刚把天空拨回原样：加速窗口里就再把它拨回来。 */
    public static void skyTimeTold() {
        if (!heaven || heavenOffset == 0 || totalTicks > heavenWindow) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        mc.level.getLevelData().setDayTime(mc.level.getLevelData().getDayTime() + heavenOffset);
    }

    private static void enterPhase(Phase next) {
        phase = next;
        phaseTicks = 0;
        phaseEnteredNanos = System.nanoTime();
    }

    /** 镜头这一帧该在哪：没在播动画时返回 null。 */
    public static CameraFrame frame(float partialTick) {
        if (phase == Phase.IDLE) {
            return null;
        }
        float ft = phaseTicks + partialTick;
        switch (phase) {
            case EXIT_BODY: {
                float progress = Math.min(1.0F, ft / EXIT_BODY_TICKS);
                Vec3 top = anchorFeet.add(0.0, BODY_HEIGHT, 0.0);
                Vec3 pos = anchorEye.lerp(top, GtaMath.smoothStep(progress));
                float pitch = GtaMath.lerpFloat(Math.max(0.0F, anchorPitch), PITCH_DOWN, GtaMath.bodyLookProgress(progress));
                return new CameraFrame(pos, anchorYaw, pitch);
            }
            case EXIT_HOLD: {
                float progress = Math.min(1.0F, ft / BODY_HOLD_TICKS);
                return new CameraFrame(anchorFeet.add(0.0, BODY_HEIGHT + progress * GLIDE_HEIGHT, 0.0), anchorYaw, PITCH_DOWN);
            }
            case PULL:
                return shake(anchorFeet.add(0.0, pullAltitude(ft), 0.0), anchorYaw, PITCH_DOWN, SHAKE_PULL_FROM + ft);
            case TRAVEL:
                return shake(anchorFeet.add(0.0, pullAltitude(PULL_TICKS), 0.0), anchorYaw, PITCH_DOWN, SHAKE_TRAVEL + ft);
            case ARRIVE_MASK:
                return new CameraFrame(destFeet.add(0.0, TOP_ALTITUDE, 0.0), anchorYaw, PITCH_DOWN);
            case PUSH:
                return shake(destFeet.add(0.0, pushAltitude(ft), 0.0), anchorYaw, PITCH_DOWN, SHAKE_PUSH_FROM + ft);
            case ENTER_HOLD: {
                float progress = Math.min(1.0F, ft / BODY_HOLD_TICKS);
                return new CameraFrame(destFeet.add(0.0, BODY_HEIGHT + (1.0F - progress) * GLIDE_HEIGHT, 0.0), anchorYaw, PITCH_DOWN);
            }
            case ENTER: {
                Vec3 eye = enterEye != null ? enterEye : destFeet.add(0.0, 1.6, 0.0);
                float progress = Math.min(1.0F, ft / ENTER_BODY_TICKS);
                float look = GtaMath.bodyLookProgress(progress);
                Vec3 pos = destFeet.add(0.0, BODY_HEIGHT, 0.0).lerp(eye, GtaMath.smoothStep(progress));
                float yaw = GtaMath.lerpDegrees(anchorYaw, enterYaw, look);
                float pitch = GtaMath.lerpFloat(PITCH_DOWN, enterPitch, look);
                return new CameraFrame(pos, yaw, pitch);
            }
            default:
                return null;
        }
    }

    private static CameraFrame shake(Vec3 pos, float yaw, float pitch, float frameTick) {
        float[] offset = GtaMath.zoomShake(frameTick, 1.0F);
        return new CameraFrame(pos, yaw + offset[0], Mth.clamp(pitch + offset[1], -90.0F, 90.0F));
    }

    private static float pullAltitude(float ft) {
        if (ft < PULL_STAGE_1) {
            return 20.0F + (float) GtaMath.glideBetween(ft, 0.0F, PULL_STAGE_1, false) * GLIDE_HEIGHT;
        }
        if (ft < PULL_STAGE_2) {
            return 40.0F + (float) GtaMath.glideBetween(ft, PULL_STAGE_1, PULL_STAGE_2, false) * GLIDE_HEIGHT;
        }
        return TOP_ALTITUDE - GLIDE_HEIGHT + (float) GtaMath.glideBetween(ft, PULL_STAGE_2, PULL_TICKS, true) * GLIDE_HEIGHT;
    }

    private static float pushAltitude(float ft) {
        if (ft < PUSH_STAGE_1) {
            return 60.0F + (float) (1.0 - GtaMath.glideBetween(ft, 0.0F, PULL_STAGE_1, false)) * GLIDE_HEIGHT;
        }
        if (ft < PUSH_STAGE_2) {
            return 40.0F + (float) (1.0 - GtaMath.glideBetween(ft, PUSH_STAGE_1, PUSH_STAGE_2, false)) * GLIDE_HEIGHT;
        }
        return 20.0F + (float) (1.0 - GtaMath.glideBetween(ft, PUSH_STAGE_2, PUSH_TICKS, false)) * GLIDE_HEIGHT;
    }

    /** 白闪强度（0..1），留给屏幕叠加层画。 */
    public static float flashIntensity(float partialTick) {
        float ft = phaseTicks + partialTick;
        switch (phase) {
            case PULL:
                return Math.max(GtaMath.pulseAfter(ft, 0.0F), Math.max(GtaMath.pulseAfter(ft, PULL_STAGE_1), GtaMath.pulseAfter(ft, PULL_STAGE_2)));
            case PUSH:
                return Math.max(GtaMath.pulseAfter(ft, PUSH_STAGE_1), GtaMath.pulseAfter(ft, PUSH_STAGE_2));
            case ENTER_HOLD:
                return GtaMath.pulseAfter(ft, 0.0F);
            default:
                return 0.0F;
        }
    }

    public static void renderOverlay(GuiGraphics graphics) {
        float intensity = flashIntensity(0.0F);
        if (intensity <= 0.0F) {
            return;
        }
        int alpha = (int) (68.0F * intensity);
        if (alpha <= 0) {
            return;
        }
        graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), (alpha << 24) | 0xF5F5EB);
    }

    private static void snapshotEnterTarget(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player != null) {
            enterEye = player.getEyePosition();
            enterYaw = player.getYRot();
            enterPitch = player.getXRot();
        } else {
            enterEye = destFeet.add(0.0, 1.6, 0.0);
            enterYaw = anchorYaw;
            enterPitch = 0.0F;
        }
    }

    private static void saveLens(Minecraft mc) {
        if (!lensSaved) {
            lensSaved = true;
            savedCameraType = mc.options.getCameraType();
            savedInactivityLimit = mc.options.inactivityFpsLimit().get();
            savedSmartCull = mc.smartCull;
            savedHideGui = mc.options.hideGui;
        }
        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        mc.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
        mc.smartCull = false;
        mc.levelRenderer.needsUpdate();
    }

    private static void restoreLens(Minecraft mc) {
        if (!lensSaved) {
            return;
        }
        lensSaved = false;
        mc.options.inactivityFpsLimit().set(savedInactivityLimit);
        mc.options.setCameraType(savedCameraType);
        mc.options.hideGui = savedHideGui;
        mc.smartCull = savedSmartCull;
        mc.levelRenderer.needsUpdate();
    }

    private static void playStepSound(Minecraft mc, int[] atTicks) {
        for (int at : atTicks) {
            if (phaseTicks == at) {
                play(mc, SoundEvents.RESPAWN_ANCHOR_CHARGE, 1.0F, 0.43F);
                return;
            }
        }
    }

    private static void playTravelSound(Minecraft mc) {
        play(mc, SoundEvents.PORTAL_TRIGGER, 1.0F, 0.24F);
    }

    private static void playBodySound(Minecraft mc) {
        for (int i = 0; i < 3; ++i) {
            play(mc, SoundEvents.UI_TOAST_OUT, 0.8F, 0.5F);
        }
    }

    private static void play(Minecraft mc, SoundEvent sound, float pitch, float volume) {
        if (mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
        }
    }
}
