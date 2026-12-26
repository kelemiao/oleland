package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.compat.OlelandExitScreen;
import io.github.kelemiao.oleland.gta.GtaAnimation;
import io.github.kelemiao.oleland.heaven.HeavenAnimation;
import io.github.kelemiao.oleland.surge.SurgeEffect;
import io.github.kelemiao.oleland.timestop.TimeStopEffect;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * What the rest of the mod talks to: opens the sandbox around the player and closes it again.
 *
 * <p>Closing is only requested here and carried out at the end of the client tick, because it may be
 * requested from inside packet handling, where the player must not be moved about. The state is
 * IDLE → OPENING → ACTIVE → RETURNING → IDLE (天堂制造先在 SPINNING 里播完天空的时间加速，
 * 才走 OPENING). While OPENING the game goes on: the player plays the real
 * world until the sandbox is in charge. Whatever goes wrong while opening ends in IDLE with the real
 * world as it was. An entry may be asked for in mid-air: the body's motion goes on being told to the
 * real server until it comes to rest there. Derived from Simulatica's {@code WorkshopManager} (MIT,
 * Copyright (c) 2026 Ryan100C).
 */
public final class SandboxManager {
    public enum State {
        IDLE,
        /** 天堂制造：天空的时间正在加速，播完才真的去开沙盒。 */
        SPINNING,
        OPENING,
        ACTIVE,
        RETURNING
    }

    /**
     * How long the sandbox may take from being asked for to being in charge. The first time, the classes
     * of a world and a server still have to be loaded.
     */
    private static final long OPEN_TIMEOUT_NANOS = 60_000_000_000L;

    private static State state = State.IDLE;
    private static boolean returnRequested;
    /** GTA 退场：镜头正飞在天上，等它到了真实世界身体的正上方才真正切回真实世界。 */
    private static boolean exitFlight;

    private SandboxManager() {
    }

    public static State state() {
        return state;
    }

    /** Whether the player is in the sandbox, or on the way in or out. */
    public static boolean isActive() {
        return state != State.IDLE;
    }

    /**
     * Whether an entry is waiting: the sandbox is opened at once from wherever the player is, on the
     * ground or in the air, see {@link #enter}. Kept for the self-test.
     */
    public static boolean isEntryWaiting() {
        return false;
    }

    /** There is no entry that waits, so there is nothing to take back. Kept for the self-test. */
    public static boolean cancelEntry() {
        return false;
    }

    /** The open session, or {@code null}. While opening, it exists although the sandbox is not in charge yet. */
    public static SandboxSession session() {
        return SandboxSession.current();
    }

    /**
     * Opens the sandbox around the player, of every chunk the client has around them, see
     * {@code SandboxSession.beginTakeIn}.
     *
     * @return whether the sandbox is on its way in; if not, the player has been told why. The game goes
     *         on meanwhile, and the sandbox is in charge from the end of a tick on, see {@link #tick()}. A
     *         player in mid-air may ask for the sandbox too: the body's own motion goes on being told to
     *         the real server until it comes to rest there.
     */
    public static boolean enter() {
        Minecraft mc = Minecraft.getInstance();
        if (state != State.IDLE) {
            feedback("oleland.message.already_open");
            return false;
        }
        if (mc.player == null || mc.getConnection() == null) {
            feedback("oleland.message.not_in_world");
            return false;
        }
        // 单人存档（自带整合服务器）不需要飞行检查：个人存档里任何情况都能开沙盒。多人服务器才检查——
        // 留在真实服务器的肉体由 BodyMotion 模拟，滑翔或半空悬停的玩家无法被模拟得对。
        if (!mc.hasSingleplayerServer()) {
            // A body left gliding is not one the real server can be told about rightly: what the client is
            // told to put back on leaving does not fit what the server last heard of it. Landing comes first.
            if (mc.player.isFallFlying() || mc.player.isAutoSpinAttack()) {
                feedback("oleland.message.no_gliding");
                return false;
            }
            // 真实玩家正在飞行（创造飞行悬空）时不能进入：留在真实服务器的肉体无法由 BodyMotion 模拟，
            // 会一直悬停在半空，被服务器当成飞行中的玩家。普通跳跃与下落仍由 BodyMotion 接管。
            if (!mc.player.isSpectator() && mc.player.getAbilities().flying && !mc.player.onGround()) {
                feedback("oleland.message.flying");
                return false;
            }
        }

        SandboxSession.clearFailure();
        OlelandConfig.Animation animation = OlelandConfig.animation();
        if (animation == OlelandConfig.Animation.HEAVEN) {
            // 天堂制造：先把屏幕上的天空放快（15 秒，走 10 个昼夜，并放 BGM），播完由 tick() 接着去开沙盒。
            state = State.SPINNING;
            HeavenAnimation.begin(true);
            return true;
        }
        if (animation == OlelandConfig.Animation.SURGE) {
            SurgeEffect.warm(mc);
        } else if (animation == OlelandConfig.Animation.TIMESTOP) {
            // 现在就把时停后处理链预热好，接管触发时第一帧不再现场编译着色器。
            TimeStopEffect.warm(mc);
        } else if (animation.cameraFlight()) {
            GtaAnimation.beginEnter(mc.player);
        }
        return openTheSandbox();
    }

    /** 真的动手开沙盒（接管由 tick() 看着到账）。 */
    private static boolean openTheSandbox() {
        SandboxSession.clearFailure();
        state = State.OPENING;
        try {
            SandboxSession.open();
        } catch (RuntimeException | Error failure) {
            SandboxSession.fail(failure);
        }
        if (!SandboxSession.isActive()) {
            state = State.IDLE;
            GtaAnimation.stop();
            entryFailed();
            return false;
        }
        // On its way in. The real world stays on the screen and goes on until the sandbox is in charge,
        // which tick() sees to.
        return true;
    }

    /** Closes the sandbox at the end of the current client tick and puts the player back as the body. */
    public static void requestReturn() {
        if (state == State.ACTIVE || state == State.OPENING) {
            returnRequested = true;
        }
    }

    /** Call once per client tick. */
    public static void tick() {
        GtaAnimation.tick();
        // Must run whether or not a return is pending: it is what sees to servers stopping in the background.
        // A failure in driving the entry is the entry's to end, and leaving is asked for here, so that it
        // is carried out below in this same tick and not put off by what made it necessary.
        SandboxSession session = SandboxSession.current();
        try {
            SandboxSession.tick();
        } catch (RuntimeException | Error failure) {
            if (session == null || session.isReturning()) {
                throw failure;
            }
            fail("drive the sandbox", failure);
            returnRequested = true;
        }

        if (session != null && session.replacingWorld()) {
            returnRequested = false;
            exitFlight = false;
            GtaAnimation.stop();
            performReturn(session);
            return;
        }

        if (state == State.SPINNING) {
            // 天堂制造：天空加速的那段里什么都不做，播完才去开沙盒；这中间下了线就作罢。
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) {
                state = State.IDLE;
                HeavenAnimation.stop();
                return;
            }
            if (HeavenAnimation.running()) {
                return;
            }
            openTheSandbox();
            return;
        }

        if (state == State.OPENING) {
            session = SandboxSession.current();
            if (session != null && session.inCharge()) {
                state = State.ACTIVE;
                // 沙盒接管、场景被“冻结”的这一刻：仿 JOJO 时停表现；GTA 动画到这一刻才开始往下落。
                OlelandConfig.Animation animation = OlelandConfig.animation();
                if (animation == OlelandConfig.Animation.SURGE) {
                    SurgeEffect.begin(false);
                } else if (animation == OlelandConfig.Animation.TIMESTOP) {
                    TimeStopEffect.trigger();
                } else if (animation.cameraFlight()) {
                    GtaAnimation.noteInCharge();
                }
            } else if (session == null) {
                state = State.IDLE;
                GtaAnimation.stop();
                entryFailed();
            } else if (session.openedNanos() != 0 && System.nanoTime() - session.openedNanos() > OPEN_TIMEOUT_NANOS) {
                SandboxSession.fail(new IllegalStateException("The sandbox was not in charge after "
                        + OPEN_TIMEOUT_NANOS / 1_000_000_000L + " s"));
                returnRequested = true;
            }
        }

        // GTA 退场：镜头在沙盒里升起、飞到本体上方，到地方才真正切回真实世界。
        if (exitFlight) {
            if (!GtaAnimation.arrived() && !returnRequested) {
                return;
            }
            returnRequested = false;
            exitFlight = false;
            performReturn(SandboxSession.current());
            return;
        }

        if (!returnRequested || (state != State.ACTIVE && state != State.OPENING)) {
            return;
        }
        returnRequested = false;
        session = SandboxSession.current();
        if (session == null) {
            state = State.IDLE;
            GtaAnimation.stop();
            return;
        }

        if (state == State.ACTIVE && session.inCharge() && OlelandConfig.animation().cameraFlight()) {
            Minecraft mc = Minecraft.getInstance();
            SandboxSession.Stance body = session.body();
            if (mc.player != null && body != null) {
                GtaAnimation.beginExit(mc.player, new Vec3(body.x(), body.y(), body.z()));
                if (mc.screen instanceof OlelandExitScreen) {
                    mc.setScreen(null);
                }
                state = State.RETURNING;
                exitFlight = true;
                return;
            }
        }

        performReturn(session);
    }

    /** 真正切回真实世界并把玩家放回身体那里（时停与 GTA 两种退场共用）。 */
    private static void performReturn(SandboxSession session) {
        if (session == null) {
            state = State.IDLE;
            GtaAnimation.stop();
            return;
        }
        // Why the entry came to nothing, if it did; leaving may put its own failure in its place.
        Throwable entryFailure = SandboxSession.lastFailure();
        boolean inCharge = session.inCharge();
        boolean replacingWorld = session.replacingWorld();
        state = State.RETURNING;
        try {
            session.returnToRemote();
        } catch (RuntimeException failure) {
            SandboxSession.fail(failure);
        }
        if (SandboxSession.isActive()) {
            // Leaving failed and the sandbox is still there to be left later.
            state = inCharge ? State.ACTIVE : State.OPENING;
            Throwable failure = SandboxSession.lastFailure();
            OlelandClient.LOGGER.error("Could not leave the sandbox", failure == null ? new IllegalStateException("unknown reason") : failure);
            feedback("oleland.message.return_failed", failure == null ? "unknown reason" : failure.getMessage());
            GtaAnimation.stop();
        } else {
            state = State.IDLE;
            if (!inCharge) {
                // It was given up before it ever was in charge: the player has to know why nothing happened.
                if (SandboxSession.lastFailure() == null) {
                    SandboxSession.fail(entryFailure);
                }
                GtaAnimation.stop();
                entryFailed();
            } else if (replacingWorld) {
                // Vanilla owns the new dimension and its loading screen.
                return;
            } else if (OlelandConfig.animation() == OlelandConfig.Animation.SURGE) {
                SurgeEffect.begin(true);
            } else if (OlelandConfig.animation() == OlelandConfig.Animation.TIMESTOP) {
                // 回到真实世界、时间重新流动：时停回落表现（音效 + 后处理 + 黑边）。
                TimeStopEffect.triggerExit();
            } else if (OlelandConfig.animation() == OlelandConfig.Animation.HEAVEN) {
                // 天堂制造：回到真实世界，屏幕上的天空再按同一条曲线加速一次（只走 1 个昼夜，不放 BGM）。
                HeavenAnimation.begin(false);
            } else if (OlelandConfig.animation().cameraFlight() && GtaAnimation.arrived()) {
                // GTA：回到真实世界，镜头还在天上——对准本体的位置降下去。
                GtaAnimation.startArrival(Minecraft.getInstance().player);
            }
        }
    }

    /**
     * The real server went away before the sandbox took over: what was being made or kept of it is given
     * up, and vanilla's disconnect goes on to take the client with it. Call on the client thread.
     */
    public static void abandonTheEntry() {
        SandboxSession session = SandboxSession.current();
        if (session == null || session.inCharge()) {
            return;
        }
        state = State.IDLE;
        returnRequested = false;
        GtaAnimation.stop();
        SandboxSession.giveUpTheEntry();
    }

    /** Says why the sandbox could not be opened, and tells the player. */
    private static void entryFailed() {
        Throwable failure = SandboxSession.lastFailure();
        fail("open the sandbox", failure == null ? new IllegalStateException("unknown reason") : failure);
        feedback("oleland.message.enter_failed", failure == null ? "unknown reason" : failure.getMessage());
    }

    private static void fail(String what, Throwable failure) {
        SandboxSession.fail(failure);
        OlelandClient.LOGGER.error("Could not {}", what, failure);
    }

    private static void feedback(String key, Object... args) {
        SandboxSession.notifyLocal(Component.translatable(key, args));
    }
}
