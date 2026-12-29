package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.mixin.session.LevelRendererAccessor;
import io.github.kelemiao.oleland.kernel.InputEvidence;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Scenario "sync": the four real-server synchronization settings switched on (other players, chat,
 * real world changes, mapped commands). The local test server is used for real packets: a command
 * that changes the time, a command that teleports the player far outside the snapshot, chat, a
 * console block change, and after the player is no longer an operator, an administrator command that
 * must be filtered out and stay local.
 *
 * <p>The launcher writes all four settings as true into {@code config/oleland.properties} before the
 * client starts. The player is made an operator by the launcher on joining, as in the other sandbox
 * scenarios, and de-opped on the test's request before the filtering part.
 */
final class SyncTest implements Stage {
    private static final int READY_WAIT_TICKS = 400;
    private static final int ENTER_WAIT_TICKS = 200;
    private static final int LEAVE_WAIT_TICKS = 200;
    private static final int ACTION_WAIT_TICKS = 200;
    /**
     * Points of interest are registered a few chunks a tick once the sandbox's simulation runs, the
     * chunks around the player first; this is generous for that.
     */
    private static final int POI_WAIT_TICKS = 100;
    /**
     * How many ticks the sandbox's fuse may be behind the screen's as the sandbox took over: it is read
     * on the sandbox's server's thread, after the ticks that passed before the question was answered.
     */
    private static final int FUSE_SLACK_TICKS = 20;
    /**
     * The screen counts a TNT's fuse itself, and is put right by what the sandbox says of it, whose first
     * word comes with the sandbox's first tick. That tick can be long on a machine that is busy with other
     * things, so the two are read until they agree, this long at most.
     */
    private static final int AGREEMENT_WAIT_TICKS = 60;
    private static final int AGREEMENT_EVERY_TICKS = 5;
    private static final int DEOP_WAIT_TICKS = 200;
    private static final int TARGET_DAY_TIME = 18000;
    private static final String CHAT_WORD = "OLELAND-SYNC-CHAT-1";
    private static final int FAR_CHUNKS = 125;
    /**
     * The rings of the chunks, from the one the player is in at the key, of three chests put there
     * before it: the sandbox is to ask of the block entities of the nearest chunks first. The test
     * server lets the client see four chunks round it in each direction.
     */
    private static final int[] ASKED_IN_RING = {1, 3, 4};
    /**
     * How many ticks the server keeps its answer of a chest two chunks from the teleport target
     * back, from the first question of it: the machine beside it must stand still meanwhile, see
     * {@code PROBE_GATE}. The server answers by itself when the time is up; well short of the ten
     * seconds of silence after which the sandbox takes a server for one that answers nothing.
     */
    private static final int PROBE_HELD_TICKS = 40;
    /** What the comparator's remembered output is set to in the sandbox while the answer is kept back: nothing gives that, neither the empty chest nor the full one. */
    private static final int PROBE_OUTPUT_SET = 7;

    private enum Part {
        READY, PLACE_REPEATER, PREPARE_FAR, ENTERING, HOLDING_CATCHUP, HOPPER_UNBLOCK, HOPPER_DELIVERED, ENTRY_POI,
        STABLE_REPEATER, CLOCK_BREAK, WORLD_BLOCK, OTHER_PLAYER, REDSTONE_BUILD, REDSTONE_DROPPED, TIME_CMD,
        COMMAND_EFFECT, CHAT, SPAWN_LOADER, PRELOAD_VOID, TELEPORT, PROBE_GATE, PATCHED_HOPPER, LOADER_ACTIVE, FORCE_ONLY, LOADER_GONE, RELOAD_ORIGIN,
        SWITCH, LEAVING_FOR_DEOP, DEOPPING, FILTER_ENTERING, FILTER_CMD, FILTER_DONE, LEAVING_FINAL, CLEANUP
    }

    private final SelfTestProperties properties;
    private Part part = Part.READY;
    private int partTicks;
    private ClientPacketListener realListener;
    private SandboxSession session;
    private com.mojang.brigadier.CommandDispatcher<ClientSuggestionProvider> commandsBefore;
    private com.mojang.brigadier.CommandDispatcher<ClientSuggestionProvider> commandsBeforeSecond;
    private BlockPos worldBlockPos;
    private BlockPos stableRepeaterPos;
    private BlockPos clockA;
    private BlockPos clockB;
    private Boolean clockLastPowered;
    private int clockToggleChanges;
    private boolean clockRunningSeen;
    private boolean clockBroken;
    private int clockAirTicks;
    private BlockPos filterPos;
    private BlockPos dropperPos;
    private BlockPos holdingBlockPos;
    private BlockPos hopperPos;
    private BlockPos hopperChestPos;
    private BlockPos farChest;
    private BlockPos editedFarChest;
    private BlockPos farHopper;
    private BlockPos farHopperChest;
    private BlockPos farComposter;
    /** A chest two chunks from the teleport target with a comparator reading it: its answer is kept back, see {@code PROBE_GATE}. */
    private BlockPos probeChest;
    private BlockPos probeComparator;
    /** Chests in the chunks of {@link #ASKED_IN_RING} round the player at the key. */
    private final BlockPos[] ringChests = new BlockPos[ASKED_IN_RING.length];
    private BlockPos entryComposter;
    private BlockPos entryBell;
    private Vec3 farTarget;
    private long oldChunkKey;
    private volatile int loaderTicks;
    private volatile UUID loaderCharge;
    private volatile int suspendedFuse;
    private volatile int resumedFuse = -1;
    private BlockPos loaderPos;
    private volatile boolean everyCapturedChunkTicks;
    private volatile boolean loaderRemoved;
    private volatile boolean retainedVanillaTicket;
    private volatile boolean oldSuspended;
    private volatile boolean oldUnloaded;
    private int firstLoaderTick = -1;
    private static final String LOADER = "OlelandLoader";
    private long patchedChunkKey = Long.MIN_VALUE;
    private BlockPos patchedSample;
    private boolean requestedReturn;
    private boolean configChecked;
    private boolean sentWorldChangeState;
    private boolean sentTimeCommand;
    private boolean sentEffectCommand;
    private boolean sentChat;
    private volatile boolean serverCow;
    private volatile boolean idsMatch;
    private boolean sentTeleport;
    private boolean wrongIngressTested;
    private net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon firstIngressAddon;
    private boolean farVoidPreloadRequested;
    private volatile boolean farVoidPreloaded;
    private boolean farItemDropped;
    private volatile boolean farHopperReceived;
    private volatile boolean farPoiRegistered;
    private volatile boolean entryComposterRegistered;
    private volatile boolean entryBellRegistered;
    private boolean sentDeopState;
    private boolean sentFilterCommand;
    private boolean sentFilterDoneState;
    private boolean sentFinalReturn;
    private Vec3 movingRealPlayerStart;
    private int movingRealPlayerReturnTicks;
    private boolean repeaterPoweredSeen;
    private PretendServux pretend;
    private volatile String untouchedChestItem = "";
    private volatile String untouchedChestName = "";
    private volatile String editedChestItem = "";
    private volatile String editedChestName = "";
    private volatile boolean farChestEditApplied;
    private volatile boolean farChestEditRequested;
    private boolean askedNearestFirstLookedAt;
    /** What the sandbox's server reads of the probe each tick while its answer is kept back, see {@code PROBE_GATE}. */
    private volatile boolean probeChunkLoaded;
    private volatile int probeTicksBeforeTheAnswer;
    private volatile int probeTicksAfterTheAnswer;
    private volatile int probeOutputBeforeTheAnswer = -1;
    private volatile int probeOutputAfterTheAnswer = -1;
    private volatile boolean probeOutputWasChanged;
    private int probeFollowedAtTick = -1;
    private int chatSizeBeforeAsking;
    private int clockPlacedAgainAtTick = -1;
    private volatile int hopperChestDiamonds;
    private int holdingTntId = -1;
    private boolean holdingBlockSent;
    private boolean holdingEntityTweaked;
    private Entity initialCharge;
    private boolean removalForwarded;
    private boolean holdingLateTntSent;
    private boolean holdingReadRequested;
    private volatile boolean holdingReadComplete;
    private int holdingTntFuseAtKey = -1;
    private volatile BlockState sandboxHoldingBlock = Blocks.VOID_AIR.defaultBlockState();
    private volatile BlockState sandboxHoldingTntState = Blocks.VOID_AIR.defaultBlockState();
    private volatile int sandboxHoldingTntFuse = -1;
    private volatile boolean sandboxHoldingLateTntFound;
    private volatile int sandboxHoldingLateTntFuse = -1;
    private volatile double lateTntWallClearance = Double.NaN;
    private volatile double lateTntRimClearance = Double.NaN;
    /** The last the screen showed of the two fuses before the sandbox took over: what the mirrors are taken from. */
    private int holdingScreenFuseAtTheChange = -1;
    private int holdingLateScreenFuseAtTheChange = -1;
    private boolean holdingFuseChecked;
    /** The two fuses are read again and again until the screen and the sandbox agree, see {@code HOLDING_CATCHUP}. */
    private boolean holdingAgreeAsked;
    private volatile boolean holdingAgreeAnswered;
    private int holdingAgreeScreenWhenAsked = -1;
    private int holdingAgreeLateScreenWhenAsked = -1;
    /** What the last part has the real server do, one command a tick; see {@code LEAVING_FINAL}. */
    private final java.util.ArrayDeque<String> cleanupCommands = new java.util.ArrayDeque<>();
    private boolean cleanupListed;
    private boolean reopAsked;
    private volatile boolean hopperUnblocked;
    private volatile boolean hopperHadItem;
    private volatile boolean hopperChestReceived;
    private volatile long sandboxDayTime;
    private volatile BlockState sandboxBlock = Blocks.VOID_AIR.defaultBlockState();
    private final UUID phantomId = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private final int phantomEntityId = 987654;
    private final UUID lateTntId = UUID.fromString("22222222-3333-4444-5555-666666666666");
    private final int lateTntEntityId = 1234567;
    private Vec3 phantomStart;
    private volatile boolean phantomOnSandboxServer;

    SyncTest(SelfTestProperties properties) {
        this.properties = properties;
    }

    @Override
    public String name() {
        return "sync/" + part;
    }

    @Override
    public long timeoutMillis() {
        return 240_000L;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        if (pretend != null) {
            // A slow teleport can consume the entire 40-tick delay before the comparator
            // is even loaded. Ensure the test really exercises a pending scheduled tick.
            if (sentTeleport && probeTicksBeforeTheAnswer < 5 && pretend.asksOf(probeChest) > 0
                    && pretend.ticks() - pretend.firstAskedTick(probeChest) < 120) {
                pretend.keepHeldThroughNextTick(probeChest);
            }
            pretend.answer();
            if (!wrongIngressTested && sentTeleport && session != null && pretend.holding(probeChest)
                    && session.blockEvidence(probeChest) == InputEvidence.Outcome.PENDING
                    && IngressNativeChecks.pendingTicket(session,probeChest)!=null) {
                IngressNativeChecks.wrongReply(run,session,probeChest,pretend.testAnswerOf(probeChest));
                wrongIngressTested = true;
            }
        }
        switch (part) {
            case READY -> {
                if (!configChecked) {
                    configChecked = true;
                    configIsOn(run, mc);
                    run.check("dense-snapshot-and-deferred-replay",
                            io.github.kelemiao.oleland.sandbox.SnapshotRegression.verify(),
                            "1025 updates preserve snapshot isolation, order, replacement and chunk eviction");
                }
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    IngressNativeChecks.routes(run,ready,mc.getConnection(),"warm");
                    IngressNativeChecks.warmMetadata(run,ready);
                    stableRepeaterPos = mc.player.blockPosition().east(12).above(4);
                    mc.player.connection.sendCommand("setblock " + stableRepeaterPos.getX() + " " + stableRepeaterPos.getY()
                            + " " + stableRepeaterPos.getZ() + " minecraft:repeater[facing=east,delay=1,powered=false]");
                    go(Part.PLACE_REPEATER);
                } else if (partTicks > READY_WAIT_TICKS) {
                    run.check("a-sandbox-is-ready", false, "no sandbox was made ready " + partTicks
                            + " ticks after the join: " + (ready == null ? "none" : "one is still being made"));
                }
            }
            case PLACE_REPEATER -> {
                BlockState placed = mc.level.getBlockState(stableRepeaterPos);
                if (placed.is(Blocks.REPEATER) && !placed.getValue(BlockStateProperties.POWERED)) {
                    int targetX = (int) Math.floor(mc.player.getX()) + FAR_CHUNKS * 16 + 8;
                    int targetZ = (int) Math.floor(mc.player.getZ());
                    // Vanilla's coordinate-argument teleport centres integer horizontal coordinates
                    // on a block; the real server therefore reports x+0.5 / z+0.5 as the landing point.
                    farTarget = new Vec3(targetX + 0.5, -60.0, targetZ + 0.5);
                    farChest = new BlockPos(targetX + 2, -60, targetZ);
                    editedFarChest = new BlockPos(targetX + 5, -60, targetZ);
                    farHopper = new BlockPos(targetX + 9, -60, targetZ);
                    farHopperChest = farHopper.below();
                    farComposter = new BlockPos(targetX + 12, -60, targetZ);
                    // Two chunks east of the target's chunk: outside the nine the sandbox waits for
                    // before it follows, inside what it simulates once it has followed.
                    probeChest = new BlockPos(targetX + 36, -60, targetZ);
                    // A comparator is asked of the block in the direction it faces.
                    probeComparator = probeChest.west();
                    for (int i = 0; i < ringChests.length; i++) {
                        ringChests[i] = mc.player.blockPosition().east(16 * ASKED_IN_RING[i]).above(4);
                    }
                    // Points of interest of chunks that are in the snapshot from the key on, unlike the
                    // composter of the far area, which comes in as new terrain.
                    entryComposter = mc.player.blockPosition().south(6);
                    entryBell = entryComposter.south();
                    realListener = mc.getConnection();
                    commandsBefore = realListener.getCommands();
                    mc.player.connection.sendCommand("forceload add " + targetX + " " + targetZ);
                    clockA = stableRepeaterPos.west(6).above(4);
                    clockB = clockA.east();
                    // The world is used again by every run, and what clears it at the end does not always
                    // reach these, see LEAVING_FINAL. An observer clock left behind can be standing still,
                    // one of them on for good; setting the same block again does not stir it. So they are
                    // taken away here and placed anew on the next tick, see PREPARE_FAR.
                    mc.player.connection.sendCommand("setblock " + clockA.getX() + " " + clockA.getY() + " " + clockA.getZ()
                            + " minecraft:air");
                    mc.player.connection.sendCommand("setblock " + clockB.getX() + " " + clockB.getY() + " " + clockB.getZ()
                            + " minecraft:air");
                    mc.player.connection.sendCommand("setblock " + entryComposter.getX() + " " + entryComposter.getY() + " "
                            + entryComposter.getZ() + " minecraft:composter");
                    mc.player.connection.sendCommand("setblock " + entryBell.getX() + " " + entryBell.getY() + " "
                            + entryBell.getZ() + " minecraft:bell");
                    go(Part.PREPARE_FAR);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("stable-repeater-placed", false, "the test repeater was not at " + stableRepeaterPos
                            + " after " + partTicks + " ticks: " + placed);
                }
            }
            case PREPARE_FAR -> {
                if (partTicks == 1) {
                    // Placed the one and then the other: the first sees the place it watches change, and starts.
                    mc.player.connection.sendCommand("setblock " + clockA.getX() + " " + clockA.getY() + " " + clockA.getZ()
                            + " minecraft:observer[facing=east]");
                    mc.player.connection.sendCommand("setblock " + clockB.getX() + " " + clockB.getY() + " " + clockB.getZ()
                            + " minecraft:observer[facing=west]");
                }
                if (partTicks == 5) {
                    holdingBlockPos = mc.player.blockPosition().north(8).above(4);
                    hopperPos = mc.player.blockPosition().north(6).above(4);
                    hopperChestPos = hopperPos.below();
                    mc.player.connection.sendCommand("summon minecraft:tnt " + (mc.player.getX() + 4.0) + " "
                            + (mc.player.getY() + 4.0) + " " + mc.player.getZ()
                            + " {fuse:1200,NoGravity:1b,block_state:{Name:\"minecraft:stone\"}}");
                }
                if (partTicks == 18) {
                    mc.player.connection.sendCommand("kill @e[tag=oleland_tp_probe]");
                    mc.player.connection.sendCommand("summon cow " + (farTarget.x - 2) + " -60 " + farTarget.z
                            + " {Tags:[\"oleland_tp_probe\"],NoAI:1b,PersistenceRequired:1b,CustomName:\"oleland_tp_probe\"}");
                    mc.player.connection.sendCommand("item replace entity @s inventory.15 with trident[enchantments={"
                            + "\"minecraft:riptide\":3,\"minecraft:impaling\":5,\"minecraft:unbreaking\":3,"
                            + "\"minecraft:mending\":1,\"momo:riptide\":1}]");
                }
                if (partTicks == 5 || partTicks == 12 || partTicks == 19) {
                    mc.player.connection.sendCommand("setblock " + farChest.getX() + " " + farChest.getY() + " "
                            + farChest.getZ() + " minecraft:chest");
                    mc.player.connection.sendCommand("setblock " + editedFarChest.getX() + " " + editedFarChest.getY() + " "
                            + editedFarChest.getZ() + " minecraft:chest");
                    mc.player.connection.sendCommand("setblock " + farHopper.getX() + " " + farHopper.getY() + " "
                            + farHopper.getZ() + " minecraft:hopper[facing=down]");
                    mc.player.connection.sendCommand("setblock " + farHopperChest.getX() + " " + farHopperChest.getY() + " "
                            + farHopperChest.getZ() + " minecraft:chest");
                    mc.player.connection.sendCommand("setblock " + farComposter.getX() + " " + farComposter.getY() + " "
                            + farComposter.getZ() + " minecraft:composter");
                    mc.player.connection.sendCommand("setblock " + hopperPos.getX() + " " + hopperPos.getY() + " "
                            + hopperPos.getZ() + " minecraft:hopper[facing=down]");
                    mc.player.connection.sendCommand("setblock " + hopperChestPos.getX() + " " + hopperChestPos.getY() + " "
                            + hopperChestPos.getZ() + " minecraft:chest");
                    mc.player.connection.sendCommand("item replace block " + hopperPos.getX() + " " + hopperPos.getY() + " "
                            + hopperPos.getZ() + " container.0 with minecraft:diamond");
                    mc.player.connection.sendCommand("setblock " + hopperPos.getX() + " " + (hopperPos.getY() + 1) + " "
                            + hopperPos.getZ() + " minecraft:redstone_block");
                }
                if (partTicks == 5) {
                    for (BlockPos chest : ringChests) {
                        mc.player.connection.sendCommand("setblock " + chest.getX() + " " + chest.getY() + " " + chest.getZ()
                                + " minecraft:chest");
                    }
                    mc.player.connection.sendCommand("setblock " + probeChest.getX() + " " + probeChest.getY() + " "
                            + probeChest.getZ() + " minecraft:chest");
                    mc.player.connection.sendCommand("item replace block " + probeChest.getX() + " " + probeChest.getY() + " "
                            + probeChest.getZ() + " container.0 with minecraft:diamond 64");
                }
                if (partTicks == 12 || partTicks == 19) {
                    // Placed once the chest is full, so that it reads a full chest as it is placed: the
                    // real server then has it on, and the sandbox is started from that.
                    mc.player.connection.sendCommand("setblock " + probeComparator.getX() + " " + probeComparator.getY() + " "
                            + probeComparator.getZ() + " minecraft:comparator[facing=east]");
                }
                if (clockA != null) {
                    BlockState observer = mc.level.getBlockState(clockA);
                    if (observer.is(Blocks.OBSERVER)) {
                        boolean powered = observer.getValue(BlockStateProperties.POWERED);
                        if (clockLastPowered == null) {
                            clockLastPowered = powered;
                        } else if (clockLastPowered != powered) {
                            clockLastPowered = powered;
                            clockToggleChanges++;
                        }
                    }
                }
                if (holdingTntId < 0) {
                    for (Entity entity : mc.level.entitiesForRendering()) {
                        if (entity instanceof PrimedTnt tnt && tnt.getFuse() > 1000 && tnt.getBlockState().is(Blocks.STONE)) {
                            holdingTntId = entity.getId();
                            break;
                        }
                    }
                }
                clockRunningSeen = clockToggleChanges >= 2;
                // Asked of the server twice, two ticks apart, what it has of the two: whether it is the
                // clock that stands still or the screen that hears nothing of it.
                if (clockA != null && (partTicks == 40 || partTicks == 42)) {
                    if (partTicks == 40) {
                        chatSizeBeforeAsking = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
                    }
                    for (BlockPos of : new BlockPos[]{clockA, clockB}) {
                        mc.player.connection.sendCommand("execute if block " + of.getX() + " " + of.getY() + " " + of.getZ()
                                + " minecraft:observer[powered=true]");
                    }
                }
                if (clockA != null && !clockRunningSeen && (partTicks == 70 || partTicks == 140)) {
                    // An observer clock has been seen to stand still after it was placed, one of them on
                    // for good (runs of 2026-12-21). Placed once more before the part gives up.
                    for (BlockPos of : new BlockPos[]{clockA, clockB}) {
                        mc.player.connection.sendCommand("setblock " + of.getX() + " " + of.getY() + " " + of.getZ()
                                + " minecraft:air");
                    }
                    clockPlacedAgainAtTick = partTicks + 1;
                }
                if (clockA != null && partTicks == clockPlacedAgainAtTick) {
                    mc.player.connection.sendCommand("setblock " + clockA.getX() + " " + clockA.getY() + " " + clockA.getZ()
                            + " minecraft:observer[facing=east]");
                    mc.player.connection.sendCommand("setblock " + clockB.getX() + " " + clockB.getY() + " " + clockB.getZ()
                            + " minecraft:observer[facing=west]");
                }
                boolean hopperReady = hopperPos != null && hopperChestPos != null
                        && mc.level.getBlockState(hopperPos).is(Blocks.HOPPER)
                        && mc.level.getBlockState(hopperChestPos).is(Blocks.CHEST)
                        && mc.level.getBlockState(hopperPos.above()).is(Blocks.REDSTONE_BLOCK);
                if (partTicks >= 22 && clockRunningSeen && holdingTntId >= 0 && hopperReady) {
                    pretend = new PretendServux(2, mc.level.registryAccess(), realListener);
                    // The world has block entities standing about that other scenarios left: of those too
                    // the server says what it has, as one with Servux does of every block entity.
                    pretend.answerWhatItFinds(mc.level);
                    pretend.of(farChest, chestTold("remote-untouched", mc.level.registryAccess()));
                    pretend.of(editedFarChest, chestTold("remote-edited", mc.level.registryAccess()));
                    pretend.of(farHopper, blockTold("minecraft:hopper"));
                    pretend.of(farHopperChest, blockTold("minecraft:chest"));
                    pretend.of(farComposter, blockTold("minecraft:composter"));
                    // What the real server has of what is round the player: the screen knows nothing
                    // of what is in a container, and the sandbox is to be told before it simulates.
                    pretend.of(hopperPos, hopperTold(mc.level.registryAccess()));
                    pretend.of(hopperChestPos, blockTold("minecraft:chest"));
                    pretend.of(entryComposter, blockTold("minecraft:composter"));
                    pretend.of(entryBell, blockTold("minecraft:bell"));
                    for (BlockPos chest : ringChests) {
                        pretend.of(chest, blockTold("minecraft:chest"));
                    }
                    // Real request keys, but an unreadable payload. One key recovers, one never does.
                    pretend.truncateReplies(ringChests[1], 1);
                    pretend.truncateReplies(ringChests[2], 10);
                    pretend.of(probeChest, chestFullOfDiamonds(mc.level.registryAccess()));
                    // The comparator beside it is a block entity too, and asked of: a real server answers of it,
                    // and the chunk is not told in full before every answer of it is given.
                    pretend.of(probeComparator, blockTold("minecraft:comparator"));
                    CompoundTag tntTold = new CompoundTag();
                    tntTold.putString("id", "minecraft:tnt");
                    tntTold.putString("block_state", "minecraft:tnt");
                    tntTold.putInt("fuse", 1);
                    tntTold.putString("CustomName", "remote-tnt");
                    pretend.of(holdingTntId, tntTold);
                    pretend.saysWhatItIs();
                    Entity beforeEntry = mc.level.getEntity(holdingTntId);
                    holdingTntFuseAtKey = beforeEntry instanceof PrimedTnt tnt ? tnt.getFuse() : -1;
                    boolean opened = SandboxManager.enter();
                    run.check("sandbox-asked-for", opened || SandboxSession.current() != null,
                            "opened=" + opened + ", current=" + SandboxSession.current() + ", failure=" + SandboxSession.lastFailure());
                    go(Part.ENTERING);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    if (!clockRunningSeen) {
                        run.check("real-observer-clock-running", false, "the observer clock on the real server did not toggle in "
                                + partTicks + " ticks: A=" + (clockA == null ? "none" : mc.level.getBlockState(clockA))
                                + " B=" + (clockB == null ? "none" : mc.level.getBlockState(clockB))
                                + "; asked of the server on ticks 40 and 42, A then B, whether each is on: " + whatTheServerSaid(mc));
                    }
                    run.check("what-the-entry-needs-is-there", false, "after " + partTicks + " ticks: holding TNT " + holdingTntId
                            + ", hopper ready " + hopperReady + " (hopper " + (hopperPos == null ? "none" : mc.level.getBlockState(hopperPos))
                            + ", chest " + (hopperChestPos == null ? "none" : mc.level.getBlockState(hopperChestPos)) + ")");
                }
            }
            case ENTERING -> {
                SandboxSession open = SandboxSession.current();
                boolean inCharge = open != null && open.entryReady();
                if (!inCharge) {
                    // The last the screen showed of the two before the sandbox took over. The mirrors are
                    // taken from the screen at that moment, and from nothing older.
                    holdingScreenFuseAtTheChange = mc.level.getEntity(holdingTntId) instanceof PrimedTnt tnt
                            ? tnt.getFuse() : -1;
                    holdingLateScreenFuseAtTheChange = holdingLateTntSent
                            && mc.level.getEntity(lateTntEntityId) instanceof PrimedTnt tnt ? tnt.getFuse() : -1;
                }
                if (inCharge) {
                    session = open;
                    IngressNativeChecks.routes(run,session,realListener,"active");
                    NativeHostChecks.active(run,session,realListener);
                    firstIngressAddon = IngressNativeChecks.addon(session.sandboxListener());
                    var inputs = session.kernelStatus().inputs();
                    run.check("client-capture-scope", inputs != null && inputs.scope().capture() > 0
                                    && inputs.scope().terrain() == InputEvidence.Terrain.CLIENT
                                    && inputs.scope().dimension().equals(session.snapshot().dimension().identifier().toString()),
                            "initial capture " + inputs);
                    run.check("frozen-tracker-keeps-real-entity", initialCharge != null && !initialCharge.isRemoved()
                                    && mc.level.getEntity(holdingTntId) == initialCharge,
                            "the queued local untrack preserved the original charge");
                    checkTheCommandTree(mc, run, "merged-command-tree");
                    run.check("no-extra-movement-on-entry", open.idleMovesToTheRealServer() == 0,
                            "real body updates at takeover: " + open.idleMovesToTheRealServer());
                    go(Part.HOLDING_CATCHUP);
                } else if (open != null && open.isHolding()) {
                    if (!holdingBlockSent) {
                        holdingBlockSent = true;
                        sendPacket(new ClientboundBlockUpdatePacket(holdingBlockPos, Blocks.DIAMOND_BLOCK.defaultBlockState()));
                    }
                    if (!holdingEntityTweaked) {
                        Entity entity = mc.level.getEntity(holdingTntId);
                        if (entity instanceof PrimedTnt tnt) {
                            holdingEntityTweaked = true;
                            initialCharge = tnt;
                            // Simulate local tracking dropping an existing entity before takeover.
                            var listener = open.sandboxListener();
                            var untrack = new ClientboundRemoveEntitiesPacket(holdingTntId);
                            SandboxSession.dispatch(listener, untrack, () -> listener.handleRemoveEntities(untrack));
                            tnt.setBlockState(Blocks.STONE.defaultBlockState());
                        }
                    }
                    if (!holdingLateTntSent) {
                        holdingLateTntSent = true;
                        // The predicted position of a 0.98-wide charge is 0.01 inside the wall.
                        // Also reproduce the packet rounding at the lip of a one-block opening.
                        Vec3 at = holdingBlockPos.getCenter().add(-0.98, -0.45, -41.0 / 4096.0);
                        sendPacket(new ClientboundAddEntityPacket(lateTntEntityId, lateTntId, at.x, at.y, at.z,
                                0.0F, 0.0F, EntityType.TNT, 0, Vec3.ZERO, 0.0));
                        if (mc.level.getEntity(lateTntEntityId) instanceof PrimedTnt lateTnt) {
                            lateTnt.setFuse(500);
                            lateTnt.setNoGravity(true);
                            lateTnt.setDeltaMovement(0, -0.001, 0);
                        }
                    }
                } else if (partTicks > ENTER_WAIT_TICKS) {
                    run.check("in-the-sandbox", false, "the sandbox did not take over in " + partTicks + " ticks: current=" + open
                            + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case HOLDING_CATCHUP -> {
                if (session.isSimulationFrozenForTakeIn()) {
                    if (partTicks > ACTION_WAIT_TICKS) {
                        run.check("takeover-refresh-releases-simulation", false,
                                "the sandbox simulation was still frozen " + partTicks + " ticks after takeover");
                    }
                    return this;
                }
                if (!holdingReadRequested) {
                    holdingReadRequested = true;
                    session.server().execute(() -> {
                        try {
                            var level = session.server().sandboxLevel();
                            var chunk = level.getChunkSource().getChunkNow(holdingBlockPos.getX() >> 4, holdingBlockPos.getZ() >> 4);
                            sandboxHoldingBlock = chunk == null ? Blocks.VOID_AIR.defaultBlockState()
                                    : chunk.getBlockState(holdingBlockPos);
                            Entity entity = level.getEntity(holdingTntId);
                            if (entity instanceof PrimedTnt tnt) {
                                sandboxHoldingTntFuse = tnt.getFuse();
                                sandboxHoldingTntState = tnt.getBlockState();
                            }
                            Entity lateTnt = level.getEntity(lateTntEntityId);
                            if (lateTnt instanceof PrimedTnt tnt) {
                                sandboxHoldingLateTntFound = true;
                                sandboxHoldingLateTntFuse = tnt.getFuse();
                                lateTntWallClearance = holdingBlockPos.getX() - tnt.getBoundingBox().maxX;
                                lateTntRimClearance = tnt.getBoundingBox().minZ - holdingBlockPos.getZ();
                            }
                        } catch (RuntimeException ignored) {
                        } finally {
                            holdingReadComplete = true;
                        }
                    });
                    return this;
                }
                if (!holdingReadComplete) {
                    return this;
                }
                if (!holdingFuseChecked) {
                    holdingFuseChecked = true;
                            BlockState screenBlock = mc.level.getBlockState(holdingBlockPos);
                            BlockState screenTntState = mc.level.getEntity(holdingTntId) instanceof PrimedTnt tnt
                                    ? tnt.getBlockState() : Blocks.VOID_AIR.defaultBlockState();
                    run.check("holding-block-syncs-before-takeover",
                            sandboxHoldingBlock.is(Blocks.DIAMOND_BLOCK) && screenBlock.is(Blocks.DIAMOND_BLOCK),
                            "a real-server block update during the takeover window is on screen as " + screenBlock
                                    + " and in the sandbox as " + sandboxHoldingBlock);
                    run.check("holding-tnt-state-syncs-before-takeover",
                            sandboxHoldingTntState.is(Blocks.STONE) && screenTntState.is(Blocks.STONE),
                            "the primed TNT's synced block state during the takeover window is on screen as "
                                    + screenTntState + " and in the sandbox as " + sandboxHoldingTntState);
                    // Of the sandbox's fuse, what is asked is where it started from: no further back than the
                    // screen was as the sandbox took over. Its key-time fuse is what the sandbox said of the
                    // TNT on the way in; read back from the screen after the change, it put the sandbox that
                    // far behind the real server (1183 at the key, 1177 as it took over, and 1183 in the sandbox).
                    run.check("holding-tnt-fuse-syncs-before-takeover",
                            holdingTntFuseAtKey > 0 && holdingScreenFuseAtTheChange > 0 && sandboxHoldingTntFuse > 0
                                    && sandboxHoldingTntFuse < holdingTntFuseAtKey
                                    && sandboxHoldingTntFuse <= holdingScreenFuseAtTheChange
                                    && sandboxHoldingTntFuse >= holdingScreenFuseAtTheChange - FUSE_SLACK_TICKS,
                            "the primed TNT's fuse went from " + holdingTntFuseAtKey + " at the key to "
                                    + holdingScreenFuseAtTheChange + " on the screen as the sandbox took over, and is "
                                    + sandboxHoldingTntFuse + " in the sandbox when it was first asked");
                    run.check("late-tnt-spawned-during-takeover-enters-the-sandbox",
                            holdingLateScreenFuseAtTheChange > 0 && sandboxHoldingLateTntFound && sandboxHoldingLateTntFuse > 0
                                    && sandboxHoldingLateTntFuse <= holdingLateScreenFuseAtTheChange
                                    && sandboxHoldingLateTntFuse >= holdingLateScreenFuseAtTheChange - FUSE_SLACK_TICKS,
                            "a TNT spawned during the takeover window was at fuse " + holdingLateScreenFuseAtTheChange
                                    + " on the screen as the sandbox took over, and is "
                                    + (sandboxHoldingLateTntFound ? "fuse " + sandboxHoldingLateTntFuse : "nothing")
                                    + " in the sandbox when it was first asked");
                    run.check("late-tnt-stays-in-channel", Math.abs(lateTntWallClearance) < 1.0e-6,
                            "distance from the restored TNT to the wall was " + lateTntWallClearance);
                    run.check("falling-tnt-clears-rim", Math.abs(lateTntRimClearance) < 1.0e-6,
                            "distance to the edge of the opening was " + lateTntRimClearance);
                }
                if (!askedNearestFirstLookedAt) {
                    // Once, the first time the sandbox's simulation is seen to run: in what order the
                    // block entities were asked of at the key, and how soon the farthest of these was.
                    askedNearestFirstLookedAt = true;
                    List<BlockPos> asked = pretend.blocksAskedInOrder();
                    int ofTheHopper = asked.indexOf(hopperPos);
                    int[] ofTheChests = new int[ringChests.length];
                    boolean nearestFirst = ofTheHopper >= 0;
                    StringBuilder order = new StringBuilder("the hopper of the player's chunk is no. " + ofTheHopper);
                    for (int i = 0; i < ringChests.length; i++) {
                        ofTheChests[i] = asked.indexOf(ringChests[i]);
                        nearestFirst &= i == 0 ? ofTheChests[i] > ofTheHopper : ofTheChests[i] > ofTheChests[i - 1];
                        order.append(", the chest ").append(ASKED_IN_RING[i]).append(" chunk(s) off is no. ").append(ofTheChests[i]);
                    }
                    int askedWithin = pretend.firstAskedTick(ringChests[ringChests.length - 1]) - pretend.firstAskedTick(hopperPos);
                    run.check("asks-nearest-first", nearestFirst && askedWithin <= 5,
                            "of " + asked.size() + " block entities asked of at the key, " + order + "; the last of them was asked "
                                    + askedWithin + " tick(s) after the first, " + partTicks + " ticks after the key");
                }
                // From the takeover on, the screen shows what the sandbox says of them, but the first of it comes
                // with the sandbox's first tick, and on a machine that is busy that tick can be long. Until then
                // the screen counts on from what the sandbox said of them on the way in, which is the key-time
                // fuse. So the two are read until they agree, and not once in that window.
                if (!holdingAgreeAnswered) {
                    if (partTicks > AGREEMENT_WAIT_TICKS) {
                        run.check("screen-and-sandbox-agree-on-the-tnt-after-takeover", false,
                                "the screen's fuse " + holdingAgreeScreenWhenAsked + " (" + holdingAgreeLateScreenWhenAsked
                                        + " of the late TNT) and the sandbox's " + sandboxHoldingTntFuse + " ("
                                        + sandboxHoldingLateTntFuse + ") still differ " + partTicks + " ticks after the takeover");
                        go(Part.HOPPER_UNBLOCK);
                    } else if (!holdingAgreeAsked && partTicks % AGREEMENT_EVERY_TICKS == 0) {
                        holdingAgreeAsked = true;
                        holdingAgreeScreenWhenAsked = mc.level.getEntity(holdingTntId) instanceof PrimedTnt tnt
                                ? tnt.getFuse() : -1;
                        holdingAgreeLateScreenWhenAsked = mc.level.getEntity(lateTntEntityId) instanceof PrimedTnt tnt
                                ? tnt.getFuse() : -1;
                        session.server().execute(() -> {
                            try {
                                var level = session.server().sandboxLevel();
                                sandboxHoldingTntFuse = level.getEntity(holdingTntId) instanceof PrimedTnt tnt
                                        ? tnt.getFuse() : -1;
                                sandboxHoldingLateTntFuse = level.getEntity(lateTntEntityId) instanceof PrimedTnt tnt
                                        ? tnt.getFuse() : -1;
                            } finally {
                                holdingAgreeAnswered = true;
                            }
                        });
                    }
                    return this;
                }
                holdingAgreeAnswered = false;
                holdingAgreeAsked = false;
                // Between what the screen showed when the sandbox was asked and what it shows now, a tick either way.
                int screenLateNow = mc.level.getEntity(lateTntEntityId) instanceof PrimedTnt tnt ? tnt.getFuse() : -1;
                int screenNow = mc.level.getEntity(holdingTntId) instanceof PrimedTnt tnt ? tnt.getFuse() : -1;
                if (sandboxHoldingTntFuse >= screenNow - 1 && sandboxHoldingTntFuse <= holdingAgreeScreenWhenAsked + 1
                        && sandboxHoldingLateTntFuse >= screenLateNow - 1
                        && sandboxHoldingLateTntFuse <= holdingAgreeLateScreenWhenAsked + 1) {
                    run.check("screen-and-sandbox-agree-on-the-tnt-after-takeover", true,
                            "the screen's fuse " + screenNow + " (" + screenLateNow + " of the late TNT) and the sandbox's "
                                    + sandboxHoldingTntFuse + " (" + sandboxHoldingLateTntFuse + ") agree "
                                    + partTicks + " ticks after the takeover");
                    go(Part.HOPPER_UNBLOCK);
                }
            }
            case HOPPER_UNBLOCK -> {
                if (partTicks == 1) {
                    session.server().execute(() -> {
                        try {
                            var level = session.server().sandboxLevel();
                            level.setBlock(hopperPos.above(), Blocks.AIR.defaultBlockState(), 3);
                            level.addFreshEntity(new ItemEntity(level, hopperPos.getX() + 0.5,
                                    hopperPos.getY() + 0.5, hopperPos.getZ() + 0.5, new ItemStack(Items.DIAMOND)));
                            hopperHadItem = true;
                            hopperUnblocked = true;
                        } catch (RuntimeException ignored) {
                        }
                    });
                }
                if (partTicks >= 2) {
                    go(Part.HOPPER_DELIVERED);
                }
            }
            case HOPPER_DELIVERED -> {
                session.server().execute(() -> {
                    try {
                        var level = session.server().sandboxLevel();
                        var chunk = level.getChunkSource().getChunkNow(hopperChestPos.getX() >> 4,
                                hopperChestPos.getZ() >> 4);
                        if (chunk != null && chunk.getBlockEntity(hopperChestPos) instanceof ChestBlockEntity chest) {
                            hopperChestReceived = chest.getItem(0).is(Items.DIAMOND);
                            // Both diamonds: the one the real server had in the hopper, which the screen never
                            // knew of and the sandbox was told in full, and the one dropped into it here.
                            hopperChestDiamonds = chest.countItem(Items.DIAMOND);
                        }
                    } catch (RuntimeException ignored) {
                    }
                });
                long toldRoundAfter = session.toldRoundAfterMillis();
                if (hopperChestDiamonds >= 2 || partTicks > ACTION_WAIT_TICKS) {
                    run.check("container-is-told-in-full-before-it-simulates", hopperChestDiamonds >= 2
                                    && toldRoundAfter >= 0 && toldRoundAfter < 1500,
                            "the hopper placed before the key, with a diamond in it on the real server that the screen never knew of, "
                                    + "let run in the sandbox with another diamond dropped into it, moved " + hopperChestDiamonds
                                    + " diamond(s) into the chest below, of 2: the server was asked of "
                                    + session.inFull().askedOfBlocks() + " block entities and heard of " + session.inFull().toldOfBlocks()
                                    + ", " + session.inFull().unanswered() + " never answered; " + toldRoundAfter
                                    + " ms after the key the nine chunks round the player were told in full, and the sandbox's server kept a chunk "
                                    + "from simulating " + session.heldUntilTold() + " times");
                    run.check("preexisting-hopper-continues-running-in-sandbox", hopperChestDiamonds >= 1 && !session.isSimulationFrozenForTakeIn(),
                            "a hopper placed and blocked before entry ran after the sandbox unblocked it and "
                                    + "moved its item into the chest below " + partTicks + " ticks after it was let run; simulation frozen="
                                    + session.isSimulationFrozenForTakeIn());
                    go(Part.ENTRY_POI);
                }
            }
            case ENTRY_POI -> {
                // A snapshot chunk's blocks are copied straight into the world, past the game's own
                // scan for points of interest; the sandbox brings its records in line a few chunks a
                // tick once its simulation runs.
                SandboxServer server = session.server();
                if (server != null && !server.isShutdown()) {
                    server.execute(() -> {
                        try {
                            var points = server.sandboxLevel().getPoiManager();
                            entryComposterRegistered = points.getType(entryComposter).isPresent();
                            entryBellRegistered = points.getType(entryBell).isPresent();
                        } catch (RuntimeException ignored) {
                        }
                    });
                }
                if (entryComposterRegistered && entryBellRegistered) {
                    run.check("snapshot-chunk-points-of-interest-registered", true,
                            "the composter and the bell that stood in the snapshot at the key are points of interest of the "
                                    + "sandbox " + partTicks + " ticks after its simulation was released");
                    go(Part.STABLE_REPEATER);
                } else if (partTicks > POI_WAIT_TICKS) {
                    run.check("snapshot-chunk-points-of-interest-registered", false,
                            "after " + partTicks + " ticks the composter at " + entryComposter + " is registered="
                                    + entryComposterRegistered + " and the bell at " + entryBell + " is registered="
                                    + entryBellRegistered);
                    go(Part.STABLE_REPEATER);
                }
            }
            case STABLE_REPEATER -> {
                refreshTheSandboxServer(session.server(), stableRepeaterPos);
                BlockState state = sandboxBlock;
                if (state.is(Blocks.REPEATER) && state.getValue(BlockStateProperties.POWERED)) {
                    repeaterPoweredSeen = true;
                }
                if (partTicks >= 30) {
                    run.check("stable-repeater-stays-off", state.is(Blocks.REPEATER)
                                    && !state.getValue(BlockStateProperties.POWERED) && !repeaterPoweredSeen,
                            "the unpowered repeater placed before the key is " + state
                                    + "; it was ever powered in the sandbox: " + repeaterPoweredSeen);
                    worldBlockPos = anAirSpotNear(mc);
                    if (!sentWorldChangeState) {
                        sentWorldChangeState = true;
                        run.state("SYNC_BLOCK_AT", "x", Integer.toString(worldBlockPos.getX()),
                                "y", Integer.toString(worldBlockPos.getY()), "z", Integer.toString(worldBlockPos.getZ()));
                    }
                    clockLastPowered = null;
                    clockToggleChanges = 0;
                    clockBroken = false;
                    clockAirTicks = 0;
                    run.check("real-observer-clock-running", clockRunningSeen,
                            "the observer clock on the real server toggled before entering the sandbox");
                    go(Part.CLOCK_BREAK);
                }
            }
            case CLOCK_BREAK -> {
                BlockState clockState = mc.level.getBlockState(clockA);
                if (!clockBroken) {
                    if (clockState.is(Blocks.OBSERVER)) {
                        boolean powered = clockState.getValue(BlockStateProperties.POWERED);
                        if (clockLastPowered == null) {
                            clockLastPowered = powered;
                        } else if (clockLastPowered != powered) {
                            clockLastPowered = powered;
                            clockToggleChanges++;
                        }
                    }
                    if (clockToggleChanges >= 2) {
                        clockBroken = true;
                        SandboxSession open = session;
                        open.server().execute(() -> {
                            try {
                                open.server().sandboxLevel().setBlock(clockA, Blocks.AIR.defaultBlockState(), 3);
                            } catch (RuntimeException ignored) {
                            }
                        });
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        run.check("entered-machine-keeps-running-in-sandbox", false,
                                "the observer clock did not keep toggling after entry: " + clockState
                                        + " toggles=" + clockToggleChanges);
                    }
                } else {
                    if (mc.level.getBlockState(clockA).isAir()) {
                        clockAirTicks++;
                    } else {
                        clockAirTicks = 0;
                    }
                    if (clockAirTicks >= 20 && session.ownedRealUpdatesIgnored() > 0) {
                        run.check("entered-machine-keeps-running-in-sandbox", true,
                                "an observer clock running on the real server kept toggling in the sandbox before it was broken");
                        run.check("sandbox-break-stops-real-running-machine", true,
                                "breaking one observer in the sandbox stayed air for " + clockAirTicks
                                        + " ticks while the real server kept toggling it ("
                                        + session.ownedRealUpdatesIgnored()
                                        + " real-server updates for sandbox-owned positions were ignored)");
                        go(Part.WORLD_BLOCK);
                    } else if (partTicks > ACTION_WAIT_TICKS * 2) {
                        run.check("sandbox-break-stops-real-running-machine", false,
                                "after breaking the observer in the sandbox it is " + mc.level.getBlockState(clockA)
                                        + " on screen, air ticks=" + clockAirTicks + ", real updates ignored="
                                        + session.ownedRealUpdatesIgnored() + ", A=" + mc.level.getBlockState(clockA)
                                        + ", B=" + mc.level.getBlockState(clockB));
                    }
                }
            }
            case WORLD_BLOCK -> {
                refreshTheSandboxServer(session.server(), worldBlockPos);
                boolean shown = mc.level.getBlockState(worldBlockPos).is(Blocks.GOLD_BLOCK);
                boolean inSandbox = sandboxBlock.is(Blocks.GOLD_BLOCK);
                if (shown && inSandbox) {
                    run.check("real-world-block-syncs-into-sandbox", true,
                            "the gold block the real server put at " + worldBlockPos + " is on the screen and in the sandbox's world");
                    phantomStart = mc.player.position().add(3.0, 0.0, 0.0);
                    go(Part.OTHER_PLAYER);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("real-world-block-syncs-into-sandbox", false, "after " + partTicks + " ticks the block at " + worldBlockPos
                            + " is on the screen " + mc.level.getBlockState(worldBlockPos) + " and in the sandbox " + sandboxBlock);
                }
            }
            case OTHER_PLAYER -> {
                if (partTicks == 1) {
                    try {
                        sendPlayerInfoUpdate();
                        sendPacket(new ClientboundAddEntityPacket(phantomEntityId, phantomId, phantomStart.x, phantomStart.y,
                                phantomStart.z, 0.0F, 0.0F, EntityType.PLAYER, 0, Vec3.ZERO, 0.0));
                    } catch (RuntimeException failure) {
                        run.check("other-player-info-made", false, "could not make a player info update packet: " + failure);
                    }
                    Entity phantom = mc.level.getEntity(phantomEntityId);
                    run.check("other-player-shown-in-sandbox", phantom instanceof Player && phantom != mc.player,
                            "a PlayerInfoUpdate and AddEntity for another player (id " + phantomEntityId + ") sent as the real server's were shown on the screen as "
                                    + (phantom == null ? "nothing" : phantom.getClass().getSimpleName()) + " at " + (phantom == null ? "-" : phantom.position()));
                } else if (partTicks == 2) {
                    sendPacket(new ClientboundMoveEntityPacket.Pos(phantomEntityId, (short) 4096, (short) 0, (short) 0, false));
                } else if (partTicks == 6) {
                    Entity phantom = mc.level.getEntity(phantomEntityId);
                    boolean moved = phantom != null && phantom instanceof Player && phantom.position().distanceTo(phantomStart) > 0.5;
                    run.check("other-players-action-shown", moved, phantom == null ? "the other player is gone"
                            : "the other player moved from " + phantomStart + " to " + phantom.position());
                    sendPacket(new ClientboundRemoveEntitiesPacket(phantomEntityId));
                } else if (partTicks == 7) {
                    boolean gone = mc.level.getEntity(phantomEntityId) == null;
                    run.check("other-player-removal-shown", gone, gone ? "the other player was removed from the screen"
                            : "the other player is still on the screen at " + mc.level.getEntity(phantomEntityId));
                    SandboxSession open = session;
                    open.server().execute(() -> {
                        try {
                            phantomOnSandboxServer = open.server().sandboxLevel().getEntity(phantomEntityId) != null;
                        } catch (RuntimeException ignored) {
                        }
                    });
                } else if (partTicks == 8) {
                    run.check("other-player-not-in-sandbox-world", !phantomOnSandboxServer,
                            phantomOnSandboxServer ? "the sandbox server has an entity of the phantom other player's id"
                                    : "the sandbox server has no entity of the other player's id; it was only shown on the screen");
                    sendPacket(new ClientboundPlayerInfoRemovePacket(List.of(phantomId)));
                    go(Part.TIME_CMD);
                }
            }
            case REDSTONE_BUILD -> {
                if (partTicks == 1) {
                    // A redstone machine in the sandbox: a dropper with a diamond is powered and
                    // must drop it as an item entity, as it does in vanilla.
                    dropperPos = mc.player.blockPosition().west(8);
                    mc.player.connection.sendCommand("setblock " + dropperPos.getX() + " " + dropperPos.getY() + " "
                            + dropperPos.getZ() + " minecraft:dropper[facing=west]");
                    mc.player.connection.sendCommand("item replace block " + dropperPos.getX() + " " + dropperPos.getY()
                            + " " + dropperPos.getZ() + " container.0 with minecraft:diamond");
                    mc.player.connection.sendCommand("setblock " + dropperPos.getX() + " " + (dropperPos.getY() + 1) + " "
                            + dropperPos.getZ() + " minecraft:redstone_block");
                }
                if (partTicks >= 4) {
                    go(Part.REDSTONE_DROPPED);
                }
            }
            case REDSTONE_DROPPED -> {
                List<ItemEntity> dropped = mc.level.getEntitiesOfClass(ItemEntity.class,
                        new AABB(dropperPos).inflate(6.0), item -> item.getItem().is(Items.DIAMOND));
                if (!dropped.isEmpty()) {
                    run.check("redstone-machine-drops-item", true, "a powered dropper in the sandbox dropped a diamond item entity at "
                            + dropped.get(0).position() + " (dropper " + mc.level.getBlockState(dropperPos) + ")");
                    go(Part.LEAVING_FINAL);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("redstone-machine-drops-item", false, "after " + partTicks + " ticks no diamond item was dropped near "
                            + dropperPos + "; the dropper is " + mc.level.getBlockState(dropperPos) + " and the block above it "
                            + mc.level.getBlockState(dropperPos.above()));
                }
            }
            case TIME_CMD -> {
                refreshTheSandboxServer(session.server(), null);
                if (!sentTimeCommand) {
                    sentTimeCommand = true;
                    mc.player.connection.sendCommand("time set " + TARGET_DAY_TIME);
                }
                long sinceTargetClient = Math.floorMod(mc.level.getDayTime() - TARGET_DAY_TIME, 24000L);
                long sinceTargetSandbox = Math.floorMod(sandboxDayTime - TARGET_DAY_TIME, 24000L);
                boolean feedback = chatHas(mc, "Set the time to");
                boolean timeShown = sinceTargetClient < 400 || sinceTargetClient > 24000 - 400;
                boolean timeInSandbox = sinceTargetSandbox < 400 || sinceTargetSandbox > 24000 - 400;
                if (timeShown && timeInSandbox && feedback && session.mappedRealCommands() >= 1) {
                    run.check("mapped-command-time-and-feedback", true, "a mapped /time set " + TARGET_DAY_TIME
                            + " is on the screen (day time " + mc.level.getDayTime() + "), in the sandbox (day time " + sandboxDayTime
                            + "), its feedback is in the chat, and " + session.mappedRealCommands() + " command(s) went to the real server");
                    go(Part.COMMAND_EFFECT);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("mapped-command-time-and-feedback", false, "after " + partTicks + " ticks: client day time "
                            + mc.level.getDayTime() + ", sandbox day time " + sandboxDayTime + ", feedback shown=" + feedback
                            + ", mapped commands=" + session.mappedRealCommands());
                }
            }
            case COMMAND_EFFECT -> {
                if (!sentEffectCommand) {
                    sentEffectCommand = true;
                    mc.player.connection.sendCommand("give @s minecraft:stone 2");
                }
                boolean mirrored = mc.player.getInventory().contains(stack -> stack.is(Items.STONE));
                if (mirrored && session.mappedRealCommands() >= 2) {
                    run.check("mapped-command-effect-in-sandbox", true,
                            "a mapped /give reached the real server and its item effect was mirrored into the sandbox player's inventory");
                    go(Part.CHAT);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("mapped-command-effect-in-sandbox", false, "after " + partTicks
                            + " ticks the sandbox inventory has stone=" + mirrored + ", mapped commands="
                            + session.mappedRealCommands());
                }
            }
            case CHAT -> {
                if (!sentChat) {
                    sentChat = true;
                    mc.player.connection.sendChat(CHAT_WORD);
                    run.state("SYNC_CHAT_SENT");
                }
                boolean heardByReal = fileSays(properties.ackFile(), "chat-seen");
                boolean shown = chatHas(mc, CHAT_WORD);
                if (heardByReal && shown) {
                    run.check("sandbox-chat-reaches-real-server-and-returns", true,
                            "the real server received and broadcast '" + CHAT_WORD + "', and the sandbox shows it");
                    run.check("force-load-default-off", !OlelandConfig.forceLoadSandbox(), "legacy config leaves force loading off");
                    loaderPos = mc.player.blockPosition();
                    mc.player.connection.sendCommand("player " + LOADER + " spawn");
                    go(Part.SPAWN_LOADER);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("sandbox-chat-reaches-real-server-and-returns", false, "after " + partTicks + " ticks: the real server saw it="
                            + heardByReal + ", the chat shows it=" + shown);
                }
            }
            case SPAWN_LOADER -> {
                var bot = session.server().getPlayerList().getPlayerByName(LOADER);
                if (bot != null) {
                    run.check("loader-distinct", bot.getId() != mc.player.getId(), "host and Carpet loader have distinct IDs");
                    go(Part.PRELOAD_VOID);
                } else if (partTicks > 200) {
                    run.check("loader-distinct", false, "Carpet loader did not spawn");
                }
            }
            case PRELOAD_VOID -> {
                int targetChunkX = (int) Math.floor(farTarget.x) >> 4;
                int targetChunkZ = (int) Math.floor(farTarget.z) >> 4;
                if (!farVoidPreloadRequested) {
                    farVoidPreloadRequested = true;
                    var remote = mc.level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
                    var trident = mc.player.getInventory().getItem(24);
                    run.check("reversed-enchantment-ids",
                            io.github.kelemiao.oleland.sandbox.RegistryOrderRegression.roundTrip(mc.level.registryAccess(), trident),
                            "network round trip with the full enchantment registry in reverse order");
                    var levels = new java.util.HashMap<String, Integer>();
                    boolean named = false;
                    for (var entry : trident.getEnchantments().entrySet()) {
                        var description = entry.getKey().value().description();
                        if (entry.getKey().unwrapKey().orElseThrow().identifier().toString().equals("momo:riptide")) {
                            named = "\u6fc0\u6d41\u5f3a\u5316".equals(description.getString())
                                    && description.getStyle().getColor() != null
                                    && description.getStyle().getColor().getValue() == 0x88EEFF;
                        }
                        levels.put(entry.getKey().unwrapKey().orElseThrow().identifier().toString(), entry.getIntValue());
                    }
                    run.check("trident-enchantment-keys", named && trident.is(Items.TRIDENT) && levels.equals(java.util.Map.of(
                            "minecraft:riptide", 3, "minecraft:impaling", 5, "minecraft:unbreaking", 3,
                            "minecraft:mending", 1, "momo:riptide", 1)), "client trident " + levels);
                    session.server().execute(() -> {
                        try {
                            var level = session.server().sandboxLevel();
                            var local = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
                            idsMatch = remote.size() == local.size() && java.util.stream.IntStream.range(0, remote.size())
                                    .allMatch(i -> remote.get(i).orElseThrow().key().equals(local.get(i).orElseThrow().key()));
                            level.setChunkForced(targetChunkX, targetChunkZ, true);
                            level.getChunk(targetChunkX, targetChunkZ,
                                    net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
                            farVoidPreloaded = true;
                        } catch (RuntimeException ignored) {
                        }
                    });
                }
                if (farVoidPreloaded) {
                    go(Part.TELEPORT);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("void-target-preloaded-for-patch-test", false,
                            "the sandbox did not preload the target chunk as void after " + partTicks + " ticks");
                }
            }
            case TELEPORT -> {
                refreshTheSandboxServer(session.server(), null);
                if (!sentTeleport) {
                    sentTeleport = true;
                    // Reproduce a server which stopped answering in the old area, without a ten
                    // second sleep or relying on the precise order of unanswered entity requests.
                    try {
                        Field field = SandboxSession.class.getDeclaredField("told");
                        field.setAccessible(true);
                        Object asking = field.get(session);
                        Field deaf = asking.getClass().getDeclaredField("deaf");
                        deaf.setAccessible(true);
                        deaf.setBoolean(asking, true);
                    } catch (ReflectiveOperationException failure) {
                        throw new AssertionError(failure);
                    }
                    // One question is lost on the way, and is to be asked again for; and the answer of the
                    // probe's chest is kept back, see PROBE_GATE.
                    pretend.dropNextQuestion(farChest);
                    pretend.hold(probeChest, PROBE_HELD_TICKS);
                    pretend.directFixtureReply(probeChest);
                    int x = (int) Math.floor(farTarget.x);
                    int y = (int) Math.floor(farTarget.y);
                    int z = (int) Math.floor(farTarget.z);
                    oldChunkKey = ChunkPos.asLong((int) Math.floor(mc.player.getX()) >> 4, (int) Math.floor(mc.player.getZ()) >> 4);
                    mc.player.connection.sendCommand("tp @s " + x + " " + y + " " + z);
                }
                int targetChunkX = (int) Math.floor(farTarget.x) >> 4;
                int targetChunkZ = (int) Math.floor(farTarget.z) >> 4;
                BlockPos underTarget = new BlockPos(targetChunkX * 16 + 8, (int) Math.floor(farTarget.y) - 1, targetChunkZ * 16 + 8);
                refreshTheSandboxServer(session.server(), underTarget);
                refreshFarChests(session.server());
                var snapshot = session.snapshot();
                if (patchedChunkKey == Long.MIN_VALUE && session.patchedTerrainChunks() >= 1) {
                    patchedChunkKey = session.lastPatchedTerrainChunkKey();
                }
                double screenTeleportErrorSqr = mc.player.position().distanceToSqr(farTarget);
                double serverTeleportErrorSqr = session.lastServerTeleportErrorSqr();
                boolean arrivedExactly = screenTeleportErrorSqr < 1.0E-8
                        && Double.isFinite(serverTeleportErrorSqr) && serverTeleportErrorSqr < 1.0E-10;
                boolean teleportMapped = session.mappedRealTeleports() >= 1;
                boolean newTerrain = snapshot != null && snapshot.hasChunk(targetChunkX, targetChunkZ)
                        && snapshot.addedChunkCount() >= 1 && session.realTerrainChunks() >= 1;
                boolean oldKept = snapshot != null && snapshot.hasChunk(ChunkPos.getX(oldChunkKey), ChunkPos.getZ(oldChunkKey));
                BlockState shownUnder = mc.level.getBlockState(underTarget);
                BlockState sandboxUnder = sandboxBlock;
                boolean terrainThere = !shownUnder.isAir() && shownUnder.equals(sandboxUnder);
                boolean terrainDrawn = sectionHasTerrainMesh(mc, underTarget);
                // Read once a tick: the sandbox's server counts a patch the moment it makes it, and read
                // twice the sample was left unset by the first reading and looked up by the second.
                int patchedChunks = session.patchedTerrainChunks();
                if (patchedChunks > 0 && patchedSample == null) {
                    patchedSample = underTarget;
                }
                boolean patchedDrawn = patchedChunks == 0 || terrainThere && terrainDrawn;
                boolean movedIntoCrowd = arrivedExactly && teleportMapped && newTerrain && oldKept && terrainThere;
                if (movedIntoCrowd && !farChestEditApplied) {
                    if (!farChestEditRequested && !farChestEditApplied) {
                        farChestEditRequested = true;
                        requestSandboxChestEdit(session.server(), editedFarChest);
                    }
                }
                // The sandbox followed once the nine chunks round the target were told in full, and the
                // chest's lost question was asked again for and answered before that: a question the
                // server has passed over is given half a second before it is asked again.
                boolean followedWhenTold = session.teleportFollowedWhenTold()
                        && session.teleportFollowDelayMillis() >= 400
                        && pretend.droppedQuestion() && pretend.asksOf(farChest) >= 2
                        && pretend.answeredAtTick(farChest) > pretend.firstAskedTick(farChest);
                int cows = 0;
                for (Entity entity : mc.level.entitiesForRendering()) {
                    if (entity.getType() == EntityType.COW && "oleland_tp_probe".equals(entity.getName().getString())) {
                        cows++;
                        UUID id = entity.getUUID();
                        if (!serverCow) session.server().execute(() -> {
                            var copy = session.server().sandboxLevel().getEntity(id);
                            serverCow = copy instanceof net.minecraft.world.entity.Mob mob && mob.isNoAi();
                        });
                    }
                }
                boolean untouchedSynced = untouchedChestItem.contains("diamond")
                        && "remote-untouched".equals(untouchedChestName);
                boolean editedPreserved = editedChestItem.contains("gold_ingot")
                        && "remote-edited".equals(editedChestName);
                if (movedIntoCrowd && terrainDrawn && patchedDrawn && followedWhenTold && farChestEditApplied
                        && untouchedSynced && editedPreserved) {
                    if ((!serverCow || cows != 1) && partTicks < 160) return this;
                    run.check("teleport-mob", serverCow && cows == 1, "named cows=" + cows + ", server NoAI=" + serverCow);
                    run.check("enchantment-network-ids", idsMatch, "all enchantment keys match by network ID=" + idsMatch);
                    run.check("servux-resumes-at-teleport", pretend.asksOf(farChest) > 0,
                            "the new area was queried after silence in the previous one");
                    run.check("command-teleport-followed-with-new-terrain", true,
                            "a mapped /tp moved the screen player to " + mc.player.position() + " and the sandbox player exactly to "
                                    + farTarget
                                    + "; " + snapshot.addedChunkCount() + " new real terrain chunk(s) went into the snapshot as they came, the old centre chunk is kept, and both the screen and the sandbox have "
                                    + shownUnder + " under the target (sandbox: " + sandboxUnder
                                    + ")");
                    run.check("teleported-position-matches-target-exactly", arrivedExactly,
                            "screen error squared=" + screenTeleportErrorSqr + ", sandbox server error squared="
                                    + serverTeleportErrorSqr + " for target " + farTarget);
                    run.check("teleported-terrain-is-drawn", true,
                            "the chunk section under the teleport target has a compiled mesh with renderable layers at "
                                    + underTarget);
                    run.check("teleported-patched-chunks-are-drawn", true,
                            patchedChunks == 0
                                    ? "no chunk had to be patched: complete new terrain was in the snapshot before the "
                                            + "sandbox generated the landing chunks"
                                    : patchedChunks + " already-loaded void chunk(s) were patched with real terrain "
                                            + "and resent; the landing chunk has "
                                            + (patchedSample == null ? "no sample position" : mc.level.getBlockState(patchedSample))
                                            + " on screen and a compiled mesh");
                    run.check("new-terrain-is-told-in-full-before-the-sandbox-follows", true,
                            "the sandbox followed " + session.teleportFollowDelayMillis() + " ms after the terrain round the target "
                                    + "was at hand, the nine chunks there told in full first: the untouched chest's question, dropped "
                                    + "on the way, was asked again (asked " + pretend.asksOf(farChest) + " times, answered on tick "
                                    + pretend.answeredAtTick(farChest) + " of the first asked on " + pretend.firstAskedTick(farChest)
                                    + ") and the chest had " + untouchedChestItem + " and CustomName=" + untouchedChestName
                                    + " when the sandbox followed; the sandbox's server had kept a chunk from simulating "
                                    + session.heldUntilTold() + " times; of " + session.inFull().askedOfBlocks()
                                    + " block entities asked of, " + session.inFull().toldOfBlocks() + " heard of and "
                                    + session.inFull().unanswered() + " never answered");
                    run.check("sandbox-edits-survive-complete-new-terrain-sync", true,
                            "the sandbox player's gold ingot and the remote CustomName are both in the edited chest ("
                                    + editedChestItem + ", CustomName=" + editedChestName + ")");
                    probeFollowedAtTick = pretend.ticks();
                    go(Part.PROBE_GATE);
                } else if (partTicks > ACTION_WAIT_TICKS * 2) {
                    run.check("command-teleport-followed-with-new-terrain", false, "after " + partTicks + " ticks: player at "
                            + mc.player.position() + " target " + farTarget + ", screen error squared="
                            + screenTeleportErrorSqr + ", sandbox error squared=" + serverTeleportErrorSqr
                            + ", mapped teleports=" + session.mappedRealTeleports()
                            + ", new terrain=" + newTerrain + " (added=" + (snapshot == null ? -1 : snapshot.addedChunkCount())
                            + ", copied=" + session.realTerrainChunks() + "), old kept=" + oldKept + ", under target screen="
                            + shownUnder + " sandbox=" + sandboxUnder + ", drawn=" + terrainDrawn
                            + ", patched=" + session.patchedTerrainChunks() + " drawn=" + patchedDrawn
                            + ", patched chunk=" + (patchedChunkKey == Long.MIN_VALUE ? "none"
                                    : ChunkPos.getX(patchedChunkKey) + "," + ChunkPos.getZ(patchedChunkKey))
                            + ", patched sample=" + patchedSample
                            + ", untouched chest=" + untouchedChestItem
                            + " CustomName=" + untouchedChestName + ", edited chest=" + editedChestItem
                            + " CustomName=" + editedChestName + ", edit applied=" + farChestEditApplied
                            + ", followed when told=" + session.teleportFollowedWhenTold() + " after "
                            + session.teleportFollowDelayMillis() + " ms, asks of the untouched chest=" + pretend.asksOf(farChest)
                            + ", dropped=" + pretend.droppedQuestion() + ", kept from simulating=" + session.heldUntilTold()
                            + ", told in full round the player after " + session.toldRoundAfterMillis() + " ms"
                            + " (Servux asked of " + session.inFull().askedOfBlocks() + " block(s), told of "
                            + session.inFull().toldOfBlocks() + ", " + session.inFull().unanswered() + " never answered)"
                            + ", sandbox packets: centers=" + session.chunkCentersFromSandbox() + " chunks="
                            + session.chunksFromSandbox() + " dropped=" + session.chunksDroppedFromSandbox()
                            + " batches=" + session.chunkBatchesFromSandbox()
                            + ", client chunk present=" + (mc.level.getChunkSource().getChunk(targetChunkX, targetChunkZ,
                                    net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) != null)
                            );
                }
            }
            case PROBE_GATE -> {
                SandboxServer server = session.server();
                if (server != null && !server.isShutdown()) {
                    server.execute(() -> probeOnTheServer(server));
                }
                if (probeTicksAfterTheAnswer >= 5 || partTicks > ACTION_WAIT_TICKS) {
                    // While the answer was kept back, the chunk was loaded in the sandbox with a tick
                    // waiting to run in the comparator: had it run there, it would have read the chest as
                    // the screen has it, empty, and put nothing out. It waited; once the answer was
                    // given it ran, and read the full chest.
                    boolean stoodStill = probeTicksBeforeTheAnswer >= 3 && probeOutputWasChanged
                            && probeOutputBeforeTheAnswer == PROBE_OUTPUT_SET;
                    var inputs = session.kernelStatus().inputs();
                    var recovered = session.blockEvidence(ringChests[1]);
                    var rejected = session.blockEvidence(ringChests[2]);
                    run.check("servux-truncated-retry-and-release", pretend.asksOf(ringChests[1]) == 2
                                    && (recovered == InputEvidence.Outcome.UNCHANGED || recovered == InputEvidence.Outcome.APPLIED
                                    || recovered == InputEvidence.Outcome.STORED)
                                    && pretend.asksOf(ringChests[2]) == 3 && rejected == InputEvidence.Outcome.REJECTED
                                    && !session.waitingForChunk(ringChests[2].getX() >> 4, ringChests[2].getZ() >> 4)
                                    && session.entityEvidence(holdingTntId) == InputEvidence.Outcome.APPLIED,
                            "recovered=" + recovered + " after " + pretend.asksOf(ringChests[1])
                                    + ", unresolved=" + rejected + " after " + pretend.asksOf(ringChests[2])
                                    + ", TNT=" + session.entityEvidence(holdingTntId));
                    run.check("ingress-wrong-source-test-ran",wrongIngressTested && pretend.directReplies()>=1 && pretend.directMatchedPending()>=1,
                            "wrong origin tried during pending request; source direct replies="+pretend.directReplies()+", matched actual in-flight tickets="+pretend.directMatchedPending());
                    var reply = session.blockEvidence(probeChest);
                    run.check("servux-evidence-after-delayed-teleport", inputs != null && inputs.laterChunks() > 0
                                    && inputs.blocks().accepted() > 0 && (reply == InputEvidence.Outcome.APPLIED
                                    || reply == InputEvidence.Outcome.UNCHANGED),
                            "delayed chest " + reply + ", " + inputs);
                    run.check("chunk-waits-to-be-told-in-full-before-it-simulates",
                            stoodStill && probeTicksAfterTheAnswer >= 5 && probeOutputAfterTheAnswer == 15
                                    && session.heldUntilTold() > 0,
                            "two chunks from the teleport target, where the server kept its answer of a full chest back for at least "
                                    + PROBE_HELD_TICKS + " ticks from the first question of it, the chunk "
                                    + (probeChunkLoaded ? "was" : "was never") + " loaded in the sandbox: for "
                                    + probeTicksBeforeTheAnswer + " tick(s) the chest was not told and for "
                                    + probeTicksAfterTheAnswer + " it was; a tick was scheduled for the comparator beside it and its "
                                    + "remembered output was set to " + PROBE_OUTPUT_SET + (probeOutputWasChanged ? "" : " (it could not be)")
                                    + ", and it was read back as " + probeOutputBeforeTheAnswer
                                    + " while the chest was untold and as " + probeOutputAfterTheAnswer
                                    + " once it was told; the sandbox's server kept a chunk from simulating " + session.heldUntilTold()
                                    + " times; the question was first asked on tick " + pretend.firstAskedTick(probeChest) + " of "
                                    + pretend.ticks() + ", asked " + pretend.asksOf(probeChest) + " times and answered on tick "
                                    + pretend.answeredAtTick(probeChest) + "; the sandbox followed the teleport on tick "
                                    + probeFollowedAtTick + "; asked of " + pretend.blocksAskedInOrder() + ", of which not answered "
                                    + pretend.neverAnswered());
                    // A valid reply can arrive after the final retry. Duplicates must be harmless.
                    pretend.sendLateReply(ringChests[2]);
                    pretend.sendLateReply(ringChests[2]);
                    go(Part.PATCHED_HOPPER);
                }
            }
            case PATCHED_HOPPER -> {
                if (!farItemDropped) {
                    farItemDropped = true;
                    session.server().execute(() -> {
                        try {
                            var level = session.server().sandboxLevel();
                            var chunk = level.getChunkSource().getChunkNow(farHopper.getX() >> 4, farHopper.getZ() >> 4);
                            if (chunk != null && chunk.getBlockEntity(farHopper) instanceof HopperBlockEntity) {
                                level.addFreshEntity(new ItemEntity(level, farHopper.getX() + 0.5,
                                        farHopper.getY() + 0.5, farHopper.getZ() + 0.5, new ItemStack(Items.IRON_INGOT)));
                            }
                        } catch (RuntimeException ignored) {
                        }
                    });
                }
                session.server().execute(() -> {
                    try {
                        var level = session.server().sandboxLevel();
                        var chunk = level.getChunkSource().getChunkNow(farHopperChest.getX() >> 4,
                                farHopperChest.getZ() >> 4);
                        farHopperReceived = chunk != null
                                && chunk.getBlockEntity(farHopperChest) instanceof ChestBlockEntity chest
                                && chest.getItem(0).is(Items.IRON_INGOT);
                        farPoiRegistered = level.getPoiManager().getType(farComposter).isPresent();
                    } catch (RuntimeException ignored) {
                    }
                });
                if (farHopperReceived && farPoiRegistered) {
                    run.check("patched-chunk-hopper-picks-up-dropped-item", session.patchedTerrainChunks() >= 1,
                            "after replacing a preloaded void chunk, its hopper picked up an iron ingot dropped inside "
                                    + "the sandbox and moved it into the chest below");
                    run.check("patched-chunk-points-of-interest-registered", true,
                            "the composter copied from real terrain is registered as a point of interest in the sandbox "
                                    + partTicks + " ticks after the landing");
                    go(Part.LOADER_ACTIVE);
                } else if (farHopperReceived && partTicks > POI_WAIT_TICKS) {
                    run.check("patched-chunk-hopper-picks-up-dropped-item", session.patchedTerrainChunks() >= 1,
                            "after replacing a preloaded void chunk, its hopper picked up an iron ingot dropped inside "
                                    + "the sandbox and moved it into the chest below");
                    run.check("patched-chunk-points-of-interest-registered", false,
                            "after " + partTicks + " ticks the composter at " + farComposter
                                    + ", copied from real terrain, is not a point of interest of the sandbox");
                    go(Part.SWITCH);
                } else if (!farHopperReceived && partTicks > ACTION_WAIT_TICKS) {
                    run.check("patched-chunk-hopper-picks-up-dropped-item", false,
                            "the hopper in the patched chunk did not move a sandbox-dropped iron ingot into "
                                    + farHopperChest + " after " + partTicks + " ticks; patched chunks="
                                    + session.patchedTerrainChunks() + ", item entity spawned=" + farItemDropped);
                }
            }
            case LOADER_ACTIVE -> {
                var server = session.server();
                server.execute(() -> {
                    var level = server.sandboxLevel();
                    var bot = server.getPlayerList().getPlayerByName(LOADER);
                    if (bot != null && bot.level() == level && bot.chunkPosition().toLong() == oldChunkKey
                            && level.shouldTickBlocksAt(oldChunkKey) && level.isPositionTickingWithEntitiesLoaded(oldChunkKey)
                            && level.getEntity(holdingTntId) instanceof PrimedTnt charge) {
                        loaderCharge = charge.getUUID();
                        suspendedFuse = charge.getFuse();
                        loaderTicks = charge.tickCount;
                    }
                });
                if (loaderTicks > 0 && firstLoaderTick < 0) firstLoaderTick = loaderTicks;
                if (firstLoaderTick > 0 && loaderTicks - firstLoaderTick >= 50) {
                    var late = session.blockEvidence(ringChests[2]);
                    var summary = session.kernelStatus().inputs().blocks();
                    run.check("late-reply-after-release", (late == InputEvidence.Outcome.APPLIED
                                    || late == InputEvidence.Outcome.UNCHANGED || late == InputEvidence.Outcome.STORED)
                                    && summary.accepted() == session.inFull().toldOfBlocks()
                                    && !session.waitingForChunk(ringChests[2].getX() >> 4, ringChests[2].getZ() >> 4),
                            "late answer " + late + ", " + summary);
                    // Verify normal removal routing resumes, without deleting the test's charge.
                    var untrack = new ClientboundRemoveEntitiesPacket(holdingTntId);
                    SandboxSession.dispatch(session.sandboxListener(), untrack, () -> removalForwarded = true);
                    run.check("active-tracker-removal-forwarded", removalForwarded, "local removal routed after thaw");
                    run.check("carpet-keeps-origin-ticking", true, "old chunk ticking with Carpet only, TNT ticks="
                            + (loaderTicks - firstLoaderTick));
                    OlelandConfig.setForceLoadSandbox(true);
                    firstLoaderTick = loaderTicks;
                    mc.player.connection.sendCommand("player " + LOADER + " kill");
                    go(Part.FORCE_ONLY);
                } else if (partTicks > 200) {
                    run.check("carpet-keeps-origin-ticking", false, "old chunk TNT ticks=" + loaderTicks);
                }
            }
            case FORCE_ONLY -> {
                var server = session.server();
                server.execute(() -> {
                    var level = server.sandboxLevel();
                    if (server.getPlayerList().getPlayerByName(LOADER) != null) return;
                    loaderRemoved = true;
                    if (level.getEntity(loaderCharge) instanceof PrimedTnt charge) {
                        loaderTicks = charge.tickCount;
                        suspendedFuse = charge.getFuse();
                    }
                    if (loaderTicks - firstLoaderTick >= 60) {
                        int[] active = {0};
                        session.snapshot().forEachChunkKey(key -> {
                            if (level.isPositionTickingWithEntitiesLoaded(key)) active[0]++;
                        });
                        everyCapturedChunkTicks = active[0] == session.snapshot().chunkCount();
                    }
                });
                if (everyCapturedChunkTicks || partTicks > 240) {
                    OlelandConfig.setForceLoadSandbox(false);
                    run.check("force-load-whole-sandbox", loaderRemoved && everyCapturedChunkTicks,
                            "without bot, TNT ticks=" + (loaderTicks - firstLoaderTick)
                                    + ", captured chunks=" + session.snapshot().chunkCount());
                    go(Part.LOADER_GONE);
                }
            }
            case LOADER_GONE -> {
                var server = session.server();
                server.execute(() -> {
                    var level = server.sandboxLevel();
                    retainedVanillaTicket = level.getForceLoadedChunks().contains(ChunkPos.asLong(
                            (int) Math.floor(farTarget.x) >> 4, (int) Math.floor(farTarget.z) >> 4));
                    oldSuspended = server.getPlayerList().getPlayerByName(LOADER) == null
                            && !level.shouldTickBlocksAt(oldChunkKey) && !level.isPositionTickingWithEntitiesLoaded(oldChunkKey)
                            && level.shouldTickBlocksAt(ChunkPos.asLong(farChest));
                    oldUnloaded = level.getChunkSource().getChunkNow(ChunkPos.getX(oldChunkKey), ChunkPos.getZ(oldChunkKey)) == null;
                });
                if ((oldSuspended && oldUnloaded) || partTicks > 220) {
                    run.check("vanilla-ticket-survives-toggle", retainedVanillaTicket,
                            "the destination's existing vanilla force-load ticket remains after disabling sandbox tickets");
                    run.check("origin-suspends-after-loader-leaves", oldSuspended && oldUnloaded,
                            "old ticking stopped=" + oldSuspended + ", unloaded=" + oldUnloaded);
                    mc.player.connection.sendCommand("player " + LOADER + " spawn at " + loaderPos.getX()
                            + " " + loaderPos.getY() + " " + loaderPos.getZ());
                    go(Part.RELOAD_ORIGIN);
                }
            }
            case RELOAD_ORIGIN -> {
                var server = session.server();
                server.execute(() -> {
                    var level = server.sandboxLevel();
                    var bot = server.getPlayerList().getPlayerByName(LOADER);
                    if (bot != null && bot.chunkPosition().toLong() == oldChunkKey && level.shouldTickBlocksAt(oldChunkKey)
                            && level.getEntity(loaderCharge) instanceof PrimedTnt charge) {
                        resumedFuse = charge.getFuse();
                    }
                });
                if ((resumedFuse > 0 && resumedFuse < suspendedFuse - 5) || partTicks > 220) {
                    run.check("carpet-reloads-suspended-origin", resumedFuse > 0 && resumedFuse < suspendedFuse - 5
                                    && mc.player.position().distanceToSqr(farTarget) < 1,
                            "same TNT UUID after reload, fuse before=" + suspendedFuse + ", resumed=" + resumedFuse);
                    go(Part.SWITCH);
                }
            }
            case SWITCH -> {
                if (!requestedReturn) {
                    requestedReturn = true;
                    SandboxManager.requestReturn();
                    return this;
                }
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    // Exercise routing only. Never send a malformed packet onto either connection.
                    if (!sentDeopState) {
                        IngressNativeChecks.retired(run,firstIngressAddon,realListener);
                        run.check("servux-evidence-reset-on-exit", session.kernelStatus().inputs() == null
                                        && session.blockEvidence(probeChest) == null,
                                "no input evidence remains on the closed session");
                        var wire = realListener.getConnection();
                        run.check("reject-invalid-return-movement",
                                SandboxSession.toTheSandbox(wire, new ServerboundMovePlayerPacket.Pos(
                                        Double.NaN, 64, 0, true, false))
                                && SandboxSession.toTheSandbox(wire, new ServerboundMovePlayerPacket.Rot(
                                        0, Float.POSITIVE_INFINITY, false, false))
                                && !SandboxSession.toTheSandbox(wire, new ServerboundMovePlayerPacket.PosRot(
                                        1, 64, 1, 30, 20, true, false)),
                                "invalid position and rotation blocked, finite movement allowed");
                        run.check("reject-repeated-return-teleport",
                                SandboxSession.rejectTeleportConfirmation(wire, 420, 420)
                                && !SandboxSession.rejectTeleportConfirmation(wire, 420, 421)
                                && !SandboxSession.rejectTeleportConfirmation(wire, null, 420),
                                "duplicate rejected, independent and next confirmations allowed");
                        run.check("validate-final-return-write",
                                SandboxSession.rejectWireMove(wire, new ServerboundMovePlayerPacket.Pos(
                                        30_000_001, 64, 1, false, false))
                                && SandboxSession.rejectWireMove(wire, new ServerboundMovePlayerPacket.Rot(
                                        Float.NaN, 0, false, false))
                                && !SandboxSession.rejectWireMove(wire, new ServerboundMovePlayerPacket.PosRot(
                                        1, 64, 1, 370, 20, true, false)),
                                "rejected invalid final writes and accepted a valid multi-turn yaw");
                    }
                    boolean restored = realListener.getCommands() == commandsBefore;
                    run.check("commands-restored-after-leaving", restored, restored
                            ? "the screen's command tree is the real server's again, the very same dispatcher as before the sandbox"
                            : "the screen's command tree was not put back to the real server's dispatcher");
                    SandboxSession finished = session;
                    session = null;
                    if (!sentDeopState) {
                        sentDeopState = true;
                        run.state("SYNC_DEOP");
                        run.note("after leaving: " + finished.mappedRealCommands() + " mapped command(s), "
                                + finished.mappedRealTeleports() + " mapped teleport(s), " + finished.realTerrainChunks()
                                + " new terrain chunk(s), player at " + mc.player.position());
                    }
                    go(Part.DEOPPING);
                } else if (partTicks > LEAVE_WAIT_TICKS) {
                    run.check("left-the-sandbox", false, "still in the sandbox " + partTicks + " ticks after leaving was asked for: state="
                            + SandboxManager.state() + ", current=" + SandboxSession.current());
                }
            }
            case DEOPPING -> {
                if (fileSays(properties.ackFile(), "deop-done") && partTicks >= 40) {
                    String permissions = String.valueOf(mc.player.permissions());
                    run.note("after deop the client's permissions are " + permissions);
                    commandsBeforeSecond = realListener.getCommands();
                    SandboxSession ready = SandboxSession.parked();
                    if (ready != null && ready.isReady()) {
                        boolean opened = SandboxManager.enter();
                        run.check("second-sandbox-asked-for", opened || SandboxSession.current() != null,
                                "opened=" + opened + ", current=" + SandboxSession.current() + ", failure=" + SandboxSession.lastFailure());
                        go(Part.FILTER_ENTERING);
                    } else if (partTicks > DEOP_WAIT_TICKS + READY_WAIT_TICKS) {
                        run.check("second-sandbox-ready", false, "no sandbox was made ready " + partTicks + " ticks after the deop");
                    }
                } else if (partTicks > DEOP_WAIT_TICKS) {
                    run.check("deop-heard", false, "the launcher did not say the player was de-opped within " + partTicks + " ticks");
                }
            }
            case FILTER_ENTERING -> {
                SandboxSession open = SandboxSession.current();
                if (open != null && open.entryReady()) {
                    session = open;
                    checkTheCommandTree(mc, run, "merged-command-tree-without-real-op");
                    filterPos = mc.player.blockPosition().east(4).above(2);
                    mc.player.connection.sendCommand("setblock " + filterPos.getX() + " " + filterPos.getY() + " " + filterPos.getZ()
                            + " minecraft:emerald_block");
                    sentFilterCommand = true;
                    go(Part.FILTER_CMD);
                } else if (partTicks > ENTER_WAIT_TICKS) {
                    run.check("in-the-second-sandbox", false, "the second sandbox did not take over in " + partTicks + " ticks: current=" + open
                            + ", failure=" + SandboxSession.lastFailure());
                }
            }
            case FILTER_CMD -> {
                refreshTheSandboxServer(session.server(), filterPos);
                boolean shown = mc.level.getBlockState(filterPos).is(Blocks.EMERALD_BLOCK);
                boolean inSandbox = sandboxBlock.is(Blocks.EMERALD_BLOCK);
                boolean filtered = session.filteredAdminCommands() >= 1;
                boolean notMapped = session.mappedRealCommands() == 0;
                if (sentFilterCommand && shown && inSandbox && filtered && notMapped) {
                    run.check("admin-command-filtered-and-stays-local", true,
                            "a /setblock sent with sync-server-commands on while the real player is not an operator changed "
                                    + filterPos + " in the sandbox, was filtered out of the mapping (" + session.filteredAdminCommands()
                                    + " filtered), and " + session.mappedRealCommands() + " commands went to the real server");
                    go(Part.FILTER_DONE);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("admin-command-filtered-and-stays-local", false, "after " + partTicks + " ticks: on the screen "
                            + mc.level.getBlockState(filterPos) + ", in the sandbox " + sandboxBlock + ", filtered="
                            + session.filteredAdminCommands() + ", mapped=" + session.mappedRealCommands());
                }
            }
            case FILTER_DONE -> {
                if (!sentFilterDoneState) {
                    sentFilterDoneState = true;
                    run.state("SYNC_FILTER_DONE", "x", Integer.toString(filterPos.getX()), "y", Integer.toString(filterPos.getY()),
                            "z", Integer.toString(filterPos.getZ()));
                }
                if (fileSays(properties.ackFile(), "filter-ok")) {
                    run.check("filtered-command-did-not-reach-the-real-world", true,
                            "the real server still has air at " + filterPos + " after the filtered /setblock stayed in the sandbox");
                    go(Part.REDSTONE_BUILD);
                } else if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("filtered-command-did-not-reach-the-real-world", false,
                            "the launcher did not confirm the real world was untouched at " + filterPos + " within " + partTicks + " ticks");
                }
            }
            case LEAVING_FINAL -> {
                if (!sentFinalReturn) {
                    if (partTicks == 1) {
                        movingRealPlayerStart = mc.player.position().add(2, 0, 0);
                        try {
                            sendPlayerInfoUpdate();
                            sendPacket(new ClientboundAddEntityPacket(phantomEntityId, phantomId,
                                    movingRealPlayerStart.x, movingRealPlayerStart.y, movingRealPlayerStart.z,
                                    0.0F, 0.0F, EntityType.PLAYER, 0, Vec3.ZERO, 0.0));
                        } catch (RuntimeException problem) {
                            run.check("moving-remote-player-created", false, problem.toString());
                        }
                        return this;
                    }
                    if (partTicks == 2 || partTicks == 3) {
                        sendPacket(new ClientboundMoveEntityPacket.Pos(phantomEntityId,
                                (short) 4096, (short) 0, (short) 0, false));
                        return this;
                    }
                    if (partTicks < 12) return this;
                    Entity visible = mc.level.getEntity(phantomEntityId);
                    Vec3 expected = movingRealPlayerStart.add(2, 0, 0);
                    run.check("moving-remote-player-before-return", visible instanceof Player
                                    && visible.position().distanceTo(expected) < .1,
                            "expected " + expected + ", screen " + (visible == null ? null : visible.position()));
                    sentFinalReturn = true;
                    SandboxManager.requestReturn();
                    return this;
                }
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    if (++movingRealPlayerReturnTicks < 10) return this;
                    if (!cleanupListed) {
                        Entity visible = mc.level.getEntity(phantomEntityId);
                        Vec3 expected = movingRealPlayerStart.add(2, 0, 0);
                        run.check("no-double-replay-of-live-player-deltas", visible instanceof Player
                                        && visible.position().distanceTo(expected) < .1,
                                "expected " + expected + ", screen " + (visible == null ? null : visible.position()));
                        sendPacket(new ClientboundRemoveEntitiesPacket(phantomEntityId));
                        sendPacket(new ClientboundPlayerInfoRemovePacket(List.of(phantomId)));
                        cleanupListed = true;
                        boolean restored = realListener.getCommands() == commandsBeforeSecond;
                        run.check("commands-restored-after-second-leaving", restored, restored
                                ? "the screen's command tree is the real server's own dispatcher again"
                                : "the screen's command tree was not put back to the real server's dispatcher after the second sandbox");
                        // What this scenario built near the test spot goes: the world is reused by every other
                        // scenario, and a clock left running there would go on changing blocks under them.
                        if (mc.player != null && entryComposter != null) {
                            for (BlockPos built : new BlockPos[]{entryComposter, entryBell, clockA, clockB, stableRepeaterPos,
                                    hopperPos, hopperPos == null ? null : hopperPos.above(), hopperChestPos}) {
                                if (built != null) {
                                    cleanupCommands.add("setblock " + built.getX() + " " + built.getY() + " "
                                            + built.getZ() + " minecraft:air");
                                }
                            }
                            // The TNT summoned before the key has a long fuse: gone before it can go off under the next
                            // scenario, and the far chunk is not kept loaded any longer.
                            cleanupCommands.add("kill @e[type=minecraft:tnt]");
                            cleanupCommands.add("kill @e[tag=oleland_tp_probe]");
                            cleanupCommands.add("forceload remove all");
                        }
                    }
                    if (!reopAsked) {
                        reopAsked = true;
                        // The player was de-opped for the filtering part. What clears the scenario's blocks is
                        // theirs to command, and a player that is not an operator is kicked for it: the real
                        // server counts 20 against 200 for each of their commands and takes one off a tick,
                        // and this scenario had them send thirty-odd within its first second. With Lithium
                        // and C2ME in the client the whole scenario is over before that has gone down.
                        run.state("SYNC_REOP");
                        return this;
                    }
                    if (!fileSays(properties.ackFile(), "reop-done")) {
                        if (partTicks > ACTION_WAIT_TICKS) {
                            run.check("reop-heard", false, "the launcher did not make the player an operator again within "
                                    + partTicks + " ticks");
                        }
                        return this;
                    }
                    if (mc.player != null && !cleanupCommands.isEmpty()) {
                        // One a tick, for the same count: it is only an operator that is not kicked for it.
                        mc.player.connection.sendCommand(cleanupCommands.poll());
                        return this;
                    }
                    go(Part.CLEANUP);
                } else if (partTicks > LEAVE_WAIT_TICKS) {
                    run.check("left-the-second-sandbox", false, "still in the second sandbox " + partTicks + " ticks after leaving was asked for");
                }
            }
            case CLEANUP -> {
                if (partTicks >= 10) {
                    return null;
                }
            }
        }
        return this;
    }

    /** A spot near the player's feet-height that is air now, so a changed block can only come from the real server. */
    private static BlockPos anAirSpotNear(Minecraft mc) {
        BlockPos base = mc.player.blockPosition();
        for (int dy = 2; dy <= 4; dy++) {
            for (int dx = 2; dx <= 8; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos candidate = base.offset(dx, dy, dz);
                    if (mc.level.getBlockState(candidate).isAir()) {
                        return candidate;
                    }
                }
            }
        }
        return base.east(3).above(2);
    }

    private boolean configIsOn(SelfTestRun run, Minecraft mc) {
        Path file = mc.gameDirectory.toPath().resolve("config").resolve("oleland.properties");
        String text = "";
        try {
            if (Files.isRegularFile(file)) {
                text = Files.readString(file, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            text = "could not read: " + e;
        }
        boolean on = OlelandConfig.syncOtherPlayers() && OlelandConfig.chatSync()
                && OlelandConfig.syncRealWorldChanges() && OlelandConfig.syncServerCommands()
                && OlelandConfig.animation() == OlelandConfig.Animation.OFF;
        run.check("all-sync-settings-on-from-the-file", on && text.contains("sync-other-players=true")
                        && text.contains("chat-sync=true") && text.contains("sync-real-world-changes=true")
                        && text.contains("sync-server-commands=true"),
                "config " + file + ": loaded otherPlayers=" + OlelandConfig.syncOtherPlayers() + ", chat=" + OlelandConfig.chatSync()
                        + ", worldChanges=" + OlelandConfig.syncRealWorldChanges() + ", commands=" + OlelandConfig.syncServerCommands()
                        + ", animation=" + OlelandConfig.animation() + "; the file says: " + text.replace('\n', '|'));
        return true;
    }

    /** Sends a synthetic packet as one of the real server's through the same dispatch every real packet takes. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void sendPacket(Packet<?> packet) {
        Packet raw = packet;
        SandboxSession.dispatch(realListener, packet, () -> raw.handle(realListener));
    }

    /** Construct the synthetic remote ADD_PLAYER as a real vanilla wire packet, even in a remapped release client. */
    private void sendPlayerInfoUpdate() {
        var actions = EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER);
        var profile = new GameProfile(phantomId, "OlelandPhantom");
        ClientboundPlayerInfoUpdatePacket packet;
        var frame = Unpooled.buffer();
        try {
            var wire = new RegistryFriendlyByteBuf(frame, realListener.registryAccess());
            // Native packet layout: action set, list of UUID-prefixed entries, ADD_PLAYER's
            // actual player-name and property-map codecs. No reflective field names or fake ServerPlayer.
            wire.writeEnumSet(actions, ClientboundPlayerInfoUpdatePacket.Action.class);
            wire.writeCollection(List.of(profile), (buffer, entry) -> {
                buffer.writeUUID(entry.id());
                ByteBufCodecs.PLAYER_NAME.encode(buffer, entry.name());
                ByteBufCodecs.GAME_PROFILE_PROPERTIES.encode(buffer, entry.properties());
            });
            packet = ClientboundPlayerInfoUpdatePacket.STREAM_CODEC.decode(wire);
            if (wire.isReadable() || !packet.actions().equals(actions) || packet.entries().size() != 1
                    || !packet.entries().getFirst().profileId().equals(phantomId)
                    || !profile.equals(packet.entries().getFirst().profile())) {
                throw new IllegalStateException("native ADD_PLAYER codec changed the synthetic remote profile");
            }
        } finally {
            frame.release();
        }
        sendPacket(packet);
    }

    private void checkTheCommandTree(Minecraft mc, SelfTestRun run, String name) {
        var root = realListener.getCommands().getRoot();
        boolean realCommand = root.getChild("list") != null && root.getChild("time") != null && root.getChild("me") != null;
        boolean sandboxCommand = root.getChild("op") != null && root.getChild("setblock") != null;
        var clientCommands = root.getChildren().stream()
                .filter(node -> node.getName().startsWith("fabric-command-api-v2") || node.getName().startsWith("fcc"))
                .map(node -> node.getName()).sorted().toList();
        ClientPacketListener sandboxListener = session.sandboxListener();
        boolean sandboxOwn = sandboxListener != null && sandboxListener.getCommands().getRoot().getChild("op") != null
                && sandboxListener.getCommands().getRoot().getChild("setblock") != null;
        run.note("client command nodes in the merged tree (none on the vanilla dev client): " + clientCommands);
        run.check(name, realCommand && sandboxCommand && sandboxOwn,
                "the screen's command tree has the real server's /list, /time and /me=" + realCommand + ", /op and /setblock="
                        + sandboxCommand + ", the sandbox listener has /op and /setblock=" + sandboxOwn
                        + "; real children: " + root.getChildren().stream().map(node -> node.getName()).sorted().toList());
    }

    /** Whether the renderer has compiled a non-empty mesh for the section containing {@code pos}. */
    private static boolean sectionHasTerrainMesh(Minecraft mc, BlockPos pos) {
        // Sodium replaces the vanilla ViewArea mesh. Reading the latter under
        // Sodium always reported false, even when its own section was built.
        try {
            var type = Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
            var renderer = type.getMethod("instance").invoke(null);
            var field = type.getDeclaredField("renderSectionManager");
            field.setAccessible(true);
            var manager = field.get(renderer);
            if(manager==null)return false;
            var get=manager.getClass().getDeclaredMethod("getRenderSection",int.class,int.class,int.class);
            get.setAccessible(true);
            var section=get.invoke(manager,pos.getX()>>4,pos.getY()>>4,pos.getZ()>>4);
            if(section==null)return false;
            int flags=(Integer)section.getClass().getMethod("getFlags").invoke(section);
            var flagType=Class.forName("net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionFlags");
            int geometry=flagType.getField("MASK_HAS_BLOCK_GEOMETRY").getInt(null);
            return (Boolean)section.getClass().getMethod("isBuilt").invoke(section)
                    && !(Boolean)section.getClass().getMethod("isDisposed").invoke(section)
                    && (flags&geometry)!=0;
        } catch(ClassNotFoundException absent){
            if(net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("sodium"))
                throw new IllegalStateException("Sodium mesh instrumentation unavailable",absent);
        } catch(ReflectiveOperationException failed){
            throw new IllegalStateException("Could not inspect Sodium's actual terrain mesh",failed);
        }
        long node = SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        for (var section : ((LevelRendererAccessor) mc.levelRenderer).oleland$viewArea().sections) {
            if (section != null && section.getSectionNode() == node) {
                return section.getSectionMesh().hasRenderableLayers();
            }
        }
        return false;
    }

    /** Reads a value of the sandbox server on its own thread, without waiting for it on the client's thread. */
    private void refreshTheSandboxServer(SandboxServer server, BlockPos blockPos) {
        if (server == null || server.isShutdown()) {
            return;
        }
        server.execute(() -> {
            try {
                var level = server.sandboxLevel();
                sandboxDayTime = level.getDayTime();
                if (blockPos != null) {
                    // Read only a loaded chunk: getBlockState would force-load it on the server's thread,
                    // bypassing the normal ticket and chunk-send path this test is observing.
                    var chunk = level.getChunkSource().getChunkNow(blockPos.getX() >> 4, blockPos.getZ() >> 4);
                    sandboxBlock = chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(blockPos);
                }
            } catch (RuntimeException ignored) {
                // The server may be stopping; the checks time out with what they had.
            }
        });
    }

    private BlockState blockOnTheServer(SandboxServer server, BlockPos pos) {
        BlockState[] found = new BlockState[1];
        server.execute(() -> {
            try {
                var level = server.sandboxLevel();
                var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                found[0] = chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(pos);
            } catch (RuntimeException ignored) {
            }
        });
        return found[0] == null ? Blocks.VOID_AIR.defaultBlockState() : found[0];
    }

    private void refreshFarChests(SandboxServer server) {
        if (server == null || server.isShutdown()) {
            return;
        }
        server.execute(() -> {
            try {
                var level = server.sandboxLevel();
                String[] untouched = observedChest(level, farChest);
                if (untouched != null) {
                    untouchedChestItem = untouched[0];
                    untouchedChestName = untouched[1];
                }
                String[] edited = observedChest(level, editedFarChest);
                if (edited != null) {
                    editedChestItem = edited[0];
                    editedChestName = edited[1];
                }
            } catch (RuntimeException ignored) {
                // The server may be stopping; the checks time out with what they had.
            }
        });
    }

    private static String[] observedChest(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !(chunk.getBlockEntity(pos) instanceof ChestBlockEntity chest)) {
            return null;
        }
        Component name = chest.getCustomName();
        return new String[]{chest.getItem(0).toString(), name == null ? "" : name.getString()};
    }

    private void requestSandboxChestEdit(SandboxServer server, BlockPos pos) {
        if (server == null || server.isShutdown()) {
            farChestEditRequested = false;
            return;
        }
        server.execute(() -> {
            try {
                var level = server.sandboxLevel();
                var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk == null || !(chunk.getBlockEntity(pos) instanceof ChestBlockEntity chest)) {
                    farChestEditRequested = false;
                    return;
                }
                chest.setItem(0, new ItemStack(Items.GOLD_INGOT, 2));
                chest.setChanged();
                farChestEditApplied = true;
            } catch (RuntimeException failure) {
                farChestEditRequested = false;
                io.github.kelemiao.oleland.OlelandClient.LOGGER.warn("Sync test could not edit a sandbox chest", failure);
            }
        });
    }

    /** What the real server has of the probe's chest: full of diamonds, which a comparator reads as fifteen. */
    private static CompoundTag chestFullOfDiamonds(RegistryAccess registries) {
        ChestBlockEntity sample = new ChestBlockEntity(BlockPos.ZERO, Blocks.CHEST.defaultBlockState());
        for (int slot = 0; slot < sample.getContainerSize(); slot++) {
            sample.setItem(slot, new ItemStack(Items.DIAMOND, 64));
        }
        return sample.saveWithFullMetadata(registries);
    }

    /** What the real server has of the hopper near the player: the diamond the test put in its first slot. */
    private static CompoundTag hopperTold(RegistryAccess registries) {
        HopperBlockEntity sample = new HopperBlockEntity(BlockPos.ZERO, Blocks.HOPPER.defaultBlockState());
        sample.setItem(0, new ItemStack(Items.DIAMOND));
        return sample.saveWithFullMetadata(registries);
    }

    /**
     * On the sandbox's server, once a tick while the probe's answer is kept back, see {@code PROBE_GATE}:
     * as soon as its chunk is loaded, a tick is scheduled for the comparator and its remembered output
     * is set to {@link #PROBE_OUTPUT_SET}, which is neither what the screen's empty chest gives it,
     * nothing, nor what the full one does, fifteen. While the chunk is not told in full the tick
     * waits and the output stays as it was set; once the answer is given the tick runs and reads the
     * full chest, and the output is fifteen.
     */
    private void probeOnTheServer(SandboxServer server) {
        try {
            var level = server.sandboxLevel();
            var chunk = level.getChunkSource().getChunkNow(probeComparator.getX() >> 4, probeComparator.getZ() >> 4);
            if (chunk == null) {
                return;
            }
            probeChunkLoaded = true;
            if (!chunk.getBlockState(probeComparator).is(Blocks.COMPARATOR)) {
                // Loaded as void still, or not patched with the real terrain yet: nothing to read.
                probeChunkLoaded = false;
                return;
            }
            if (!(chunk.getBlockEntity(probeComparator) instanceof ComparatorBlockEntity comparator)) {
                return;
            }
            boolean told = chunk.getBlockEntity(probeChest) instanceof ChestBlockEntity chest
                    && chest.getItem(0).is(Items.DIAMOND);
            if (told) {
                probeTicksAfterTheAnswer++;
                probeOutputAfterTheAnswer = comparator.getOutputSignal();
                return;
            }
            probeTicksBeforeTheAnswer++;
            if (!probeOutputWasChanged) {
                if (!level.getBlockTicks().hasScheduledTick(probeComparator, Blocks.COMPARATOR)) {
                    level.scheduleTick(probeComparator, Blocks.COMPARATOR, 1);
                }
                comparator.setOutputSignal(PROBE_OUTPUT_SET);
                probeOutputWasChanged = true;
            }
            probeOutputBeforeTheAnswer = comparator.getOutputSignal();
        } catch (RuntimeException ignored) {
            // The server may be stopping; the check times out with what it had.
        }
    }

    private static CompoundTag chestTold(String customName, RegistryAccess registries) {
        ChestBlockEntity sample = new ChestBlockEntity(BlockPos.ZERO, Blocks.CHEST.defaultBlockState());
        sample.setItem(0, new ItemStack(Items.DIAMOND, 3));
        CompoundTag told = sample.saveWithFullMetadata(registries);
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        told.put("CustomName", ComponentSerialization.CODEC.encodeStart(ops, Component.literal(customName))
                .getOrThrow(message -> new IllegalStateException(message)));
        return told;
    }

    /** The smallest complete answer Servux can give for an empty block entity. */
    private static CompoundTag blockTold(String id) {
        CompoundTag told = new CompoundTag();
        told.putString("id", id);
        return told;
    }

    private static boolean chatHas(Minecraft mc, String word) {
        for (GuiMessage message : ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages()) {
            if (message.content().getString().contains(word)) {
                return true;
            }
        }
        return false;
    }

    /** What the real server answered in the chat since the clock was asked of, with what it has of it. */
    private String whatTheServerSaid(Minecraft mc) {
        var all = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages();
        StringBuilder said = new StringBuilder();
        for (int i = Math.min(chatSizeBeforeAsking, all.size()); i < all.size(); i++) {
            String line = all.get(i).content().getString();
            if (line.contains("Test")) {
                said.append(said.length() == 0 ? "" : ", ").append(line);
            }
        }
        return said.length() == 0 ? "nothing" : said.toString();
    }

    private static boolean fileSays(Path file, String word) {
        if (file == null || !Files.isRegularFile(file)) {
            return false;
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8).contains(word);
        } catch (IOException e) {
            return false;
        }
    }

    private void go(Part next) {
        part = next;
        partTicks = 0;
    }
}
