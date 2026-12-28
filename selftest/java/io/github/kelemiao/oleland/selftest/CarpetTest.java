package io.github.kelemiao.oleland.selftest;

import carpet.CarpetServer;
import carpet.CarpetSettings;
import carpet.network.CarpetClient;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * Checks that a Carpet installed like any other mod (the development environment adds it as a
 * normal runtime dependency, not inside Oleland's jar) is available inside the sandbox with the
 * same commands and abilities as in a singleplayer world, while the real connection never sees
 * Carpet's commands or state and a later sandbox starts fresh.
 */
final class CarpetTest implements Stage {
    private static final String[] COMMAND_ROOTS = {
            "carpet", "player", "script", "log", "info", "distance", "perimeterinfo",
            "draw", "track", "counter", "spawn", "profile"
    };
    /** /counter is gated by Carpet's hopperCounters rule, which is false at login. */
    private static final String[] CLIENT_DEFAULT_ROOTS = {
            "carpet", "player", "script", "log", "info", "distance", "perimeterinfo",
            "draw", "track", "spawn", "profile"
    };

    private enum Part {
        READY, ENTERING, APPLY_RULE, COUNTER_CMD, PLAYER_SPAWN, SCRIPT_RUN, TICK_RATE, LEAVING, CHECK_REAL,
        WAIT_NEXT, ENTERING_AGAIN, APPLY_RULE_AGAIN, FAKE_AGAIN, LEAVING_AGAIN
    }

    private Part part = Part.READY;
    private int partTicks;
    private SandboxServer firstServer;
    private SandboxServer secondServer;
    private Object firstScriptServer;
    private Object secondScriptServer;
    private int chatBeforeScript;
    private int chatBeforeCounter;
    private boolean ruleApplied;
    private boolean fakeSpawned;
    private boolean scriptRan;
    private boolean tickRateSet;
    private boolean secondRuleApplied;
    private boolean secondFakeSpawned;

    @Override
    public String name() {
        return "carpet/" + part;
    }

    @Override
    public long timeoutMillis() {
        return 240_000L;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case READY -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    run.check("carpet-never-on-real-server", CarpetServer.minecraft_server == null
                                    || CarpetServer.minecraft_server instanceof SandboxServer,
                            "CarpetServer.minecraft_server is not a sandbox server: " + CarpetServer.minecraft_server);
                    run.check("carpet-script-never-on-real-server", CarpetServer.scriptServer == null
                                    || CarpetServer.minecraft_server == ready.server(),
                            "CarpetServer.scriptServer is not tied to the parked sandbox: " + CarpetServer.scriptServer
                                    + ", parked=" + ready.server());
                    run.check("outside-default-rule", CarpetSettings.maxEntityCollisions == 0
                                    && ruleString("maxEntityCollisions").equals("0"),
                            "maxEntityCollisions=" + CarpetSettings.maxEntityCollisions
                                    + ", settings rule=" + ruleString("maxEntityCollisions"));
                    run.check("outside-real-tree-has-no-carpet", !hasCommand(mc, "carpet") && !hasCommand(mc, "player")
                                    && !hasCommand(mc, "script"), "the real server's command tree has: " + describeCommands(mc));
                    boolean opened = SandboxManager.enter();
                    run.check("carpet-sandbox-asked-for", opened || SandboxSession.current() != null,
                            "opened=" + opened + ", failure=" + SandboxSession.lastFailure());
                    go(Part.ENTERING);
                } else if (partTicks > 400) {
                    run.check("carpet-sandbox-ready", false, "no sandbox was ready in " + partTicks + " ticks");
                }
            }
            case ENTERING -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    firstServer = open.server();
                    run.check("carpet-server-is-sandbox", CarpetServer.minecraft_server == firstServer,
                            "CarpetServer.minecraft_server=" + CarpetServer.minecraft_server + ", sandbox=" + firstServer);
                    run.check("carpet-settings-attached", CarpetServer.settingsManager != null, "settings manager missing");
                    firstScriptServer = CarpetServer.scriptServer;
                    run.check("carpet-script-server-running", firstScriptServer != null, "no CarpetScriptServer");
                    run.check("carpet-commands-on-sandbox", hasAllSandboxRoots(firstServer),
                            "sandbox command roots missing: " + describeSandboxRoots(firstServer));
                    run.check("carpet-commands-in-client-tree", hasAllClientRoots(mc),
                            "client command tree missing: " + describeCommands(mc));
                    run.check("carpet-client-shapes-renderer", CarpetClient.shapes != null,
                            "Carpet's client shapes renderer is " + CarpetClient.shapes);
                    send(mc, "carpet maxEntityCollisions 5");
                    send(mc, "carpet hopperCounters true");
                    go(Part.APPLY_RULE);
                } else if (partTicks > 300) {
                    run.check("carpet-sandbox-in-charge", false, "not in charge after " + partTicks + " ticks: "
                            + SandboxSession.lastFailure());
                }
            }
            case APPLY_RULE -> {
                if (CarpetSettings.maxEntityCollisions == 5 && CarpetSettings.hopperCounters) {
                    ruleApplied = true;
                    run.check("carpet-rule-applied-in-sandbox", ruleString("maxEntityCollisions").equals("5"),
                            "CarpetSettings.maxEntityCollisions=" + CarpetSettings.maxEntityCollisions
                                    + ", settings rule=" + ruleString("maxEntityCollisions"));
                    run.check("carpet-counter-rule-applied", true, "hopperCounters is on in the sandbox");
                    chatBeforeCounter = chatCount(mc);
                    send(mc, "counter");
                    go(Part.COUNTER_CMD);
                } else if (partTicks > 100) {
                    run.check("carpet-rule-applied-in-sandbox", false, "rule stayed "
                            + CarpetSettings.maxEntityCollisions + ", hopperCounters=" + CarpetSettings.hopperCounters);
                }
            }
            case COUNTER_CMD -> {
                if (chatCount(mc) > chatBeforeCounter) {
                    run.check("carpet-counter-command", true, "the /counter command answered in the sandbox");
                    send(mc, "player CarpetSelfTest spawn");
                    go(Part.PLAYER_SPAWN);
                } else if (partTicks > 80) {
                    run.check("carpet-counter-command", false, "no answer to /counter after hopperCounters was enabled");
                }
            }
            case PLAYER_SPAWN -> {
                if (firstServer.getPlayerList().getPlayerByName("CarpetSelfTest") != null) {
                    fakeSpawned = true;
                    run.check("carpet-fake-player-in-sandbox", true, "CarpetSelfTest is on the sandbox server");
                    chatBeforeScript = chatCount(mc);
                    send(mc, "script run 1+1");
                    go(Part.SCRIPT_RUN);
                } else if (partTicks > 160) {
                    run.check("carpet-fake-player-in-sandbox", false,
                            "no CarpetSelfTest after 160 ticks; players=" + firstServer.getPlayerList().getPlayers());
                }
            }
            case SCRIPT_RUN -> {
                if (chatHasSince(mc, chatBeforeScript, "= 2")) {
                    scriptRan = true;
                    run.check("carpet-script-run", CarpetServer.scriptServer == firstScriptServer
                                    && CarpetServer.scriptServer != null,
                            "script server changed: " + CarpetServer.scriptServer + " vs " + firstScriptServer);
                    send(mc, "tick rate 40");
                    go(Part.TICK_RATE);
                } else if (partTicks > 120) {
                    run.check("carpet-script-run", false, "no '= 2' in chat " + partTicks
                            + " ticks after /script run 1+1; newest chat: " + newestChat(mc));
                }
            }
            case TICK_RATE -> {
                if (Math.abs(firstServer.tickRateManager().tickrate() - 40.0F) < 0.001F) {
                    tickRateSet = true;
                    run.check("carpet-tick-rate-in-sandbox", true, "sandbox tick rate is 40");
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                } else if (partTicks > 100) {
                    run.check("carpet-tick-rate-in-sandbox", false, "sandbox tick rate stayed "
                            + firstServer.tickRateManager().tickrate() + " after /tick rate 40");
                }
            }
            case LEAVING -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null
                        && firstServer.isShutdown()
                        && CarpetServer.minecraft_server != firstServer
                        && CarpetServer.scriptServer != firstScriptServer) {
                    run.check("carpet-sandbox-left", true, "left the sandbox; its server shut down");
                    run.check("carpet-fake-player-gone-after-exit", firstServer.getPlayerList() == null
                                    || firstServer.getPlayerList().getPlayerByName("CarpetSelfTest") == null,
                            "CarpetSelfTest is still on the first server: " + firstServer.getPlayerList());
                    go(Part.CHECK_REAL);
                } else if (partTicks > 300) {
                    run.check("carpet-sandbox-left", false, "state=" + SandboxManager.state()
                            + ", shutdown=" + firstServer.isShutdown());
                }
            }
            case CHECK_REAL -> {
                run.check("carpet-rule-reset-after-exit", CarpetSettings.maxEntityCollisions == 0
                                && !CarpetSettings.hopperCounters && ruleString("maxEntityCollisions").equals("0"),
                        "CarpetSettings.maxEntityCollisions=" + CarpetSettings.maxEntityCollisions
                                + ", hopperCounters=" + CarpetSettings.hopperCounters
                                + ", settings rule=" + ruleString("maxEntityCollisions"));
                run.check("carpet-lived-server-not-first", CarpetServer.minecraft_server != firstServer
                                && (CarpetServer.minecraft_server == null || CarpetServer.minecraft_server instanceof SandboxServer)
                                && CarpetServer.scriptServer != firstScriptServer,
                        "minecraft_server=" + CarpetServer.minecraft_server + ", scriptServer=" + CarpetServer.scriptServer
                                + ", first=" + firstServer + "/" + firstScriptServer);
                run.check("real-tree-restored-without-carpet", !hasCommand(mc, "carpet") && !hasCommand(mc, "player")
                                && !hasCommand(mc, "script"), "client command tree after exit: " + describeCommands(mc));
                go(Part.WAIT_NEXT);
            }
            case WAIT_NEXT -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    run.check("second-sandbox-starts-with-default-rule", CarpetSettings.maxEntityCollisions == 0,
                            "maxEntityCollisions=" + CarpetSettings.maxEntityCollisions);
                    SandboxManager.enter();
                    go(Part.ENTERING_AGAIN);
                } else if (partTicks > 400) {
                    run.check("second-sandbox-ready", false, "no sandbox became ready again after exit");
                }
            }
            case ENTERING_AGAIN -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    secondServer = open.server();
                    secondScriptServer = CarpetServer.scriptServer;
                    run.check("second-carpet-server-is-sandbox", CarpetServer.minecraft_server == secondServer,
                            "CarpetServer.minecraft_server=" + CarpetServer.minecraft_server + ", sandbox=" + secondServer);
                    run.check("second-script-server-fresh", secondScriptServer != null
                                    && secondScriptServer != firstScriptServer,
                            "scriptServer=" + secondScriptServer + ", firstScriptServer=" + firstScriptServer);
                    run.check("second-sandbox-commands", hasAllSandboxRoots(secondServer),
                            "sandbox command roots missing: " + describeSandboxRoots(secondServer));
                    send(mc, "carpet maxEntityCollisions 7");
                    go(Part.APPLY_RULE_AGAIN);
                } else if (partTicks > 300) {
                    run.check("second-sandbox-in-charge", false, "not in charge after " + partTicks + " ticks");
                }
            }
            case APPLY_RULE_AGAIN -> {
                if (CarpetSettings.maxEntityCollisions == 7) {
                    secondRuleApplied = true;
                    run.check("second-rule-applied", true, "maxEntityCollisions=7 in the second sandbox");
                    send(mc, "player SecondCarpetBot spawn");
                    go(Part.FAKE_AGAIN);
                } else if (partTicks > 100) {
                    run.check("second-rule-applied", false, "maxEntityCollisions stayed "
                            + CarpetSettings.maxEntityCollisions + " in the second sandbox");
                }
            }
            case FAKE_AGAIN -> {
                if (secondServer.getPlayerList().getPlayerByName("SecondCarpetBot") != null) {
                    secondFakeSpawned = true;
                    run.check("second-fake-player", true, "SecondCarpetBot is on the second sandbox server");
                    SandboxManager.requestReturn();
                    go(Part.LEAVING_AGAIN);
                } else if (partTicks > 160) {
                    run.check("second-fake-player", false, "SecondCarpetBot missing on second server");
                }
            }
            case LEAVING_AGAIN -> {
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null
                        && secondServer.isShutdown()
                        && CarpetServer.minecraft_server != secondServer
                        && CarpetServer.scriptServer != secondScriptServer) {
                    run.check("second-sandbox-left", true, "left the second sandbox; its server shut down");
                    run.check("second-fake-player-gone-after-exit", secondServer.getPlayerList() == null
                                    || secondServer.getPlayerList().getPlayerByName("SecondCarpetBot") == null,
                            "SecondCarpetBot is still on the second server: " + secondServer.getPlayerList());
                    run.check("second-carpet-state-released", CarpetServer.minecraft_server != secondServer
                                    && (CarpetServer.minecraft_server == null || CarpetServer.minecraft_server instanceof SandboxServer)
                                    && CarpetServer.scriptServer != secondScriptServer,
                            "minecraft_server=" + CarpetServer.minecraft_server + ", scriptServer=" + CarpetServer.scriptServer
                                    + ", second=" + secondServer + "/" + secondScriptServer);
                    run.check("carpet-rule-reset-after-second-exit", CarpetSettings.maxEntityCollisions == 0
                                    && !CarpetSettings.hopperCounters && ruleString("maxEntityCollisions").equals("0"),
                            "maxEntityCollisions=" + CarpetSettings.maxEntityCollisions
                                    + ", hopperCounters=" + CarpetSettings.hopperCounters
                                    + ", settings rule=" + ruleString("maxEntityCollisions"));
                    run.check("real-tree-restored-final", !hasCommand(mc, "carpet") && !hasCommand(mc, "player")
                            && !hasCommand(mc, "script"), "client command tree after final exit: " + describeCommands(mc));
                    return null;
                } else if (partTicks > 300) {
                    run.check("second-sandbox-left", false, "state=" + SandboxManager.state()
                            + ", shutdown=" + secondServer.isShutdown());
                }
            }
        }
        return this;
    }

    private static String ruleString(String name) {
        try {
            if (CarpetServer.settingsManager == null) {
                return "<no settings>";
            }
            var rule = CarpetServer.settingsManager.getCarpetRule(name);
            return rule == null ? "<no rule>" : String.valueOf(rule.value());
        } catch (RuntimeException failure) {
            return "<error " + failure + ">";
        }
    }

    private static void send(Minecraft mc, String command) {
        mc.player.connection.sendCommand(command);
    }

    private static boolean hasCommand(Minecraft mc, String name) {
        return mc.getConnection() != null && mc.getConnection().getCommands() != null
                && mc.getConnection().getCommands().getRoot().getChild(name) != null;
    }

    private static boolean hasAllClientRoots(Minecraft mc) {
        for (String root : CLIENT_DEFAULT_ROOTS) {
            if (!hasCommand(mc, root)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasAllSandboxRoots(SandboxServer server) {
        for (String root : COMMAND_ROOTS) {
            if (server.getCommands().getDispatcher().getRoot().getChild(root) == null) {
                return false;
            }
        }
        return true;
    }

    private static String describeCommands(Minecraft mc) {
        if (mc.getConnection() == null || mc.getConnection().getCommands() == null) {
            return "<no command tree>";
        }
        return String.join(",", mc.getConnection().getCommands().getRoot().getChildren().stream()
                .map(node -> node.getName()).toList());
    }

    private static String describeSandboxRoots(SandboxServer server) {
        return "want one of " + List.of(COMMAND_ROOTS) + ", sandbox has "
                + server.getCommands().getDispatcher().getRoot().getChildren().stream()
                .map(node -> node.getName()).sorted().toList();
    }

    private static int chatCount(Minecraft mc) {
        return ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
    }

    private static boolean chatHasSince(Minecraft mc, int from, String word) {
        List<GuiMessage> messages = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages();
        if (messages.size() <= from) {
            return false;
        }
        for (int i = 0; i < messages.size() - from; i++) {
            if (messages.get(i).content().getString().contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static String newestChat(Minecraft mc) {
        List<GuiMessage> messages = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages();
        if (messages.isEmpty()) {
            return "<empty>";
        }
        return messages.get(0).content().getString();
    }

    private void go(Part next) {
        part = next;
        partTicks = 0;
    }
}
