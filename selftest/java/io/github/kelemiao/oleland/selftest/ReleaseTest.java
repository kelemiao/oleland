package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;

/**
 * A sandbox made ready, taken and left once, on a server that has not got tags the vanilla world is
 * read against, in a game that no launcher started: for a release jar, which is to be tried as a
 * player runs it and not only in the development client. The first jar given to a player could not
 * make a sandbox on their server, and no run in the development client had shown it.
 *
 * <p>Nothing of what the launcher does for the other scenarios is wanted: the game is started by hand
 * with {@link SelfTest#PROPERTIES_FILE} in its directory, {@code scenario=release} and {@code port} of
 * the test server in it, and it joins that server by itself. Nothing is placed in the world and the
 * player needs no rights on the server. So this runs in any installation: with other mods and their
 * configurations around the mod, under another Java runtime, with the jar remapped as players get it.
 *
 * <p>The server is made out to lack the tags by {@link ServerWithoutTags} as soon as the world is there,
 * and from then on it is what every {@code sandbox} run checks of a sandbox: it is made although the
 * server has not got them, what it read stays out of the game's registries, and its data is whole.
 */
final class ReleaseTest implements Stage {
    /** Ticks before the game is asked to connect: mods open screens and reload resources of their own first. */
    private static final int GAME_READY_TICKS = 60;
    /** Ticks in the world before the sandbox is waited for: the world is still arriving, and has the first claim on the machine. */
    private static final int SETTLE_TICKS = 40;
    /** Ticks the sandbox may take to be made ready: three seconds after the join it is begun, and the first one is slow. */
    private static final int READY_WAIT_TICKS = 60 * 20;
    /** Ticks the sandbox may take from the key to being in charge. */
    private static final int OPEN_WAIT_TICKS = 30 * 20;
    private static final int IN_SANDBOX_TICKS = 10;
    private static final int LEAVE_WAIT_TICKS = 30 * 20;
    private static final int BACK_TICKS = 20;
    private static final long PART_TIMEOUT_MILLIS = 240_000L;

    private enum Part {
        WAIT_FOR_GAME,
        WAIT_FOR_WORLD,
        SETTLE,
        WAIT_FOR_READY,
        ENTERING,
        IN_SANDBOX,
        LEAVING,
        BACK
    }

    private final String host;
    private final int port;
    private Part part = Part.WAIT_FOR_GAME;
    private int partTicks;
    private ClientPacketListener realListener;
    private LocalPlayer realPlayer;
    private ClientLevel realLevel;
    private long askedAt;

    ReleaseTest(SelfTestProperties properties) {
        this.host = properties.host();
        this.port = properties.port();
    }

    @Override
    public String name() {
        return "release/" + part.name();
    }

    @Override
    public long timeoutMillis() {
        return PART_TIMEOUT_MILLIS;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case WAIT_FOR_GAME -> {
                if (mc.level == null && mc.player == null && mc.getOverlay() == null && mc.screen != null && partTicks >= GAME_READY_TICKS) {
                    String address = host + ":" + port;
                    run.note("joining " + address + " in a game with " + FabricLoader.getInstance().getAllMods().size() + " mods, mod version "
                            + FabricLoader.getInstance().getModContainer("oleland").map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("?"));
                    ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(address),
                            new ServerData("Oleland release test", address, ServerData.Type.OTHER), false, null);
                    part = Part.WAIT_FOR_WORLD;
                    partTicks = 0;
                }
            }
            case WAIT_FOR_WORLD -> {
                if (mc.player != null && mc.level != null) {
                    // The server's tags arrived before the player did, and no sandbox is made for another three seconds.
                    realListener = mc.getConnection();
                    realPlayer = mc.player;
                    realLevel = mc.level;
                    ServerWithoutTags.make(run, true);
                    part = Part.SETTLE;
                    partTicks = 0;
                } else if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("connect", false, "disconnected: " + JoinWorld.disconnectReason(screen));
                }
            }
            case SETTLE -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks >= SETTLE_TICKS) {
                    part = Part.WAIT_FOR_READY;
                    partTicks = 0;
                }
            }
            case WAIT_FOR_READY -> {
                JoinWorld.requireInWorld(mc, run);
                SandboxSession ready = SandboxSession.parked();
                if (ready == null || !ready.isReady()) {
                    if (partTicks > READY_WAIT_TICKS) {
                        run.check("sandbox-made-ready", false, "no sandbox was made ready in " + partTicks + " ticks: "
                                + (ready == null ? "none is being made" : "one is, and its server is "
                                + (ready.server() == null ? "not started yet" : "started with " + ready.server().getPlayerCount() + " player(s)"))
                                + "; " + SandboxSession.lastFailure());
                    }
                    break;
                }
                run.check("sandbox-made-ready", true, "one has been made ready " + partTicks + " ticks after the join, although the server has not got "
                        + String.join(", ", "the tags the vanilla world is read against") + "; its server is up with " + ready.server().getPlayerCount()
                        + " player(s)");
                ServerWithoutTags.stillLacking(run, "tags-stay-apart-when-ready");
                ServerWithoutTags.hasWhatTheVanillaWorldNeeds(ready.server(), run, "sandbox-has-what-vanilla-needs-when-ready");
                part = Part.ENTERING;
                partTicks = 0;
            }
            case ENTERING -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks == 1) {
                    boolean asked = SandboxManager.enter();
                    run.check("sandbox-asked-for", asked || SandboxManager.isEntryWaiting(),
                            "asked for " + (asked ? "" : "and waiting for the body to stand; ") + "the failure noted: " + SandboxSession.lastFailure());
                    askedAt = System.nanoTime();
                }
                if (!SandboxManager.isActive()) {
                    run.check("sandbox-opens", false, "nothing is on its way " + partTicks + " ticks after the key: " + SandboxSession.lastFailure());
                }
                if (SandboxManager.state() == SandboxManager.State.ACTIVE) {
                    run.check("sandbox-opens", true, "the sandbox is in charge " + (System.nanoTime() - askedAt) / 1_000_000L + " ms after the key");
                    part = Part.IN_SANDBOX;
                    partTicks = 0;
                }
            }
            case IN_SANDBOX -> {
                if (partTicks < IN_SANDBOX_TICKS) {
                    break;
                }
                SandboxServer server = SandboxSession.current().server();
                run.check("same-world", mc.level == realLevel && mc.player == realPlayer && mc.getConnection() == realListener
                        && mc.getSingleplayerServer() == null && mc.screen == null, "level is the real one=" + (mc.level == realLevel)
                        + ", player=" + (mc.player == realPlayer) + ", listener=" + (mc.getConnection() == realListener) + ", screen=" + mc.screen);
                ServerWithoutTags.stillLacking(run, "tags-stay-apart-in-charge");
                ServerWithoutTags.hasWhatTheVanillaWorldNeeds(server, run, "sandbox-has-what-vanilla-needs-in-charge");
                SandboxManager.requestReturn();
                part = Part.LEAVING;
                partTicks = 0;
            }
            case LEAVING -> {
                JoinWorld.requireInWorld(mc, run);
                if (!SandboxManager.isActive()) {
                    part = Part.BACK;
                    partTicks = 0;
                } else if (partTicks > LEAVE_WAIT_TICKS) {
                    run.check("sandbox-leaves", false, "still in the sandbox " + partTicks + " ticks after leaving was asked for: " + SandboxSession.lastFailure());
                }
            }
            case BACK -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks < BACK_TICKS) {
                    break;
                }
                run.check("back-in-the-real-world", mc.level == realLevel && mc.player == realPlayer && mc.getConnection() == realListener
                        && mc.getSingleplayerServer() == null && mc.screen == null && !SandboxManager.isActive(), "level is the real one="
                        + (mc.level == realLevel) + ", player=" + (mc.player == realPlayer) + ", listener=" + (mc.getConnection() == realListener)
                        + ", screen=" + mc.screen + ", state=" + SandboxManager.state());
                ServerWithoutTags.stillLacking(run, "tags-stay-apart-after");
                run.note("the sandbox was made, taken and left in " + partTicks + " ticks of the last part; the failure noted: " + SandboxSession.lastFailure());
                return null;
            }
        }
        return this;
    }
}
