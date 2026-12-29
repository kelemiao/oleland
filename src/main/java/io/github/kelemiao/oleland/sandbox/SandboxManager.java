package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.compat.OlelandExitScreen;
import io.github.kelemiao.oleland.gta.GtaAnimation;
import io.github.kelemiao.oleland.heaven.HeavenAnimation;
import io.github.kelemiao.oleland.surge.SurgeEffect;
import io.github.kelemiao.oleland.timestop.TimeStopEffect;
import io.github.kelemiao.oleland.kernel.SessionLifecycle;
import io.github.kelemiao.oleland.kernel.SessionLifecycle.Action;
import io.github.kelemiao.oleland.kernel.SessionLifecycle.Status;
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

    private static final SessionLifecycle lifecycle = new SessionLifecycle();

    private SandboxManager() {
    }

    /** Run on the render thread after initial resources are ready, before a world is entered. */
    public static void warmEntry(Minecraft mc) {
        // Only initialise classes whose static state is independent of the world.
        // Player, terrain and packet state must still be captured on the actual handoff tick.
        try {
            var lookup = java.lang.invoke.MethodHandles.lookup();
            for (Class<?> type : new Class<?>[]{PlayerState.class, WorldState.class, WorldUndo.class,
                    DeferredPackets.class, SandboxAdvancements.class, SandboxEdges.class}) {
                lookup.ensureInitialized(type);
            }
        } catch (IllegalAccessException ex) {
            OlelandClient.LOGGER.warn("Could not preload sandbox state classes", ex);
        }
        // Retain the entry-time warm call as a fast cache check after a setting/resource change.
        var animation = OlelandConfig.animation();
        if (animation == OlelandConfig.Animation.SURGE) SurgeEffect.warm(mc);
        else if (animation == OlelandConfig.Animation.TIMESTOP) TimeStopEffect.warm(mc);
    }

    public static State state() {
        return switch (lifecycle.phase()) {
            case IDLE -> State.IDLE;
            case SPINNING -> State.SPINNING;
            case OPENING -> State.OPENING;
            case ACTIVE -> State.ACTIVE;
            case EXIT_FLIGHT, RETURNING -> State.RETURNING;
        };
    }

    /** Whether the player is in the sandbox, or on the way in or out. */
    public static boolean isActive() {
        return lifecycle.phase() != SessionLifecycle.Phase.IDLE;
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
    public static boolean enter() {return enter(null);}
    private static NativeDimensionPlan.Grant requestedDimension;
    /** Explicit one-shot user command, never a standing permission for the next wire or world. */
    public static boolean enterDimensionSnapshot() {
        Minecraft mc=Minecraft.getInstance();
        if(mc.level==null || !NativeDimensionPlan.requiresChoice(mc.level)) {feedback("oleland.message.dimension_normal");return false;}
        feedback("oleland.message.dimension_snapshot",mc.level.dimension().identifier());
        return enter(NativeDimensionPlan.request(mc));
    }
    private static boolean enter(NativeDimensionPlan.Grant grant) {
        Minecraft mc = Minecraft.getInstance();
        if(IndependentExperiment.busy()){
            feedback("oleland.independent.active");
            return false;
        }
        if (isActive()) {
            feedback("oleland.message.already_open");
            return false;
        }
        if (mc.player == null || mc.getConnection() == null) {
            feedback("oleland.message.not_in_world");
            return false;
        }
        if(NativeDimensionPlan.requiresChoice(mc.level) && (grant==null || !grant.owns(mc))) {
            feedback("oleland.message.dimension_choice");return false;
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
        if (animation == OlelandConfig.Animation.SURGE) {
            SurgeEffect.warm(mc);
        } else if (animation == OlelandConfig.Animation.TIMESTOP) {
            // 现在就把时停后处理链预热好，接管触发时第一帧不再现场编译着色器。
            TimeStopEffect.warm(mc);
        } else if (animation.cameraFlight()) {
            GtaAnimation.beginEnter(mc.player);
        }
        Action start = lifecycle.begin(animation == OlelandConfig.Animation.HEAVEN);
        if (start == Action.NONE) return false;
        requestedDimension=grant;
        if (start == Action.START_SPIN) {
            HeavenAnimation.begin(true);
            return true;
        }
        return openTheSandbox();
    }

    /** 真的动手开沙盒（接管由 tick() 看着到账）。 */
    private static boolean openTheSandbox() {
        SandboxSession.clearFailure();
        try {
            var request=requestedDimension;requestedDimension=null;
            SandboxSession.open(request);
        } catch (RuntimeException | Error failure) {
            SandboxSession.fail(failure);
        }
        if (lifecycle.opened(SandboxSession.isActive()) == Action.ENTRY_FAILED) {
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
        lifecycle.requestReturn();
    }

    /** Always pump the session, including idle ticks which retire old servers. */
    public static void tick() {
        GtaAnimation.tick();
        SandboxSession previous = SandboxSession.current();
        boolean failed = false;
        try {
            SandboxSession.tick();
        } catch (RuntimeException | Error failure) {
            if (previous == null || previous.isReturning()) throw failure;
            fail("drive the sandbox", failure);
            failed = true;
        }

        // World replacement belongs to the session that received the packet.
        SandboxSession current = SandboxSession.current();
        Status status = previous != null && previous.replacingWorld() ? Status.REPLACING_WORLD
                : current == null ? Status.MISSING : current.entryReady() ? Status.IN_CHARGE : Status.PREPARING;
        Minecraft mc = Minecraft.getInstance();
        long started = status == Status.PREPARING ? current.openedNanos() : 0;
        Action action = lifecycle.advance(status, started == 0 ? 0 : System.nanoTime() - started,
                mc.player != null && mc.level != null,
                lifecycle.phase() == SessionLifecycle.Phase.SPINNING && HeavenAnimation.running(),
                lifecycle.phase() == SessionLifecycle.Phase.EXIT_FLIGHT && GtaAnimation.arrived(), failed);
        switch (action) {
            case STOP_SPIN -> HeavenAnimation.stop();
            case OPEN -> {
                openTheSandbox();
                return;
            }
            case ENTRY_FAILED -> {
                GtaAnimation.stop();
                entryFailed();
            }
            case ACTIVATE -> activateEffects();
            case TIMEOUT -> {
                SandboxSession.fail(new IllegalStateException("The sandbox was not in charge after "
                        + SessionLifecycle.OPEN_TIMEOUT_NANOS / 1_000_000_000L + " s"));
                performReturn(current);
                return;
            }
            case REPLACE_WORLD -> {
                GtaAnimation.stop();
                performReturn(previous);
                return;
            }
            case RETURN -> {
                performReturn(current);
                return;
            }
            case NONE -> { }
            default -> throw new IllegalStateException("Unexpected tick action " + action);
        }

        if (!lifecycle.returnPending()) return;
        current = SandboxSession.current();
        SandboxSession.Stance body = current != null && current.entryReady() && mc.player != null
                && OlelandConfig.animation().cameraFlight() ? current.body() : null;
        switch (lifecycle.drainReturn(current != null, body != null)) {
            case BEGIN_FLIGHT -> {
                GtaAnimation.beginExit(mc.player, new Vec3(body.x(), body.y(), body.z()));
                if (mc.screen instanceof OlelandExitScreen) mc.setScreen(null);
            }
            case RETURN -> performReturn(current);
            case LOST -> GtaAnimation.stop();
            case NONE -> { }
            default -> throw new IllegalStateException("Unexpected return action");
        }
    }

    private static void activateEffects() {
        OlelandConfig.Animation animation = OlelandConfig.animation();
        if (animation == OlelandConfig.Animation.SURGE) {
            SurgeEffect.begin(false);
        } else if (animation == OlelandConfig.Animation.TIMESTOP) {
            TimeStopEffect.trigger();
        } else if (animation.cameraFlight()) {
            GtaAnimation.noteInCharge();
        }
    }

    /** 真正切回真实世界并把玩家放回身体那里（时停与 GTA 两种退场共用）。 */
    private static void performReturn(SandboxSession session) {
        if (session == null) {
            lifecycle.abandon();
            GtaAnimation.stop();
            return;
        }
        // Why the entry came to nothing, if it did; leaving may put its own failure in its place.
        Throwable entryFailure = SandboxSession.lastFailure();
        boolean inCharge = session.inCharge();
        boolean replacingWorld = session.replacingWorld();
        try {
            session.returnToRemote();
        } catch (RuntimeException failure) {
            SandboxSession.fail(failure);
        }
        boolean stillPresent = SandboxSession.isActive();
        lifecycle.returned(stillPresent, inCharge);
        if (stillPresent) {
            // Leaving failed and the sandbox is still there to be left later.
            Throwable failure = SandboxSession.lastFailure();
            OlelandClient.LOGGER.error("Could not leave the sandbox", failure == null ? new IllegalStateException("unknown reason") : failure);
            feedback("oleland.message.return_failed", failure == null ? "unknown reason" : failure.getMessage());
            GtaAnimation.stop();
        } else {
            if (!inCharge) {
                // It was given up before it ever was in charge: the player has to know why nothing happened.
                if (SandboxSession.lastFailure() == null) {
                    SandboxSession.fail(entryFailure);
                }
                GtaAnimation.stop();
                if (SandboxSession.lastFailure() != null) entryFailed();
                return;
            }
            if (replacingWorld) {
                // Vanilla owns the new dimension and its loading screen.
                return;
            }
            SandboxHud.returned();
            if (OlelandConfig.animation() == OlelandConfig.Animation.SURGE) {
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
        lifecycle.abandon();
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
