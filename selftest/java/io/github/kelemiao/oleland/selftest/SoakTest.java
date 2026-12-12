package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.mixin.session.FabricAddonAccessor;
import io.github.kelemiao.oleland.sandbox.RemoteSession;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.JoinWorld.Marker;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Scenario "soak": the acceptance of milestone M2. The sandbox stays open for some minutes while the
 * test server goes on: it talks, changes blocks and reloads its data. The player must not be kicked, the
 * sandbox's screen must stay the sandbox's, and afterwards the client must agree with the server again.
 *
 * <p>Before the sandbox is opened the launcher has a data pack on the test server that adds a tag of its
 * own and puts the diamond block into {@code #minecraft:dirt}. That is what tells the real server's
 * registry tags from the sandbox's, which are vanilla's.
 *
 * <p>What the real server can do to a player is tried from inside two more sandboxes, each opened after
 * the one before was returned from. The server asking for a transfer must be kept until the player is back
 * and followed then. The server kicking the player must leave the sandbox as it was, working on its own,
 * and the reason must be shown once the player leaves it.
 */
final class SoakTest implements Stage {
    /** What the launcher makes the test server say, as system chat and as a title. */
    private static final String SERVER_TEXT = "OLELAND-SOAK-SERVER";
    /** Said in the sandbox itself, to show that the chat that is looked at is the sandbox's. */
    private static final String LOCAL_TEXT = "OLELAND-SOAK-LOCAL";
    /** Why the launcher has the test server kick the player. */
    private static final String KICK_TEXT = "OLELAND-SOAK-KICK";
    /** Added by the launcher's data pack to the test server. */
    private static final TagKey<Block> TEST_TAG = TagKey.create(Registries.BLOCK,
            Identifier.fromNamespaceAndPath("oleland", "soak_test"));
    private static final int SETTLE_TICKS = 20;
    private static final int CHUNK_WAIT_TICKS = 200;
    private static final int DELETE_WAIT_TICKS = 40;
    /** Ticks between an event and looking for what it did. */
    private static final int EVENT_SETTLE_TICKS = 20;
    private static final int EVENTS_READ_TICKS = 10;
    private static final int CONNECTED_CHECK_TICKS = 100;
    private static final long STAY_TIMEOUT_EXTRA_MILLIS = 180_000L;
    private static final long TRANSFER_TIMEOUT_MILLIS = 60_000L;
    private static final double POSITION_TOLERANCE = 1.0e-4;
    private static final long TIME_TOLERANCE_TICKS = 100L;
    private static final long DAY_LENGTH_TICKS = 24000L;

    private enum Part {
        BASELINE,
        ENTERING,
        WAIT_SANDBOX,
        WAIT_CHUNKS,
        STAY,
        LEAVING,
        RETURNING,
        WAIT_LAUNCHER,
        /** In the second sandbox: the real server asks for a transfer. */
        DEFERRING,
        /** In the third sandbox: the real server kicks the player. */
        KICKED,
        TRANSFERRING,
        TRANSFERRED
    }

    /** What the launcher did on the test server while the sandbox was shown, read from the events file. */
    private record Events(int chats, int titles, int reloads, Map<BlockPos, Block> blocks, boolean chatAfter) {
        static final Events NONE = new Events(0, 0, 0, Map.of(), false);
    }

    private final String host;
    private final int port;
    private final Path ackFile;
    private final Path eventsFile;
    private final long soakMillis;

    private Part part = Part.BASELINE;
    private int partTicks;
    private List<Marker> markers = List.of();
    /** Which sandbox is open: the soak's, the one for the transfer, or the one for the kick. */
    private int round = 1;

    private ClientLevel realLevel;
    private LocalPlayer realPlayer;
    private MultiPlayerGameMode realMode;
    private ClientPacketListener realListener;
    private Connection realConnection;
    private BlockPos realPos;
    private Vec3 realVector;
    /** A holder and a tag of the game's own registry, taken before the sandbox is opened. */
    private Holder<Block> diamond;
    private HolderSet.Named<Block> dirt;
    /** The sandbox's world and player, to tell them from the real ones. */
    private ClientLevel sandboxLevel;
    private LocalPlayer sandboxPlayer;
    private Path serverDirectory;

    private long stayStarted;
    private int leaksSeen;
    private int controlAt;
    private int chatCheckAt;
    private int chatsSeen;
    private final Set<BlockPos> blocksSeen = new HashSet<>();
    /** Block changes of the server, each looked at in the real world a moment after the launcher noted it. */
    private final List<Map.Entry<BlockPos, Block>> pendingBlocks = new ArrayList<>();
    private int blockCheckAt;
    private int titleCheckAt;
    /** 0 not seen, 1 the real server is reloading, 2 its world is there to be read, 3 its new tags were looked for. */
    private int reloadState;
    private int reloadStartedTick;
    private int nextConnectedCheck;
    private int nextEventsRead;
    private Events events = Events.NONE;
    private boolean doneSaid;

    private boolean timeChecked;
    private long timeTarget;
    private boolean transferInjected;
    private boolean kickAsked;
    /** The tick by which the kick has been looked at, or 0 while the real server is still there. */
    private int kickNoted;
    /** How many of the server's block changes were looked at in the real world. */
    private int blocksChecked;
    /** The listener that was given the transfer packet: the client must end up with another one. */
    private ClientPacketListener oldListener;

    SoakTest(SelfTestProperties properties, long soakMillis) {
        this.host = properties.host();
        this.port = properties.port();
        this.ackFile = properties.ackFile();
        this.eventsFile = properties.eventsFile();
        this.soakMillis = soakMillis;
    }

    @Override
    public String name() {
        return "soak/" + part.name();
    }

    @Override
    public long timeoutMillis() {
        return switch (part) {
            case STAY -> soakMillis + STAY_TIMEOUT_EXTRA_MILLIS;
            case TRANSFERRING -> TRANSFER_TIMEOUT_MILLIS;
            default -> 120_000L;
        };
    }

    /** The markers of this scenario: only the gold one, which every scenario starts with. */
    List<Marker> markers(Minecraft mc, SelfTestRun run) {
        markers = List.of(JoinWorld.goldMarker(mc, run));
        return markers;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case BASELINE -> {
                JoinWorld.requireInWorld(mc, run);
                // The launcher is still at work around the player when the markers arrive: the soak's
                // tags among other things. Going ahead earlier left without a world to check around.
                if (ackAtLeast(1) && partTicks >= SETTLE_TICKS) {
                    takeBaseline(mc, run);
                    return advance(Part.ENTERING);
                }
            }
            case ENTERING -> {
                JoinWorld.requireInWorld(mc, run);
                long started = System.nanoTime();
                boolean opened = SandboxManager.enter(SandboxManager.DEFAULT_RADIUS_CHUNKS);
                run.check(round == 1 ? "sandbox-opens" : "sandbox-opens-again#" + round, opened, SandboxSession.lastFailure() == null
                        ? "after " + elapsedMillis(started) + " ms" : SandboxSession.lastFailure().toString());
                return advance(Part.WAIT_SANDBOX);
            }
            case WAIT_SANDBOX -> {
                requireInSandbox(mc, run);
                // On the screen, not only on its way: until then the picture of the real world is kept.
                if (SandboxManager.state() == SandboxManager.State.ACTIVE && mc.level != null && mc.player != null
                        && mc.getConnection() != null) {
                    sandboxLevel = mc.level;
                    sandboxPlayer = mc.player;
                    serverDirectory = SandboxSession.current().server().directory();
                    Connection addon = addonConnection();
                    run.check(round == 1 ? "addon-is-sandbox" : "addon-is-sandbox-again#" + round,
                            addon != null && addon.isMemoryConnection(), "connection=" + addon);
                    return advance(Part.WAIT_CHUNKS);
                }
            }
            case WAIT_CHUNKS -> {
                requireInSandbox(mc, run);
                if ((!snapshotChunksLoaded(mc) && partTicks < CHUNK_WAIT_TICKS)) {
                    return this;
                }
                if (round > 1) {
                    // The same sandbox as before; only what the real server does meanwhile is different.
                    return advance(round == 2 ? Part.DEFERRING : Part.KICKED);
                }
                inspectTags(mc, run);
                stayStarted = System.nanoTime();
                nextConnectedCheck = partTicks + CONNECTED_CHECK_TICKS;
                run.state("SOAK_ENTERED", "millis", Long.toString(elapsedMillis(stayStarted)), "chunks",
                        Integer.toString(SandboxSession.current().snapshot().chunkCount()));
                return advance(Part.STAY);
            }
            case STAY -> {
                requireInSandbox(mc, run);
                Stage next = stay(mc, run);
                if (partTicks >= nextConnectedCheck) {
                    nextConnectedCheck = partTicks + CONNECTED_CHECK_TICKS;
                    run.check("still-connected#" + (partTicks / CONNECTED_CHECK_TICKS),
                            realConnection.isConnected() && SandboxSession.remote().connected(),
                            "after " + elapsedMillis(stayStarted) + " ms: connected=" + realConnection.isConnected()
                                    + ", disconnected=" + (SandboxSession.remote() == null ? null : !SandboxSession.remote().connected()));
                }
                return next;
            }
            case LEAVING -> {
                SandboxManager.requestReturn();
                return advance(Part.RETURNING);
            }
            case RETURNING -> {
                if (SandboxSession.isActive() || (!Files.notExists(serverDirectory) && partTicks < DELETE_WAIT_TICKS)) {
                    return this;
                }
                if (round == 2) {
                    // The transfer that was kept is carried out outside the tick in which the sandbox was left.
                    return advance(Part.TRANSFERRING);
                }
                if (round == 3) {
                    if (!(mc.screen instanceof DisconnectedScreen) && partTicks < SETTLE_TICKS) {
                        return this;
                    }
                    String shown = mc.screen instanceof DisconnectedScreen screen ? JoinWorld.disconnectReason(screen)
                            : "the screen is " + mc.screen;
                    run.check("kick-shown-after-return", mc.level == null && shown.contains(KICK_TEXT),
                            "level=" + mc.level + ", screen=" + mc.screen + ", it says: " + shown);
                    run.note("stayed in the first sandbox for " + soakMillis / 1000 + " s");
                    return null;
                }
                inspectReturned(mc, run);
                run.state("SOAK_RETURNED", "millis", Long.toString(elapsedMillis(stayStarted)));
                return advance(Part.WAIT_LAUNCHER);
            }
            case WAIT_LAUNCHER -> {
                // The launcher reads where the server has the player's body and has the server say
                // something once more, now that the real world is on screen.
                readEvents();
                long sinceTarget = Math.floorMod(mc.level.getDayTime() - timeTarget, DAY_LENGTH_TICKS);
                if (!timeChecked && sinceTarget <= TIME_TOLERANCE_TICKS) {
                    timeChecked = true;
                    run.check("real-server-answers", true, "day time is " + timeTarget + " as requested");
                }
                if (events.chatAfter() && timeChecked) {
                    run.check("server-chat-shown-in-real-world",
                            chat().stream().anyMatch(message -> message.contains(SERVER_TEXT)), chatSummary());
                    // The reload may have sent the real world again: what is on screen now is what counts.
                    takeRealWorld(mc);
                    round = 2;
                    return advance(Part.ENTERING);
                }
                if (partTicks > CHUNK_WAIT_TICKS) {
                    run.check("real-world-works-again", false, "after " + partTicks + " ticks: day time is "
                            + mc.level.getDayTime() + " (" + timeTarget + " was asked for), the launcher said 'chat-after'="
                            + events.chatAfter() + ", screen=" + mc.screen);
                }
                return this;
            }
            case DEFERRING -> {
                requireInSandbox(mc, run);
                if (!transferInjected) {
                    transferInjected = true;
                    oldListener = realListener;
                    run.note("the real server asks for a transfer to " + host + ":" + port + " while the sandbox is open");
                    // What the server's packet does to the listener, in vanilla's own way.
                    realListener.handleTransfer(new ClientboundTransferPacket(host, port));
                    run.check("transfer-kept-in-sandbox", sandboxIntact(mc), intactState(mc));
                    return this;
                }
                if (partTicks >= EVENT_SETTLE_TICKS) {
                    run.check("transfer-not-followed-in-sandbox", sandboxIntact(mc) && realConnection.isConnected(),
                            intactState(mc) + ", the real server is connected=" + realConnection.isConnected());
                    run.check("transfer-notice-shown",
                            chat().stream().anyMatch(message -> message.contains(transferNotice())), chatSummary());
                    return advance(Part.LEAVING);
                }
            }
            case KICKED -> {
                requireInSandbox(mc, run);
                if (!kickAsked) {
                    kickAsked = true;
                    run.note("the launcher is asked to have the real server kick the player");
                    run.state("KICK_ASKED");
                    return this;
                }
                if (kickNoted == 0) {
                    if (realConnection.isConnected()) {
                        if (partTicks >= CHUNK_WAIT_TICKS) {
                            run.check("real-server-kicks", false, "after " + partTicks + " ticks the real server is still connected");
                        }
                        return this;
                    }
                    // The real server is gone. The sandbox's own server is asked for a day time, to see
                    // that it answers without the real one.
                    kickNoted = partTicks + EVENT_SETTLE_TICKS;
                    timeTarget = ((mc.level.getDayTime() / TIME_TOLERANCE_TICKS + 60L) * TIME_TOLERANCE_TICKS) % DAY_LENGTH_TICKS;
                    mc.player.connection.sendCommand("time set " + timeTarget);
                    return this;
                }
                if (partTicks < kickNoted) {
                    return this;
                }
                run.check("sandbox-survives-kick", sandboxIntact(mc), intactState(mc));
                run.check("disconnect-notice-shown",
                        chat().stream().anyMatch(message -> message.contains(disconnectNotice())), chatSummary());
                long sinceTarget = Math.floorMod(mc.level.getDayTime() - timeTarget, DAY_LENGTH_TICKS);
                run.check("sandbox-answers-without-server", sinceTarget <= TIME_TOLERANCE_TICKS,
                        "day time is " + mc.level.getDayTime() + " (" + timeTarget + " was asked for)");
                return advance(Part.LEAVING);
            }
            case TRANSFERRING -> {
                if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("transfer", false, "disconnected: " + JoinWorld.disconnectReason(screen));
                }
                if (mc.player != null && mc.level != null && mc.getConnection() != null && mc.getConnection() != oldListener
                        && chunksLoaded(mc)) {
                    boolean unmoved = realPos.equals(mc.player.blockPosition())
                            && mc.player.position().distanceTo(realVector) < POSITION_TOLERANCE;
                    run.check("transfer-joined-again", true, "connection=" + mc.getConnection().getConnection());
                    run.check("position-unchanged-after-transfer", unmoved, "was " + realVector + ", is " + mc.player.position());
                    run.state("TRANSFERRED", "millis", Long.toString(elapsedMillis(stayStarted)));
                    return advance(Part.TRANSFERRED);
                }
            }
            case TRANSFERRED -> {
                // The launcher waits for the server to report the player as joined a second time: step 4.
                if (ackAtLeast(4)) {
                    takeRealWorld(mc);
                    round = 3;
                    return advance(Part.ENTERING);
                }
            }
        }
        return this;
    }

    /** One tick of the stay: reacts to what the launcher does, and ends the stay when its time is over. */
    private Stage stay(Minecraft mc, SelfTestRun run) {
        int leaks = SandboxSession.outboundLeaks();
        if (leaks != leaksSeen) {
            leaksSeen = leaks;
            run.note("packets the outbound guard held back on their way from the sandbox's side to the real connection: "
                    + leaks + ", after " + elapsedMillis(stayStarted) + " ms\n" + SandboxSession.firstOutboundLeak());
        }

        if (controlAt == 0 && partTicks >= EVENT_SETTLE_TICKS) {
            mc.player.displayClientMessage(Component.literal(LOCAL_TEXT), false);
            controlAt = partTicks + EVENT_SETTLE_TICKS;
        } else if (controlAt > 0 && partTicks >= controlAt) {
            controlAt = -1;
            run.check("sandbox-chat-visible", chat().stream().anyMatch(message -> message.contains(LOCAL_TEXT)), chatSummary());
        }

        if (partTicks >= nextEventsRead) {
            nextEventsRead = partTicks + EVENTS_READ_TICKS;
            readEvents();
        }
        if (events.chats() > chatsSeen) {
            chatsSeen = events.chats();
            chatCheckAt = partTicks + EVENT_SETTLE_TICKS;
        }
        if (chatCheckAt > 0 && partTicks >= chatCheckAt) {
            chatCheckAt = 0;
            run.check("server-chat-hidden#" + chatsSeen, chat().stream().noneMatch(message -> message.contains(SERVER_TEXT)),
                    chatsSeen + " messages sent by the server; " + chatSummary());
        }
        for (Map.Entry<BlockPos, Block> change : events.blocks().entrySet()) {
            if (!blocksSeen.contains(change.getKey())) {
                // Looked at a moment later, when the packet has had time to reach the real world.
                blocksSeen.add(change.getKey());
                pendingBlocks.add(change);
                blockCheckAt = partTicks + EVENT_SETTLE_TICKS;
            }
        }
        if (!pendingBlocks.isEmpty() && partTicks >= blockCheckAt && checkBlocks(run)) {
            pendingBlocks.clear();
        }
        if (events.titles() > 0 && titleCheckAt == 0) {
            titleCheckAt = partTicks + EVENT_SETTLE_TICKS;
        }
        if (titleCheckAt > 0 && partTicks >= titleCheckAt) {
            titleCheckAt = -1;
            String shown = titlesOnScreen(mc);
            run.check("server-title-hidden", shown.isEmpty(), "after " + events.titles() + " titles from the server: " + shown);
        }
        if (events.reloads() > 0 && reloadState == 0) {
            reloadState = 1;
            reloadStartedTick = partTicks;
            run.note("the real server reloads its data, with a tag of its own changed, after "
                    + elapsedMillis(stayStarted) + " ms");
        }
        boolean waitingForTags = false;
        if (reloadState == 1) {
            RemoteSession remote = SandboxSession.remote();
            if (remote.level() != null && remote.player() != null) {
                reloadState = 2;
                run.check("survives-reload", SandboxSession.isActive() && mc.level == sandboxLevel && mc.player == sandboxPlayer,
                        "level is the sandbox's=" + (mc.level == sandboxLevel) + ", player is the sandbox's=" + (mc.player == sandboxPlayer));
                run.check("remote-connection-kept-after-reload", remote.connection() == realConnection && realConnection.isConnected(),
                        "connection=" + remote.connection());
                run.check("real-player-kept-after-reload", realPos.equals(remote.player().blockPosition()),
                        "was " + realPos + ", is " + remote.player().blockPosition());
            } else if (partTicks > reloadStartedTick + CHUNK_WAIT_TICKS) {
                reloadState = 3;
                run.check("real-world-back-after-reload", false,
                        "after " + (partTicks - reloadStartedTick) + " ticks: level=" + remote.level() + ", player=" + remote.player());
            }
        }
        if (reloadState == 2) {
            // The server sends its tags again when it reloads, and the launcher has changed one of the
            // pack's. They must be on the real server's side of the registries, and nowhere near the sandbox.
            boolean[] reloaded = {false};
            boolean[] own = {false, false};
            String[] seen = {"<not read>"};
            SandboxSession.remote().run(() -> {
                reloaded[0] = testTagIsTheReloadedOne();
                seen[0] = testTagText();
            });
            own[0] = hasTestTag();
            own[1] = diamondIsDirt();
            if (!reloaded[0] && partTicks <= reloadStartedTick + CHUNK_WAIT_TICKS) {
                waitingForTags = true;
            } else {
                reloadState = 3;
                run.check("remote-scope-sees-reloaded-tags", reloaded[0],
                        "for the real server " + TEST_TAG + " holds " + seen[0] + "; the sandbox's registry says " + testTagText());
                run.check("sandbox-tags-stay-their-own-after-reload", !own[0] && !own[1],
                        TEST_TAG + " has the diamond block=" + own[0] + ", diamond block is " + BlockTags.DIRT + "=" + own[1]);
            }
        }

        long elapsed = elapsedMillis(stayStarted);
        if (elapsed < soakMillis || waitingForTags) {
            return this;
        }
        if (!doneSaid) {
            doneSaid = true;
            // The last thing the launcher did may not have been read yet, and the checks after the return
            // go by what was read.
            readEvents();
            run.state("SOAK_DONE", "millis", Long.toString(elapsed), "chats", Integer.toString(events.chats()),
                    "blocks", Integer.toString(events.blocks().size()), "titles", Integer.toString(events.titles()),
                    "reloads", Integer.toString(events.reloads()));
        }
        // Step 2 of the launcher's acknowledgements: everything on its schedule has been done.
        if (ackAtLeast(2)) {
            run.check("no-outbound-leak", SandboxSession.outboundLeaks() == 0, SandboxSession.outboundLeaks()
                    + " packets were on their way from the sandbox's side to the real connection, and were held back"
                    + (SandboxSession.firstOutboundLeak() == null ? "" : "\n" + SandboxSession.firstOutboundLeak()));
            run.check("all-events-received", events.chats() >= 3 && events.blocks().size() >= 4 && events.titles() >= 1 && events.reloads() >= 1,
                    events.chats() + " chats, " + events.blocks().size() + " block changes, " + events.titles() + " titles, "
                            + events.reloads() + " reloads");
            Connection addon = addonConnection();
            run.check("addon-is-sandbox-all-along", addon != null && addon.isMemoryConnection(), "connection=" + addon);
            return advance(Part.LEAVING);
        }
        return this;
    }

    private void takeBaseline(Minecraft mc, SelfTestRun run) {
        realLevel = mc.level;
        realPlayer = mc.player;
        realMode = mc.gameMode;
        realListener = mc.getConnection();
        realConnection = realListener.getConnection();
        realPos = realPlayer.blockPosition();
        realVector = realPlayer.position();
        diamond = Blocks.DIAMOND_BLOCK.builtInRegistryHolder();
        dirt = BuiltInRegistries.BLOCK.getOrThrow(BlockTags.DIRT);
        run.note("baseline: position " + realVector + " in " + realPos + ", game mode " + realMode.getPlayerMode());
        // The launcher's data pack is on the server: its tags are the client's until the sandbox is opened.
        run.check("server-tag-received", hasTestTag(), TEST_TAG + " holds " + BuiltInRegistries.BLOCK.get(TEST_TAG)
                .map(tag -> tag.stream().map(holder -> String.valueOf(holder.unwrapKey().orElse(null))).toList()).orElse(List.of("the tag is absent")));
        run.check("server-vanilla-tag-received", diamondIsDirt(), "diamond block is " + BlockTags.DIRT + "=" + diamondIsDirt());
        JoinWorld.requireAlone(mc, run, "alone-in-the-world");
        Connection addon = addonConnection();
        run.check("addon-is-real-server", addon == realConnection, "connection=" + addon);
    }

    private void inspectTags(Minecraft mc, SelfTestRun run) {
        // In the sandbox the tags are the sandbox's data packs': vanilla's, without the server's additions.
        run.check("sandbox-tags-are-its-own", !hasTestTag() && !diamondIsDirt() && !dirtHasDiamond(),
                TEST_TAG + " present=" + hasTestTag() + ", diamond block is " + BlockTags.DIRT + "=" + diamondIsDirt()
                        + ", " + BlockTags.DIRT + " holds it=" + dirtHasDiamond());
        run.check("sandbox-tag-control", Blocks.DIRT.builtInRegistryHolder().is(BlockTags.DIRT), "dirt is " + BlockTags.DIRT);
        boolean[] seen = new boolean[3];
        boolean[] outside = new boolean[3];
        SandboxSession.remote().run(() -> {
            seen[0] = hasTestTag();
            seen[1] = diamondIsDirt();
            seen[2] = dirtHasDiamond();
        });
        outside[0] = hasTestTag();
        outside[1] = diamondIsDirt();
        outside[2] = dirtHasDiamond();
        run.check("remote-scope-sees-server-tags", seen[0] && seen[1] && seen[2],
                TEST_TAG + " present=" + seen[0] + ", diamond block is " + BlockTags.DIRT + "=" + seen[1]
                        + ", " + BlockTags.DIRT + " holds it=" + seen[2]);
        run.check("sandbox-scope-sees-sandbox-tags", !outside[0] && !outside[1] && !outside[2],
                TEST_TAG + " present=" + outside[0] + ", diamond block is " + BlockTags.DIRT + "=" + outside[1]
                        + ", " + BlockTags.DIRT + " holds it=" + outside[2]);
    }

    /**
     * Whether what the server changed has reached the real world, which is in the background. False while
     * the real world is not there to be read, because the server is sending it again.
     */
    private boolean checkBlocks(SelfTestRun run) {
        RemoteSession remote = SandboxSession.remote();
        if (remote.level() == null) {
            return false;
        }
        for (Map.Entry<BlockPos, Block> change : pendingBlocks) {
            BlockState[] found = {null};
            remote.run(() -> found[0] = remote.level().getBlockState(change.getKey()));
            blocksChecked++;
            run.check("real-world-follows-server#" + blocksChecked,
                    found[0] != null && found[0].is(change.getValue()),
                    change.getValue() + " at " + change.getKey() + ": the real world has " + found[0]);
        }
        return true;
    }

    private void inspectReturned(Minecraft mc, SelfTestRun run) {
        run.check("back-in-world", mc.level != null && mc.player != null, "level=" + mc.level + ", player=" + mc.player + ", screen=" + mc.screen);
        run.check("same-connection", mc.getConnection() != null && mc.getConnection().getConnection() == realConnection,
                "connection=" + (mc.getConnection() == null ? null : mc.getConnection().getConnection()));
        boolean unmoved = realPos.equals(mc.player.blockPosition()) && mc.player.position().distanceTo(realVector) < POSITION_TOLERANCE;
        run.check("position-unchanged", unmoved, "was " + realVector + ", is " + mc.player.position());
        // A reload sends the server's tags again, but not its world: everything is as it was left.
        boolean survived = mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode;
        run.check("same-objects", survived, "the server reloaded " + events.reloads() + " times; level is the old one=" + (mc.level == realLevel)
                + ", player=" + (mc.player == realPlayer) + ", game mode=" + (mc.gameMode == realMode));
        int agreed = 0;
        String firstMismatch = null;
        for (Map.Entry<BlockPos, Block> change : events.blocks().entrySet()) {
            BlockState state = mc.level.getBlockState(change.getKey());
            if (state.is(change.getValue())) {
                agreed++;
            } else if (firstMismatch == null) {
                firstMismatch = change.getValue() + " at " + change.getKey() + ": the client has " + state;
            }
        }
        run.check("world-agrees-with-server", agreed == events.blocks().size() && agreed > 0,
                agreed + " of " + events.blocks().size() + " blocks the server changed are as the server set them"
                        + (firstMismatch == null ? "" : "; first mismatch: " + firstMismatch));
        // What is back must be the server's tags as it last sent them. With a reload that is the pack's
        // tag as it was changed, not the one from before the sandbox was opened.
        boolean tagsAsTheServerHasThem = diamondIsDirt() && dirtHasDiamond()
                && (events.reloads() > 0 ? testTagIsTheReloadedOne() : hasTestTag());
        run.check("tags-restored", tagsAsTheServerHasThem, TEST_TAG + " holds " + testTagText() + " (" + events.reloads()
                + " reloads), diamond block is " + BlockTags.DIRT + "=" + diamondIsDirt()
                + ", " + BlockTags.DIRT + " holds it=" + dirtHasDiamond());
        Connection addon = addonConnection();
        run.check("addon-is-real-server-again", addon == realConnection, "connection=" + addon);
        run.check("sandbox-world-deleted", Files.notExists(serverDirectory), "directory " + serverDirectory + " still exists");
        run.check("no-outbound-leak-after-return", SandboxSession.outboundLeaks() == 0,
                SandboxSession.outboundLeaks() + " packets were held back on their way from the sandbox's side to the real connection"
                        + (SandboxSession.firstOutboundLeak() == null ? "" : "\n" + SandboxSession.firstOutboundLeak()));
        requestTime(mc, run);
    }

    /** What the real server is now: a reload or joining it again makes new objects. */
    private void takeRealWorld(Minecraft mc) {
        realListener = mc.getConnection();
        realConnection = realListener.getConnection();
        realPos = mc.player.blockPosition();
        realVector = mc.player.position();
    }

    /**
     * Whether the sandbox is still what is on screen and the client is not leaving it: following a transfer
     * or being kicked at once would have put up the disconnect or the connecting screen. Whatever screen
     * the sandbox has meanwhile is its own business, such as its loading screen going away.
     */
    private boolean sandboxIntact(Minecraft mc) {
        return SandboxSession.isActive() && mc.level == sandboxLevel && mc.player == sandboxPlayer
                && !(mc.screen instanceof DisconnectedScreen) && !(mc.screen instanceof ConnectScreen);
    }

    private String intactState(Minecraft mc) {
        return "active=" + SandboxSession.isActive() + ", level is the sandbox's=" + (mc.level == sandboxLevel)
                + ", player is the sandbox's=" + (mc.player == sandboxPlayer) + ", screen=" + mc.screen;
    }

    private boolean snapshotChunksLoaded(Minecraft mc) {
        WorldSnapshot snapshot = SandboxSession.current().snapshot();
        for (int chunkX = snapshot.minChunkX(); chunkX <= snapshot.maxChunkX(); chunkX++) {
            for (int chunkZ = snapshot.minChunkZ(); chunkZ <= snapshot.maxChunkZ(); chunkZ++) {
                if (snapshot.chunk(chunkX, chunkZ) == null) {
                    continue;
                }
                if (mc.level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean chunksLoaded(Minecraft mc) {
        BlockPos pos = mc.player.blockPosition();
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                LevelChunk chunk = mc.level.getChunkSource().getChunk(chunkX + dx, chunkZ + dz, ChunkStatus.FULL, false);
                if (chunk == null) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Ends the scenario if the sandbox was left early, for example because its server crashed. */
    private void requireInSandbox(Minecraft mc, SelfTestRun run) {
        if (!SandboxSession.isActive()) {
            run.check("stays-in-sandbox", false, "left the sandbox on its own: level=" + mc.level + ", screen=" + mc.screen);
        }
    }

    /**
     * How the sandbox says that the real server's transfer is kept for later. Asked for when it is looked
     * for: this scenario is made in the first tick of the client, before the mods' language is loaded.
     */
    private static String transferNotice() {
        return Component.translatable("oleland.message.transfer_deferred").getString();
    }

    /** How the sandbox says that the real server is gone, up to the reason. */
    private static String disconnectNotice() {
        return Component.translatable("oleland.message.remote_disconnected", "").getString();
    }

    private static boolean hasTestTag() {
        return BuiltInRegistries.BLOCK.get(TEST_TAG).map(tag -> tag.stream().anyMatch(holder -> holder.value() == Blocks.DIAMOND_BLOCK)).orElse(false);
    }

    /** Whether the pack's tag is as the launcher made it for the reload: the emerald block, and no diamond block. */
    private static boolean testTagIsTheReloadedOne() {
        return BuiltInRegistries.BLOCK.get(TEST_TAG).map(tag -> tag.stream().anyMatch(holder -> holder.value() == Blocks.EMERALD_BLOCK)
                && tag.stream().noneMatch(holder -> holder.value() == Blocks.DIAMOND_BLOCK)).orElse(false);
    }

    private static String testTagText() {
        return BuiltInRegistries.BLOCK.get(TEST_TAG)
                .map(tag -> tag.stream().map(holder -> String.valueOf(holder.unwrapKey().orElse(null))).toList())
                .orElse(List.of("the tag is absent")).toString();
    }

    /** Asked of a holder that was taken before the sandbox was opened. */
    private boolean diamondIsDirt() {
        return diamond.is(BlockTags.DIRT);
    }

    /** Asked of a tag that was taken before the sandbox was opened. */
    private boolean dirtHasDiamond() {
        return dirt.stream().anyMatch(holder -> holder.value() == Blocks.DIAMOND_BLOCK);
    }

    private static Connection addonConnection() {
        ClientPlayNetworkAddon addon = ClientNetworkingImpl.getClientPlayAddon();
        return addon == null ? null : ((FabricAddonAccessor) (Object) addon).oleland$connection();
    }

    /** The texts of the chat on screen, including what has faded. */
    private static List<String> chat() {
        try {
            Field messages = ChatComponent.class.getDeclaredField("allMessages");
            messages.setAccessible(true);
            List<String> texts = new ArrayList<>();
            for (GuiMessage message : (List<GuiMessage>) messages.get(Minecraft.getInstance().gui.getChat())) {
                texts.add(message.content().getString());
            }
            return texts;
        } catch (ReflectiveOperationException e) {
            return List.of("<chat not readable: " + e + ">");
        }
    }

    /** The texts of the chat on screen, the newest ones first: enough to see what came last. */
    private static String chatSummary() {
        List<String> texts = chat();
        int shown = Math.min(5, texts.size());
        return "the chat holds " + texts.size() + " messages; the newest " + shown + " are "
                + texts.subList(0, shown) + (shown < texts.size() ? "; the oldest one is " + texts.get(texts.size() - 1) : "");
    }

    /** Title, subtitle and action bar text that is on screen; empty when there is none. */
    private static String titlesOnScreen(Minecraft mc) {
        List<String> shown = new ArrayList<>();
        try {
            Gui gui = mc.gui;
            for (String name : List.of("title", "subtitle", "overlayMessageString")) {
                Field field = Gui.class.getDeclaredField(name);
                field.setAccessible(true);
                Object value = field.get(gui);
                if (value instanceof Component component && !component.getString().isEmpty()) {
                    shown.add(name + "=" + component.getString());
                }
            }
        } catch (ReflectiveOperationException e) {
            return "<not readable: " + e + ">";
        }
        return String.join(", ", shown);
    }

    /** What the launcher has done on the test server so far, see the launcher's soak schedule. */
    private void readEvents() {
        if (eventsFile == null || !Files.exists(eventsFile)) {
            return;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(eventsFile, StandardCharsets.US_ASCII);
        } catch (IOException e) {
            return;
        }
        int chats = 0;
        int titles = 0;
        int reloads = 0;
        boolean chatAfter = false;
        Map<BlockPos, Block> blocks = new LinkedHashMap<>();
        for (String line : lines) {
            String[] words = line.trim().split(" ");
            switch (words[0]) {
                case "chat" -> chats++;
                case "chat-after" -> chatAfter = true;
                case "title" -> titles++;
                case "reload" -> reloads++;
                case "block" -> {
                    if (words.length == 5) {
                        Block block = BuiltInRegistries.BLOCK.getValue(Identifier.tryParse(words[4]));
                        BlockPos pos = new BlockPos(Integer.parseInt(words[1]), Integer.parseInt(words[2]), Integer.parseInt(words[3]));
                        blocks.put(pos, block);
                    }
                }
                default -> {
                }
            }
        }
        events = new Events(chats, titles, reloads, blocks, chatAfter);
    }

    /** Whether the launcher has got as far as {@code step}, see the launcher's acknowledgements. */
    private boolean ackAtLeast(int step) {
        if (ackFile == null || !Files.exists(ackFile)) {
            return false;
        }
        try {
            return Integer.parseInt(Files.readString(ackFile, StandardCharsets.US_ASCII).trim()) >= step;
        } catch (IOException | NumberFormatException e) {
            return false;
        }
    }

    private void requestTime(Minecraft mc, SelfTestRun run) {
        long current = mc.level.getDayTime();
        timeTarget = ((current / TIME_TOLERANCE_TICKS + 60L) * TIME_TOLERANCE_TICKS) % DAY_LENGTH_TICKS;
        run.note("requesting day time " + timeTarget + " from the real server (currently " + current + ")");
        mc.player.connection.sendCommand("time set " + timeTarget);
    }

    private Stage advance(Part next) {
        part = next;
        partTicks = 0;
        return this;
    }

    private static long elapsedMillis(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
    }
}
