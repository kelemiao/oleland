package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.mixin.session.FabricAddonAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.JoinWorld.Marker;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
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
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Scenario "soak": the acceptance of milestone M2. The sandbox stays open for some minutes while the
 * test server goes on: it talks, changes blocks and reloads its data. The player must not be kicked, the
 * sandbox's screen must stay the sandbox's, and afterwards the client must agree with the server again.
 *
 * <p>Before the sandbox is opened the launcher has a data pack on the test server that adds a tag of its
 * own and puts the diamond block into {@code #minecraft:dirt}. That is what tells the real server's
 * tags from the sandbox's: the sandbox's world reads the tags of the data packs the client has, and for
 * a tag the server has it holds what the server said. The pack puts the emerald block into
 * {@code #minecraft:planks} as well, which vanilla's recipes are read against: in the sandbox's world the
 * crafting table is made of planks as the server understands them.
 *
 * <p>The world on the screen is the real one while the sandbox runs in it. So what the server says and
 * changes is kept, and is on the screen once the player is back. That goes for a reload of the server's
 * data too: it sends its tags and its recipes again, and nothing more comes of it while the player is in
 * the sandbox; the tags are the reloaded ones once they are back.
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
    /** How long the server of the sandbox may take to answer what is asked of it. */
    private static final int SERVER_ANSWER_TICKS = 100;
    /** Ticks between an event and looking for what it did. */
    private static final int EVENT_SETTLE_TICKS = 20;
    private static final int EVENTS_READ_TICKS = 10;
    private static final int CONNECTED_CHECK_TICKS = 100;
    /** Ticks the test waits for the rain to come up once asked for: a hundredth a tick, five seconds for the whole way. */
    private static final int RAIN_WAIT_TICKS = 300;
    /** How far the rain level may have moved between the tick before the key and the sandbox's first one in charge. */
    private static final float RAIN_TOLERANCE = 0.1f;
    private static final long STAY_TIMEOUT_EXTRA_MILLIS = 180_000L;
    private static final long TRANSFER_TIMEOUT_MILLIS = 60_000L;
    private static final double POSITION_TOLERANCE = 1.0e-4;
    private static final double STILL_TOLERANCE = 1.0e-10;
    private static final long TIME_TOLERANCE_TICKS = 100L;
    private static final long DAY_LENGTH_TICKS = 24000L;

    private enum Part {
        BASELINE,
        ENTERING,
        WAIT_SANDBOX,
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

    /** What the sandbox's server says the planks of its crafting table's recipe are, or why it could not say. */
    private record PlanksOnTheSandbox(Set<ResourceKey<Item>> items, String trouble) {
        @Override
        public String toString() {
            return trouble == null ? "the crafting table's recipe asks for " + items.size() + " items" : trouble;
        }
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
    /** Where the player stood when the marker was taken down. */
    private BlockPos markersFrom;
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
    /** What the sandbox's server answered of the planks its world was read against, and when it was asked. */
    private final AtomicReference<PlanksOnTheSandbox> planksOnTheSandbox = new AtomicReference<>();
    private int planksAskedAt = -1;
    private Path serverDirectory;
    /** Whether the real server's reload was seen in the events, so that it is looked at once. */
    private boolean reloadSeen;
    /** Whether the real server's transfer packet was followed, and when it was handed to the client. */
    private boolean transferHanded;
    private int transferAt;
    /** A block change asked of the sandbox's server while the real one is gone, and from which tick the answer is waited for. */
    private BlockPos askedOfSandbox;
    private int sandboxAnswerAt;
    private long dayTimeWhenAsked;
    private boolean sandboxAnswerChecked;

    private long stayStarted;
    /** The rain level in the last tick before the key. */
    private float rainBefore;
    private int controlAt;
    private int chatCheckAt;
    private int chatsSeen;
    private final Set<BlockPos> blocksSeen = new HashSet<>();
    /**
     * Where the launcher has the server change blocks while the sandbox is open, counted from the block the
     * player stands in. The world is used again between runs, so a spot may show anything before.
     */
    private static final int[][] SOAK_OFFSETS = {{-4, 0, 0}, {-4, 1, 0}, {0, 0, -4}, {-4, 0, -4}};
    /** What the screen showed at each of those spots before the sandbox was opened. */
    private final Map<BlockPos, BlockState> soakSpotsBefore = new HashMap<>();
    /** Block changes of the server, each looked at in the real world a moment after the launcher noted it. */
    private final List<Map.Entry<BlockPos, Block>> pendingBlocks = new ArrayList<>();
    private int blockCheckAt;
    private int titleCheckAt;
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
    /** Where the player was moved once the real server was gone, from which tick the sandbox's server was asked where it has them, and its answer. */
    private Vec3 movedWithoutServer;
    private int moveAt;
    private final AtomicReference<Vec3> positionOnTheSandbox = new AtomicReference<>();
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
        markersFrom = mc.player.blockPosition().immutable();
        markers = List.of(JoinWorld.goldMarker(mc, run));
        return markers;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        switch (part) {
            case BASELINE -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks == 1) {
                    // The launcher has had the player stand on the test spot since the marker was taken down, round
                    // wherever they stood when they came into the world, and moved it by the difference.
                    markers = JoinWorld.movedTo(markers, markersFrom, mc);
                    // It rains before the sandbox is opened, and is to go on raining in it for the whole
                    // stay: the sandbox's world has the weather of the screen, and does not change it on its own.
                    mc.player.connection.sendCommand("weather rain");
                }
                if (partTicks > RAIN_WAIT_TICKS && !rainIsUp(mc)) {
                    run.check("rain-comes-up", false, "the weather was asked to rain " + partTicks + " ticks ago; the rain level is "
                            + mc.level.getRainLevel(1.0F));
                }
                // The launcher is still at work around the player when the markers arrive: the soak's
                // tags among other things. Going ahead earlier left without a world to check around.
                if (ackAtLeast(1) && partTicks >= SETTLE_TICKS && rainIsUp(mc)) {
                    takeBaseline(mc, run);
                    rainBefore = mc.level.getRainLevel(1.0F);
                    return advance(Part.ENTERING);
                }
            }
            case ENTERING -> {
                JoinWorld.requireInWorld(mc, run);
                boolean opened = SandboxManager.enter();
                run.check(round == 1 ? "sandbox-opens" : "sandbox-opens-again#" + round,
                        opened, SandboxSession.lastFailure() == null ? "nothing held the game up" : SandboxSession.lastFailure().toString());
                return advance(Part.WAIT_SANDBOX);
            }
            case WAIT_SANDBOX -> {
                if (SandboxManager.state() == SandboxManager.State.ACTIVE) {
                    if (round == 1 && planksAskedAt < 0) {
                        planksAskedAt = partTicks;
                        askTheSandboxWhatItReads();
                    }
                    if (round == 1 && planksOnTheSandbox.get() == null && partTicks - planksAskedAt < SERVER_ANSWER_TICKS) {
                        // The answer comes a tick or two later, on the sandbox's server's own thread.
                        return this;
                    }
                    // The world is the real one still; only who the client talks to has changed.
                    requireInSandbox(mc, run);
                    serverDirectory = SandboxSession.current().server().directory();
                    Connection addon = addonConnection();
                    run.check(round == 1 ? "addon-is-sandbox" : "addon-is-sandbox-again#" + round,
                            addon != null && addon.isMemoryConnection(), "connection=" + addon);
                    if (round == 1) {
                        // The sandbox's world was made in the background. It runs the vanilla data packs; the
                        // client's tags must still be the real server's, with what its pack adds.
                        inspectTags(run);
                        inspectTheSandboxTags(run);
                        // It rains as it did: the sandbox's world has the weather of the screen from the
                        // moment the player was taken in, and says nothing of its own on the way in.
                        run.check("weather-unchanged", mc.level.isRaining() && Math.abs(mc.level.getRainLevel(1.0F) - rainBefore) <= RAIN_TOLERANCE,
                                "rain level was " + rainBefore + " before the key and is " + mc.level.getRainLevel(1.0F) + " (" + (mc.level.isRaining() ? "raining" : "not raining")
                                        + ") as the sandbox takes over");
                    }
                    if (round > 1) {
                        // The same sandbox as before; only what the real server does meanwhile is different.
                        return advance(round == 2 ? Part.DEFERRING : Part.KICKED);
                    }
                    stayStarted = System.nanoTime();
                    run.state("SOAK_ENTERED", "millis", Long.toString(elapsedMillis(stayStarted)));
                    nextConnectedCheck = partTicks + CONNECTED_CHECK_TICKS;
                    return advance(Part.STAY);
                }
                JoinWorld.requireInWorld(mc, run);
            }
            case STAY -> {
                requireInSandbox(mc, run);
                Stage next = stay(mc, run);
                if (partTicks >= nextConnectedCheck) {
                    nextConnectedCheck = partTicks + CONNECTED_CHECK_TICKS;
                    run.check("still-connected#" + (partTicks / CONNECTED_CHECK_TICKS), realConnection.isConnected(),
                            "after " + elapsedMillis(stayStarted) + " ms: connected=" + realConnection.isConnected());
                    // Nothing changed the weather in the sandbox, and its world's does not change on its own.
                    run.check("rain-stays#" + (partTicks / CONNECTED_CHECK_TICKS), mc.level.isRaining() && mc.level.getRainLevel(1.0F) >= 1.0F - RAIN_TOLERANCE,
                            "after " + elapsedMillis(stayStarted) + " ms in the sandbox: rain level " + mc.level.getRainLevel(1.0F) + " (" + (mc.level.isRaining() ? "raining" : "not raining") + ")");
                }
                return next;
            }
            case LEAVING -> {
                SandboxManager.requestReturn();
                return advance(Part.RETURNING);
            }
            case RETURNING -> {
                // Leaving is carried out at the end of the tick after it is asked for.
                if (partTicks < 2 || SandboxSession.isActive() || (!Files.notExists(serverDirectory) && partTicks < DELETE_WAIT_TICKS)) {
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
                    // Only what is on screen now counts for the next sandbox.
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
                    transferAt = partTicks;
                    run.note("the real server asks for a transfer to " + host + ":" + port + " while the sandbox is open");
                    // The way a packet of the real server reaches the client: through the sandbox's say in it.
                    ClientboundTransferPacket transfer = new ClientboundTransferPacket(host, port);
                    SandboxSession.dispatch(realListener, transfer, () -> {
                        transferHanded = true;
                        transfer.handle(realListener);
                    });
                    run.check("transfer-kept-in-sandbox", !transferHanded && sandboxIntact(mc), intactState(mc) + ", the transfer was followed="
                            + transferHanded);
                    return this;
                }
                if (partTicks >= transferAt + EVENT_SETTLE_TICKS) {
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
                    // The real server is gone. The sandbox's own server is asked to remove the gold marker,
                    // to see that it answers without the real one.
                    NativeHostChecks.detached(run,SandboxSession.current(),realListener);
                    askedOfSandbox = markers.get(0).pos();
                    boolean priorSync=io.github.kelemiao.oleland.OlelandConfig.syncServerCommands();
                    try {
                        // Even an explicitly enabled remote command-sync option must
                        // now operate only on the admitted local host, never the dead source.
                        io.github.kelemiao.oleland.OlelandConfig.setSyncServerCommands(true);
                        mc.player.connection.sendCommand("setblock " + askedOfSandbox.getX() + " " + askedOfSandbox.getY() + " " + askedOfSandbox.getZ()
                                + " minecraft:air");
                    } finally {
                        io.github.kelemiao.oleland.OlelandConfig.setSyncServerCommands(priorSync);
                    }
                    dayTimeWhenAsked = mc.level.getDayTime();
                    sandboxAnswerAt = partTicks + SERVER_ANSWER_TICKS;
                    kickNoted = partTicks;
                    return this;
                }
                if (!sandboxAnswerChecked) {
                    if (mc.level.getBlockState(askedOfSandbox).isAir()) {
                        sandboxAnswerChecked = true;
                        run.check("sandbox-answers-without-server", true, "asked to remove the gold marker while the real server is gone, and it is gone");
                    } else if (partTicks >= sandboxAnswerAt) {
                        run.check("sandbox-answers-without-server", false, "the gold marker is still " + mc.level.getBlockState(askedOfSandbox)
                                + " after " + partTicks + " ticks");
                    } else {
                        return this;
                    }
                }
                if (movedWithoutServer == null) {
                    // The real server is gone: the player goes on moving in the sandbox, and the sandbox's
                    // server still follows, which is to say the sandbox does not lean on the real one.
                    movedWithoutServer = JoinWorld.roomToStand(mc, mc.player);
                    mc.player.setPos(movedWithoutServer);
                    moveAt = partTicks + EVENT_SETTLE_TICKS;
                    return this;
                }
                if (positionOnTheSandbox.get() == null) {
                    if (partTicks < moveAt + SERVER_ANSWER_TICKS) {
                        if (partTicks >= moveAt) {
                            // Asked anew every tick until the server has said where it has its player.
                            SandboxServer sandboxServer = SandboxSession.current().server();
                            sandboxServer.execute(() -> {
                                List<ServerPlayer> players = sandboxServer.getPlayerList().getPlayers();
                                if (players.size() == 1) {
                                    positionOnTheSandbox.set(players.get(0).position());
                                }
                            });
                        }
                        return this;
                    }
                    run.check("moves-without-server", false,
                            "the sandbox's server did not say in " + (partTicks - moveAt) + " ticks where it has the player");
                } else {
                    Vec3 here = mc.player.position();
                    Vec3 there = positionOnTheSandbox.get();
                    run.check("moves-without-server", here.distanceTo(movedWithoutServer) < STILL_TOLERANCE
                            && there.distanceTo(movedWithoutServer) < POSITION_TOLERANCE, "the player was moved to " + movedWithoutServer
                                    + " with the real server gone; the client has them at " + here + " and the sandbox's server at " + there);
                }
                run.check("sandbox-survives-kick", sandboxIntact(mc), intactState(mc));
                run.check("disconnect-notice-shown",
                        chat().stream().anyMatch(message -> message.contains(disconnectNotice())), chatSummary());
                run.check("time-goes-on-without-server", mc.level.getDayTime() > dayTimeWhenAsked, "day time was " + dayTimeWhenAsked
                        + " when the real server was gone, and is " + mc.level.getDayTime());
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
        if (!pendingBlocks.isEmpty() && partTicks >= blockCheckAt && checkBlocks(mc, run)) {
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
        if (!reloadSeen && events.reloads() > 0) {
            reloadSeen = true;
            // The real server reloaded its data and sent its tags again, and the launcher has changed what
            // its pack puts in them. None of that is the sandbox's: the world on the screen is as it was
            // when the sandbox took over, so the new tags are kept for the way back, as the server's chat
            // and block changes are. The sandbox itself goes on.
            run.check("reload-kept-out-of-the-sandbox", sandboxIntact(mc) && !testTagIsTheReloadedOne()
                    && hasTestTag() && diamondIsDirt() && dirtHasDiamond(), intactState(mc) + "; " + TEST_TAG
                            + " holds " + testTagText() + ", diamond block is " + BlockTags.DIRT + "=" + diamondIsDirt()
                            + ", " + BlockTags.DIRT + " holds it=" + dirtHasDiamond());
            run.note("the real server reloads its data, with a tag of its own changed, after "
                    + elapsedMillis(stayStarted) + " ms; the sandbox goes on");
        }

        long elapsed = elapsedMillis(stayStarted);
        if (elapsed < soakMillis) {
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
            run.check("all-events-received", events.chats() >= 3 && events.blocks().size() >= 4 && events.titles() >= 1 && events.reloads() >= 1,
                    events.chats() + " chats, " + events.blocks().size() + " block changes, " + events.titles() + " titles, "
                            + events.reloads() + " reloads");
            Connection addon = addonConnection();
            run.check("addon-is-sandbox-all-along", addon != null && addon.isMemoryConnection(), "connection=" + addon);
            return advance(Part.LEAVING);
        }
        return this;
    }

    /** Whether it rains as hard as it gets: the level is all the way up. */
    private static boolean rainIsUp(Minecraft mc) {
        return mc.level.isRaining() && mc.level.getRainLevel(1.0F) >= 1.0F;
    }

    private void takeBaseline(Minecraft mc, SelfTestRun run) {
        realLevel = mc.level;
        realPlayer = mc.player;
        realMode = mc.gameMode;
        realListener = mc.getConnection();
        realConnection = realListener.getConnection();
        realPos = realPlayer.blockPosition();
        realVector = realPlayer.position();
        takeSoakSpots(mc);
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

    private void inspectTags(SelfTestRun run) {
        // The sandbox's world runs the vanilla data packs. The client's registries are the real server's,
        // and the sandbox's world being made must not have written vanilla's tags into them.
        run.check("server-tags-kept-in-sandbox", hasTestTag() && diamondIsDirt() && dirtHasDiamond(),
                TEST_TAG + " present=" + hasTestTag() + ", diamond block is " + BlockTags.DIRT + "=" + diamondIsDirt()
                        + ", " + BlockTags.DIRT + " holds it=" + dirtHasDiamond());
        run.check("tag-objects-kept", BuiltInRegistries.BLOCK.getOrThrow(BlockTags.DIRT) == dirt, "the tag " + BlockTags.DIRT + " is another object now");
        run.check("vanilla-tag-control", Blocks.DIRT.builtInRegistryHolder().is(BlockTags.DIRT), "dirt is " + BlockTags.DIRT);
    }

    /** Asks the sandbox's server, on its own thread, what the planks of its crafting table's recipe are. */
    private void askTheSandboxWhatItReads() {
        SandboxServer server = SandboxSession.current().server();
        server.execute(() -> {
            try {
                planksOnTheSandbox.set(new PlanksOnTheSandbox(ServerWithoutTags.planksOfTheCraftingTable(server), null));
            } catch (RuntimeException failure) {
                // Read as "not what was hoped": to be said by the check, not to stop the sandbox's server.
                planksOnTheSandbox.set(new PlanksOnTheSandbox(Set.of(), "reading it threw " + failure));
            }
        });
    }

    /**
     * The sandbox's world reads the tags of the data packs the client has, each one holding what the real
     * server said of it where the server has it. So {@code #minecraft:planks} in the sandbox's world is the
     * server's, the emerald block its pack put in included: a recipe of the sandbox asks for planks as the
     * server understands them.
     */
    private void inspectTheSandboxTags(SelfTestRun run) {
        PlanksOnTheSandbox read = planksOnTheSandbox.get();
        Set<ResourceKey<Item>> asTheServerSaysThem = ServerWithoutTags.theServersPlanks();
        boolean alike = read != null && read.trouble() == null && read.items().containsAll(asTheServerSaysThem)
                && asTheServerSaysThem.contains(ServerWithoutTags.EMERALD_BLOCK);
        run.check("sandbox-reads-the-servers-tags", alike, (read == null ? "the sandbox's server said nothing in " + SERVER_ANSWER_TICKS + " ticks" : read.toString())
                + "; the server's " + ItemTags.PLANKS + " holds " + asTheServerSaysThem.size() + " items, the emerald block "
                + (asTheServerSaysThem.contains(ServerWithoutTags.EMERALD_BLOCK) ? "among them" : "not among them"));
    }

    /**
     * Whether the server's changes are kept for the way back: the screen shows each spot as it showed it
     * before the sandbox was opened, whatever that was. Not being what the server set is not enough: the
     * world is used again between runs, and a spot may have shown that block all along.
     */
    private boolean checkBlocks(Minecraft mc, SelfTestRun run) {
        for (Map.Entry<BlockPos, Block> change : pendingBlocks) {
            BlockState shown = mc.level.getBlockState(change.getKey());
            BlockState before = soakSpotsBefore.get(change.getKey());
            blocksChecked++;
            run.check("server-change-kept#" + blocksChecked, before != null && shown == before,
                    change.getValue() + " at " + change.getKey() + ": the real server set it, the screen showed " + before
                            + " before the sandbox" + (before == null ? " (not one of the spots looked at)" : "") + " and shows " + shown);
        }
        return true;
    }

    private void inspectReturned(Minecraft mc, SelfTestRun run) {
        run.check("back-in-world", mc.level != null && mc.player != null, "level=" + mc.level + ", player=" + mc.player + ", screen=" + mc.screen);
        run.check("same-connection", mc.getConnection() != null && mc.getConnection() == realListener,
                "listener=" + mc.getConnection() + ", real=" + realListener);
        boolean unmoved = realPos.equals(mc.player.blockPosition()) && mc.player.position().distanceTo(realVector) < STILL_TOLERANCE;
        run.check("position-unchanged", unmoved, "was " + realVector + ", is " + mc.player.position());
        // A reload sends the server's tags again, but not its world: everything is as it was left.
        boolean survived = mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode;
        run.check("same-objects", survived, "level is the one from before the sandbox=" + (mc.level == realLevel)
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
        run.check("sandbox-world-deleted", Files.notExists(serverDirectory),
                "the directory of its world " + (Files.notExists(serverDirectory) ? "is gone" : "is still there: " + serverDirectory));
        // What was said in the sandbox was said in the sandbox.
        run.check("sandbox-chat-discarded", chat().stream().noneMatch(message -> message.contains(LOCAL_TEXT)), chatSummary());
        requestTime(mc, run);
    }

    /** What the real server is now: joining it again, as after a transfer, makes new objects. */
    private void takeRealWorld(Minecraft mc) {
        realLevel = mc.level;
        realPlayer = mc.player;
        realMode = mc.gameMode;
        realListener = mc.getConnection();
        realConnection = realListener.getConnection();
        realPos = mc.player.blockPosition();
        realVector = mc.player.position();
        takeSoakSpots(mc);
    }

    private void takeSoakSpots(Minecraft mc) {
        soakSpotsBefore.clear();
        for (int[] offset : SOAK_OFFSETS) {
            BlockPos spot = realPos.offset(offset[0], offset[1], offset[2]);
            soakSpotsBefore.put(spot, mc.level.getBlockState(spot));
        }
    }

    /**
     * Whether the sandbox is still in charge and the client is not leaving it: following a transfer or
     * being kicked at once would have put up the disconnect or the connecting screen.
     */
    private boolean sandboxIntact(Minecraft mc) {
        SandboxSession session = SandboxSession.current();
        return session != null && session.inCharge() && mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode
                && !(mc.screen instanceof DisconnectedScreen) && !(mc.screen instanceof ConnectScreen);
    }

    private String intactState(Minecraft mc) {
        SandboxSession session = SandboxSession.current();
        return "in charge=" + (session != null && session.inCharge()) + ", level is the real one=" + (mc.level == realLevel)
                + ", player=" + (mc.player == realPlayer) + ", screen=" + mc.screen;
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
        if (!SandboxSession.isActive() || !SandboxSession.current().inCharge()) {
            run.check("stays-in-sandbox", false, "left the sandbox on its own: level=" + mc.level + ", screen=" + mc.screen + ", failure="
                    + SandboxSession.lastFailure());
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
        List<String> texts = new ArrayList<>();
        // The existing formal mixin accessor maps the real native chat list in every runtime namespace.
        for (GuiMessage message : ((ChatComponentAccessor) (Object) Minecraft.getInstance().gui.getChat()).oleland$allMessages()) {
            texts.add(message.content().getString());
        }
        return texts;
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
            List<String> names = List.of("title", "subtitle", "overlayMessageString");
            // These three exact intermediary fields are from 1.21.11 vanilla's matching Tiny mapping.
            // Native named/dev and unobfuscated nodes use the actual named fields. No heuristic fallback.
            List<String> intermediaryFields = List.of("field_2016", "field_2039", "field_2018");
            var mappings = FabricLoader.getInstance().getMappingResolver();
            String intermediaryOwner = "net.minecraft.class_329";
            boolean named = Gui.class.getName().equals("net.minecraft.client.gui.Gui");
            if (!named && !mappings.mapClassName("intermediary", intermediaryOwner).equals(Gui.class.getName())) {
                throw new IllegalStateException("native Gui runtime namespace does not match the audited owner");
            }
            Set<Field> seen = new HashSet<>();
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                String runtimeName = named ? name : mappings.mapFieldName("intermediary", intermediaryOwner,
                        intermediaryFields.get(i), "Lnet/minecraft/class_2561;");
                Field field = Gui.class.getDeclaredField(runtimeName);
                if (field.getType() != Component.class || Modifier.isStatic(field.getModifiers()) || !seen.add(field)) {
                    throw new IllegalStateException("native Gui text field did not match its exact mapping: " + name);
                }
                field.setAccessible(true);
                Object value = field.get(gui);
                if (value instanceof Component component && !component.getString().isEmpty()) {
                    shown.add(name + "=" + component.getString());
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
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
