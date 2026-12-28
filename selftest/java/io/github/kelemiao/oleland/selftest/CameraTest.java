package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;

/**
 * Scenario "camera": a client-side camera such as Tweakeroo's soul-out view must not be restored after
 * it was switched off while the sandbox was open.
 */
final class CameraTest implements Stage {
    private static final int PREPARE_TICKS = 20;
    private static final int INSIDE_TICKS = 10;
    private static final int WAIT_TICKS = 400;
    private static final long TIMEOUT_MILLIS = 120_000L;

    private enum Part {
        PREPARE, ENTER, INSIDE, LEAVING
    }

    private Part part = Part.PREPARE;
    private int ticks;
    private Entity clientCamera;

    @Override
    public String name() {
        return "camera/" + part;
    }

    @Override
    public long timeoutMillis() {
        return TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case PREPARE -> {
                if (ticks < PREPARE_TICKS) {
                    return this;
                }
                clientCamera = new ArmorStand(mc.level, mc.player.getX() + 3.0, mc.player.getY() + 8.0,
                        mc.player.getZ());
                clientCamera.setNoGravity(true);
                mc.setCameraEntity(clientCamera);
                run.check("client-camera-installed", mc.getCameraEntity() == clientCamera,
                        "camera=" + mc.getCameraEntity());
                SandboxManager.enter();
                go(Part.ENTER);
            }
            case ENTER -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    go(Part.INSIDE);
                } else if (ticks > WAIT_TICKS) {
                    run.check("sandbox-entered", false,
                            "the sandbox did not take charge: current=" + open + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case INSIDE -> {
                if (ticks < INSIDE_TICKS) {
                    return this;
                }
                mc.setCameraEntity(mc.player);
                run.check("client-camera-switched-off", mc.getCameraEntity() == mc.player,
                        "camera=" + mc.getCameraEntity());
                SandboxManager.requestReturn();
                go(Part.LEAVING);
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    Entity camera = mc.getCameraEntity();
                    run.check("client-camera-not-restored", camera == mc.player,
                            "the screen is still attached to the client-owned camera " + camera + " instead of the player "
                                    + mc.player);
                    run.note("after leaving with the client-owned camera switched off, the camera is "
                            + (camera == mc.player ? "the player" : camera));
                    return null;
                }
                if (ticks > WAIT_TICKS) {
                    run.check("sandbox-left", false, "the sandbox did not finish leaving: state="
                            + SandboxManager.state() + ", current=" + SandboxSession.current());
                }
            }
        }
        return this;
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }
}
