package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

/**
 * Scenario "disconnect": the real server's connection goes while a sandbox is being made, before the
 * sandbox took over. The client is to go with the real server as it does with no sandbox at all, and
 * nothing of the sandbox is to be left.
 *
 * <p>Run 1243, the user's real server: the connection died of a decoder error as the player was being
 * taken in, and the client, kept from disconnecting for the sandbox's sake, was left on a dead connection:
 * a sandbox was made ready and given up every tick, vanilla called {@code handleDisconnection} twice a
 * tick, and the game ran out of memory after two minutes.
 *
 * <p>Launched by hand like the "release" scenario ({@code selftest/release/launch.ps1} with this scenario
 * in the properties): it joins the local test server itself, and nothing of the launcher's markers or
 * commands is wanted. It writes its result file and closes the game.
 */
final class DisconnectTest implements SelfTestRun.Stage {
    /** Ticks before the game is asked to connect: mods open screens and reload resources of their own first. */
    private static final int GAME_READY_TICKS = 40;
    /** Ticks the sandbox made ready is waited for: it is begun three seconds after the join, and takes a moment to load. */
    private static final int READY_WAIT_TICKS = 400;
    /** Ticks the body may be in the air after the ready one is given up before the entry is asked for again. */
    private static final int BEGIN_WAIT_TICKS = 100;
    /** Ticks the client is given after the real connection went: vanilla's disconnect comes on the client's thread at once. */
    private static final int AFTER_TICKS = 60;

    private enum Part {
        JOIN, WORLD, READY, BEGIN, AFTER
    }

    private Part part = Part.JOIN;
    private int ticks;
    private String address = "";

    @Override
    public String name() {
        return "disconnect/" + part;
    }

    @Override
    public long timeoutMillis() {
        return 120_000L;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case JOIN -> {
                if (mc.level == null && mc.player == null && mc.getOverlay() == null && mc.screen != null && ticks >= GAME_READY_TICKS) {
                    address = run.address();
                    run.note("joining " + address + " with no marker and nothing of the launcher's");
                    ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(address),
                            new ServerData("Oleland disconnect test", address, ServerData.Type.OTHER), false, null);
                    go(Part.WORLD);
                }
            }
            case WORLD -> {
                if (mc.player != null && mc.level != null) {
                    go(Part.READY);
                } else if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("connect", false, "disconnected: " + JoinWorld.disconnectReason(screen));
                }
            }
            case READY -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    go(Part.BEGIN);
                } else if (ticks > READY_WAIT_TICKS) {
                    run.check("a-sandbox-is-ready", false,
                            "no sandbox was made ready " + ticks + " ticks after the join" + (ready == null ? "" : "; one is being made"));
                }
            }
            case BEGIN -> {
                // Not one made ready: the one begun from here is still being made, and cannot take over
                // before the real connection has gone.
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    SandboxSession.giveUpTheReadyOne();
                    return this;
                }
                if (SandboxSession.current() == null) {
                    boolean opened = SandboxManager.enter();
                    if (!opened && SandboxSession.lastFailure() != null) {
                        run.check("the-sandbox-is-being-made", false, "the sandbox could not be entered: " + SandboxSession.lastFailure());
                    }
                    // Not opened: the body is still falling, and the sandbox is begun once it stands.
                }
                SandboxSession open = SandboxSession.current();
                if (open == null) {
                    if (ticks > BEGIN_WAIT_TICKS) {
                        run.check("the-sandbox-is-being-made", false, "no sandbox was begun " + ticks + " ticks after the ready one was given up");
                    }
                    return this;
                }
                if (open.inCharge()) {
                    run.check("the-sandbox-has-not-taken-over", false, "the sandbox took over before the real server's connection went");
                }
                String remote = String.valueOf(mc.getConnection().getConnection().getRemoteAddress());
                run.note("the real server's connection is closed at " + remote + " with the sandbox on its way in");
                mc.getConnection().getConnection().disconnect(Component.literal("The real server is gone (self-test)"));
                go(Part.AFTER);
            }
            case AFTER -> {
                if (ticks < AFTER_TICKS) {
                    return this;
                }
                run.check("the-client-goes-with-the-real-server", mc.getConnection() == null && mc.level == null && mc.player == null,
                        "the client's connection is " + mc.getConnection() + ", its level " + mc.level + " and its player " + mc.player
                                + " " + ticks + " ticks after the real server's connection went");
                run.check("nothing-of-the-sandbox-is-left", SandboxSession.current() == null && SandboxSession.parked() == null,
                        "the sandbox on its way in is " + SandboxSession.current() + ", the one made ready " + SandboxSession.parked()
                                + " " + ticks + " ticks after the real server's connection went");
                run.check("the-game-is-at-the-disconnect-screen", mc.screen != null, "screen=" + mc.screen);
                return null;
            }
        }
        return this;
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }
}
