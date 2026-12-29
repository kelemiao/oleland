package io.github.kelemiao.oleland.selftest;

import carpet.CarpetServer;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;

import java.util.List;

/**
 * Checks how Carpet's add-ons behave inside the sandbox: Carpet TIS Addition and Gugle's Carpet
 * Addition, the two the development client is able to load. Their commands answer in the sandbox
 * only and never enter the real command tree, an add-on rule turns a gated command on for the
 * sandbox alone and is back at its default in the next one, /tick rate and /tick freeze belong to
 * the sandbox and do not follow the player back to the real world, and a Carpet fake player keeps
 * the chunk it stands in loaded on its own.
 */
final class CarpetPlusTest implements Stage {
    /** Registered by Carpet TIS Addition on the sandbox server. */
    private static final String[] TIS_ROOTS = {
            "lifetime", "manipulate", "possession", "raid", "raycast", "refresh", "removeentity",
            "scounter", "sleep", "speedtest", "xcounter"
    };
    /** Registered by Gugle's Carpet Addition on the sandbox server. */
    private static final String[] GCA_ROOTS = {
            "bot", "blist", "here", "loc", "sop", "todo", "whereis", "wlist"
    };
    private static final String[] ALL_ROOTS = {
            "lifetime", "manipulate", "possession", "raid", "raycast", "refresh", "removeentity",
            "scounter", "sleep", "speedtest", "xcounter",
            "bot", "blist", "here", "loc", "sop", "todo", "whereis", "wlist"
    };
    /** Allowed for an operator at the add-on defaults ("true" / "ops"). */
    private static final String[] ENABLED_AT_START = {"lifetime", "raid", "refresh", "raycast", "here", "whereis"};
    /** Gated by a rule that is off at the add-on defaults ("false"). */
    private static final String[] RULED_OFF_AT_START = {"manipulate", "speedtest"};

    private static final String[] SIMPLE_COMMANDS = {
            "lifetime", "raid list", "refresh inventory", "here", "whereis %s"
    };
    /** Only the reply written by the add-on itself is checked; the rest just have to answer. */
    private static final String[] SIMPLE_EXPECT = {null, null, "Inventory refreshed", null, null};
    private static final String[] SIMPLE_CHECKS = {
            "tis-lifetime-answers", "tis-raid-list-answers", "tis-refresh-inventory-answers",
            "gca-here-answers", "gca-whereis-answers"
    };
    /** TIS lang key carpettisaddition.command.manipulate.server.entity_id_counter.show. */
    private static final String COUNTER_SHOW = "Current entity ID counter value";
    private static final String BOT = "OlelandPlusBot";

    private static final int WAIT_TICKS = 400;
    private static final int CHAT_WAIT_TICKS = 100;
    private static final int RULE_WAIT_TICKS = 100;
    private static final int TREE_WAIT_TICKS = 60;
    private static final int SETTLE_TICKS = 20;
    private static final int BOT_WAIT_TICKS = 200;
    private static final int UNLOAD_WAIT_TICKS = 300;
    private static final int FAR_BLOCKS = 400;
    private static final long TIME_SAMPLE_NANOS = 2_000_000_000L;
    private static final long FROZEN_SAMPLE_NANOS = 1_000_000_000L;

    private enum Part {
        READY, ENTERING, SIMPLE, DENIED, RULE_ON, RULE_ON_TREE, ALLOWED, LEAVING, WAIT_NEXT,
        ENTERED_AGAIN, FAR_SPAWNED, FAR_KILLED, FAR_UNLOADED, TICK_RATE, TICK_RATE_TIME, TICK_FREEZE,
        FROZEN_TIME, LEAVING_FROZEN, WAIT_THIRD, ENTERED_THIRD, LEFT_THIRD
    }

    private Part part = Part.READY;
    private int partTicks;

    private SandboxServer firstServer;
    private SandboxServer secondServer;
    private SandboxServer thirdServer;

    private boolean waitingForReply;
    private int chatBefore;
    private int simpleIndex;

    private boolean sawIdle;
    private boolean rateSent;
    private boolean freezeSent;
    private boolean thirdReturnSent;

    // Read on the sandbox server thread, inspected on the client thread.
    private int farChunkX;
    private int farChunkZ;
    private long farChunkPos;
    private volatile boolean botHere;
    private volatile boolean botUnprivileged;
    private volatile boolean botInFarChunk;
    private volatile boolean farChunkLoaded;
    private volatile boolean farChunkTicking;
    private volatile long serverGameTime;

    private long timeSampleStartNanos;
    private long timeSampleStartTime;

    @Override
    public String name() {
        return "carpetplus/" + part;
    }

    @Override
    public long timeoutMillis() {
        return 420_000L;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case READY -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    run.check("addon-commands-absent-from-real-tree", noneInClientTree(mc, ALL_ROOTS),
                            "real command tree: " + describeCommands(mc));
                    String lifeTime = ruleString("commandLifeTime");
                    String manipulate = ruleString("commandManipulate");
                    String raycast = ruleString("commandRaycast");
                    String here = ruleString("commandHere");
                    run.check("addon-rules-live-in-carpets-settings",
                            !manipulate.equals("<no rule>") && !here.equals("<no rule>"),
                            "commandManipulate=" + manipulate + ", commandHere=" + here);
                    run.check("addon-rules-start-at-defaults",
                            lifeTime.equals("true") && manipulate.equals("false") && raycast.equals("ops")
                                    && here.equals("ops"),
                            "commandLifeTime=" + lifeTime + ", commandManipulate=" + manipulate
                                    + ", commandRaycast=" + raycast + ", commandHere=" + here);
                    boolean opened = SandboxManager.enter();
                    run.check("carpetplus-sandbox-asked-for", opened || SandboxSession.current() != null,
                            "opened=" + opened + ", failure=" + SandboxSession.lastFailure());
                    go(Part.ENTERING);
                } else if (partTicks > WAIT_TICKS) {
                    run.check("carpetplus-sandbox-ready", false,
                            "no parked sandbox was ready after " + partTicks + " ticks");
                }
            }
            case ENTERING -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    firstServer = open.server();
                    run.check("tis-commands-on-sandbox", allInDispatcher(firstServer, TIS_ROOTS),
                            "sandbox roots: " + describeSandboxRoots(firstServer));
                    run.check("gca-commands-on-sandbox", allInDispatcher(firstServer, GCA_ROOTS),
                            "sandbox roots: " + describeSandboxRoots(firstServer));
                    run.check("enabled-addon-commands-offered-to-client",
                            allInClientTree(mc, ENABLED_AT_START), "client command tree: " + describeCommands(mc));
                    run.check("ruled-off-addon-commands-hidden-from-client",
                            noneInClientTree(mc, RULED_OFF_AT_START), "client command tree: " + describeCommands(mc));
                    simpleIndex = 0;
                    waitingForReply = false;
                    go(Part.SIMPLE);
                } else if (partTicks > 300) {
                    run.check("carpetplus-sandbox-in-charge", false,
                            "not in charge after " + partTicks + " ticks: " + SandboxSession.lastFailure());
                }
            }
            case SIMPLE -> {
                if (!waitingForReply) {
                    String command = SIMPLE_COMMANDS[simpleIndex].formatted(mc.getUser().getName());
                    chatBefore = chatCount(mc);
                    send(mc, command);
                    waitingForReply = true;
                    partTicks = 0;
                } else if (chatCount(mc) > chatBefore) {
                    String reply = newMessages(mc, chatBefore);
                    String expect = SIMPLE_EXPECT[simpleIndex];
                    run.check(SIMPLE_CHECKS[simpleIndex], expect == null || reply.contains(expect),
                            "reply to /" + SIMPLE_COMMANDS[simpleIndex] + ": " + truncate(reply, 400));
                    run.note("carpetplus /" + SIMPLE_COMMANDS[simpleIndex] + " -> " + truncate(reply, 240));
                    simpleIndex++;
                    waitingForReply = false;
                    if (simpleIndex >= SIMPLE_COMMANDS.length) {
                        go(Part.DENIED);
                    }
                } else if (partTicks > CHAT_WAIT_TICKS) {
                    run.check(SIMPLE_CHECKS[simpleIndex], false,
                            "no chat reply to /" + SIMPLE_COMMANDS[simpleIndex] + " after " + partTicks + " ticks");
                }
            }
            case DENIED -> {
                if (!waitingForReply) {
                    chatBefore = chatCount(mc);
                    send(mc, "manipulate server entity_id_counter");
                    waitingForReply = true;
                    partTicks = 0;
                } else if (chatCount(mc) > chatBefore) {
                    String reply = newMessages(mc, chatBefore);
                    run.check("manipulate-denied-while-rule-off", !reply.contains(COUNTER_SHOW),
                            "reply to /manipulate with the rule off: " + truncate(reply, 400));
                    run.note("carpetplus /manipulate (rule off) -> " + truncate(reply, 240));
                    send(mc, "carpet commandManipulate true");
                    waitingForReply = false;
                    go(Part.RULE_ON);
                } else if (partTicks > CHAT_WAIT_TICKS) {
                    run.check("manipulate-denied-while-rule-off", false, "no chat reply to /manipulate");
                }
            }
            case RULE_ON -> {
                if (ruleString("commandManipulate").equals("true")) {
                    run.check("tis-rule-enabled-through-carpet", true,
                            "commandManipulate=" + ruleString("commandManipulate"));
                    go(Part.RULE_ON_TREE);
                } else if (partTicks > RULE_WAIT_TICKS) {
                    run.check("tis-rule-enabled-through-carpet", false,
                            "commandManipulate=" + ruleString("commandManipulate")
                                    + " after /carpet commandManipulate true");
                }
            }
            case RULE_ON_TREE -> {
                if (hasCommand(mc, "manipulate") || partTicks > TREE_WAIT_TICKS) {
                    run.state("CARPETPLUS", "treeHasManipulateAfterRuleChange",
                            String.valueOf(hasCommand(mc, "manipulate")), "waitedTicks", Integer.toString(partTicks));
                    chatBefore = chatCount(mc);
                    send(mc, "manipulate server entity_id_counter");
                    go(Part.ALLOWED);
                }
            }
            case ALLOWED -> {
                if (chatCount(mc) > chatBefore) {
                    String reply = newMessages(mc, chatBefore);
                    run.check("manipulate-works-after-rule", reply.contains(COUNTER_SHOW),
                            "reply to /manipulate with the rule on: " + truncate(reply, 400));
                    run.note("carpetplus /manipulate (rule on) -> " + truncate(reply, 240));
                    run.check("still-in-charge-after-addon-commands",
                            SandboxSession.current() != null && SandboxSession.current().inCharge(),
                            "session=" + SandboxSession.current());
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                } else if (partTicks > CHAT_WAIT_TICKS) {
                    run.check("manipulate-works-after-rule", false,
                            "no chat reply to /manipulate with the rule on");
                }
            }
            case LEAVING -> {
                if (!sawIdle) {
                    if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null
                            && firstServer.isShutdown()) {
                        sawIdle = true;
                        partTicks = 0;
                    } else if (partTicks > 300) {
                        run.check("left-first-sandbox", false, "state=" + SandboxManager.state()
                                + ", shutdown=" + firstServer.isShutdown() + ", current=" + SandboxSession.current());
                    }
                } else if (partTicks >= SETTLE_TICKS) {
                    run.check("left-first-sandbox", true, "back in the real world");
                    run.check("real-world-tick-rate-untouched", mc.level != null
                                    && mc.level.tickRateManager().tickrate() == 20.0f
                                    && !mc.level.tickRateManager().isFrozen(),
                            "client level tick rate manager: " + describeClientTickRate(mc));
                    run.check("tis-rule-reset-after-exit", ruleString("commandManipulate").equals("false"),
                            "commandManipulate=" + ruleString("commandManipulate"));
                    run.check("addon-commands-gone-from-real-tree", noneInClientTree(mc, ALL_ROOTS),
                            "client command tree after exit: " + describeCommands(mc));
                    sawIdle = false;
                    go(Part.WAIT_NEXT);
                }
            }
            case WAIT_NEXT -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    boolean opened = SandboxManager.enter();
                    run.check("second-sandbox-asked-for", opened || SandboxSession.current() != null,
                            "opened=" + opened + ", failure=" + SandboxSession.lastFailure());
                    go(Part.ENTERED_AGAIN);
                } else if (partTicks > WAIT_TICKS) {
                    run.check("second-sandbox-ready", false,
                            "no parked sandbox was ready after " + partTicks + " ticks");
                }
            }
            case ENTERED_AGAIN -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    secondServer = open.server();
                    run.check("second-sandbox-fresh-tick-rate",
                            secondServer.tickRateManager().tickrate() == 20.0f
                                    && !secondServer.tickRateManager().isFrozen(),
                            "second sandbox tickrate=" + secondServer.tickRateManager().tickrate()
                                    + ", frozen=" + secondServer.tickRateManager().isFrozen());
                    run.check("tis-rule-reset-in-second-sandbox", ruleString("commandManipulate").equals("false"),
                            "commandManipulate=" + ruleString("commandManipulate") + " in the second sandbox");
                    run.check("client-tree-hides-manipulate-again", !hasCommand(mc, "manipulate"),
                            "client command tree: " + describeCommands(mc));
                    int farX = (int) Math.floor(mc.player.getX()) + FAR_BLOCKS;
                    int farY = (int) Math.floor(mc.player.getY());
                    int farZ = (int) Math.floor(mc.player.getZ()) + FAR_BLOCKS;
                    farChunkX = farX >> 4;
                    farChunkZ = farZ >> 4;
                    farChunkPos = new ChunkPos(farChunkX, farChunkZ).toLong();
                    run.state("CARPETPLUS", "farX", Integer.toString(farX), "farY", Integer.toString(farY),
                            "farZ", Integer.toString(farZ), "farChunkX", Integer.toString(farChunkX),
                            "farChunkZ", Integer.toString(farChunkZ));
                    send(mc, "player " + BOT + " spawn at " + farX + " " + farY + " " + farZ);
                    go(Part.FAR_SPAWNED);
                } else if (partTicks > 300) {
                    run.check("second-sandbox-in-charge", false,
                            "not in charge after " + partTicks + " ticks: " + SandboxSession.lastFailure());
                }
            }
            case FAR_SPAWNED -> {
                if (partTicks % 5 == 1) {
                    pollFarChunk(secondServer);
                }
                if (botHere && botInFarChunk && farChunkLoaded && farChunkTicking) {
                    run.check("carpet-bot-loads-its-own-chunk", true,
                            "bot at chunk " + farChunkX + " " + farChunkZ + ", loaded=" + farChunkLoaded
                                    + ", ticking=" + farChunkTicking);
                    run.check("carpet-bot-no-extra-sandbox-owner",botUnprivileged,
                            "actual native fake player exists and ticks without receiving sandbox host privileges");
                    send(mc, "player " + BOT + " kill");
                    go(Part.FAR_KILLED);
                } else if (partTicks > BOT_WAIT_TICKS) {
                    run.check("carpet-bot-loads-its-own-chunk", false,
                            "botHere=" + botHere + ", botInFarChunk=" + botInFarChunk + ", loaded=" + farChunkLoaded
                                    + ", ticking=" + farChunkTicking + ", want chunk " + farChunkX + " " + farChunkZ);
                }
            }
            case FAR_KILLED -> {
                if (partTicks % 5 == 1) {
                    secondServer.execute(() -> botHere = secondServer.getPlayerList().getPlayerByName(BOT) != null);
                }
                if (!botHere) {
                    run.check("carpet-bot-killed", true, "the fake player left the sandbox server");
                    botHere = true;
                    go(Part.FAR_UNLOADED);
                } else if (partTicks > BOT_WAIT_TICKS) {
                    run.check("carpet-bot-killed", false, "the fake player is still on the sandbox server");
                }
            }
            case FAR_UNLOADED -> {
                if (partTicks % 5 == 1) {
                    pollFarChunk(secondServer);
                }
                if (!farChunkLoaded && !farChunkTicking) {
                    run.check("carpet-bot-chunk-unloads-after-kill", true,
                            "chunk " + farChunkX + " " + farChunkZ + " unloaded after the bot was killed");
                    rateSent = false;
                    go(Part.TICK_RATE);
                } else if (partTicks > UNLOAD_WAIT_TICKS) {
                    run.check("carpet-bot-chunk-unloads-after-kill", false,
                            "chunk " + farChunkX + " " + farChunkZ + " stays loaded=" + farChunkLoaded
                                    + ", ticking=" + farChunkTicking + " after the bot was killed");
                }
            }
            case TICK_RATE -> {
                if (!rateSent) {
                    rateSent = true;
                    send(mc, "tick rate 40");
                    partTicks = 0;
                }
                if (secondServer.tickRateManager().tickrate() == 40.0f) {
                    run.check("sandbox-tick-rate-40", true, "tickrate=" + secondServer.tickRateManager().tickrate());
                    timeSampleStartNanos = System.nanoTime();
                    secondServer.execute(() -> serverGameTime = secondServer.sandboxLevel().getGameTime());
                    go(Part.TICK_RATE_TIME);
                } else if (partTicks > RULE_WAIT_TICKS) {
                    run.check("sandbox-tick-rate-40", false,
                            "tickrate=" + secondServer.tickRateManager().tickrate() + " after /tick rate 40");
                }
            }
            case TICK_RATE_TIME -> {
                if (partTicks % 5 == 1) {
                    secondServer.execute(() -> serverGameTime = secondServer.sandboxLevel().getGameTime());
                }
                if (System.nanoTime() - timeSampleStartNanos >= TIME_SAMPLE_NANOS) {
                    if (timeSampleStartTime == 0L) {
                        timeSampleStartTime = serverGameTime;
                        timeSampleStartNanos = System.nanoTime();
                    } else {
                        long advanced = serverGameTime - timeSampleStartTime;
                        run.check("tick-rate-40-speeds-sandbox-time", advanced >= 55,
                                "sandbox game time advanced " + advanced + " ticks in two seconds at tick rate 40");
                        timeSampleStartTime = 0L;
                        freezeSent = false;
                        go(Part.TICK_FREEZE);
                    }
                }
            }
            case TICK_FREEZE -> {
                if (!freezeSent) {
                    freezeSent = true;
                    send(mc, "tick freeze");
                    partTicks = 0;
                }
                if (secondServer.tickRateManager().isFrozen()) {
                    run.check("sandbox-freezes-by-tick-command", true, "frozen=" + secondServer.tickRateManager().isFrozen());
                    go(Part.FROZEN_TIME);
                } else if (partTicks > RULE_WAIT_TICKS) {
                    run.check("sandbox-freezes-by-tick-command", false,
                            "frozen=" + secondServer.tickRateManager().isFrozen() + " after /tick freeze");
                }
            }
            case FROZEN_TIME -> {
                if (partTicks == 1 || partTicks % 5 == 1) {
                    secondServer.execute(() -> serverGameTime = secondServer.sandboxLevel().getGameTime());
                }
                if (partTicks == 6) {
                    // The value that arrived first may still be from before the freeze took hold.
                    timeSampleStartTime = serverGameTime;
                    timeSampleStartNanos = System.nanoTime();
                } else if (partTicks > 6 && System.nanoTime() - timeSampleStartNanos >= FROZEN_SAMPLE_NANOS) {
                    run.check("frozen-sandbox-time-stands-still", serverGameTime == timeSampleStartTime,
                            "sandbox game time " + timeSampleStartTime + " -> " + serverGameTime + " while frozen");
                    run.check("still-in-charge-while-frozen",
                            SandboxSession.current() != null && SandboxSession.current().inCharge(),
                            "session=" + SandboxSession.current());
                    SandboxManager.requestReturn();
                    sawIdle = false;
                    go(Part.LEAVING_FROZEN);
                }
            }
            case LEAVING_FROZEN -> {
                if (!sawIdle) {
                    if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null
                            && secondServer.isShutdown()) {
                        sawIdle = true;
                        partTicks = 0;
                    } else if (partTicks > 400) {
                        run.check("left-frozen-sandbox", false, "state=" + SandboxManager.state()
                                + ", shutdown=" + secondServer.isShutdown()
                                + ", frozen=" + secondServer.tickRateManager().isFrozen());
                    }
                } else if (partTicks >= SETTLE_TICKS) {
                    run.check("left-frozen-sandbox", true, "back in the real world from a frozen sandbox");
                    run.check("real-world-not-frozen-after-frozen-leave", mc.level != null
                                    && mc.level.tickRateManager().tickrate() == 20.0f
                                    && !mc.level.tickRateManager().isFrozen(),
                            "client level tick rate manager: " + describeClientTickRate(mc));
                    sawIdle = false;
                    go(Part.WAIT_THIRD);
                }
            }
            case WAIT_THIRD -> {
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    boolean opened = SandboxManager.enter();
                    run.check("third-sandbox-asked-for", opened || SandboxSession.current() != null,
                            "opened=" + opened + ", failure=" + SandboxSession.lastFailure());
                    go(Part.ENTERED_THIRD);
                } else if (partTicks > WAIT_TICKS) {
                    run.check("third-sandbox-ready", false,
                            "no parked sandbox was ready after " + partTicks + " ticks");
                }
            }
            case ENTERED_THIRD -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    thirdServer = open.server();
                    run.check("third-sandbox-starts-unfrozen-and-unthrottled",
                            thirdServer.tickRateManager().tickrate() == 20.0f
                                    && !thirdServer.tickRateManager().isFrozen(),
                            "third sandbox tickrate=" + thirdServer.tickRateManager().tickrate()
                                    + ", frozen=" + thirdServer.tickRateManager().isFrozen());
                    run.check("third-sandbox-rule-defaults",
                            ruleString("commandManipulate").equals("false")
                                    && ruleString("commandLifeTime").equals("true"),
                            "commandManipulate=" + ruleString("commandManipulate")
                                    + ", commandLifeTime=" + ruleString("commandLifeTime"));
                    thirdReturnSent = true;
                    SandboxManager.requestReturn();
                    sawIdle = false;
                    go(Part.LEFT_THIRD);
                } else if (partTicks > 300) {
                    run.check("third-sandbox-in-charge", false,
                            "not in charge after " + partTicks + " ticks: " + SandboxSession.lastFailure());
                }
            }
            case LEFT_THIRD -> {
                if (!sawIdle) {
                    if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null
                            && thirdServer.isShutdown()) {
                        sawIdle = true;
                        partTicks = 0;
                    } else if (partTicks > 300) {
                        run.check("left-third-sandbox", false, "state=" + SandboxManager.state()
                                + ", shutdown=" + thirdServer.isShutdown());
                    }
                } else if (partTicks >= SETTLE_TICKS) {
                    run.check("left-third-sandbox", true, "left the third sandbox");
                    run.check("addon-commands-gone-from-real-tree-at-end", noneInClientTree(mc, ALL_ROOTS),
                            "client command tree at the end: " + describeCommands(mc));
                    return null;
                }
            }
        }
        return this;
    }

    /** Asks the sandbox server thread what it sees of the far chunk the fake player was put in. */
    private void pollFarChunk(SandboxServer server) {
        server.execute(() -> {
            var level = server.sandboxLevel();
            var bot = server.getPlayerList().getPlayerByName(BOT);
            botUnprivileged=bot!=null&&bot.permissions()==net.minecraft.server.permissions.LevelBasedPermissionSet.ALL
                    &&server.getProfilePermissions(new net.minecraft.server.players.NameAndId(bot.getGameProfile()))
                    ==net.minecraft.server.permissions.LevelBasedPermissionSet.ALL;
            botHere = bot != null;
            botInFarChunk = bot != null && bot.level() == level && bot.chunkPosition().toLong() == farChunkPos;
            farChunkLoaded = level.getChunkSource().getChunkNow(farChunkX, farChunkZ) != null;
            farChunkTicking = level.shouldTickBlocksAt(farChunkPos)
                    && level.isPositionTickingWithEntitiesLoaded(farChunkPos);
        });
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

    private static boolean allInClientTree(Minecraft mc, String[] roots) {
        for (String root : roots) {
            if (!hasCommand(mc, root)) {
                return false;
            }
        }
        return true;
    }

    private static boolean noneInClientTree(Minecraft mc, String[] roots) {
        for (String root : roots) {
            if (hasCommand(mc, root)) {
                return false;
            }
        }
        return true;
    }

    private static boolean allInDispatcher(SandboxServer server, String[] roots) {
        for (String root : roots) {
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
                .map(node -> node.getName()).sorted().toList());
    }

    private static String describeSandboxRoots(SandboxServer server) {
        return "sandbox has " + server.getCommands().getDispatcher().getRoot().getChildren().stream()
                .map(node -> node.getName()).sorted().toList();
    }

    private static String describeClientTickRate(Minecraft mc) {
        if (mc.level == null) {
            return "<no level>";
        }
        return "tickrate=" + mc.level.tickRateManager().tickrate()
                + ", frozen=" + mc.level.tickRateManager().isFrozen();
    }

    private static int chatCount(Minecraft mc) {
        return ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
    }

    /** The messages that arrived since {@code from} messages were shown, newest first. */
    private static String newMessages(Minecraft mc, int from) {
        List<GuiMessage> messages = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < messages.size() - from; i++) {
            if (text.length() > 0) {
                text.append(" | ");
            }
            text.append(messages.get(i).content().getString());
        }
        return text.toString();
    }

    private static String truncate(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit) + "…";
    }

    private void go(Part next) {
        part = next;
        partTicks = 0;
    }
}
