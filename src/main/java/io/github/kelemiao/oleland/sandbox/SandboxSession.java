package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.compat.OlelandHurtScreen;
import io.github.kelemiao.oleland.kernel.ConnectionScope;
import io.github.kelemiao.oleland.kernel.NativeConnectionDriver;
import io.github.kelemiao.oleland.kernel.NativeDisplayDriver;
import io.github.kelemiao.oleland.kernel.NativeWorkLane;
import io.github.kelemiao.oleland.kernel.NativePacketDriver;
import io.github.kelemiao.oleland.kernel.NativeOutboundDriver;
import io.github.kelemiao.oleland.kernel.NativeHostAdmission;
import io.github.kelemiao.oleland.kernel.NativeOutboundDriver.Permit;
import io.github.kelemiao.oleland.kernel.NativePacketDriver.Kind;
import io.github.kelemiao.oleland.kernel.NativePacketDriver.Origin;
import io.github.kelemiao.oleland.kernel.SessionPool;
import io.github.kelemiao.oleland.kernel.InboundAuthority;
import io.github.kelemiao.oleland.kernel.EntryHandoff;
import io.github.kelemiao.oleland.kernel.EntryOutbox;
import io.github.kelemiao.oleland.kernel.CommandRoute;
import io.github.kelemiao.oleland.kernel.TerrainHandoff;
import io.github.kelemiao.oleland.kernel.EntryHandoff.ChargePhase;
import io.github.kelemiao.oleland.kernel.IntegratedInputs;
import io.github.kelemiao.oleland.kernel.PistonHandoff;
import io.github.kelemiao.oleland.kernel.InputEvidence;
import io.github.kelemiao.oleland.kernel.execution.BackendRun;
import io.github.kelemiao.oleland.kernel.execution.ExecutionBackend;
import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.mixin.session.ChunkMapAccessor;
import io.github.kelemiao.oleland.mixin.session.TrackedEntityAccessor;
import io.github.kelemiao.oleland.mixin.session.EntityAccessor;
import io.github.kelemiao.oleland.mixin.session.LevelAccessor;
import io.github.kelemiao.oleland.mixin.session.LocalPlayerInputAccessor;
import io.github.kelemiao.oleland.mixin.session.MoveEntityPacketAccessor;
import io.github.kelemiao.oleland.mixin.session.OptionsAccessor;
import io.github.kelemiao.oleland.mixin.session.PistonMovingBlockEntityAccessor;
import io.github.kelemiao.oleland.mixin.session.LevelChunkAccessor;
import io.github.kelemiao.oleland.mixin.session.PlayerInfoUpdatePacketAccessor;
import io.github.kelemiao.oleland.mixin.session.RotateHeadPacketAccessor;
import io.github.kelemiao.oleland.mixin.session.ServerLevelAccessor;
import io.github.kelemiao.oleland.mixin.session.ServerboundInteractPacketAccessor;
import io.github.kelemiao.oleland.snapshot.LitematicaSource;
import io.github.kelemiao.oleland.snapshot.SnapshotChunkGenerator;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import io.github.kelemiao.oleland.OlelandConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignatureCache;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.chat.RemoteChatSession;
import net.minecraft.network.chat.SignedMessageBody;
import net.minecraft.network.chat.SignedMessageLink;
import net.minecraft.network.protocol.Packet;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.storage.TagValueInput;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchStartPacket;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundMoveMinecartPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderLerpSizePacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderSizePacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderWarningDelayPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderWarningDistancePacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.network.protocol.game.ClientboundSelectAdvancementsTabPacket;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChatAckPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.redstone.ExperimentalRedstoneUtils;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.SocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One open sandbox: the local server takes the real one's place at the client's end of the connection.
 *
 * <p>Nothing of the client is swapped. The world, the player, the game mode's object and the renderer's
 * work stay as they are; what changes is who the client talks to. A second listener is bound to the
 * world that is already there, every packet the client sends is handed to the sandbox's connection
 * instead of the real one, what the sandbox sends is shown to the player unless it speaks of the
 * sandbox's own session, and what the real server sends in the meantime is kept and handed over when
 * the player is back. Leaving undoes what the sandbox changed, sets the player up as the body again and
 * hands over what was kept.
 *
 * <p>Entering does not stop the game. A sandbox is made ready before it is asked for: while the
 * player is on a server, one waits in the background with its server up and the client logged into
 * it, its player standing in a small dimension of that world's own. Asked for, it takes over within
 * a tick or two. One that is asked for before it is ready is made first, while the player goes on
 * playing, and takes over when it is; both come together in {@link #beginTakeIn}.
 *
 * <p>Derived from Simulatica's {@code WorkshopSession} (MIT, Copyright (c) 2026 Ryan100C), which keeps
 * the connection to the real server alive behind a local one the same way; swapping the client's world,
 * player and game mode is what is left out here.
 */
public final class SandboxSession {
    /** Implemented onto the client's listener base class, to get at the connection a listener belongs to. */
    public interface ConnectionOwner {
        Connection oleland$connection();
    }

    /**
     * Read-only view of the actual native field, deliberately independent of synchronous
     * decoder getter views. Only Minecraft may install a physical protocol listener.
     */
    public interface Wire {
        PacketListener oleland$packetListener();
        io.netty.channel.Channel oleland$nativeChannel();
    }

    /**
     * How the player stands when the sandbox takes over. The real server keeps the body there, so this
     * is also where the player is put back on leaving.
     */
    public record Stance(int entityId, double x, double y, double z, float yRot, float xRot, float yHeadRot,
                         float yBodyRot, boolean onGround, boolean horizontalCollision) {
        static Stance of(LocalPlayer player) {
            return new Stance(player.getId(), player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(),
                    player.getYHeadRot(), player.yBodyRot, player.onGround(), player.horizontalCollision);
        }

        /** The stance as text; for the self-test. */
        @Override
        public String toString() {
            return "at " + x + " " + y + " " + z + ", looking " + yRot + "° / " + xRot + "°, on the ground=" + onGround;
        }
    }

    /**
     * The body's own motion on the real server while the sandbox is in charge: the jump, the fall or the
     * glide the player was in when the sandbox took them in, carried on a tick at a time until it comes to
     * rest. A body left hanging in mid-air is one the vanilla server takes for a flying player and kicks;
     * so the body goes on moving where the player left it, heard of only by the real server, through the
     * same word a standing body says, see {@link #letTheBodyGoOn}.
     */
    private static final class BodyMotion {
        double x;
        double y;
        double z;
        double vx;
        double vy;
        double vz;
        float yRot;
        float xRot;
        float yHeadRot;
        float yBodyRot;
        boolean gliding;
        boolean onGround;
        boolean horizontalCollision;

        /**
         * The motion the player leaves the body with, or {@code null} when there is none to carry on: the
         * body stands, or it is in one of the states vanilla lets hang (flying, in water, on a ladder).
         */
        static BodyMotion of(LocalPlayer player, Stance stance) {
            if (player.isSpectator() || player.getAbilities().flying || player.hasEffect(MobEffects.LEVITATION)
                    || player.isPassenger() || player.isSleeping() || player.isInWater() || player.isInLava()
                    || player.onClimbable()) {
                return null;
            }
            Vec3 delta = player.getDeltaMovement();
            if (player.onGround() && delta.horizontalDistanceSqr() < 4.0E-8) {
                return null;
            }
            BodyMotion motion = new BodyMotion();
            motion.x = stance.x();
            motion.y = stance.y();
            motion.z = stance.z();
            motion.vx = delta.x;
            motion.vy = delta.y;
            motion.vz = delta.z;
            motion.yRot = stance.yRot();
            motion.xRot = stance.xRot();
            motion.yHeadRot = stance.yHeadRot();
            motion.yBodyRot = stance.yBodyRot();
            motion.gliding = player.isFallFlying();
            motion.onGround = stance.onGround();
            motion.horizontalCollision = stance.horizontalCollision();
            return motion;
        }
    }

    /**
     * How much the real server was asked in full while the sandbox was open, and how much it has been
     * heard. Nothing of either when it does not tell. For the self-test and the log.
     *
     * @param askedOfEntities how many entities were asked of
     * @param askedOfBlocks how many block entities were asked of
     * @param toldOfEntities of how many entities the server has been heard, and the sandbox given what it said
     * @param toldOfBlocks the same of block entities
     * @param notRead answers that could not be read, or that were of something else than the sandbox's
     * @param unanswered questions the server did not answer, asked as often as it is asked; and all
     *                    that were on their way when it was taken to have stopped answering
     * @param waiting answers still waiting for the entity or the chunk they were said of
     */
    public record InFull(int askedOfEntities, int askedOfBlocks, int toldOfEntities, int toldOfBlocks, int notRead,
                         int unanswered, int waiting) {
    }

    /** How far above every id the real server has used the ids of the sandbox's entities start. */
    private static final int ID_MARGIN = 10_000;
    private static final SessionPool<SandboxSession, ClientPacketListener> POOL = new SessionPool<>();
    private static volatile WeakReference<Connection> returnedConnection = new WeakReference<>(null);
    private static volatile long returnGuardUntil;
    private final java.util.concurrent.atomic.AtomicInteger blockedReturnMoves=new java.util.concurrent.atomic.AtomicInteger();
    private static volatile int movesToTrace;
    /** Why the last sandbox made ready in the background was given up; see {@link #lastParkingFailure}. */
    private static volatile Throwable lastParkingFailure;
    /** How long the entities of the real world may be made for one frame before a frame is let be drawn. */
    private static final long MIRROR_MAKING_NANOS = 8_000_000L;
    /** How long without a frame before making the entities goes on in a tick instead, the window not being drawn. */
    private static final long MIRROR_MAKING_NO_FRAME_NANOS = 80_000_000L;
    /** How often, in ticks, the real server is told the body still stands where it was left, as a client there sends when still. */
    private static final int IDLE_SAY_TICKS = 20;
    /**
     * How long the client's login into a sandbox may take once begun. With ninety-three mods it takes a
     * quarter to half a second (runs 293 and 301); one that is not over long after that is not going to be.
     */
    private static final long LOGIN_TIMEOUT_NANOS = 10_000_000_000L;
    /**
     * How many chunks past what the server lets the client see the client keeps before it drops them:
     * {@code ClientChunkCache.calculateStorageRange} is the view distance plus this.
     */
    private static final int CHUNKS_KEPT_PAST_VIEW = 3;
    /** How far around the player, in chunks, the sandbox's server has at hand before the sandbox is in charge, see {@link #sayWhenSettled}. */
    private static final int SETTLED_RADIUS = 1;
    /** Why the last attempt to open a sandbox, or to leave one, failed. */
    private static volatile Throwable lastFailure;
    private static final ConnectionScope<Connection, PacketListener, SandboxSession> CONNECTIONS = new ConnectionScope<>();
    private static final InboundAuthority.Scope<InboundAuthority.Unwrap<PacketListener,Connection>> SOURCE_UNWRAP
            = new InboundAuthority.Scope<>();
    /** The largest id the real server has given an entity while the client listened. */
    private static volatile int highestRealId;
    /**
     * Whether the real server lets its day go on: it says so with every word of the time, and the client
     * goes by it as well ({@code ClientLevel.tickDayTime}). The sandbox's world is to have the same rule.
     */
    private static volatile boolean realDayTimeGoes = true;
    /**
     * The rain and the thunder of the world on the screen, watched every tick, and which way each was
     * going when it last moved: the client is told neither, see {@link #watchTheWeather}, and which
     * way they go is what a world keeps. Used on the client thread only.
     */
    private static ClientLevel weatherLevel;
    private static float screenRain;
    private static float screenThunder;
    private static boolean screenRainGoesUp;
    private static boolean screenThunderGoesUp;
    private static boolean screenRainMoved;
    private static boolean screenThunderMoved;

    /**
     * The game events of the sandbox that are of its own session and never of the world on the screen:
     * the world's loading, and the rules its player is told of as they log in.
     */
    private static final Set<ClientboundGameEventPacket.Type> SESSION_EVENTS = Set.of(
            ClientboundGameEventPacket.LEVEL_CHUNKS_LOAD_START,
            ClientboundGameEventPacket.LIMITED_CRAFTING,
            ClientboundGameEventPacket.IMMEDIATE_RESPAWN);
    /**
     * The weather as the sandbox's server has it. Of the world on the screen once the sandbox is in
     * charge, and not on the way in, see {@link #saysTheWorld}.
     */
    private static final Set<ClientboundGameEventPacket.Type> WEATHER_EVENTS = Set.of(
            ClientboundGameEventPacket.START_RAINING,
            ClientboundGameEventPacket.STOP_RAINING,
            ClientboundGameEventPacket.RAIN_LEVEL_CHANGE,
            ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE);

    /** The real server's play listener. */
    private final ClientPacketListener real;
    private final Connection realConnection;
    private final boolean localSave;
    private volatile IntegratedInputs integrated;

    IntegratedInputs integratedInputs() { return integrated; }

    private boolean forwardCommands() {
        return outbox.allowMapping(OlelandConfig.syncServerCommands());
    }
    /** The id the player has on the client, which the sandbox's player is given too, see {@code SpawnedPlayerMixin}. */
    private final int playerId;
    /** What the player carried and how they were when the client logged into the sandbox; what its player is started with. */
    private volatile PlayerLoadout loadout;
    private volatile BackendRun<SandboxServer> execution;
    private final NativeWorkLane<SandboxServer> nativeWork=new NativeWorkLane<>(SandboxServer::execute,SandboxServer::isSameThread);
    /** Shared by every game mutation previously submitted directly to server.execute. */
    boolean enqueueNative(SandboxServer host,Runnable action){return nativeWork.submit(host,action);}
    NativeWorkLane.Stats nativeWorkState(){return nativeWork.stats();}
    private volatile SandboxServer server;
    private final NativeConnectionDriver<Connection,ClientPacketListener,ClientLevel> link;
    private final NativeWorldHandle world;
    private volatile Map<net.minecraft.resources.Identifier, List<String>> inheritedAdvancements = Map.of();

    private SandboxAdvancements advancementCopy;

    public ClientAdvancements advancementView(ClientPacketListener listener) {
        return listener == real && inCharge() && link.play() != null && advancementCopy != null
                ? advancementCopy.materialize(link.play().getAdvancements()) : null;
    }
    private volatile WorldSnapshot snapshot;
    private volatile InputEvidence inputs;
    private ChunkPos entryCenter;
    /** The world as the screen had it at the key: what the sandbox's server is given as it takes the player in. */
    private volatile WorldState worldState;
    /** The world as the screen had it when the sandbox took over: what the screen is put back to on leaving. Used on the client thread only. */
    private WorldState screenState;
    /** The client's ticks since the key was pressed, and at which of them the sandbox took over. */
    private long ticks;
    private long ticksAtTakeOver;
    /** The tick at which the real server's kept word of the time came; {@code -1} while there is none. */
    private long timeKeptAtTick = -1;
    private volatile ClientLevel levelAtSnapshot;
    /** The entities of the real world as the screen had them at the key: what the sandbox's server is given as it takes the player in, and what the screen's own objects are put back to on leaving. */
    private volatile EntityMirrors mirrors;
    /** What the real server is asked in full of the entities and the block entities round, when it tells; {@code null} otherwise. */
    private volatile ToldInFull told;
    public final SignalRecorder signals = new SignalRecorder();
    /** The player rode one of them at the key and is left riding on the screen: so until the sandbox's server says its player rides it too. */
    private boolean awaitingMount;
    /** How many ticks to wait for that before the player is taken off on the screen. */
    private static final long MOUNT_WAIT_TICKS = 40;
    /** The world the client was in when this sandbox was begun, and that its listener is bound to: a sandbox made ready is good for that world only. */

    private volatile GameType sandboxMode;
    private Throwable loginFailure;
    private volatile boolean localProtocolFinished;

    private final EntryHandoff handoff = new EntryHandoff();
    private volatile EntryHandoff.Timing entryTiming;
    public EntryHandoff.Timing entryTiming() { return entryTiming; }
    /**
     * Set before the snapshot is retargeted and cleared on the sandbox server's thread only after
     * every takeover-window block, block-entity and entity update has been applied. Simulation
     * checks this flag rather than {@link #isHolding()}: the client clears {@code holding} while it is
     * still handing the final state to the server, and a tick in that gap would run the machine
     * once from an older state.
     */
    private volatile boolean takingInFrozen;
    // State packets describe an already completed change. Replaying onPlace here
    // primes a powered TNT block a second time, even with UPDATE_NEIGHBORS off.
    private static final int RESTORE_STATE = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
    private volatile long takingInFreezeDeadlineNanos;
    // Captured alongside the entities, before showing any queued sandbox packet.
    private long takeoverGameTime;
    private final IntSet orderedCharges = new IntOpenHashSet();
    private final IntSet chargesAtHandoff = new IntOpenHashSet();
    private volatile MachineRegions machines = new MachineRegions(Set.of());
    private long takeoverDayTime;
    private final EntryOutbox<Packet<?>> outbox;
    /**
     * Set once the sandbox's server has moved its player out of the small waiting dimension and into the
     * snapshot's (the respawn packet of the way in, see {@link #fromSandbox}). Until then what it sends
     * of chunks is of the waiting dimension, which the screen is not in. Used on the client thread only.
     */
    private boolean crossedIntoTheSnapshot;
    // Temporary loading only. The actual player must still track all nine chunks.
    private static final net.minecraft.server.level.TicketType LANDING = new net.minecraft.server.level.TicketType(
            80, net.minecraft.server.level.TicketType.FLAG_LOADING);
    private ChunkPos landing;
    // Client thread only until the handoff. Block updates survive gaps in TNT entity tracking.
    private final Map<BlockPos, Long> recentChargeBlocks = new HashMap<>();
    private final Map<BlockPos, BlockState> chargeFrame = new HashMap<>();
    private MachineRegions previousCycle;
    private final Map<BlockPos, BlockState> sampledObservers = new HashMap<>();
    private final Set<Integer> sampledCharges = new HashSet<>();
    private BlockPos sampledSource;
    private long sampleStarted;
    private static final int CYCLE_SAMPLE_TICKS = 32;
    /**
     * How many client ticks a piston stroke takes to be told whole once the real server has begun: the
     * first packet has the places the moved blocks leave, the block that moves is on the wire in no
     * packet at all (the server sends a piston's block event to players within 64 blocks only), and the
     * packet that puts it where it goes comes two ticks later.
     */
    private static final long STROKE_ON_THE_WIRE_TICKS = 4L;
    /**
     * Until which client tick a piston stroke may still be completing on the wire. A change made in
     * between would find the place a block left empty and the block itself nowhere, and the sandbox
     * would go on without it (a TNT duper's redstone block was lost that way). Used on the client thread.
     */
    private long strokeOnTheWireUntilTick;
    /** When the last block packet of the real server was folded on the way in. Used on the client thread only. */
    private long lastBlockPacketNanos;
    /**
     * One piston stroke the real server has begun, as far as its first packets tell it: what blocks
     * leave which places, each for the place next to it. The packets that land the blocks come two ticks after these;
     * a change made in between leaves the stroke to be finished from this, see
     * {@link #finishTheStrokesOnTheWire}. Written on the client's thread as packets are folded; read
     * on the sandbox server's thread by the last takeover step, which the client's thread hands to it.
     */
    private record Stroke(BlockPos piston, Direction facing, boolean extending, long began, boolean singlePath,
                          List<Map.Entry<BlockPos, BlockState>> moves) {
    }
    /** The last stroke each piston began since the way in started, by the piston's position. */
    private final Map<Long, Stroke> strokesOnTheWire = new ConcurrentHashMap<>();
    /** Inputs changed while placement side effects were suppressed. Server thread only. */
    private final Set<BlockPos> pistonsToCheck = new HashSet<>();
    /**
     * The id of the ping that is the word, see {@link #sayWhenSettled}. A ping with an id like this is
     * nobody's but Oleland's: vanilla sends a ping in the configuration only, and then ids of its own.
     */
    private static final int SETTLED = 0x4F4C4E44;
    private static final int NATIVE_REFRESHED = 0x4F4C4E45;
    /**
     * The real server moved or turned the player, or opened a container for them, while the way in was
     * made: the entry is given up, see {@link #fromReal}.
     */
    private volatile boolean wayInDisturbed;
    private final NativeDisplayDriver<ClientPacketListener, ClientLevel, LocalPlayer,
            net.minecraft.client.multiplayer.MultiPlayerGameMode> display;
    private volatile boolean returning;
    /** 沙盒里的玩家死了（见 show 对其死亡包的处理）：离开沙盒，之后沙盒说的都不再转给客户端。 */
    private volatile boolean itsPlayerDied;
    /**
     * The command tree of the sandbox's server, as it last said it. The player's commands are parsed by
     * the real listener, whose tree is the real server's; while the sandbox is in charge its tree is put
     * in the real listener's place, for the sandbox's world is the player's own and every command in it
     * works. Used on the client thread only.
     */
    private ClientboundCommandsPacket commandsFromTheSandbox;
    /** The real server's command tree, to be put back when the sandbox is left. Used on the client thread only. */
    private CommandDispatcher<ClientSuggestionProvider> realCommands;
    private CommandDispatcher<ClientSuggestionProvider> installedSandboxCommands;
    /** Source callback authority is exact and scoped to one thread; no shared traffic count. */
    private final NativeOutboundDriver<Connection,ClientPacketListener> outbound;
    /** The end of the short window after a mapped real command during which its feedback is shown. */
    private volatile long commandFeedbackUntilNanos;
    /** A teleport of the real server that moved the body out of the snapshot, waiting for its terrain before the sandbox player follows. Used on the client thread only. */
    private RealTeleport pendingRealTeleport;
    private final TerrainHandoff terrainHandoff=new TerrainHandoff(REAL_TERRAIN_RADIUS_CHUNKS,
            REAL_TERRAIN_WINDOW_NANOS,TELEPORT_TERRAIN_WAIT_NANOS,TELEPORT_TOLD_WAIT_NANOS);
    private final Map<Long, WorldSnapshot.Chunk> terrainPatches = new ConcurrentHashMap<>();
    /**
     * Snapshot chunks whose copied blocks still need their points of interest registered. Filled
     * as chunks load, also while simulation is frozen, then drained in bounded batches after
     * takeover so loading beds, job sites and portals cannot delay the player getting into the sandbox.
     */
    private final Set<Long> pendingPointsOfInterest = ConcurrentHashMap.newKeySet();
    /**
     * How many of them a tick may look at at most, and for how long. A chunk without a single block
     * that is a point of interest costs a palette lookup; one with some walks its sections. The
     * budget keeps a village from holding a server tick; the number keeps a plain landscape from
     * taking the whole budget every tick.
     */
    private static final int POINTS_OF_INTEREST_CHUNKS_A_TICK = 32;
    private static final long POINTS_OF_INTEREST_BUDGET_NANOS = 1_000_000L;
    /**
     * Positions the sandbox's own world changed (player, command, redstone, block entities). Once the
     * sandbox has changed a position, the real server's continuing state at that position must not
     * overwrite it; otherwise a machine still running on the real server would resurrect every block
     * the player broke or every component the sandbox's own redstone turned off.
     */
    private final Set<Long> sandboxChangedPositions = ConcurrentHashMap.newKeySet();
    private int ownedRealUpdatesIgnored;
    /**
     * Real-server block and block-entity states received between the key and takeover. The sandbox
     * world stays paused while holding, then these states are materialized in every loaded chunk
     * before its first simulated tick, and in chunks that load later when they arrive.
     */
    private final Map<Long, BlockState> caughtUpBlocksOnTheWayIn = new ConcurrentHashMap<>();
    private final Map<Long, HeldBlockEntity> caughtUpBlockEntitiesOnTheWayIn = new ConcurrentHashMap<>();
    /**
     * Greater than zero while a block update of the real server is being copied into the sandbox.
     * Such a copy is not a change the sandbox made and must not mark the position as sandbox-owned.
     */
    private static final ThreadLocal<Integer> REPLAYING_REAL_BLOCK = ThreadLocal.withInitial(() -> 0);
    private final SandboxChunkTickets chunkTickets = new SandboxChunkTickets();
    private final TeleportMobs teleportMobs = new TeleportMobs();
    private volatile double lastServerTeleportErrorSqr = Double.NaN;
    private int patchedTerrainChunks;
    private volatile long lastPatchedTerrainChunkKey = Long.MIN_VALUE;
    private int mappedRealTeleports;
    private int mappedRealCommands;
    private int filteredAdminCommands;

    private record HeldBlockEntity(BlockPos pos, BlockEntityType<?> type, CompoundTag tag) {
        HeldBlockEntity {
            pos = pos.immutable();
            tag = tag.copy();
        }
    }

    /** Where a command of the real server sent the body, and when it was heard. */
    private record RealTeleport(double x, double y, double z, float yRot, float xRot, long serial) {
    }

    /** How long after a mapped command feedback of the real server is still shown. */
    private static final long COMMAND_FEEDBACK_NANOS = 5_000_000_000L;
    /** How long after a real-server teleport new terrain chunks are taken into the snapshot, and how far around its target. */
    private static final long REAL_TERRAIN_WINDOW_NANOS = 15_000_000_000L;
    private static final int REAL_TERRAIN_RADIUS_CHUNKS = 32;
    /**
     * How long a real teleport waits for the terrain round its target, and then for that terrain's
     * block entities to be told in full before the sandbox follows; after that it follows and the
     * chunks round the target wait for their answers without simulating, as every chunk does.
     */
    private static final long TELEPORT_TERRAIN_WAIT_NANOS = 15_000_000_000L;
    private static final long TELEPORT_TOLD_WAIT_NANOS = 5_000_000_000L;
    /** A takeover refresh task that does not finish cannot be allowed to leave the world frozen forever. */
    private static final long TAKE_IN_FREEZE_WATCHDOG_NANOS = 10_000_000_000L;
    private volatile DisconnectionDetails localFailure;
    /** Set on its server's thread as that server crashes, see {@code SandboxServer.onServerCrash}: told to the player in its own words then, and not as a connection that closed. */
    private volatile boolean serverCrashed;
    private volatile DisconnectionDetails remoteFailure;
    private volatile Screen remoteDisconnectScreen;
    // A respawn starts a new world stream. Never coalesce its packets with old-world
    // updates or let the sandbox acknowledge a destination it cannot display.
    private final Deque<Early> nextWorld = new ArrayDeque<>();

    boolean replacingWorld() {
        return !nextWorld.isEmpty();
    }
    /** The real server's request to have the client move to another server: followed once the player is back. */
    private volatile Early keptTransfer;
    /** How long the steps of the entry took on the client's thread; for the log. */
    private volatile long launchNanos;
    /** How long the client's thread was busy taking over the server that the loading thread started, see {@link #advance}. */
    private volatile long takingNanos;
    private volatile long snapshotNanos;
    private volatile long loginNanos;
    /** What the sandbox said before it was in charge, shown in its turn once it is. */
    private final List<Early> early = new ArrayList<>();
    /** Whether the entities of the real world are still being made for the sandbox, a little each frame; see {@link #makeTheMirrors}. Used on the client thread only. */
    private boolean makingMirrors;
    private long makingMirrorsStartedNanos;
    private long lastMirrorMakingNanos;
    private long mirrorMakingNanos;
    /** Late arrivals are made in bounded batches while the sandbox stays frozen, never all in one frame. Client thread only. */
    private boolean makingLateMirrors;
    /** Whether the last takeover step is waiting for those bounded batches to finish before simulation resumes. */
    private boolean waitingForLateMirrorsBeforeTakeIn;
    private long lastLateMirrorMakingNanos;
    private long lateMirrorMakingNanos;
    /** How long the sandbox's server took to put the mirrors in its level, and in how many batches; for the log. */
    private final java.util.concurrent.atomic.AtomicLong puttingMirrorsNanos = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicInteger puttingMirrorBatches = new java.util.concurrent.atomic.AtomicInteger();
    /** What the sandbox's server says to the mods on its own connection that was kept for once it is in charge; see {@link #payWhatTheModsWaitFor}. */
    private final Deque<Early> afterTakeOver = new ArrayDeque<>();
    private final io.github.kelemiao.oleland.kernel.InitialPlayback<Early> initialPlayback =
            new io.github.kelemiao.oleland.kernel.InitialPlayback<>();
    private static final int BULK_PACKET_THRESHOLD=1024;
    private static final long INITIAL_PLAYBACK_BUDGET=4_000_000L;
    private static final long INITIAL_PLAYBACK_TIMEOUT=5_000_000_000L;
    private volatile boolean initialPlaying;
    /** Routing is local, but no user interaction is published until the owning
     * server thread confirms that its first world/entity refresh is complete. */
    private volatile boolean awaitingInitialRefresh;
    private volatile Throwable initialRefreshFailure;
    // Local wire-order fence: server refresh done is not the same as the client consuming
    // every native initial tracker packet. Only the exact local native fence completes this.
    private volatile boolean nativeRefreshReady, refreshFenceSent;
    private boolean refreshFenceReceived;
    private volatile IntSet trackedAtRefreshFence;
    private final IntOpenHashSet provisionalInitialUntracks = new IntOpenHashSet();
    private boolean replayingInitial;
    private long initialPlaybackStart, lastInitialPlayback;
    private int initialKeptModPackets;

    /** The word sent on the body's behalf that it still stands where the real server last had it; see {@link #sayTheBodyStillStands}. */
    private volatile ServerboundMovePlayerPacket.PosRot standingWord;
    private int ticksSinceTheBodySpoke;
    private volatile int idleMovesSentToTheRealServer;
    /** How many whole chunks and light updates the sandbox's server sent while it was in charge; for the self-test. */
    private int chunksFromSandbox;
    private int chunksDroppedFromSandbox;
    /** How many chunks of the sandbox's waiting dimension were left out on the way in; for the log. */
    private int waitingChunksLeftOut;
    private int chunkCentersFromSandbox;
    private int chunkBatchesFromSandbox;
    private int lightsShown;
    private DeferredPackets deferred;
    private WorldUndo undo;
    private PlayerState playerState;
    private volatile Stance body;
    // LocalPlayer is shared. Its sendPosition delta encoder must resume the real
    // connection's last report, even if the sandbox moved thousands of blocks.
    private record MoveBaseline(double x, double y, double z, float yaw, float pitch,
                                boolean ground, boolean collision, int reminder) {
        static MoveBaseline capture(LocalPlayerInputAccessor input) {
            return new MoveBaseline(input.oleland$getXLast(), input.oleland$getYLast(), input.oleland$getZLast(),
                    input.oleland$getYRotLast(), input.oleland$getXRotLast(), input.oleland$getLastOnGround(),
                    input.oleland$getLastHorizontalCollision(), input.oleland$getPositionReminder());
        }

        void restore(LocalPlayerInputAccessor input) {
            input.oleland$setXLast(x);
            input.oleland$setYLast(y);
            input.oleland$setZLast(z);
            input.oleland$setYRotLast(yaw);
            input.oleland$setXRotLast(pitch);
            input.oleland$setLastOnGround(ground);
            input.oleland$setLastHorizontalCollision(collision);
            input.oleland$setPositionReminder(reminder);
            input.oleland$lastInput(Input.EMPTY);
            input.oleland$wasSprinting(false);
        }
    }
    private MoveBaseline realMoveBaseline;
    private double restingVelocityY;
    /** The body's motion on the real server while the sandbox is in charge; {@code null} once it is at rest, see {@link #letTheBodyGoOn}. */
    private volatile BodyMotion bodyMotion;
    /** When the player was last told the body in the real world was hurt, knocked back or killed. */
    private volatile long toldOfHurtNanos;
    private static final long TELL_OF_HURT_AGAIN_AFTER_NANOS = 10_000_000_000L;
    /** Entities that were there when the sandbox took over, and are not the player. */
    private volatile IntSet entitiesBefore;
    private volatile int foreignTouches;
    private volatile long openedNanos;
    private volatile long serverUpNanos;
    private volatile long loggingInNanos;
    /** When the client was logged into the sandbox: from then it can be taken into. */
    private volatile long readyNanos;
    /** When this sandbox was begun: at the key, or before it, see {@link #parked()}. */
    private volatile long madeNanos;
    private volatile long activeNanos;
    /** When the sandbox's server was told to take the player in. */
    private volatile long tookInNanos;
    private static volatile long lastExitNanos;

    /** One packet of the sandbox from before it was in charge, and what shows it. */
    private static final class Early extends NativePacketDriver.Flight<Connection,ClientPacketListener,Packet<?>> {
        Early(Origin origin,ClientPacketListener listener,Packet<?> packet,Runnable nativeCall) {
            super(origin,listener.getConnection(),listener,packet,nativeCall);
        }
    }
    private int completedSecondaryFlights;
    public int completedSecondaryFlights(){return completedSecondaryFlights;}
    /** The native world load has its own valid OS-backed registry pack lease. */
    public boolean ownsNativeRegistryPack(){return world.holdsPack();}
    private void playbackSecondary(Early captured) {
        var wire=link.wire();
        if (!captured.deliver(Origin.SECONDARY,wire,wire==null?null:installedNativePlay(wire),
                wire!=null && wire.isConnected() && !returning && !localProtocolFinished && displayTarget(Minecraft.getInstance())==NativeDisplayDriver.Target.ORIGINAL,
                this::show)) {
            failSecondaryPlayback("Queued local packet lost its original protocol or display");
        } else completedSecondaryFlights++;
    }
    private boolean playbackSource(Early captured) {
        var client=Minecraft.getInstance();
        return captured.deliver(Origin.SOURCE,realConnection,installedNativePlay(realConnection),
                realConnection.isConnected() && client.getConnection()==real,
                (packet,call)->{ noteId(packet);call.run(); });
    }
    private void failSecondaryPlayback(String reason) {
        if(loginFailure==null)loginFailure=new IllegalStateException(reason);
        if(POOL.active()==this) SandboxManager.requestReturn();
    }
    private void holdLocal(ClientPacketListener listener,Packet<?> packet,Runnable call) {
        if(early.size()>=65536) { failSecondaryPlayback("Parked local packet queue reached the entry limit"); return; }
        early.add(new Early(Origin.SECONDARY,listener,packet,call));
    }

    private SandboxSession(ClientPacketListener real, int playerId, ClientLevel level) {
        this.real = real;
        this.realConnection = real.getConnection();
        this.outbound=new NativeOutboundDriver<>(realConnection,real);
        this.localSave = realConnection.isMemoryConnection() || Minecraft.getInstance().hasSingleplayerServer();
        this.outbox = new EntryOutbox<>(localSave);
        this.playerId = playerId;
        this.world = NativeWorldHandle.capture(Minecraft.getInstance(), real, level);
        this.link = new NativeConnectionDriver<>(realConnection,real,level);
        var client=Minecraft.getInstance();
        this.display = new NativeDisplayDriver<>(real,level,client.player,client.gameMode);
        // Do not re-resolve a global profile or another display on the server thread.
        // Native permission may check this captured session's exact identity without
        // mutating the client; a replaced controller/player is never the old lease.
        world.bindActiveDisplay(()->!returning&&POOL.active()==this&&display.visible()
                &&displayTarget(client)==NativeDisplayDriver.Target.ORIGINAL);
    }

    public static SandboxSession current() {
        return POOL.active();
    }

    public static boolean isActive() {
        return POOL.active() != null;
    }

    /** The last error that kept a sandbox from opening, or the player from leaving one. */
    public static Throwable lastFailure() {
        return lastFailure;
    }

    public static void fail(Throwable failure) {
        lastFailure = failure;
    }

    static void clearFailure() {
        lastFailure = null;
    }

    // ---------------------------------------------------------------- entering

    /**
     * Starts opening the sandbox around the player. The one made ready in the background is taken if
     * it belongs to this world: the player is taken into it then and there, and it is in charge a tick or
     * two later, see {@link #beginTakeIn}. If it is still being made ready, it is waited for and none is
     * started beside it. Otherwise a sandbox is made first, while the player
     * goes on playing, and takes over when it is ready. On failure the real world is as it was,
     * {@link #isActive()} becomes {@code false} in the same or the next tick, and {@link #lastFailure()}
     * says why.
     */
    static void open(NativeDimensionPlan.Grant dimensionRequest) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            throw new IllegalStateException("The sandbox must be opened on the client thread");
        }
        if (POOL.active() != null) {
            throw new IllegalStateException("A sandbox is already open");
        }
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.getConnection() == null) {
            throw new IllegalStateException("The sandbox needs a connection to a remote server");
        }

        NativeDimensionPlan.checkRequest(mc,dimensionRequest);
        SandboxSession ready = POOL.promoteWarm(candidate -> !candidate.returning && candidate.stillWanted(mc));
        if (ready != null) {
            ready.openedNanos = System.nanoTime();
            if (ready.isReady()) {
                OlelandClient.LOGGER.info("Sandbox: asked for at {}; the one made ready {} ms ago is taken", player.blockPosition(),
                        (ready.openedNanos - ready.madeNanos) / 1_000_000L);
                // Taken in here and now, wherever in the tick this is asked from: a tick later would be a
                // tick longer on the way in.
                ready.advance();
                return;
            }
            // Still being made ready, as it is for a moment after a sandbox was left. It is waited for
            // rather than another started beside it: this one's server has the first claim on the machine,
            // and it is not far from ready. It takes the player in when it is, see advance.
            OlelandClient.LOGGER.info("Sandbox: asked for at {}; the one being made ready is taken as it is, and waited for",
                    player.blockPosition());
            ready.advance();
            return;
        }
        // A parked world for another listener/level must release its lease before the new host queues.
        giveUpTheReadyOne();
        SandboxSession session = new SandboxSession(mc.getConnection(), player.getId(), mc.level);
        POOL.open(session);
        session.openedNanos = session.madeNanos = System.nanoTime();
        session.beginLoading();
        OlelandClient.LOGGER.info("Sandbox: asked for at {}; none was made ready, so its world is loading in the background",
                player.blockPosition());
    }

    /** Begins making this sandbox: its world is loaded in the background, and {@link #advance()} sees to the rest. */
    private void beginLoading() {
        madeNanos = System.nanoTime();
        execution = SandboxServer.startLoading(world);
    }

    /** Hard invariant of ServerLane, including when an old server takes too long to stop. */
    public static boolean oneServerAtATime() { return true; }

    /** Kept for existing callers that request exclusive server ownership. */
    public static void oneServerAtATime(String why) {}

    /**
     * Drives the making of this sandbox, and the entry once it is asked for. Call once per client
     * tick, see {@link #tick()}.
     */
    private void advance() {
        if (loginFailure != null) throw new IllegalStateException("Sandbox login failed", loginFailure);
        if (display.visible()) {
            // In charge; the change of who is in charge was made once, see takeOverNow. The connection to
            // the sandbox is looked at, though: nobody ticks it, so nobody else would say that it closed.
            // Closed on its own, its server having crashed or come to an end, going back to the real world
            // is all that is left to do; left as it was, the player stayed in a sandbox whose server was gone
            // (run 328: in charge still two seconds after the crash, nothing answering).
            Connection local = link.wire();
            if (local != null && !local.isConnected() && !local.isConnecting()) {
                DisconnectionDetails details = local.getDisconnectionDetails();
                OlelandClient.LOGGER.warn("The sandbox's connection closed while it was in charge{}; the player goes back to the real world",
                        details == null ? "" : ": " + details.reason().getString());
                // What the server said of it, "Server closed" as a rule, is not what happened: it crashed.
                noteLocalFailure(serverCrashed ? new DisconnectionDetails(Component.translatable("oleland.message.sandbox_server_crashed"))
                        : details != null ? details : new DisconnectionDetails(Component.literal("closed")));
                SandboxManager.requestReturn();
            }
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (server == null) {
            var loading = execution;
            if (loading == null || !loading.isDone()) return;
            long takingStarted = System.nanoTime();
            SandboxServer started = loading.host();
            nativeWork.bind(started);
            server = started;
            serverUpNanos = System.nanoTime();
            launchNanos = loading.launchNanos();
            takingNanos = serverUpNanos - takingStarted;
            OlelandClient.LOGGER.info("Sandbox: its server is starting {} ms after the sandbox was begun; starting it took {} ms in the background",
                    millisSince(madeNanos), launchNanos / 1_000_000L);
            // If initialisation has already finished, start login in this client tick.
        }
        SandboxServer started = server;
        if (!started.readyForLogin()) {
            if (started.isShutdown()) {
                throw new DidNotStart();
            }
            return;
        }
        if (!isReady()) {
            Connection local = link.wire();
            if (local != null && !local.isConnected() && !local.isConnecting()) {
                // Nothing ticks the listener of a connection that is not the client's, so nobody else would say that
                // it closed: its server may have crashed, its registration with its server failed (run 275), or the
                // two fell out over something one said that the other could not read, a tag's name the client has
                // not got (run 283). It would be waited out here until the entry ran out of time, a minute long.
                DisconnectionDetails details = local.getDisconnectionDetails();
                String why = details == null ? "" : ": " + details.reason().getString();
                throw new IllegalStateException(handoff.holding()
                        ? "The sandbox's connection was closed as the player was being taken in" + why
                        : POOL.active() == this ? "The sandbox's connection was closed as the client was logging into it" + why
                        : "The connection to the sandbox closed while it was being made ready" + why);
            }
            if (local != null && System.nanoTime() - loggingInNanos > LOGIN_TIMEOUT_NANOS) {
                // Its connection is open and its login does not come to an end. Waited out, it would be the one
                // asked for next, and waited for again until the entry ran out of time, a minute long.
                throw new IllegalStateException(handoff.holding()
                        ? "The sandbox's server did not let the client in within " + LOGIN_TIMEOUT_NANOS / 1_000_000_000L + " s, as the player was being taken in"
                        : POOL.active() == this ? "The sandbox's server did not let the client in within " + LOGIN_TIMEOUT_NANOS / 1_000_000_000L + " s"
                        : "The sandbox's server did not let the client in within " + LOGIN_TIMEOUT_NANOS / 1_000_000_000L + " s while it was being made ready");
            }
            if (link.wire() == null) {
                if (!stillWanted(mc)) {
                    throw new IllegalStateException("The client left the real server while the sandbox was prepared");
                }
                login(mc);
            }
            // Logging in: the sandbox's server has its part to say first, and the play listener comes
            // with it, see rememberListener.
            return;
        }
        if (POOL.active() != this) {
            // Made ready; it waits for the key.
            return;
        }
        if (handoff.holding()) {
            if (wayInDisturbed) {
                throw new IllegalStateException(
                        "The real server moved the player, or opened a container for them, as the sandbox was to take them in");
            }
            if (handoff.readyToCheck(System.nanoTime())) {
                var local = integrated;
                if (local == null || local.ready()) takeOverWhenNoStrokeIsOnTheWire(mc);
            }
            // The sandbox's server says the word at the end of its own tick, see serverTicked.
            return;
        }
        beginTakeIn(mc);
    }

    /** Logs into the sandbox the way singleplayer logs into its server: over a memory channel. */
    private void login(Minecraft mc) {
        long loginStarted = System.nanoTime();
        SandboxServer started = server;
        link.openAt(started.getConnection()::startMemoryChannel, Connection::connectToLocalServer,
                CONNECTIONS::markLocal, (connection, endpoint) -> {
                    connection.initiateServerboundPlayConnection(endpoint.toString(), 0,
                            new ClientHandshakePacketListenerImpl(connection, mc, null, null, true, null,
                                    message -> {}, new LevelLoadTracker(), null));
                }, connection -> {
                    if(!world.admission.hello(connection,stillWanted(mc)))
                        throw new IllegalStateException("Native source or local login profile changed before HELLO");
                    var profile=world.admission.profile();
                    connection.send(new ServerboundHelloPacket(profile.name(),profile.id()));
                },
                connection -> connection.disconnect(Component.literal("Sandbox login failed")));
        loggingInNanos = System.nanoTime();
        enqueueNative(started,() -> {
            if (server == started && !link.ready() && !returning) started.beginEntryTicks();
        });
        loginNanos = loggingInNanos - loginStarted;
        OlelandClient.LOGGER.info("Sandbox: logging in {} ms after the sandbox was begun", millisSince(madeNanos));
    }

    // Bound the local server's scheduling interval while exchanging login packets or
    // loading the frozen landing area. Never change the advertised tick rate or run
    // a live sandbox at this cadence. A stalled connection returns to normal pacing.
    public static boolean preparingEntry(SandboxServer server) {
        SandboxSession session = ofServer(server);
        if (session == null || session.returning || session.display.visible()) return false;
        if (!session.link.ready() && session.link.wire() != null) {
            return System.nanoTime() - session.loggingInNanos < 600_000_000L;
        }
        return session.takingInFrozen && session.handoff.accelerate(System.nanoTime());
    }

    /**
     * The sandbox is ready and asked for: the player is taken in. The body is left where it stands on
     * the real server, the snapshot is taken, and from this moment what the client sends is kept until
     * the sandbox is in charge. The sandbox's server brings that about by moving its player from where
     * it waited into the snapshot, at the body's feet, see {@link #takeThePlayerIn}, and says the word
     * once they are settled there, see {@link #sayWhenSettled}: that packet is the one the sandbox is
     * in charge from, see {@link #fromSandbox}.
     */
    private void beginTakeIn(Minecraft mc) {
        long captureStart = System.nanoTime();
        LocalPlayer player = mc.player;
        if (!stillWanted(mc)) {
            throw new IllegalStateException("The client left the real server while the sandbox was prepared");
        }
        if (player.isDeadOrDying()) {
            // The body died while the sandbox was made. There is nobody to take in.
            throw new IllegalStateException("The player died before the sandbox could take them in");
        }
        display.capture(mc.getConnection(),mc.level,player,mc.gameMode);
        takingInFrozen = true;
        levelAtSnapshot = mc.level;

        // The body stays where it is on the real server, so nothing that is in progress may continue.
        // This is the real server's last word of the body, and goes before anything is kept.
        leaveTheBody(mc, player);
        realMoveBaseline = MoveBaseline.capture((LocalPlayerInputAccessor) player);
        body = Stance.of(player);
        // In mid-air the body goes on with the fall, the jump or the glide it was in, see {@link #letTheBodyGoOn}.
        bodyMotion = BodyMotion.of(player, body);
        // Vanilla keeps a small downward velocity while standing. Zeroing it
        // makes the next collision step report one spurious airborne tick.
        double vy = player.getDeltaMovement().y;
        if (body.onGround() && vy < 0 && vy >= -0.1 && !player.isPassenger()
                && !player.getAbilities().flying && !player.isInWater() && !player.isInLava()) {
            restingVelocityY = vy;
        }
        long beforeProgress = System.nanoTime();
        inheritedAdvancements = SandboxAdvancements.completed(real.getAdvancements());
        long beforeLoadout = System.nanoTime();
        loadout = PlayerLoadout.of(player);
        // Which way the rain goes: as it last moved on the screen. If it never did in this world, it is
        // all the way up or down, and the client's word of whether it rains says which. Of thunder there
        // is no such word: all the way up is going up, and anything else down.
        worldState = WorldState.of(mc.level, player, realDayTimeGoes,
                screenRainMoved ? screenRainGoesUp : mc.level.getLevelData().isRaining(),
                screenThunderMoved ? screenThunderGoesUp : ((LevelAccessor) mc.level).oleland$thunderLevel() >= 1.0F);
        long beforeWorld = System.nanoTime();
        long captureTick = mc.level.getGameTime();
        if (OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA) {
            // The content of the sandbox is the schematic placement Litematica shows, not the world
            // around the player: nothing of the real world's entities goes in with it.
            snapshot = LitematicaSource.capture(mc.level);
            inputs = new InputEvidence(snapshot.dimension().identifier().toString(), captureTick,
                    InputEvidence.Terrain.PROJECTION, snapshot.missingChunkCount());
            snapshotNanos = System.nanoTime() - beforeWorld;
            server.generator().retarget(snapshot);
            mirrors = null;
            told = null;
        } else {
            snapshot = WorldSnapshot.capture(mc.level, player.chunkPosition(), loadedRadius(mc));
            // Even in singleplayer this path copies the client cache, not the integrated server's queues.
            inputs = new InputEvidence(snapshot.dimension().identifier().toString(), captureTick,
                    InputEvidence.Terrain.CLIENT, snapshot.missingChunkCount());
            snapshotNanos = System.nanoTime() - beforeWorld;
            server.generator().retarget(snapshot);
            // Taken down before anything is kept, so that it is what the screen shows until the sandbox is in charge.
            mirrors = EntityMirrors.capture(mc.level, player);
            if (localSave) {
                MinecraftServer owner = mc.getSingleplayerServer();
                if (owner == null || owner == server || !realConnection.isMemoryConnection())
                    throw new IllegalStateException("Lost the original integrated server before capture");
                integrated = new IntegratedInputs(owner, mc.level.dimension(), player.getUUID());
            }
            told = ToldInFull.ask(mirrors, mc.level, player, loadedRadius(mc), this);
        }
        SandboxServer started = server;
        tookInNanos = System.nanoTime();
        // From this moment what the client sends is neither the real server's nor the sandbox's yet.
        handoff.begin(openedNanos, tookInNanos);
        makingMirrorsStartedNanos = tookInNanos;
        lastMirrorMakingNanos = tookInNanos;
        makingLateMirrors = false;
        waitingForLateMirrorsBeforeTakeIn = false;
        ChunkPos target = player.chunkPosition();
        enqueueNative(started,() -> {
            if (returning || !handoff.loading() || server != started || !takingInFrozen) return;
            // The parked world is peaceful. Vanilla checks despawning before tickNonPassenger,
            // even while that tick is held. Set the captured difficulty before any mirror batch.
            worldState.applyDifficultyTo(started);
            landing = target;
            started.sandboxLevel().getChunkSource().addTicketWithRadius(LANDING, target, SETTLED_RADIUS + 2);
            started.beginEntryTicks();
        });
        strokeOnTheWireUntilTick = 0L;
        strokesOnTheWire.clear();
        mirrorMakingNanos = 0L;
        // Made here and not on the sandbox server's thread: the constructor of an entity may need what only a
        // client's thread has. mcedia's media player makes an OpenGL texture of its own in it, and made on the
        // server's thread it ended the whole game (run 1243). Made a little at a time, so that a frame is not
        // held back for a world full of entities; the rest goes on while the frames are drawn.
        makeTheMirrors(started, started.sandboxLevel(), MIRROR_MAKING_NANOS);
        OlelandClient.LOGGER.info("Sandbox: entry steps: wait {} ms, body {} ms, progress {} ms, loadout {} ms, world {} ms, entities and requests {} ms",
                millisBetween(openedNanos, captureStart), millisBetween(captureStart, beforeProgress),
                millisBetween(beforeProgress, beforeLoadout), millisBetween(beforeLoadout, beforeWorld),
                snapshotNanos / 1_000_000L, millisBetween(beforeWorld + snapshotNanos, tookInNanos));
        OlelandClient.LOGGER.info("Sandbox: the player is being taken in {} ms after the key; the body is left {}; "
                        + "the snapshot {} ms with {} chunks, and {} entities of the real world are to be in the sandbox{}",
                millisSince(openedNanos), body, snapshotNanos / 1_000_000L, snapshot.chunkCount(),
                mirrors == null ? 0 : mirrors.size(),
                told == null ? "" : ", each asked of in full");
    }

    /**
     * On the client's thread: makes the mirrors of the real world's entities for the sandbox, as many as
     * fit in the time given, and hands each batch to the sandbox's server to put in its level at once.
     * Once they all are, the player is handed to its server to be taken in.
     */
    private void makeTheMirrors(SandboxServer started, ServerLevel level, long budgetNanos) {
        EntityMirrors entities = mirrors;
        if (entities == null) {
            finishMakingTheMirrors(started);
            return;
        }
        List<Entity> fresh = new ArrayList<>();
        long began = System.nanoTime();
        boolean all = entities.makeSome(level, budgetNanos, fresh::add);
        long now = System.nanoTime();
        lastMirrorMakingNanos = now;
        mirrorMakingNanos += now - began;
        if (!fresh.isEmpty()) {
            enqueueNative(started,() -> {
                long beganPutting = System.nanoTime();
                entities.putOnTheWayIn(fresh, started.sandboxLevel());
                puttingMirrorsNanos.addAndGet(System.nanoTime() - beganPutting);
                puttingMirrorBatches.incrementAndGet();
            });
        }
        if (all) {
            finishMakingTheMirrors(started);
        } else {
            makingMirrors = true;
        }
    }

    /** On the client's thread, once the entities of the real world are all made for the sandbox: its server takes its player in next. */
    private void finishMakingTheMirrors(SandboxServer started) {
        makingMirrors = false;
        EntityMirrors entities = mirrors;
        OlelandClient.LOGGER.info("Sandbox: the {} entities are made {} ms after the key, spread over {} ms ({} ms of work); the sandbox's server takes the player in next",
                entities == null ? 0 : entities.size(), millisSince(tookInNanos),
                millisSince(makingMirrorsStartedNanos), mirrorMakingNanos / 1_000_000L);
        enqueueNative(started,() -> takeThePlayerIn(started));
    }

    /** Makes a little more of the mirrors of the real world's entities; call on the client's thread, once per frame while the player is on the way in. */
    private void makeTheMirrors() {
        SandboxServer started = server;
        if (!makingMirrors || started == null || started.isShutdown()) {
            makingMirrors = false;
            return;
        }
        makeTheMirrors(started, started.sandboxLevel(), MIRROR_MAKING_NANOS);
    }

    /**
     * On the client's thread: makes as many of the entities the real server added between the key
     * and takeover as fit in the time given, then hands that batch to the sandbox server. Once all
     * are made, links their owners, leashes and vehicles on the server thread.
     */
    private void makeTheLateMirrors(SandboxServer started, ServerLevel level, long budgetNanos) {
        EntityMirrors entities = mirrors;
        if (entities == null) {
            makingLateMirrors = false;
            return;
        }
        List<Entity> fresh = new ArrayList<>();
        long began = System.nanoTime();
        boolean all = entities.makeSomeLate(level, budgetNanos, fresh::add);
        long now = System.nanoTime();
        lastLateMirrorMakingNanos = now;
        lateMirrorMakingNanos += now - began;
        if (!fresh.isEmpty()) {
            enqueueNative(started,() -> {
                if (returning || server != started) {
                    return;
                }
                entities.putOnTheWayIn(fresh, started.sandboxLevel(),true);
            });
        }
        if (all) {
            makingLateMirrors = false;
            enqueueNative(started,() -> {
                if (returning || server != started) {
                    return;
                }
                entities.linkTheLateOnes(theSandboxPlayer(started));
            });
            if (waitingForLateMirrorsBeforeTakeIn) {
                waitingForLateMirrorsBeforeTakeIn = false;
                finishTakeIn(started, true);
            }
            OlelandClient.LOGGER.info("Sandbox: {} late entities are made in batches ({} ms of work); they are linked on its server",
                    entities.lateMade(), lateMirrorMakingNanos / 1_000_000L);
        }
    }

    /** Makes a bounded batch of late entities; called from frames and, if frames stop, from ticks. */
    private void makeTheLateMirrors() {
        SandboxServer started = server;
        if (!makingLateMirrors || started == null || started.isShutdown() || returning || !inCharge()) {
            makingLateMirrors = false;
            return;
        }
        makeTheLateMirrors(started, started.sandboxLevel(), MIRROR_MAKING_NANOS);
    }

    // The remote client keeps receiving terrain while the local server starts.
    private void captureLateChunks(Minecraft mc, ChunkPos center) {
        entryCenter = center;
        if (snapshot == null || OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA) return;
        int radius = Math.max(loadedRadius(mc), mc.options.renderDistance().get() + CHUNKS_KEPT_PAST_VIEW);
        int before = snapshot.chunkCount();
        for (int x = center.x - radius; x <= center.x + radius; x++) {
            for (int z = center.z - radius; z <= center.z + radius; z++) {
                if (snapshot.hasChunk(x, z)) continue;
                WorldSnapshot.Chunk added = snapshot.addFromClient(mc.level, x, z);
                if (added == null) continue;
                if (told != null) told.coverNewTerrain(added, x, z);
                terrainPatches.put(ChunkPos.asLong(x, z), added);
            }
        }
        OlelandClient.LOGGER.info("Sandbox: terrain at takeover {} -> {} chunks", before, snapshot.chunkCount());
    }

    /**
     * How far around the player, in chunks, the snapshot reaches: as far as the real server let the client
     * see, and {@link #CHUNKS_KEPT_PAST_VIEW} more. The client keeps chunks that far past what it is shown
     * before it drops them, so that is what it may have; and it keeps them on the screen through the
     * sandbox, so every one of them has to be in the sandbox too. A chunk on the screen and not in the
     * snapshot would be ground to the eye and void underfoot (run 184: grass at five chunks, air there).
     * What the client has not received is left out and stays void on both sides.
     */
    static int loadedRadius(Minecraft mc) {
        return Math.max(2, ((OptionsAccessor) mc.options).oleland$serverRenderDistance()) + CHUNKS_KEPT_PAST_VIEW;
    }

    /** What the real server hears last of the body: nothing that was in progress goes on where it cannot be finished. */
    private void leaveTheBody(Minecraft mc, LocalPlayer player) {
        if (player.containerMenu != player.inventoryMenu) {
            player.closeContainer();
        }
        mc.gameMode.stopDestroyBlock();
        if (player.isUsingItem()) {
            mc.gameMode.releaseUsingItem(player);
        }
        player.setSprinting(false);
        real.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
        real.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        LocalPlayerInputAccessor input = (LocalPlayerInputAccessor) player;
        input.oleland$lastInput(Input.EMPTY);
        input.oleland$wasSprinting(false);
        // Vanilla already reported the body. Do not inject a ground-only move here.
    }

    /**
     * On the sandbox server's thread: its player, who waited in the world's small waiting dimension, is
     * moved into the snapshot, where the body stands, looking the way the body does. A teleport from
     * one dimension to another is done at once: the server does not wait for the chunks around the
     * place, and it sends the packet that says where the player is now before anything else. Chunks
     * the player then wants before the server has them are loaded then and there, as on any server.
     */
    private void takeThePlayerIn(SandboxServer started) {
        ServerPlayer player = hostPlayer(started);
        PlayerLoadout taken = loadout;
        Stance stance = body;
        if (player == null || taken == null || stance == null) {
            OlelandClient.LOGGER.warn("Sandbox: missing host, loadout or stance during takeover");
            return;
        }
        long tookInAt = System.nanoTime();
        SandboxAdvancements.inherit(started, player, inheritedAdvancements);
        inheritedAdvancements = Map.of();
        taken.applyTo(player);
        long appliedLoadout = System.nanoTime();
        WorldState world = worldState;
        if (world != null) {
            // Before the teleport: that is when the server says what its world is like, as it does to
            // anyone who changes dimension, see PlayerList.sendLevelInfo.
            world.applyTo(started, started.sandboxLevel());
        }
        long appliedWorld = System.nanoTime();
        EntityMirrors entities = mirrors;
        if (entities != null && entities.size() > 0) {
            // They were put in the level a batch at a time as they were made; here what one is to another is
            // set, before the teleport so that they are the level's by the time there is anyone there to be
            // told of them. Without them the sandbox is a world without its mobs, which is what it was.
            try {
                entities.linkThemAll(player);
            } catch (RuntimeException | Error failure) {
                OlelandClient.LOGGER.error("Sandbox: its server could not be given the entities of the real world", failure);
            }
        }
        long linked = System.nanoTime();
        // How far the real server let the player see and be simulated. While the player waited there was
        // no need for more than a little of the waiting dimension.
        started.takeIn();
        player.teleportTo(started.sandboxLevel(), stance.x(), stance.y(), stance.z(), Set.of(), stance.yRot(), stance.xRot(), false);
        player.setYHeadRot(stance.yHeadRot());
        player.setYBodyRot(stance.yBodyRot());
        player.setOnGround(stance.onGround());
        // From here the server takes the client's word for where the player is, as after any teleport.
        player.connection.resetPosition();
        if (entities != null) {
            entities.mount(player);
        }
        long placed = System.nanoTime();
        OlelandClient.LOGGER.info("Sandbox: on its server the player was taken in {} ms after the key: loadout {} ms, world {} ms, linking {} ms, teleport {} ms; the entities took {} ms in {} batch(es)",
                millisSince(tookInNanos), millisBetween(tookInAt, appliedLoadout), millisBetween(appliedLoadout, appliedWorld),
                millisBetween(appliedWorld, linked), millisBetween(linked, placed), puttingMirrorsNanos.get() / 1_000_000L, puttingMirrorBatches.get());
    }

    // Carpet players keep their own vanilla tickets. Only the local login follows the remote body.
    private static ServerPlayer theSandboxPlayer(SandboxServer started) {
        SandboxSession session = ofServer(started);
        ServerPlayer player = session==null?null:session.hostPlayer(started);
        if (player == null) throw new IllegalStateException("Sandbox host is not connected");
        return player;
    }

    /**
     * On the client's thread, queues the takeover state for the sandbox server's thread: the world as
     * the screen was shown it on the way in, see {@link #flushTakeInWorldState}, and the mirrors as
     * {@link EntityMirrors#catchUp} took them from the screen as it took over. They are not taken from
     * the screen again here, though this runs after that: the change has shown the sandbox what it said
     * on the way in, which is the key-time state of its own mirrors, and what was read back from the
     * screen was that, several ticks behind where the real server had got to (run: a fuse of 1183 at
     * the key, 1177 on the screen as it took over, and 1183 in the sandbox). While late entities are
     * still being made, the existing mirrors and world state are refreshed immediately and simulation
     * stays frozen. Once every late entity exists, the same step runs again and only then releases
     * simulation.
     */
    private void finishTakeIn(SandboxServer started, boolean releaseSimulation) {
        EntityMirrors entities = mirrors;
        takingInFreezeDeadlineNanos = System.nanoTime() + TAKE_IN_FREEZE_WATCHDOG_NANOS;
        enqueueNative(started,() -> {
            if (returning || server != started || initialRefreshFailure != null) {
                return;
            }
            boolean completed=false;
            try {
                ServerLevel level = started.sandboxLevel();
                // As every catch-up is: a write of this flush must not pass for an edit of the sandbox's
                // own and cancel what is still queued for the same place, see sandboxBlockAboutToChange.
                replayingReal(() -> {
                    patchTerrainOnServer(started);
                    flushTakeInWorldState(started);
                    if (releaseSimulation) {
                        finishTheStrokesOnTheWire(started, level);
                    }
                });
                if (releaseSimulation) {
                    forgetTheBlockEventsQueuedOnTheWayIn(level);
                }
                if (entities != null) {
                    entities.refreshAll(level);
                }
                if (releaseSimulation) {
                    ServerLevelData data = (ServerLevelData) level.getLevelData();
                    data.setGameTime(takeoverGameTime);
                    data.setDayTime(takeoverDayTime);
                    var local = integrated;
                    if (local != null && !returning) local.restore(level);
                    started.generator().wakeOnServerTick(level, 2048, 4_000_000L);
                }
                completed=releaseSimulation;
            } catch (RuntimeException | Error failure) {
                initialRefreshFailure=failure;
                OlelandClient.LOGGER.error("Sandbox: initial native refresh failed; refusing input publication",failure);
            } finally {
                if (completed) {
                    // The server must send an ordered native marker after the native end-of-tick
                    // tracker processing; a shared boolean alone races the client's packet queue.
                    nativeRefreshReady = true;
                }
            }
        });
    }

    /**
     * A moving piston's block entity keeps its own progress on the screen. The server does not send
     * new data for each half-step, so copying the key-time or creation-time value would make the
     * sandbox finish the stroke a tick late. Take the screen's current progress at takeover.
     */
    private void refreshMovingPistons(ClientLevel level) {
        if (OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA) {
            return;
        }
        WorldSnapshot taken = snapshot;
        if (taken == null || level == null) {
            return;
        }
        String pistonId = String.valueOf(BlockEntityType.getKey(BlockEntityType.PISTON));
        Set<BlockPos> positions = new HashSet<>(taken.blockEntityPositions(pistonId));
        // A piston that started during the takeover window may have arrived only as a block update,
        // without a block-entity data packet. Its screen block entity still knows the progress.
        for (int chunkX = taken.minChunkX(); chunkX <= taken.maxChunkX(); chunkX++) {
            for (int chunkZ = taken.minChunkZ(); chunkZ <= taken.maxChunkZ(); chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                    if (blockEntity instanceof PistonMovingBlockEntity piston && !piston.isRemoved()) {
                        positions.add(piston.getBlockPos().immutable());
                    }
                }
            }
        }
        for (HeldBlockEntity held : caughtUpBlockEntitiesOnTheWayIn.values()) {
            if (held.type() == BlockEntityType.PISTON) {
                positions.add(held.pos());
            }
        }
        Set<Long> footprint = new HashSet<>();
        positions.forEach(pos -> MachineRegions.include(footprint, pos));
        strokesOnTheWire.values().forEach(stroke -> MachineRegions.include(footprint, stroke.piston()));
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof PrimedTnt && !entity.isRemoved()) {
                MachineRegions.include(footprint, entity.blockPosition());
            }
        }
        chargeFrame.keySet().forEach(pos -> MachineRegions.include(footprint, pos));
        // A running circuit may have no pistons or entities at all. Include both
        // sides of chunk boundaries before Servux chooses its dependency order.
        RecentBlockChanges.forEachRecent(level, takeoverGameTime, pos -> {
            BlockState state = taken.getBlockState(pos);
            if (machinePart(state) || state.is(Blocks.DISPENSER) || state.is(Blocks.DROPPER)) {
                MachineRegions.include(footprint, pos);
            }
        });
        machines = new MachineRegions(footprint);
        if (previousCycle != null && chargeFrame.get(sampledSource) != null
                && chargeFrame.get(sampledSource).is(Blocks.TNT)) {
            sampledObservers.entrySet().removeIf(e -> level.getBlockState(e.getKey()) != e.getValue());
            int count = machines.rememberCycle(previousCycle, sampledObservers);
            OlelandClient.LOGGER.info("Sandbox: sampled {} observer timings at {} over {} client ticks",
                    count, sampledSource, ticks - sampleStarted);
        }
        previousCycle = null;
        sampledObservers.clear();
        sampledCharges.clear();
        // A nearby piston is simulated by the client from a block event. A state
        // packet alone need not describe either the moving payload or its origin.
        // Copy both from this frame before writing any progress tags.
        Map<BlockPos, BlockState> motion = new HashMap<>();
        // Always queue the confirmed row, even if the snapshot already agrees.
        // The preloaded server chunk and its pending writes may still be older.
        chargeFrame.forEach((pos, state) -> {
            strokesOnTheWire.remove(pos.asLong());
            motion.put(pos, state);
            caughtUpBlocksOnTheWayIn.put(pos.asLong(), state);
            caughtUpBlockEntitiesOnTheWayIn.remove(pos.asLong());
        });
        for (BlockPos pos : positions) {
            if (level.getBlockEntity(pos) instanceof PistonMovingBlockEntity piston) {
                if (piston.isSourcePiston()) {
                    BlockPos base = piston.isExtending() ? pos.relative(piston.getDirection().getOpposite()) : pos;
                    strokesOnTheWire.remove(base.asLong());
                    motion.put(base, level.getBlockState(base));
                } else {
                    BlockPos from = pos.relative(piston.getPushDirection().getOpposite());
                    motion.put(from, level.getBlockState(from));
                }
            }
            motion.put(pos, level.getBlockState(pos));
        }
        List<BlockPos> changed = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        motion.forEach((pos, state) -> {
            if (taken.getBlockState(pos) != state) {
                changed.add(pos);
                states.add(state);
                caughtUpBlocksOnTheWayIn.put(pos.asLong(), state);
                caughtUpBlockEntitiesOnTheWayIn.remove(pos.asLong());
            }
        });
        taken.setBlockStates(changed, states);
        for (BlockPos pos : positions) {
            BlockEntity screen = level.getBlockEntity(pos);
            if (!(screen instanceof PistonMovingBlockEntity piston)) {
                continue;
            }
            try {
                machines.trackMotion(pos, piston.getMovedState());
                CompoundTag tag = piston.saveWithFullMetadata(level.registryAccess());
                tag.putFloat("progress", ((PistonMovingBlockEntityAccessor) piston).oleland$progress());
                BlockEntityDataCompat.normalize(tag, level.registryAccess());
                taken.putBlockEntity(pos.getX() >> 4, pos.getZ() >> 4, pos, tag);
                caughtUpBlockEntitiesOnTheWayIn.put(pos.asLong(),
                        new HeldBlockEntity(pos, BlockEntityType.PISTON, tag));
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: could not refresh the moving piston at {} for takeover", pos, failure);
            }
        }
    }

    /**
     * On the sandbox server's thread, at the end of each of its ticks while the way in lasts: says the
     * word once its player is settled, a ping of the id {@link #SETTLED}. A player who has just been
     * teleported is not known to the server as one who tracks the chunks around them for a tick or two,
     * and the server says nothing of a chunk that is not tracked yet; what the player did in the sandbox
     * in that time would be done and not told back, and their client would put back what they had broken.
     * So the client does not take the sandbox to be in charge until the word comes, see fromSandbox.
     *
     * <p>The word is a packet of Oleland's own and not a statement of where the player is, which the
     * server makes of its own accord: one as it moves its player into the snapshot, and another as the
     * player mounts what they ride ({@code ServerPlayer.startRiding} says where the vehicle seats them).
     * Taken for the word, that one had the sandbox in charge two ticks early, before the server had the
     * chunks around a player who rode: a block set by a command in the first tick was never told (run 279).
     */
    private void sayWhenSettled() {
        SandboxServer started = server;
        if (started == null || returning || !handoff.tryLanding()) return;
        ServerLevel snapshot = started.sandboxLevel();
        try {
            for (ServerPlayer player : started.getPlayerList().getPlayers()) {
                // Only a player who is in the snapshot counts. Until the server has moved them there they
                // wait in another dimension, settled all right, and would be taken for settled: the sandbox
                // would be in charge while its player is still on their way.
                if (ownsHost(started,player) && player.level() == snapshot && settled(player)) {
                    if (!handoff.announce()) return;
                    var local = integrated;
                    if (local != null) local.requestFrame(player.chunkPosition());
                    if (landing != null) {
                        snapshot.getChunkSource().removeTicketWithRadius(LANDING, landing, SETTLED_RADIUS + 2);
                        landing = null;
                    }
                    player.connection.send(new ClientboundPingPacket(SETTLED));
                    started.settle();
                    OlelandClient.LOGGER.info("Sandbox: its server settled its player after {} tick(s), {} ms after the key",
                            handoff.attempts(), millisSince(tookInNanos));
                }
            }
        } catch (RuntimeException | Error failure) {
            // Thrown on from here, it would be the end of the sandbox's server. The way in is given up
            // instead, on the client thread, see advance.
            handoff.failed(failure);
            OlelandClient.LOGGER.error("Sandbox: its server could not say whether its player is settled", failure);
        }
    }

    /**
     * Whether the server has the player among those who track the chunks for {@link #SETTLED_RADIUS}
     * around them, and those chunks tick: from then what is done in them is told back at once.
     */
    private static boolean settled(ServerPlayer player) {
        ServerLevel level = player.level();
        ChunkMap map = level.getChunkSource().chunkMap;
        int chunkX = player.getBlockX() >> 4;
        int chunkZ = player.getBlockZ() >> 4;
        for (int dx = -SETTLED_RADIUS; dx <= SETTLED_RADIUS; dx++) {
            for (int dz = -SETTLED_RADIUS; dz <= SETTLED_RADIUS; dz++) {
                // The chunk the server would tell players of, which is one that ticks.
                if (map.getChunkToSend(ChunkPos.asLong(chunkX + dx, chunkZ + dz)) == null || !map.isChunkTracked(player, chunkX + dx, chunkZ + dz)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Whether the sandbox's server has its player in the snapshot with the chunks around them at hand, as
     * it has when it says the word, see {@link #sayWhenSettled}. On that server's thread; for the self-test.
     */
    public static boolean isSettled(SandboxServer started) {
        ServerPlayer player = theSandboxPlayer(started);
        return player.level() == started.sandboxLevel() && settled(player);
    }

    /** The sandbox's server has its player where the body is, and said so: from this packet on the sandbox is in charge. */
    private void takeOverNow(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (mc.level != levelAtSnapshot || !stillWanted(mc)) {
            throw new IllegalStateException("The world changed while the sandbox was prepared");
        }
        if (player.isDeadOrDying()) {
            throw new IllegalStateException("The player died as the sandbox was to take them in");
        }
        long phase = System.nanoTime();

        Entity cameraAtTakeOver = mc.getCameraEntity();
        EntityMirrors knownEntities = mirrors;
        boolean cameraFromRealServer = cameraAtTakeOver == player
                || cameraAtTakeOver != null && !(cameraAtTakeOver instanceof LocalPlayer)
                && (cameraAtTakeOver instanceof Player
                ? mc.getConnection().getPlayerInfo(cameraAtTakeOver.getUUID()) != null
                : knownEntities != null && knownEntities.has(cameraAtTakeOver.getId()));
        playerState = PlayerState.capture(mc, cameraFromRealServer);
        screenState = WorldState.of(mc.level, player, realDayTimeGoes, screenRainGoesUp, screenThunderGoesUp);
        takeoverGameTime = mc.level.getGameTime();
        takeoverDayTime = mc.level.getDayTime();
        if (chargePhase(mc.level) == ChargePhase.SETTLED) {
            rememberChargeTrains(mc.level);
        }
        captureLateChunks(mc, player.chunkPosition());
        refreshMovingPistons(mc.level);
        ticksAtTakeOver = ticks;
        undo = new WorldUndo(mc.level, real);
        deferred = new DeferredPackets();
        entitiesBefore = new IntOpenHashSet(knownEntities == null ? 16 : knownEntities.size() + 1);
        int highest = Math.max(highestRealId, player.getId());
        for (Entity entity : mc.level.entitiesForRendering()) {
            entitiesBefore.add(entity.getId());
            highest = Math.max(highest, entity.getId());
        }
        entitiesBefore.remove(player.getId());
        // One counter for client and sandbox server alike, since they share the game's classes: from here
        // their entities cannot be mistaken for the real server's.
        int floor = highest + ID_MARGIN;
        EntityAccessor.oleland$entityCounter().updateAndGet(value -> Math.max(value, floor));
        long stepState = System.nanoTime();
        EntityMirrors entities = mirrors;
        SandboxServer started = server;
        if (entities != null) {
            // The real server went on until this moment, and the screen shows what it did. An entity it did
            // away with is not the sandbox's either, one it made meanwhile is, and every survivor is
            // refreshed to the screen's current fuse, block state, position and synced data. This is
            // the one moment that state is read: from here the screen shows what the sandbox says.
            EntityMirrors.CatchUp caught = entities.catchUp(mc.level, player);
            teleportMobs.rememberInitial(entities);
            enqueueNative(started,()->{
                try{entities.discardGone(started.sandboxLevel(),caught);}
                catch(RuntimeException|Error failure){
                    initialRefreshFailure=failure;
                    OlelandClient.LOGGER.error("Sandbox: refused ambiguous native mirror retirement",failure);
                }
            });
            if (entities.hasLateOnes()) {
                // Like the first mirrors, these are made on the client's thread in bounded batches.
                // A server that kept spawning while the entry was prepared must not turn the
                // takeover frame into a pause over every late arrival.
                makingLateMirrors = true;
                lastLateMirrorMakingNanos = System.nanoTime();
                makeTheLateMirrors(started, started.sandboxLevel(), MIRROR_MAKING_NANOS);
            }
        }
        // The real server may have made more entities while the way in was prepared, and the first
        // Servux handshake may have arrived after the key. Ask for what is now here too.
        ToldInFull asking = told;
        if (asking == null && mirrors != null) {
            asking = ToldInFull.startNow(mirrors, mc.level, player, loadedRadius(mc), this);
            told = asking;
        }
        if (asking != null) {
            asking.prioritizeMachines(machines);
            asking.includeNewEntities(player);
        }

        long stepCatch = System.nanoTime();
        advancementCopy = new SandboxAdvancements(real.getAdvancements());
        long stepAdvancements = System.nanoTime();
        List<Early> waiting = List.copyOf(early);
        early.clear();
        // Crowds can deliver thousands of tracking packets at once. Publish packet
        // routing now but leave simulation frozen and hold interactions until this
        // ordered playback is actually complete. Ordinary entries retain the old
        // single-tick path and its machine phase boundary.
        if (waiting.size()>=BULK_PACKET_THRESHOLD && entities!=null && entities.size()>=1000) {
            var worldPackets=new ArrayList<Early>(waiting.size());
            var modPackets=new ArrayList<Early>();
            for(Early packet:waiting){
                if(packet.packet() instanceof ClientboundCustomPayloadPacket)modPackets.add(packet);
                else worldPackets.add(packet);
            }
            if(!worldPackets.isEmpty()){
                afterTakeOver.addAll(modPackets);
                initialPlayback.begin(worldPackets);
                initialPlaying=true;
                initialPlaybackStart=lastInitialPlayback=System.nanoTime();
                takingInFreezeDeadlineNanos=initialPlaybackStart+TAKE_IN_FREEZE_WATCHDOG_NANOS;
            }
            initialKeptModPackets=afterTakeOver.size();
        }
        long stepPlaybackPlan=System.nanoTime();
        awaitingInitialRefresh=true;
        display.publish(mc.getConnection(),mc.level,player,mc.gameMode);
        if (player.isFallFlying()) {
            // The wings are the body's, left behind in the real world. The sandbox's own player never took
            // off and will never tell the screen otherwise, so the client is made to stop gliding now;
            // the captured state puts the glide back on the body when the screen returns to it.
            player.stopFallFlying();
        }
        SandboxEdges.refresh(mc, snapshot, true);
        long stepEdges = System.nanoTime();
        ticksSinceTheBodySpoke = 0;
        if (commandsFromTheSandbox != null) {
            // In charge, the commands of the world on the screen are the sandbox's; its own listener read
            // them as they came, see fromSandbox.
            showTheCommandsOfTheSandbox();
        }
        long stepCommands = System.nanoTime();
        Entity riding = player.getVehicle();
        if (riding != null && (mirrors == null || !mirrors.has(riding.getId()))) {
            // What the player rode could not be taken into the sandbox: the sandbox has nothing to ride in.
            // The real server keeps the body where it sits.
            player.stopRiding();
        } else if (riding != null) {
            // Still in it on the screen, as the body is on the real server. The sandbox's player is put in
            // it too, and the server says so, see saysThePlayerRides. If it never does, the player is taken
            // off, see seeWhetherTheSandboxHasThemRiding.
            awaitingMount = true;
        }
        // What the client sent since the key was kept. It was meant for the world on the screen, and
        // the sandbox is the server of that world from now on.
        // Packet ownership changes once. The outbox is resolved only when the
        // server confirms the initial state refresh; a command must not race it.
        handoff.release();
        mc.gameMode.setLocalMode(sandboxMode);
        long stepHold = System.nanoTime();
        // Fabric API's events for mods are told that the sandbox's connection has come to the game.
        FabricNetworking.joined(link.play());
        long stepJoined = System.nanoTime();
        // What the sandbox had said on the way in, in its turn. What mods have to say on its own connection
        // was shown to them as it came while the sandbox waited; one that came in the last moment is shown
        // right after the change, a little each tick, see payWhatTheModsWaitFor.
        if(initialPlaying){
            OlelandClient.LOGGER.info("Sandbox: routed at {} ms; {} initial packets will be played in bounded frames before releasing simulation",
                    millisSince(openedNanos),initialPlayback.size());
            OlelandClient.LOGGER.info("Sandbox: bulk switch steps: state {} ms, catch-up {} ms, advancements {} ms, plan {} ms, edges {} ms, commands {} ms, input {} ms, mods {} ms",
                    millisBetween(phase,stepState),millisBetween(stepState,stepCatch),millisBetween(stepCatch,stepAdvancements),
                    millisBetween(stepAdvancements,stepPlaybackPlan),millisBetween(stepPlaybackPlan,stepEdges),
                    millisBetween(stepEdges,stepCommands),millisBetween(stepCommands,stepHold),millisBetween(stepHold,stepJoined));
            return;
        }
        Map<String, long[]> earlyCost = new java.util.HashMap<>();
        int waitingForMods = 0;
        for (Early packet : waiting) {
            if (packet.packet() instanceof ClientboundCustomPayloadPacket) {
                afterTakeOver.add(packet);
                waitingForMods++;
                continue;
            }
            long one = System.nanoTime();
            playbackSecondary(packet);
            long[] cost = earlyCost.computeIfAbsent(packet.packet().getClass().getSimpleName(), name -> new long[2]);
            cost[0]++;
            cost[1] += System.nanoTime() - one;
        }
        long stepEarly = System.nanoTime();
        StringBuilder worst = new StringBuilder();
        earlyCost.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]))
                .limit(6)
                .forEach(e -> worst.append(' ').append(e.getKey()).append('=')
                        .append(e.getValue()[0]).append('/').append(e.getValue()[1] / 1_000_000L).append("ms"));
        OlelandClient.LOGGER.info("Sandbox: early packet cost:{}; {} custom payload(s) for the mods are shown after the change",
                worst, waitingForMods);
        finishInitialState(player,started);
        long routed=System.nanoTime();
        OlelandClient.LOGGER.info("Sandbox: routed {} ms after the key, switch {} ms; {} kept sandbox packets; awaiting native refresh",
                millisSince(openedNanos),millisBetween(phase,routed),waiting.size());
        OlelandClient.LOGGER.info("Sandbox: change steps: state {} ms, catch-up {} ms, advancements {} ms, edges {} ms, commands {} ms, hold {} ms, mods {} ms, kept {} ms, end {} ms",
                millisBetween(phase,stepState),millisBetween(stepState,stepCatch),millisBetween(stepCatch,stepAdvancements),
                millisBetween(stepAdvancements,stepEdges),millisBetween(stepEdges,stepCommands),millisBetween(stepCommands,stepHold),
                millisBetween(stepHold,stepJoined),millisBetween(stepJoined,stepEarly),millisBetween(stepEarly,routed));
    }

    private void finishInitialState(LocalPlayer player,SandboxServer started){
        link.wire().send(new ServerboundPlayerLoadedPacket());
        catchUpInventory(player);
        alignTheWorld();
        if(makingLateMirrors){
            waitingForLateMirrorsBeforeTakeIn=true;
            finishTakeIn(started,false);
        }else finishTakeIn(started,true);
    }

    /**
     * End of the actual native owner tick, before gameplay resumes. The same connection's
     * ordered ping follows the initial native tracker packets. The proof is observed from
     * that host's real tracker, not estimated from proximity or from the client display.
     */
    private void sendInitialRefreshFence(SandboxServer started) {
        if (!nativeRefreshReady || refreshFenceSent || returning || !inCharge()
                || !takingInFrozen || !awaitingInitialRefresh) return;
        try {
            var host = theSandboxPlayer(started);
            var level = started.sandboxLevel();
            IntSet initial = entitiesBefore;
            if (server != started || host.level() != level || initial == null)
                throw new IllegalStateException("Native initial tracker owner changed");
            var map = ((ChunkMapAccessor) level.getChunkSource().chunkMap).oleland$trackedEntities();
            var tracked = new IntOpenHashSet(initial.size());
            EntityMirrors nativeMirrors = mirrors;
            for (int id : initial) {
                Object current = map.get(id);
                if (current == null) continue;
                if (!(current instanceof TrackedEntityAccessor access))
                    throw new IllegalStateException("Native tracker accessor unavailable");
                Entity entity = access.oleland$entity();
                if (nativeMirrors != null && entity == nativeMirrors.made(id)
                        && entity == level.getEntity(id) && !entity.isRemoved()
                        && access.oleland$seenBy().contains(host.connection)) tracked.add(id);
            }
            trackedAtRefreshFence = tracked; // owner constructed; never mutated after publication
            refreshFenceSent = true;
            host.connection.send(new ClientboundPingPacket(NATIVE_REFRESHED));
            // All subsequent native gameplay packets are on the other side of the marker.
            // The client still rejects held input until it consumes the marker itself.
            takingInFrozen = false;
        } catch (RuntimeException | Error failure) {
            initialRefreshFailure = failure;
            OlelandClient.LOGGER.error("Sandbox: could not prove native tracker refresh fence", failure);
        }
    }

    /** The fence is consumed only on the exact admitted local play connection. */
    private void receiveInitialRefreshFence() {
        if (!display.visible() || !awaitingInitialRefresh || !refreshFenceSent || refreshFenceReceived
                || trackedAtRefreshFence == null || link.wire() == null) return;
        link.wire().send(new ServerboundPongPacket(NATIVE_REFRESHED));
        refreshFenceReceived = true;
        IntSet tracked = trackedAtRefreshFence;
        int[] nativeAbsent = provisionalInitialUntracks.intStream().filter(id -> !tracked.contains(id)).toArray();
        int retained = provisionalInitialUntracks.size() - nativeAbsent.length;
        provisionalInitialUntracks.clear();
        // The original source display was borrowed during frozen initialization. Only its
        // actual still-tracked native mirrors retain identity; genuine absent/untracked
        // native entities are removed. After the fence new native remove packets always pass.
        if (nativeAbsent.length > 0) link.play().handleRemoveEntities(new ClientboundRemoveEntitiesPacket(nativeAbsent));
        OlelandClient.LOGGER.info("Sandbox: ordered native tracker fence; {} initially tracked, {} transient untracks retained, {} genuine untracks forwarded",
                tracked.size(), retained, nativeAbsent.length);
    }

    /** The client publishes held input only after the native server task has
     * restored entities, queues and time. Cancellation after routing discards it. */
    private void completeInitialRefresh(){
        if(!awaitingInitialRefresh||!inCharge())return;
        if(initialRefreshFailure!=null)throw new IllegalStateException("Native takeover refresh failed",initialRefreshFailure);
        if(initialPlaying||takingInFrozen||!refreshFenceReceived)return;
        if(!world.admission.commit(link.wire(),world.admission.admittedServer(),
                world.nativeHostPeer(),sourceAdmissionCurrent()&&world.activeDisplayCurrent()))
            throw new IllegalStateException("Native refresh lost exact source or admitted local host before commit");
        takingInFreezeDeadlineNanos=0L;
        awaitingInitialRefresh=false;
        int input=resolveInput(true);
        activeNanos=System.nanoTime();
        entryTiming=handoff.timing(activeNanos);
        OlelandClient.LOGGER.info("Sandbox: native refresh confirmed; {} held input(s) released; {}",input,entryTiming);
    }

    /** Client thread, once per presented frame (or a tick if frames stop). */
    private void drainInitialPlayback(){
        if(!initialPlaying||returning)return;
        try{
            if(System.nanoTime()-initialPlaybackStart>INITIAL_PLAYBACK_TIMEOUT)
                throw new IllegalStateException("Initial tracking playback timed out");
            boolean drained=initialPlayback.drain(512,INITIAL_PLAYBACK_BUDGET,packet->{
                replayingInitial=true;
                try{playbackSecondary(packet);}
                finally{replayingInitial=false;}
            });
            if(drained){
                var mc=Minecraft.getInstance();
                var started=server;
                if(mc.player==null||mc.level!=levelAtSnapshot||started==null||returning)
                    throw new IllegalStateException("World changed during initial playback");
                initialPlaying=false;
                finishInitialState(mc.player,started);
                OlelandClient.LOGGER.info("Sandbox: {} initial tracking packets (peak {}) played across {} ms, {} mod payloads; awaiting native refresh",
                        initialPlayback.played(),initialPlayback.peak(),millisSince(initialPlaybackStart),initialKeptModPackets);
            }
        }catch(RuntimeException|Error failure){
            initialPlayback.abort();
            outbox.discard();
            loginFailure=failure;
            SandboxManager.requestReturn();
        }finally{lastInitialPlayback=System.nanoTime();}
    }

    /**
     * The sandbox's login packet arrived. Called from the client thread by the play listener's mixin,
     * before vanilla acts on the packet, which it then leaves to this session.
     */
    public void loginArrived(ClientPacketListener listener, ClientboundLoginPacket packet) {
        Connection wire = listener.getConnection();
        if (!link.acceptLogin(wire, listener, physicalListener(wire))) return;
        sandboxMode = packet.commonPlayerSpawnInfo().gameType();
        readyNanos = System.nanoTime();
        OlelandClient.LOGGER.info("Sandbox: logged in {} ms after the sandbox was begun{}", millisSince(madeNanos),
                POOL.active() == this ? "" : "; it waits for the key");
    }

    /** Whether the connection is the one to the sandbox of this session. */
    public boolean ownsLocal(Connection connection) {
        return link.owns(connection);
    }

    /**
     * Made ready: the client is logged into the sandbox and its player waits in the sandbox's world.
     * From here the sandbox can be asked for and take over at once.
     */
    public boolean isReady() {
        var generation = link.snapshot();
        return !returning && server != null && generation.stage()==NativeConnectionDriver.Stage.READY && generation.wire().isConnected();
    }

    /** Whether this sandbox can be asked for now: the client is still in the world it was made for. */
    private NativeDisplayDriver.Target displayTarget(Minecraft mc) {
        return display.target(mc.getConnection(),mc.level,mc.player,mc.gameMode);
    }

    private boolean stillWanted(Minecraft mc) {
        var user=mc.getUser();
        return displayTarget(mc)==NativeDisplayDriver.Target.ORIGINAL && world.current() && sourceAdmissionCurrent()
                && world.admission.matches(user.getProfileId(),user.getName())
                && mc.player != null && mc.player.getId() == playerId;
    }

    /** Whether the client has begun logging into the sandbox and its server has not let it in yet. */
    public boolean isLoggingIn() {
        return link.wire() != null && !link.ready();
    }

    /**
     * Whether the client's connection to the sandbox is in its configuration: the sandbox's server says
     * what its world is made of, and the client answers. It comes first in the login and is soon over.
     */
    public boolean isConfiguring() {
        Connection wire = link.wire();
        return wire != null && physicalListener(wire) instanceof ClientConfigurationPacketListenerImpl;
    }

    /** Whether the sandbox that was left last was left as Fabric API held a configuration addon, the next sandbox's in the first moment of its login; see {@link FabricNetworking#restore}. */
    public static boolean lastLeavingFellInAConfiguration() {
        return FabricNetworking.lastFoundConfiguration();
    }

    /** Whether this sandbox was made ready before the key was pressed, and so could take over at once. */
    public boolean wasReady() {
        return readyNanos != 0 && readyNanos <= openedNanos;
    }

    /** When the client was logged into the sandbox, in nanoseconds of {@link System#nanoTime()}; 0 if it never was. */
    public long madeReadyNanos() {
        return readyNanos;
    }

    /** Whether the player is on the way in: kept between the two servers since the key. */
    public boolean isHolding() {
        return handoff.holding();
    }

    public boolean isReturning() {
        return returning;
    }

    /** Whether the sandbox is in charge, that is the client talks to it and not to the real server. */
    public boolean inCharge() {
        return display.visible() && !returning;
    }

    /** Packet ownership may have switched before a bulk initial view is ready for input. */
    public boolean entryReady(){return inCharge()&&!initialPlaying&&!awaitingInitialRefresh&&activeNanos!=0L;}
    public int pendingInitialInputs(){return awaitingInitialRefresh?outbox.pending():0;}

    // ---------------------------------------------------------------- sandbox to client

    /** A packet of the sandbox's server. {@code show} hands it to the client as vanilla would. */
    private static Kind localKind(Packet<?> packet) {
        if (isXaeroPacket(packet) || packet instanceof ClientboundCustomPayloadPacket custom && Neb.isNebPayload(custom.payload()))
            return Kind.FORBIDDEN_MOD;
        if(packet instanceof ClientboundChunkBatchStartPacket || packet instanceof ClientboundChunkBatchFinishedPacket)return Kind.CHUNK_BATCH;
        if(packet instanceof ClientboundCommandsPacket)return Kind.COMMANDS;
        if(packet instanceof ClientboundPingPacket p) return p.getId()==SETTLED?Kind.SETTLED:p.getId()==NATIVE_REFRESHED?Kind.REFRESH:Kind.PROTOCOL;
        if(packet instanceof ClientboundKeepAlivePacket)return Kind.PROTOCOL;
        if(packet instanceof ClientboundLoginPacket)return Kind.LOGIN;
        if(packet instanceof ClientboundPlayerPositionPacket)return Kind.POSITION;
        if(packet instanceof ClientboundRespawnPacket)return Kind.RESPAWN;
        if(packet instanceof ClientboundStartConfigurationPacket)return Kind.RECONFIGURE;
        if(packet instanceof ClientboundLevelChunkWithLightPacket)return Kind.CHUNK;
        if(packet instanceof ClientboundCustomPayloadPacket)return Kind.MOD;
        return saysTheWorld(packet)?Kind.WORLD_PREAMBLE:Kind.ORDINARY;
    }
    private static Kind sourceKind(Packet<?> packet) {
        if(packet instanceof ClientboundKeepAlivePacket || packet instanceof ClientboundPingPacket)return Kind.PROTOCOL;
        if(packet instanceof ClientboundLoginPacket)return Kind.LOGIN;
        if(packet instanceof ClientboundRespawnPacket)return Kind.RESPAWN;
        if(packet instanceof ClientboundStartConfigurationPacket)return Kind.RECONFIGURE;
        if(packet instanceof ClientboundTransferPacket)return Kind.TRANSFER;
        return Kind.ORDINARY;
    }

    /** Native side effects of decisions, not another owner inferred from the displayed screen. */
    private void fromSandbox(ClientPacketListener listener,Packet<?> packet,Runnable show) {
        var action=NativePacketDriver.secondary(localKind(packet),returning||localProtocolFinished||loginFailure!=null,display.visible(),
                handoff.holding(),crossedIntoTheSnapshot,initialPlaying&&!replayingInitial);
        switch(action) {
            case DROP -> {}
            case NATIVE -> show.run();
            case COUNT_BATCH -> { chunkBatchesFromSandbox++;show.run(); }
            case READ_COMMANDS -> {
                commandsFromTheSandbox=(ClientboundCommandsPacket)packet;show.run();
                if(display.visible())showTheCommandsOfTheSandbox();
            }
            case REFRESH_FENCE -> receiveInitialRefreshFence();
            case CONFIRM_LANDING -> {
                listener.getConnection().send(new ServerboundPongPacket(((ClientboundPingPacket)packet).getId()));
                handoff.acknowledge(ticks,System.nanoTime());
            }
            case CONFIRM_POSITION -> listener.getConnection().send(new ServerboundAcceptTeleportationPacket(
                    ((ClientboundPlayerPositionPacket)packet).id()));
            case CROSSED -> crossedIntoTheSnapshot=true;
            case OMIT_WAITING_CHUNK -> {
                var chunk=(ClientboundLevelChunkWithLightPacket)packet;
                if(++waitingChunksLeftOut<=3) OlelandClient.LOGGER.info("Sandbox: waiting dimension chunk {} {} left out (#{})",
                        chunk.getX(),chunk.getZ(),waitingChunksLeftOut);
            }
            case DELIVER_PARKED_MOD -> { if(!payWhileWaiting(packet,show)) holdLocal(listener,packet,show); }
            case HOLD -> holdLocal(listener,packet,show);
            case HOLD_BULK_MOD -> {
                if(afterTakeOver.size()>=65536) failSecondaryPlayback("Initial mod playback overflow");
                else afterTakeOver.add(new Early(Origin.SECONDARY,listener,packet,show));
            }
            case HOLD_BULK_WORLD -> {
                try{initialPlayback.offer(new Early(Origin.SECONDARY,listener,packet,show));}
                catch(IllegalStateException overflow){failSecondaryPlayback(overflow.getMessage());}
            }
            case DISPLAY -> show(packet,show);
            case END_PROTOCOL -> {
                localProtocolFinished=true;
                if(packet instanceof ClientboundRespawnPacket respawn) {
                    OlelandClient.LOGGER.info("Sandbox: its player has gone to another dimension ({}), leaving the sandbox",
                            respawn.commonPlayerSpawnInfo().dimension().identifier());
                    localFailure=new DisconnectionDetails(Component.translatable("oleland.message.sandbox_left_dimension"));
                } else {
                    OlelandClient.LOGGER.info("Sandbox: its server starts over ({}) and is left",packet.getClass().getSimpleName());
                    localFailure=new DisconnectionDetails(Component.literal("The sandbox started over"));
                }
                if(display.visible()) SandboxManager.requestReturn();
                else failSecondaryPlayback("Secondary native play generation ended during preparation");
            }
        }
    }

    /**
     * Puts the sandbox's command tree in the real listener's place, keeping the real server's to put
     * back on leaving. The player's commands are parsed by the listener they typed them at, which stays
     * the real server's while the sandbox is in charge; left with the real server's tree, the player
     * could type none of the commands the sandbox allows them, and the client would refuse a command
     * the real server never let them use before it was sent (run 382).
     */
    private void showTheCommandsOfTheSandbox() {
        ClientPacketListener play = link.play();
        if (play == null) {
            return;
        }
        CommandDispatcher<ClientSuggestionProvider> sandboxCommands = ((ClientPacketListenerAccessor) play).oleland$commands();
        if (sandboxCommands == null) {
            return;
        }
        if (realCommands == null) {
            realCommands = real.getCommands();
        }
        CommandDispatcher<ClientSuggestionProvider> merged = mergeTheCommands(realCommands, sandboxCommands);
        ((ClientPacketListenerAccessor) real).oleland$commands(merged);
        installedSandboxCommands=merged;
        OlelandClient.LOGGER.info("Sandbox: the screen's commands are the real server's, its client commands and the sandbox's now: {} of the real server, {} of the sandbox, /op among them: {}",
                realCommands.getRoot().getChildren().size(), sandboxCommands.getRoot().getChildren().size(),
                merged.getRoot().getChild("op") != null);
    }

    /**
     * The real server's command tree (with the commands client mods add to it) and the sandbox's own
     * commands in one tree. A root only the real server has keeps its node, so its arguments, custom
     * suggestions and redirects are exactly the server's. A root only the sandbox has is added as is.
     * Where both have the same root, such as {@code /carpet} when the real server runs Carpet too, a
     * fresh copy of the real node carries both sets of subcommands: the real one keeps its own
     * meanings, and names only the sandbox has (for example Carpet's {@code /player}, {@code /script}
     * or {@code /tick} extensions) are added beside them. Neither original tree is modified.
     *
     * <p>Used on the client thread only.
     */
    private static CommandDispatcher<ClientSuggestionProvider> mergeTheCommands(
            CommandDispatcher<ClientSuggestionProvider> realServer,
            CommandDispatcher<ClientSuggestionProvider> sandboxServer) {
        RootCommandNode<ClientSuggestionProvider> root = new RootCommandNode<>();
        for (CommandNode<ClientSuggestionProvider> child : realServer.getRoot().getChildren()) {
            CommandNode<ClientSuggestionProvider> sandboxChild = sandboxServer.getRoot().getChild(child.getName());
            root.addChild(sandboxChild == null ? child : mergeNodes(child, sandboxChild));
        }
        for (CommandNode<ClientSuggestionProvider> child : sandboxServer.getRoot().getChildren()) {
            if (root.getChild(child.getName()) == null) {
                root.addChild(child);
            }
        }
        return new CommandDispatcher<>(root);
    }

    /**
     * A copy of {@code primary} with the subcommands of {@code extra} added where no child of that
     * name exists yet; a child both have is merged in turn. Returns {@code primary} untouched when
     * {@code extra} has nothing to add, so a copy is only made along paths that really grow.
     */
    private static CommandNode<ClientSuggestionProvider> mergeNodes(
            CommandNode<ClientSuggestionProvider> primary,
            CommandNode<ClientSuggestionProvider> extra) {
        if (primary == extra || extra.getChildren().isEmpty()) {
            return primary;
        }
        // Most vanilla branches are identical. Only allocate a builder where a child really changes.
        // Adding two same-named children to Brigadier can mutate the original real-server node.
        Map<String,CommandNode<ClientSuggestionProvider>> changes = null;
        for (var child : extra.getChildren()) {
            var existing = primary.getChild(child.getName());
            var merged = existing == null ? child : mergeNodes(existing, child);
            if (merged == existing) continue;
            if (changes == null) changes = new java.util.LinkedHashMap<>();
            changes.put(child.getName(), merged);
        }
        if (changes == null) return primary;
        ArgumentBuilder<ClientSuggestionProvider, ?> builder = primary.createBuilder();
        for (var child : primary.getChildren()) {
            var replacement = changes.remove(child.getName());
            builder.then(replacement == null ? child : replacement);
        }
        for (var child : changes.values()) builder.then(child);
        return builder.build();
    }

    /**
     * While the sandbox waits in the background: shows one of the custom payloads its server sent on its
     * own connection to the mods, with what mods say in answer going to the sandbox and not the real
     * server. Anything that goes wrong is left for the change, once the mods have been told the sandbox
     * joined.
     *
     * @return whether it was shown
     */
    private boolean payWhileWaiting(Packet<?> packet, Runnable show) {
        if (!link.ready() || link.play() == null) {
            return false;
        }
        try {
            CONNECTIONS.replyFor(this, show);
            return true;
        } catch (RuntimeException failure) {
            // The handler already ran and may have published actions before throwing. It is never
            // safe to invoke that same native callback again merely because the screen later changes.
            OlelandClient.LOGGER.warn("Sandbox: parked native mod callback failed; not replaying a partially applied callback",failure);
            loginFailure=failure;
            if(POOL.active()==this) SandboxManager.requestReturn();
            return true;
        }
    }

    /** The sandbox whose own connection is having its say to the mods before it is in charge, or {@code null}; see {@link #payWhileWaiting}. */
    public static SandboxSession speakingForMods() {
        return CONNECTIONS.replyingFor();
    }

    /** Shows, a little a tick, what mods have to say on the sandbox's own connection that waited for it to be in charge. */
    private void payWhatTheModsWaitFor() {
        if (afterTakeOver.isEmpty() || !inCharge() || initialPlaying) {
            return;
        }
        long until = System.nanoTime() + MIRROR_MAKING_NANOS;
        while (!afterTakeOver.isEmpty()) {
            Early packet = afterTakeOver.peek();
            playbackSecondary(packet);
            afterTakeOver.poll();
            if (System.nanoTime() >= until) {
                break;
            }
        }
    }

    /** Gives the real listener back the commands of the real server, as they were before the sandbox. */
    private void putTheRealCommandsBack() {
        var nativeSource=(ClientPacketListenerAccessor)real;
        // A new native command tree may have been installed by a callback. We may take back
        // our own dispatcher, not replace the successor's tree with a stale snapshot.
        if(realCommands!=null && nativeSource.oleland$commands()==installedSandboxCommands)
            nativeSource.oleland$commands(realCommands);
        realCommands=null;installedSandboxCommands=null;commandsFromTheSandbox=null;
    }

    private void show(Packet<?> packet, Runnable show) {
        // Ordered initial playback can run later than ingress. Recheck the display authority at application.
        var client=Minecraft.getInstance();
        if(returning || (client.isSameThread() && displayTarget(client)!=NativeDisplayDriver.Target.ORIGINAL)) return;
        if(mirrors!=null) {
            if(packet instanceof ClientboundRemoveEntitiesPacket removal){
                int[] forward=removal.getEntityIds().intStream().filter(id->!mirrors.awaitingNativeIncarnation(id)).toArray();
                if(forward.length!=removal.getEntityIds().size()){
                    if(forward.length>0){var filtered=new ClientboundRemoveEntitiesPacket(forward);show(filtered,()->link.play().handleRemoveEntities(filtered));}
                    return;
                }
            }else if(!(packet instanceof ClientboundAddEntityPacket)&&unprovenNativeEntityPacket(packet,client.level)){
                return;
            }
        }
        if (packet instanceof ClientboundPlayerCombatKillPacket killed && killed.playerId() == playerId) {
            // 沙盒里的玩家死了（掉出世界、/kill 之类）。真实世界里的身体还活着，沙盒就此关掉：
            // 死亡界面不放出去，之后沙盒发来的血量归零与实体数据也都不再转给客户端——本地玩家
            // 要是被当成死了，deathTime 到 20 后 LocalPlayer 会被移除，卡在原地动不了。
            OlelandClient.LOGGER.info("Sandbox: its player died ({}), leaving the sandbox", killed.message().getString());
            itsPlayerDied = true;
            localFailure = new DisconnectionDetails(Component.translatable("oleland.message.sandbox_player_died"));
            SandboxManager.requestReturn();
            return;
        }
        if (itsPlayerDied) {
            return;
        }
        // Transport controls and protocol replacement are decided before any initial/backlog
        // enqueue. A replay ticket cannot introduce them here under some later native generation.
        if (packet instanceof ClientboundGameEventPacket event && SESSION_EVENTS.contains(event.getEvent())) {
            return;
        }
        if (awaitingMount && packet instanceof ClientboundSetPassengersPacket passengers && saysThePlayerRides(passengers)) {
            awaitingMount = false;
        }
        if (packet instanceof ClientboundChangeDifficultyPacket difficulty) {
            // By the real listener: vanilla's handler writes to the listener's own data of the world,
            // and this listener's is the sandbox's. The screen's is the real listener's.
            real.handleChangeDifficulty(difficulty);
            return;
        }
        // What changes a chunk without setting a block, its block entities' data or its light, takes the
        // chunk down first, as it is now. Blocks are heard of before they change, see blockAboutToChange.
        if (packet instanceof ClientboundBlockEntityDataPacket blockEntity) {
            undo.chunkAboutToChange(blockEntity.getPos().getX() >> 4, blockEntity.getPos().getZ() >> 4);
        } else if (packet instanceof ClientboundLightUpdatePacket light) {
            // A changed edge can light the surrounding void. Applying that packet without
            // a client chunk creates a light-only neighbour and pollutes the real light cache.
            var screen = Minecraft.getInstance().level;
            if (!undo.changedAround(light.getX(), light.getZ()) || screen == null
                    || screen.getChunkSource().getChunk(light.getX(), light.getZ(), ChunkStatus.FULL, false) == null) {
                // The light of a chunk where nothing changed: what the sandbox's server worked out on
                // loading the chunk. The client has the real server's for the same blocks, and outside
                // the snapshot the sandbox has nothing but void, whose light is not the world's.
                return;
            }
            lightsShown++;
            undo.chunkAboutToChange(light.getX(), light.getZ());
        }
        if (packet instanceof ClientboundSetChunkCacheCenterPacket center) {
            // The sandbox server's chunk cache follows its player, which now may be far outside where the
            // client's cache was centred. The client's chunk cache must follow to accept the sandbox's
            // chunks around the new place (a command teleported the player out of the snapshot). The
            // real server's centre is the same once the body is put back.
            chunkCentersFromSandbox++;
            OlelandClient.LOGGER.info("Sandbox: its chunk cache centre {} {} is shown (center #{}, {} chunks shown so far, {} dropped)",
                    center.getX(), center.getZ(), chunkCentersFromSandbox, chunksFromSandbox, chunksDroppedFromSandbox);
            show.run();
            return;
        }
        if (packet instanceof ClientboundLevelChunkWithLightPacket chunk) {
            Minecraft mc = Minecraft.getInstance();
            boolean projection = OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA;
            boolean replacement = projection || terrainHandoff.added(ChunkPos.asLong(chunk.getX(), chunk.getZ()));
            if (replacement || mc.level == null || mc.level.getChunkSource().getChunk(chunk.getX(), chunk.getZ(),
                    net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) == null) {
                if (projection) {
                    // The screen is about to show the projection instead of the real world's chunk; the real
                    // one is taken down first, so that leaving can put it back.
                    undo.chunkAboutToChange(chunk.getX(), chunk.getZ());
                }
                // The client has no chunk there: one around a place a command teleported the player to,
                // where the real server's copy was ignored by the client's cache while the player was
                // still back at the old centre. The sandbox's chunk is the snapshot's real terrain and is
                // shown as any server's newly sent chunk. A chunk copied in from the real server after a
                // teleport is also shown when the client still has an older copy of it: the sandbox's
                // chunk may have been loaded as void before the real terrain arrived and then patched,
                // and dropping the patched copy would leave collision on the server with nothing drawn.
                // Any other chunk the screen already has stays the real server's, as before.
                chunksFromSandbox++;
                if (chunksFromSandbox <= 3 || chunksFromSandbox % 50 == 0) {
                    OlelandClient.LOGGER.info("Sandbox: chunk {} {} shown (#{}, player at {})",
                            chunk.getX(), chunk.getZ(), chunksFromSandbox, Minecraft.getInstance().player == null
                                    ? "none" : Minecraft.getInstance().player.position());
                }
                show.run();
                return;
            } else {
                chunksDroppedFromSandbox++;
                if (chunksDroppedFromSandbox <= 3) {
                    OlelandClient.LOGGER.info("Sandbox: chunk {} {} dropped because the screen already has one (#{} dropped)",
                            chunk.getX(), chunk.getZ(), chunksDroppedFromSandbox);
                }
            }
        }
        if (packet instanceof ClientboundUpdateAdvancementsPacket update) {
            if (inCharge() && !update.shouldReset()) advancementCopy.local(link.play().getAdvancements(), update, activeNanos == 0 || initialPlaying);
            return;
        }
        if (packet instanceof ClientboundSelectAdvancementsTabPacket tab) {
            if (inCharge()) {
                advancementCopy.materialize(link.play().getAdvancements());
                link.play().handleSelectAdvancementsTab(tab);
            }
            return;
        }
        PacketRoutes.Handling handling = PacketRoutes.of(packet.getClass());
        if (handling == PacketRoutes.Handling.DROP || handling == null) {
            if (handling == null) {
                OlelandClient.LOGGER.warn("Sandbox: no route for a packet of the sandbox: {}", packet.getClass().getName());
            }
            return;
        }
        if (!refreshFenceReceived && (takingInFrozen || awaitingInitialRefresh)
                && mirrors != null && packet instanceof ClientboundRemoveEntitiesPacket removed) {
            // Frozen initialization may untrack/retrack the screen's same entities. The
            // server can finish refresh before these packets are consumed on the client.
            // Record only the exact source mirrors and resolve against the actual native
            // tracker proof at the ordered marker. New/native-only IDs pass immediately.
            var ids = removed.getEntityIds();
            if (ids.size() == 1) {
                int id = ids.getInt(0);
                if (entitiesBefore.contains(id) && mirrors.has(id)) {
                    provisionalInitialUntracks.add(id);
                    return;
                }
            } else {
                int[] forward = ids.intStream().filter(id -> {
                    if (!entitiesBefore.contains(id) || !mirrors.has(id)) return true;
                    provisionalInitialUntracks.add(id);
                    return false;
                }).toArray();
                if (forward.length != ids.size()) {
                    if (forward.length > 0) link.play().handleRemoveEntities(new ClientboundRemoveEntitiesPacket(forward));
                    return;
                }
            }
        }
        if (packet instanceof ClientboundAddEntityPacket added) {
            if (mirrors != null && mirrors.has(added.getId())) {
                int id = added.getId();
                Entity original = mirrors.originalScreen(id);
                if (original == null) return; // real source retired during preparation
                if (!original.getUUID().equals(added.getUUID()) || original.getType()!=added.getType()) {
                    if(mirrors.wasRetired(id,added.getUUID(),added.getType()))return;
                    OlelandClient.LOGGER.error("Sandbox: native mirror spawn identity conflict for {}",id);
                    SandboxManager.requestReturn();
                    return;
                }
                Entity present = levelAtSnapshot.getEntity(id);
                if (present != null && !present.isRemoved()) {
                    if (mirrors.isKnownScreenObject(id,present) && present.getUUID().equals(added.getUUID())
                            && present.getType()==added.getType()) {mirrors.recognizedNativeIncarnation(id);return;}
                    OlelandClient.LOGGER.error("Sandbox: unrelated visible object occupies native mirror id {}",id);
                    SandboxManager.requestReturn();
                    return;
                }
                // A genuine native untrack happened after initialization. The corresponding
                // re-track must be delivered; the borrowed original object remains in rollback.
                show.run();
                Entity replacement = levelAtSnapshot.getEntity(id);
                if (replacement != null && !replacement.isRemoved()
                        && replacement.getUUID().equals(added.getUUID()) && replacement.getType()==added.getType()) {
                    mirrors.rememberRetracked(id,replacement);
                    mirrors.recognizedNativeIncarnation(id);
                } else {
                    OlelandClient.LOGGER.error("Sandbox: native mirror re-track did not create the expected visible entity {}",id);
                    SandboxManager.requestReturn();
                }
                return;
            }
            undo.entityAdded(added.getId(), added.getType());
        } else if (touchesEntity(packet)) {
            foreignTouches++;
        }
        show.run();
    }

    /** Numeric-only updates cannot cross a reused source incarnation before its matching
     * native AddEntity packet has arrived in the secondary wire's actual order. In particular
     * a stale remove, passenger or leash packet cannot change the replacement screen object. */
    private boolean unprovenNativeEntityPacket(Packet<?> packet,ClientLevel screen) {
        if(mirrors.awaitingNativeIncarnation(entityIdOf(packet)))return true;
        if(packet instanceof ClientboundMoveEntityPacket move)return mirrors.awaitingNativeIncarnation(((MoveEntityPacketAccessor)move).oleland$entityId());
        if(packet instanceof ClientboundSetEntityMotionPacket move)return mirrors.awaitingNativeIncarnation(move.getId());
        if(packet instanceof ClientboundAnimatePacket animate)return mirrors.awaitingNativeIncarnation(animate.getId());
        if(packet instanceof ClientboundHurtAnimationPacket hurt)return mirrors.awaitingNativeIncarnation(hurt.id());
        if(packet instanceof ClientboundMoveMinecartPacket cart)return mirrors.awaitingNativeIncarnation(cart.entityId());
        if(packet instanceof ClientboundEntityEventPacket event){Entity entity=screen==null?null:event.getEntity(screen);return entity!=null&&mirrors.awaitingNativeIncarnation(entity.getId());}
        if(packet instanceof ClientboundDamageEventPacket damage)return mirrors.awaitingNativeIncarnation(damage.entityId())
                ||mirrors.awaitingNativeIncarnation(damage.sourceCauseId())||mirrors.awaitingNativeIncarnation(damage.sourceDirectId());
        if(packet instanceof ClientboundSetPassengersPacket passengers)return java.util.Arrays.stream(passengers.getPassengers()).anyMatch(mirrors::awaitingNativeIncarnation);
        if(packet instanceof ClientboundSetEntityLinkPacket leash)return mirrors.awaitingNativeIncarnation(leash.getDestId());
        if(packet instanceof ClientboundTakeItemEntityPacket pickup)return mirrors.awaitingNativeIncarnation(pickup.getItemId())||mirrors.awaitingNativeIncarnation(pickup.getPlayerId());
        return false;
    }

    /** Whether the packet speaks of an entity that was there before the sandbox and is not one the sandbox was given; if so it is counted. */
    private boolean touchesEntity(Packet<?> packet) {
        int id = entityIdOf(packet);
        if (id < 0 || id == body.entityId() || !entitiesBefore.contains(id)) {
            return false;
        }
        if (mirrors != null && mirrors.has(id)) {
            // The sandbox's word about an entity it was given is of the world on the screen.
            return false;
        }
        OlelandClient.LOGGER.warn("Sandbox: {} speaks of the real server's entity {}", packet.getClass().getSimpleName(), id);
        return true;
    }

    private static int entityIdOf(Packet<?> packet) {
        if (packet instanceof ClientboundSetEntityDataPacket data) {
            return data.id();
        }
        if (packet instanceof ClientboundSetEquipmentPacket equipment) {
            return equipment.getEntity();
        }
        if (packet instanceof ClientboundTeleportEntityPacket teleport) {
            return teleport.id();
        }
        if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
            return sync.id();
        }
        if (packet instanceof ClientboundRotateHeadPacket head) {
            return ((RotateHeadPacketAccessor) head).oleland$entityId();
        }
        if (packet instanceof ClientboundUpdateAttributesPacket attributes) {
            return attributes.getEntityId();
        }
        if (packet instanceof ClientboundUpdateMobEffectPacket effect) {
            return effect.getEntityId();
        }
        if (packet instanceof ClientboundSetPassengersPacket passengers) {
            return passengers.getVehicle();
        }
        if (packet instanceof ClientboundSetEntityLinkPacket link) {
            return link.getSourceId();
        }
        return -1;
    }

    // ---------------------------------------------------------------- real server to client

    /** A packet of the real server. {@code show} hands it to the client as vanilla would. */
    private void fromReal(ClientPacketListener listener,Packet<?> packet, Runnable show) {
        var decision=NativePacketDriver.source(sourceKind(packet),replacingWorld(),inCharge(),handoff.holding()||takingInFrozen);
        if(decision==NativePacketDriver.Source.APPEND_REPLACEMENT || decision==NativePacketDriver.Source.BEGIN_REPLACEMENT) {
            nextWorld.addLast(new Early(Origin.SOURCE,listener,packet,show));
            if(decision==NativePacketDriver.Source.BEGIN_REPLACEMENT) {
                OlelandClient.LOGGER.info("Sandbox: leaving before real world change {}",packet.type());
                SandboxManager.requestReturn();
            }
            return;
        }
        if(decision==NativePacketDriver.Source.DEFER_TRANSFER) {
            // The first source request is followed only after a normal return, if the same PLAY
            // protocol is still installed when the client executes its queued task.
            if(keptTransfer==null) {
                keptTransfer=new Early(Origin.SOURCE,listener,packet,show);
                notifyLocal(Component.translatable("oleland.message.transfer_deferred"));
            }
            return;
        }
        if(decision==NativePacketDriver.Source.NATIVE) {noteId(packet);show.run();return;}
        if (inCharge() && ticks - ticksAtTakeOver <= MachineRegions.OBSERVATION_TICKS && machines.waiting()) {
            if (packet instanceof ClientboundSectionBlocksUpdatePacket section) {
                machines.beginFrame(ticks - ticksAtTakeOver);
                machines.observe(section, snapshot);
            } else if (packet instanceof ClientboundBlockUpdatePacket update) {
                machines.beginFrame(ticks - ticksAtTakeOver);
                machines.observe(update.getPos(), update.getBlockState(), snapshot);
            }
        }
        if (inCharge() && packet instanceof ClientboundSetTimePacket time) {
            // Kept for the way back, see returnToRemote: noted here when it came, and what it said of the day.
            realDayTimeGoes = time.tickDayTime();
            timeKeptAtTick = ticks;
        }
        if (decision==NativePacketDriver.Source.CAPTURE_AND_NATIVE) {
            if (packet instanceof ClientboundPlayerPositionPacket
                    || packet instanceof ClientboundPlayerRotationPacket
                    || packet instanceof ClientboundOpenScreenPacket) {
                // The real server moved or turned the body, or opened a container for them, just as the
                // sandbox was to take the player in. The sandbox has its player where the body was and
                // has no such container; the entry is given up rather than have two places to put the
                // player back to, or a container that is one server's and used with the other, see advance.
                wayInDisturbed = true;
            }
            if (previousCycle != null && ticks - sampleStarted <= 8) {
                if (packet instanceof ClientboundSectionBlocksUpdatePacket section) {
                    previousCycle.observe(section, snapshot);
                } else if (packet instanceof ClientboundBlockUpdatePacket update) {
                    previousCycle.observe(update.getPos(), update.getBlockState(), snapshot);
                }
            }
            catchUpOnTheWayIn(packet);
            noteId(packet);
            show.run();
            return;
        }
        if (packet instanceof ClientboundHurtAnimationPacket || packet instanceof ClientboundDamageEventPacket
                || packet instanceof ClientboundSetEntityMotionPacket || packet instanceof ClientboundPlayerCombatKillPacket) {
            theBodyIsThreatenedOnTheRealServer(packet);
        }
        if (packet instanceof ClientboundUpdateAdvancementsPacket update) {
            // Freeze the previous baseline before vanilla applies the real delta.
            advancementCopy.materialize(link.play().getAdvancements());
            showReal(show);
            SandboxAdvancements.update(link.play().getAdvancements(), update, true);
            SandboxServer localServer = server;
            if (localServer != null && !update.getProgress().isEmpty()) {
                var changes = SandboxAdvancements.copyChanges(update);
                enqueueNative(localServer,() -> {
                    var host = hostPlayer(localServer);
                    if (inCharge() && host != null) SandboxAdvancements.inherit(localServer, host, changes);
                });
            }
            return;
        }
        if (packet instanceof ClientboundSelectAdvancementsTabPacket) {
            showReal(show);
            return;
        }
        if (OlelandConfig.syncOtherPlayers() && showARealPlayersAction(packet, show)) {
            return;
        }
        if (packet instanceof ClientboundPlayerChatPacket chat) {
            if (OlelandConfig.chatSync()) {
                // 聊天同步开着：真实服务器的玩家聊天照原版收下（序号、签名缓存、显示与回执都在里面）。
                real.handlePlayerChat(chat);
                return;
            }
            if (inCommandFeedbackWindow()) {
                // Shown as the real server's listener does, which also keeps its chat chain and
                // acknowledgement state in step exactly as vanilla would.
                showReal(show);
                return;
            }
            // What is said on the real server does not go onto the screen while the sandbox is in charge,
            // but the real connection's chat state goes on as vanilla would have kept it, see hearTheRealsChat.
            hearTheRealsChat(chat);
            return;
        }
        if (packet instanceof ClientboundSystemChatPacket || packet instanceof ClientboundDisguisedChatPacket) {
            if (OlelandConfig.chatSync() || inCommandFeedbackWindow()) {
                showReal(show);
                return;
            }
            // The real server's system words are over by the time the player is back, as before.
            return;
        }
        if (packet instanceof ClientboundCommandSuggestionsPacket) {
            // A suggestion the real server answered for a command typed in the sandbox.
            showReal(show);
            return;
        }
        if (inCommandFeedbackWindow() && isCommandFeedbackOverlay(packet)) {
            showReal(show);
            return;
        }
        if (forwardCommands()) {
            if (packet instanceof ClientboundPlayerPositionPacket position) {
                // A real-server command teleported the body. The real connection is answered as the
                // real player, and the sandbox's player follows once the target chunk is at hand.
                handleRealTeleport(position);
                return;
            }
            var window=terrainHandoff.activeWindow(System.nanoTime());
            if (window!=null) {
                teleportMobs.observe(packet, window.x(),window.z(),REAL_TERRAIN_RADIUS_CHUNKS);
            }
            if (packet instanceof ClientboundChunkBatchStartPacket || packet instanceof ClientboundChunkBatchFinishedPacket) {
                // Around the chunks the real server sends after a teleport: shown so the client sends
                // the batch acknowledgement the real server waits for, as the real player.
                showReal(show);
                return;
            }
            if (packet instanceof ClientboundLevelChunkWithLightPacket chunk) {
                applyNewRealTerrain(chunk);
            } else if (packet instanceof ClientboundLightUpdatePacket) {
                // Light for new terrain is deferred too; the sandbox server sends its own chunk with light.
            } else if (packet instanceof ClientboundSetTimePacket time && inCommandFeedbackWindow()) {
                applyRealTime(time);
                showReal(show);
            } else if (packet instanceof ClientboundChangeDifficultyPacket difficulty && inCommandFeedbackWindow()) {
                applyRealDifficulty(difficulty);
                showReal(show);
            } else if (packet instanceof ClientboundGameEventPacket event && inCommandFeedbackWindow()
                    && WEATHER_EVENTS.contains(event.getEvent())) {
                applyRealWeather(event);
                showReal(show);
            }
        }
        if (!takingInFrozen && (OlelandConfig.syncRealWorldChanges() || forwardCommands())) {
            applyRealWorldChange(packet, show);
        }
        if (RemoteTransient.is(packet)) {
            return;
        }
        if (packet instanceof ClientboundRemoveEntitiesPacket removed) {
            DeferredPackets.forgetEntities(deferred, removed);
        } else if (packet instanceof ClientboundForgetLevelChunkPacket forgotten) {
            DeferredPackets.forgetChunk(deferred, forgotten);
        }
        keepRemotePacket(packet);
    }

    private void keepRemotePacket(Packet<?> packet) {
        deferred.keep(packet);
        if (deferred.needsReturn()) {
            // Do not discard genuine server state to hide memory pressure. Finish
            // restoring the real world at the next safe client tick.
            OlelandClient.LOGGER.warn("Sandbox: deferred state reached {} packets; returning rather than discarding packets",
                    deferred.size());
            SandboxManager.requestReturn();
        }
    }

    /**
     * The real server's word that the body standing in the real world was hurt, knocked back or
     * killed. The screen shows the sandbox, so this is not seen there; a noticeable warning is shown
     * instead, or the sandbox is left at once if the player asked for that.
     */
    private void theBodyIsThreatenedOnTheRealServer(Packet<?> packet) {
        Stance stance = body;
        String reason;
        if (packet instanceof ClientboundPlayerCombatKillPacket killed && killed.playerId() == playerId) {
            reason = "oleland.hurt.killed";
        } else if (packet instanceof ClientboundHurtAnimationPacket hurt
                && stance != null && hurt.id() == stance.entityId()) {
            reason = "oleland.hurt.hurt";
        } else if (packet instanceof ClientboundDamageEventPacket damage
                && stance != null && damage.entityId() == stance.entityId()) {
            reason = "oleland.hurt.hurt";
        } else if (packet instanceof ClientboundSetEntityMotionPacket motion
                && stance != null && motion.getId() == stance.entityId()) {
            reason = "oleland.hurt.knocked";
        } else {
            return;
        }
        if (OlelandConfig.leaveWhenHurt()) {
            notifyLocal(Component.translatable("oleland.message.hurt_auto_left", Component.translatable(reason)));
            SandboxManager.requestReturn();
            return;
        }
        long now = System.nanoTime();
        if (now - toldOfHurtNanos < TELL_OF_HURT_AGAIN_AFTER_NANOS) {
            return;
        }
        toldOfHurtNanos = now;
        notifyLocal(Component.translatable("oleland.message.hurt", Component.translatable(reason)));
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (inCharge() && mc.screen == null) {
                mc.setScreen(new OlelandHurtScreen(null,
                        Component.translatable("oleland.hurt.reason", Component.translatable(reason))));
            }
        });
    }

    // ---------------------------------------------------------------- syncing real-server state into the sandbox

    /** Runs {@code show} as a packet of the real server, with everything its handlers send going to the real connection. */
    private Permit sourcePermit(Connection wire){
        PacketListener actual=physicalListener(wire);
        return actual instanceof ClientPacketListener play ? outbound.permit(wire,play):Permit.NONE;
    }
    private boolean withSource(Permit permit,Runnable callback){
        PacketListener actual=physicalListener(realConnection);
        return actual instanceof ClientPacketListener play&&realConnection.isConnected()
                &&outbound.run(realConnection,play,permit,callback);
    }
    private void showReal(Runnable show) {
        if(!withSource(Permit.SOURCE_CALLBACK,show))
            OlelandClient.LOGGER.warn("Sandbox: ignored a callback of a retired source protocol");
    }

    @SuppressWarnings("unchecked")
    private void showRealPacket(Packet<?> packet) {
        showReal(()->((Packet<ClientGamePacketListener>)packet).handle(real));
    }

    /** Whether a short window after a mapped command is still open for its feedback and effects. */
    private boolean inCommandFeedbackWindow() {
        return commandFeedbackUntilNanos != 0L && System.nanoTime() <= commandFeedbackUntilNanos;
    }

    private static boolean isCommandFeedbackOverlay(Packet<?> packet) {
        return packet instanceof ClientboundSetActionBarTextPacket
                || packet instanceof ClientboundSetTitleTextPacket
                || packet instanceof ClientboundSetSubtitleTextPacket
                || packet instanceof ClientboundSetTitlesAnimationPacket
                || packet instanceof ClientboundClearTitlesPacket;
    }

    /** Whether the entity with this id is a player of the real world other than the player. */
    private static boolean isOtherPlayerEntity(int id) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || id == mc.player.getId()) {
            return false;
        }
        Entity entity = mc.level.getEntity(id);
        return entity instanceof Player && entity != mc.player;
    }

    /**
     * Shows a packet of the real server that speaks of another player's position, look, pose, held
     * items or action, or that adds or removes a player, on the screen. Their server-side operations
     * are not otherwise applied: no block, no sandbox entity and no sandbox game state is changed here.
     *
     * @return whether the packet was transient and is fully dealt with (so it must not be kept for leaving);
     *         state packets are shown and left to the caller to keep for the way back
     */
    private boolean showARealPlayersAction(Packet<?> packet, Runnable show) {
        if (packet instanceof ClientboundPlayerInfoUpdatePacket update) {
            List<ClientboundPlayerInfoUpdatePacket.Entry> others = update.entries().stream()
                    .filter(entry -> !entry.profileId().equals(playerId)).toList();
            if (others.size() == update.entries().size()) {
                showReal(show);
            } else if (!others.isEmpty()) {
                ClientboundPlayerInfoUpdatePacket filtered =
                        new ClientboundPlayerInfoUpdatePacket(update.actions(), List.of());
                ((PlayerInfoUpdatePacketAccessor) filtered).oleland$entries(others);
                showRealPacket(filtered);
            }
            return false;
        }
        if (packet instanceof ClientboundPlayerInfoRemovePacket remove) {
            List<UUID> others = remove.profileIds().stream().filter(id -> !id.equals(playerId)).toList();
            if (others.size() == remove.profileIds().size()) {
                showReal(show);
            } else if (!others.isEmpty()) {
                showRealPacket(new ClientboundPlayerInfoRemovePacket(others));
            }
            return false;
        }
        if (packet instanceof ClientboundAddEntityPacket added) {
            if (added.getType() == EntityType.PLAYER && added.getId() != body.entityId()
                    && real.getPlayerInfo(added.getUUID()) != null) {
                showReal(show);
                keepRemotePacket(packet);
                deferred.forgetAddedEntity(added.getId());
                deferred.forgetRemoveEntities(added.getId());
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundRemoveEntitiesPacket removed) {
            int[] players = removed.getEntityIds().intStream().filter(SandboxSession::isOtherPlayerEntity).toArray();
            if (players.length > 0) {
                showRealPacket(new ClientboundRemoveEntitiesPacket(players));
            }
            return false;
        }
        if (packet instanceof ClientboundMoveEntityPacket move) {
            if (isOtherPlayerEntity(((MoveEntityPacketAccessor) move).oleland$entityId())) {
                // Other players are never rolled back as mirrors. An already displayed
                // relative delta must not be applied a second time when we leave.
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
            if (isOtherPlayerEntity(sync.id())) {
                showReal(show);
                deferred.forgetMotion(sync.id());
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundTeleportEntityPacket teleport) {
            if (isOtherPlayerEntity(teleport.id())) {
                showReal(show);
                if (teleport.relatives().isEmpty()) deferred.forgetMotion(teleport.id());
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundRotateHeadPacket head) {
            if (isOtherPlayerEntity(((RotateHeadPacketAccessor) head).oleland$entityId())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundSetEntityDataPacket data) {
            if (isOtherPlayerEntity(data.id())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundSetEquipmentPacket equipment) {
            if (isOtherPlayerEntity(equipment.getEntity())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundUpdateAttributesPacket attributes) {
            if (isOtherPlayerEntity(attributes.getEntityId())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundUpdateMobEffectPacket effect) {
            if (isOtherPlayerEntity(effect.getEntityId())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundRemoveMobEffectPacket effect) {
            if (isOtherPlayerEntity(effect.entityId())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundAnimatePacket animate) {
            if (isOtherPlayerEntity(animate.getId())) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundHurtAnimationPacket hurt) {
            if (isOtherPlayerEntity(hurt.id())) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundDamageEventPacket damage) {
            if (isOtherPlayerEntity(damage.entityId())) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundEntityEventPacket event) {
            Minecraft mc = Minecraft.getInstance();
            Entity entity = mc.level == null ? null : event.getEntity(mc.level);
            if (entity instanceof Player player && player != mc.player) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundSetEntityMotionPacket motion) {
            if (isOtherPlayerEntity(motion.getId())) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundSoundEntityPacket sound) {
            if (isOtherPlayerEntity(sound.getId())) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundBlockDestructionPacket destruction) {
            if (isOtherPlayerEntity(destruction.getId())) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundTakeItemEntityPacket taken) {
            if (isOtherPlayerEntity(taken.getPlayerId())) {
                showReal(show);
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundSetPassengersPacket passengers) {
            if (isOtherPlayerEntity(passengers.getVehicle()) || carriesAnOtherPlayer(passengers.getPassengers())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundSetEntityLinkPacket link) {
            if (isOtherPlayerEntity(link.getSourceId()) || isOtherPlayerEntity(link.getDestId())) {
                showReal(show);
            }
            return false;
        }
        if (packet instanceof ClientboundSetPlayerTeamPacket) {
            showReal(show);
            return false;
        }
        return false;
    }

    private static boolean carriesAnOtherPlayer(int[] entityIds) {
        for (int id : entityIds) {
            if (isOtherPlayerEntity(id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Folds a real-server world packet into the state the sandbox takes over from. The real server
     * keeps running while the sandbox's player is on the way in, and the screen shows every packet
     * received in that window; without this the sandbox would start from the state at the key and be
     * several ticks behind the screen on the first sandbox tick, changing redstone phases and TNT fuses.
     * This catch-up is not controlled by the live real-world synchronization setting: it is part of
     * taking a consistent snapshot at the moment the sandbox actually takes charge.
     */
    private void catchUpOnTheWayIn(Packet<?> packet) {
        if (OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA) {
            return;
        }
        if (packet instanceof ClientboundBlockUpdatePacket update) {
            catchUpBlockStates(List.of(update.getPos().immutable()), List.of(update.getBlockState()));
        } else if (packet instanceof ClientboundSectionBlocksUpdatePacket section) {
            List<BlockPos> positions = new ArrayList<>();
            List<BlockState> states = new ArrayList<>();
            section.runUpdates((pos, state) -> {
                positions.add(pos.immutable());
                states.add(state);
            });
            catchUpBlockStates(positions, states);
        } else if (packet instanceof ClientboundBlockEntityDataPacket data) {
            catchUpBlockEntity(data.getPos(), data.getType(), data.getTag());
        }
    }

    private void catchUpBlockStates(List<BlockPos> positions, List<BlockState> states) {
        if (positions.isEmpty()) {
            return;
        }
        List<BlockPos> acceptedPositions = new ArrayList<>(positions.size());
        List<BlockState> acceptedStates = new ArrayList<>(states.size());
        for (int i = 0; i < positions.size(); i++) {
            BlockPos pos = positions.get(i);
            if (inCharge() && sandboxOwns(pos)) {
                continue;
            }
            acceptedPositions.add(pos);
            acceptedStates.add(states.get(i));
        }
        if (acceptedPositions.isEmpty()) {
            return;
        }
        positions = acceptedPositions;
        states = acceptedStates;
        lastBlockPacketNanos = System.nanoTime();
        WorldSnapshot taken = snapshot;
        if (taken != null) {
            noteTheStrokesThatBegin(taken, positions, states);
            taken.setBlockStates(positions, states);
        }
        for (int i = 0; i < positions.size(); i++) {
            BlockPos pos = positions.get(i);
            BlockState state = states.get(i);
            caughtUpBlocksOnTheWayIn.put(pos.asLong(), state);
            if (levelAtSnapshot != null
                    && OlelandConfig.contentSource() != OlelandConfig.ContentSource.LITEMATICA) {
                RecentBlockChanges.record(levelAtSnapshot, pos);
            }
            if (!state.hasBlockEntity()) {
                caughtUpBlockEntitiesOnTheWayIn.remove(pos.asLong());
            }
        }
        withSandboxServerReplayingReal(this::flushTakeInWorldState);
    }

    /**
     * Notes the piston strokes the real server begins with the packets of one burst, read before the
     * snapshot takes them: a piston that pushes is told by its own block turning extended; one that
     * draws back by its head's place emptying, or by the first block it pulls leaving. The blocks that
     * leave with a stroke are kept with it, see {@link Stroke}. A stroke is told over three ticks,
     * see {@link #STROKE_ON_THE_WIRE_TICKS}; the change waits for it, see
     * {@link #takeOverWhenNoStrokeIsOnTheWire}, and what is still half told when the waiting is up is
     * finished from this, see {@link #finishTheStrokesOnTheWire}. On the client's thread, as its
     * packet queue is drained.
     */
    private void noteTheStrokesThatBegin(WorldSnapshot taken, List<BlockPos> positions, List<BlockState> states) {
        Map<Long, Stroke> begun = new HashMap<>();
        List<Map.Entry<BlockPos, BlockState>> left = new ArrayList<>();
        for (int i = 0; i < positions.size(); i++) {
            BlockPos pos = positions.get(i);
            BlockState before = taken.getBlockState(pos);
            if (before.is(Blocks.TNT) || states.get(i).is(Blocks.TNT)) {
                recentChargeBlocks.put(pos.immutable(), ticks);
            }
            Stroke stroke = theStrokeThatBeginsAt(taken, pos, before, states.get(i));
            if (stroke != null) {
                begun.put(stroke.piston().asLong(), stroke);
            } else if (states.get(i).isAir() && !before.isAir()
                    && before.getPistonPushReaction() == PushReaction.NORMAL) {
                left.add(Map.entry(pos.immutable(), before));
            }
        }
        for (Stroke stroke : begun.values()) {
            strokesOnTheWire.put(stroke.piston().asLong(), stroke);
            strokeOnTheWireUntilTick = ticks + STROKE_ON_THE_WIRE_TICKS;
        }
        // The places the moved blocks leave are told with the stroke or in the burst after it.
        for (Map.Entry<BlockPos, BlockState> gone : left) {
            for (Stroke stroke : strokesOnTheWire.values()) {
                if (stroke.began() + 2 >= ticks && onTheLineOf(stroke, gone.getKey())) {
                    stroke.moves().add(gone);
                }
            }
        }
    }

    /**
     * The stroke that begins with what this packet says of {@code pos}, or {@code null}: a piston's own
     * block turning extended; the head's place of a drawn-out piston emptying, which is it drawing
     * back; or the block a sticky piston draws back with its head leaving its place.
     */
    private Stroke theStrokeThatBeginsAt(WorldSnapshot taken, BlockPos pos, BlockState before, BlockState after) {
        if (after.getBlock() instanceof PistonBaseBlock && before.getBlock() instanceof PistonBaseBlock
                && after.hasProperty(PistonBaseBlock.EXTENDED) && after.getValue(PistonBaseBlock.EXTENDED)
                && before.hasProperty(PistonBaseBlock.EXTENDED) && !before.getValue(PistonBaseBlock.EXTENDED)) {
            Direction facing = after.getValue(PistonBaseBlock.FACING);
            List<Map.Entry<BlockPos, BlockState>> moves = new ArrayList<>();
            // The place the head takes is not emptied on the wire: the head is written there two ticks
            // later. What stood there is pushed, unless there was nothing or something that breaks.
            BlockState first = taken.getBlockState(pos.relative(facing));
            if (isPulledOrPushed(first)) {
                moves.add(Map.entry(pos.relative(facing).immutable(), first));
            }
            boolean clear = before.setValue(PistonBaseBlock.EXTENDED, true) == after
                    && taken.getBlockState(pos.relative(facing, 2)).is(Blocks.AIR);
            return new Stroke(pos.immutable(), facing, true, ticks, clear, moves);
        }
        if (after.isAir() && !before.isAir()) {
            for (Direction facing : Direction.values()) {
                BlockPos head = pos.relative(facing.getOpposite());
                BlockState piston = taken.getBlockState(head);
                BlockState behind = taken.getBlockState(head.relative(facing.getOpposite()));
                if (isExtended(piston, facing)) {
                    return new Stroke(head.immutable(), facing, false, ticks, false, new ArrayList<>());
                }
                if (isExtended(behind, facing) && behind.is(Blocks.STICKY_PISTON)
                        && piston.is(Blocks.PISTON_HEAD) && isPulledOrPushed(before)) {
                    return new Stroke(head.relative(facing.getOpposite()).immutable(), facing, false, ticks, true,
                            new ArrayList<>(List.of(Map.entry(pos.immutable(), before))));
                }
            }
        }
        return null;
    }

    /** Whether a piston moves this block as it is: most blocks; a torch or a rail it breaks instead, and those it leaves alone. */
    private static boolean isPulledOrPushed(BlockState state) {
        return !state.isAir() && (state.getPistonPushReaction() == PushReaction.NORMAL
                || state.is(Blocks.PISTON) || state.is(Blocks.STICKY_PISTON));
    }

    /** Whether {@code pos} lies before the piston on the line it moves blocks along: a block that leaves such a place leaves with the stroke. */
    private static boolean onTheLineOf(Stroke stroke, BlockPos pos) {
        int dx = pos.getX() - stroke.piston().getX();
        int dy = pos.getY() - stroke.piston().getY();
        int dz = pos.getZ() - stroke.piston().getZ();
        Direction facing = stroke.facing();
        int along = dx * facing.getStepX() + dy * facing.getStepY() + dz * facing.getStepZ();
        if (dx != along * facing.getStepX() || dy != along * facing.getStepY() || dz != along * facing.getStepZ()) {
            return false;
        }
        // The head's place is the first; what a push moves from there is kept with the stroke already.
        return along >= 2 && along <= 12;
    }

    /** Whether a piston stands at {@code pos}, facing {@code facing} and drawn out. */
    private static boolean isExtended(BlockState state, Direction facing) {
        return state.getBlock() instanceof PistonBaseBlock && state.getValue(PistonBaseBlock.FACING) == facing
                && state.getValue(PistonBaseBlock.EXTENDED);
    }

    /** Only the end of a client tick may commit the switch, after draining the packet burst. */
    private void takeOverWhenNoStrokeIsOnTheWire(Minecraft mc) {
        long waited = handoff.waited(ticks);
        ChargePhase phase = chargePhase(mc.level);
        boolean sampling;
        if (phase == ChargePhase.SETTLED) {
            sampling = waited < EntryHandoff.CHARGE_WAIT_TICKS - 1
                    && (previousCycle != null || (sampledSource == null
                    && waited <= EntryHandoff.CHARGE_WAIT_TICKS - CYCLE_SAMPLE_TICKS))
                    && sampleRunningCycle(mc.level);
        } else {
            if (previousCycle != null && ticks - sampleStarted > CYCLE_SAMPLE_TICKS) previousCycle = null;
            sampling = previousCycle != null;
        }
        if (handoff.check(ticks, System.nanoTime(), phase, sampling, lastBlockPacketNanos,
                strokeOnTheWireUntilTick, () -> strokesComplete(mc.level)) != EntryHandoff.Gate.COMMIT) return;
        OlelandClient.LOGGER.info("Sandbox: takeover after {} ticks, TNT phase {}, last block packet {} ms ago",
                waited, phase, lastBlockPacketNanos == 0 ? -1 : (System.nanoTime() - lastBlockPacketNanos) / 1_000_000L);
        takeOverNow(mc);
    }

    // A live observer duper may stop sending useful transitions during the Servux wait.
    // Learn its first edges before switching connections. Wait for a different primed
    // entity at the same settled row, not merely another rendering of the same frame.
    private boolean sampleRunningCycle(ClientLevel level) {
        if (previousCycle != null) {
            if (ticks - sampleStarted >= CYCLE_SAMPLE_TICKS || !chargeFrame.containsKey(sampledSource)) {
                previousCycle = null;
                return false;
            }
            for (Entity entity : level.entitiesForRendering()) {
                if (entity instanceof PrimedTnt tnt && !tnt.isRemoved() && tnt.getFuse() >= 70
                        && tnt.distanceToSqr(sampledSource.getCenter()) < 9 && !sampledCharges.contains(tnt.getId())) {
                    return false;
                }
            }
            return true;
        }
        for (var entry : chargeFrame.entrySet()) {
            if (!entry.getValue().is(Blocks.TNT)) continue;
            BlockPos centre = entry.getKey();
            if (chargeFrame.entrySet().stream().noneMatch(e -> e.getValue().is(Blocks.OBSERVER)
                    && e.getKey().distManhattan(centre) == 1)) continue;
            var nearby = level.getEntitiesOfClass(PrimedTnt.class,
                    new net.minecraft.world.phys.AABB(centre).inflate(3, 12, 3));
            if (nearby.size() < 3) continue;
            for (PrimedTnt c : nearby) sampledCharges.add(c.getId());
            sampledSource = centre;
            sampleStarted = ticks;
            Set<Long> area = new HashSet<>();
            MachineRegions.include(area, centre);
            previousCycle = new MachineRegions(area);
            for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-4, -4, -4), centre.offset(4, 4, 4))) {
                BlockState state = level.getBlockState(pos);
                if (state.is(Blocks.OBSERVER)) sampledObservers.put(pos.immutable(), state);
            }
            return true;
        }
        return false;
    }

    // Piston events can precede the block-state burst. In particular a client
    // piston can momentarily push the locally predicted TNT into a wall before
    // the next server position correction. Prefer a frame with the source
    // charge back in place and the newly primed one clear of the piston.

    // Client prediction trails the block-event frame by one entity step. Only correct
    // a running stream with an established cadence, never a single ignited TNT.
    private void rememberChargeTrains(ClientLevel level) {
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof PrimedTnt latest) || latest.getFuse() < 70) continue;
            List<PrimedTnt> nearby = level.getEntitiesOfClass(PrimedTnt.class, latest.getBoundingBox().inflate(3, 12, 3));
            if (nearby.size() < 3) continue;
            nearby.sort(java.util.Comparator.comparingInt(PrimedTnt::getFuse).reversed());
            if (nearby.getFirst() != latest) continue;
            int gap = nearby.get(1).getFuse() - nearby.get(2).getFuse();
            int first = latest.getFuse() - nearby.get(1).getFuse();
            if (gap < 2) continue;
            // The spawn and the next position packet sometimes reach the client together.
            // A short first interval means the leading charge has already taken its step.
            // Require two matching intervals behind it before advancing only the tail.
            boolean leadingAlreadyAdvanced = first == gap - 1 && nearby.size() >= 4
                    && nearby.get(2).getFuse() - nearby.get(3).getFuse() == gap;
            if (first != gap && !leadingAlreadyAdvanced) continue;
            int expected = nearby.get(1).getFuse() + gap;
            for (PrimedTnt charge : nearby) {
                if (leadingAlreadyAdvanced && charge == latest) {
                    orderedCharges.add(charge.getId());
                    expected -= gap;
                    continue;
                }
                if (charge.getFuse() != expected) break;
                orderedCharges.add(charge.getId());
                chargesAtHandoff.add(charge.getId());
                expected -= gap;
            }
        }
    }

    // Observe the first strokes without writing back or protecting the mechanism from edits.
    private final Map<BlockPos, Integer> chargeChecks = new HashMap<>();

    private void traceChargeSources(ServerLevel level) {
        if (chargeChecks.isEmpty()) return;
        var it = chargeChecks.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            BlockPos source = entry.getKey();
            int step = entry.getValue() + 1;
            boolean moving = false, present = false;
            StringBuilder row = new StringBuilder();
            for (Direction direction : Direction.values()) {
                BlockPos pos = source.relative(direction);
                BlockState state = stateIn(level, pos);
                if (state == null) continue;
                if (state.is(Blocks.TNT)) present = true;
                if (state.is(Blocks.MOVING_PISTON)
                        && level.getBlockEntity(pos) instanceof PistonMovingBlockEntity piston
                        && piston.getMovedState().is(Blocks.TNT)) moving = true;
                if (step <= 12 && !state.isAir()) row.append(direction).append('=').append(state).append(' ');
            }
            BlockState centre = stateIn(level, source);
            if (centre == null) {
                it.remove();
                continue;
            }
            present |= centre.is(Blocks.TNT);
            if (centre.is(Blocks.MOVING_PISTON)
                    && level.getBlockEntity(source) instanceof PistonMovingBlockEntity piston
                    && piston.getMovedState().is(Blocks.TNT)) moving = true;
            if (!moving && !present) {
                OlelandClient.LOGGER.warn("Sandbox: TNT absent at {} after {} ticks, centre={} {}", source, step, centre, row);
                it.remove();
                continue;
            }
            if (step <= 12 || step == 100) {
                OlelandClient.LOGGER.info("Sandbox: TNT source {} tick {} moving={} centre={} {}", source, step, moving, centre, row);
            }
            if (step >= 100) it.remove();
            else entry.setValue(step);
        }
    }

    // Last check before the region's first simulated tick. Consume once, never repair a player edit.
    private void checkChargeFrame(SandboxServer started, Set<Long> released) {
        ServerLevel level = started.sandboxLevel();
        int checked = 0, corrected = 0;
        var pending = chargeFrame.entrySet().iterator();
        while (pending.hasNext()) {
            var entry = pending.next();
            BlockPos pos = entry.getKey();
            if (!released.contains(new ChunkPos(pos).toLong())) continue;
            BlockState state = entry.getValue();
            pending.remove();
            if (sandboxOwns(pos) || loadedChunk(level, pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
            checked++;
            if (state.is(Blocks.TNT) && chargeChecks.size() < 4) chargeChecks.put(pos, 0);
            BlockState actual = level.getBlockState(pos);
            if (actual != state && level.setBlock(pos, state, RESTORE_STATE)) {
                started.generator().noteBlockState(pos, state);
                corrected++;
                OlelandClient.LOGGER.info("Sandbox: before first tick at {} restored {} from {}", pos, state, actual);
            }
        }
        if (checked != 0) OlelandClient.LOGGER.info("Sandbox: TNT row before first tick: {} checked, {} corrected, {} charges",
                checked, corrected, chargesAtHandoff.size());
    }

    private void alignChargeTrains(ServerLevel level, Set<Long> released) {
        if (orderedCharges.isEmpty()) return;
        // Mirrors can be inserted in chunk order. An older explosion must run before
        // the next falling charge moves, even if that charge came from another chunk.
        var ticking = ((ServerLevelAccessor) level).oleland$entityTickList();
        List<PrimedTnt> train = new ArrayList<>();
        ticking.forEach(entity -> {
            if (entity instanceof PrimedTnt charge && released.contains(charge.chunkPosition().toLong())
                    && orderedCharges.remove(charge.getId()) && !charge.isRemoved()) train.add(charge);
        });
        boolean inverted = false;
        for (int i = 1; i < train.size(); ++i) {
            if (train.get(i - 1).getFuse() > train.get(i).getFuse()) inverted = true;
        }
        if (inverted) {
            train.sort(java.util.Comparator.comparingInt(PrimedTnt::getFuse));
            train.forEach(ticking::remove);
            train.forEach(ticking::add);
        }
        for (PrimedTnt charge : train) {
            if (chargesAtHandoff.remove(charge.getId()) && charge.getFuse() > 1) charge.tick();
        }
        OlelandClient.LOGGER.info("Sandbox: {} ticking charges, restored chronological order={}", train.size(), inverted);
    }

    private ChargePhase chargePhase(ClientLevel level) {
        chargeFrame.clear();
        if (level == null) return ChargePhase.NONE;
        Set<BlockPos> centres = new HashSet<>();
        recentChargeBlocks.forEach((pos, seen) -> {
            if (ticks - seen <= 12) centres.add(pos);
        });
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof PrimedTnt tnt && !tnt.isRemoved() && tnt.getFuse() >= 70 && tnt.getFuse() <= 80) {
                centres.add(tnt.blockPosition());
            }
        }
        boolean moving = false;
        for (BlockPos at : centres) {
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-2, -1, -2), at.offset(2, 2, 2))) {
                BlockState state = level.getBlockState(pos);
                if (state.is(Blocks.MOVING_PISTON)) moving = true;
                if (!(state.getBlock() instanceof PistonBaseBlock)) continue;
                Direction facing = state.getValue(PistonBaseBlock.FACING);
                BlockPos head = pos.relative(facing);
                BlockPos charge = head.relative(facing);
                BlockState front = level.getBlockState(head);
                if (front.is(Blocks.TNT)) moving = true;
                if (!front.isAir() || state.getValue(PistonBaseBlock.EXTENDED)
                        || !level.getBlockState(charge).is(Blocks.TNT)) continue;
                BlockPos payload = charge.relative(facing);
                BlockPos opposite = payload.relative(facing);
                BlockState other = level.getBlockState(opposite);
                // A retracting opposite piston can be outside the primed entity's search box.
                if (other.is(Blocks.MOVING_PISTON) || level.getBlockState(payload).is(Blocks.MOVING_PISTON)) {
                    moving = true;
                    continue;
                }
                if (other.getBlock() instanceof PistonBaseBlock
                        && other.getValue(PistonBaseBlock.FACING) == facing.getOpposite()) {
                    if (other.getValue(PistonBaseBlock.EXTENDED) || level.getBlockState(payload).isAir()) {
                        moving = true;
                        continue;
                    }
                    if (!level.getBlockState(payload).hasBlockEntity()) {
                        chargeFrame.put(payload, level.getBlockState(payload));
                        chargeFrame.put(opposite, other);
                    }
                }
                chargeFrame.put(pos.immutable(), state);
                chargeFrame.put(head, front);
                chargeFrame.put(charge, level.getBlockState(charge));
            }
        }
        if (moving) {
            chargeFrame.clear();
            return ChargePhase.MOVING;
        }
        return chargeFrame.isEmpty() ? ChargePhase.NONE : ChargePhase.SETTLED;
    }
    /** Inspect vanilla block entities only when the kernel needs positive stroke evidence. */
    private boolean strokesComplete(ClientLevel level) {
        // Nearby vanilla events can already supply both moving block entities.
        // Check every recent stroke on the same frame refreshMovingPistons will capture.
        WorldSnapshot taken = snapshot;
        if (taken == null || level == null || level != levelAtSnapshot
                || OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA
                || strokesOnTheWire.size() > 64) return false;
        int confirmed = 0;
        for (Stroke stroke : strokesOnTheWire.values()) {
            if (stroke.began() + STROKE_ON_THE_WIRE_TICKS <= ticks) continue;
            BlockPos base = stroke.piston();
            BlockPos far = base.relative(stroke.facing(), 2);
            if (!stroke.singlePath() || !availableForStroke(level, taken, base) || !availableForStroke(level, taken, far)
                    || !PistonHandoff.complete(base, stroke.facing(), stroke.extending(), stroke.moves(),
                            taken::getBlockState, level)) return false;
            confirmed++;
        }
        if (confirmed == 0) return false;
        OlelandClient.LOGGER.info("Sandbox: confirmed {} recent piston strokes before timeout", confirmed);
        return true;
    }

    private static boolean availableForStroke(ClientLevel level, WorldSnapshot taken, BlockPos pos) {
        int x = pos.getX() >> 4, z = pos.getZ() >> 4;
        return taken.hasChunk(x, z) && level.getChunkSource().getChunkNow(x, z) != null;
    }

    private void catchUpBlockEntity(BlockPos pos, BlockEntityType<?> type, CompoundTag tag) {
        if (tag == null || (inCharge() && sandboxOwns(pos))) {
            return;
        }
        CompoundTag copy = tag.copy();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            BlockEntityDataCompat.normalize(copy, mc.level.registryAccess());
        }
        WorldSnapshot taken = snapshot;
        if (taken != null) {
            taken.putBlockEntity(pos.getX() >> 4, pos.getZ() >> 4, pos, copy);
        }
        caughtUpBlockEntitiesOnTheWayIn.put(pos.asLong(), new HeldBlockEntity(pos, type, copy));
        withSandboxServerReplayingReal(this::flushTakeInWorldState);
    }

    /**
     * On the sandbox server's thread: materializes pending takeover-window updates in chunks that are
     * loaded now, with the four chunks beside them, since setting a block looks at its neighbours.
     * Updates elsewhere stay pending until the start of the next tick, see {@link #serverStartingTick};
     * they are not applied from {@link #chunkLoaded}, see there.
     */
    private void flushTakeInWorldState(SandboxServer started) {
        if (returning || server != started) {
            return;
        }
        ServerLevel level = started.sandboxLevel();
        for (Map.Entry<Long, BlockState> entry : caughtUpBlocksOnTheWayIn.entrySet()) {
            BlockPos pos = BlockPos.of(entry.getKey());
            BlockState state = entry.getValue();
            LevelChunk chunk = loadedChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || !chunksBesideLoaded(level, pos.getX() >> 4, pos.getZ() >> 4)) {
                continue;
            }
            try {
                if (takingInFrozen) {
                    if (state.getBlock() instanceof PistonBaseBlock) {
                        pistonsToCheck.add(pos);
                    }
                    for (Direction direction : Direction.values()) {
                        BlockPos near = pos.relative(direction);
                        BlockState neighbour = stateIn(level, near);
                        if (neighbour != null && neighbour.getBlock() instanceof PistonBaseBlock) {
                            pistonsToCheck.add(near);
                        }
                    }
                }
                if (chunk.getBlockState(pos).equals(state)) {
                    started.generator().noteBlockState(pos, state);
                } else if (level.setBlock(pos, state, RESTORE_STATE)) {
                    started.generator().noteBlockState(pos, state);
                    // What reads this block may have been looked at for its tick before this arrived:
                    // the catch-up's writes do not tell the neighbours.
                    started.generator().noteNeighbours(pos, level);
                }
                caughtUpBlocksOnTheWayIn.remove(entry.getKey(), state);
            } catch (RuntimeException failure) {
                // One bad position must not abort the rest of the takeover catch-up or keep the
                // whole sandbox frozen.
                caughtUpBlocksOnTheWayIn.remove(entry.getKey(), state);
                OlelandClient.LOGGER.warn("Sandbox: could not apply the takeover block state at {}", pos, failure);
            }
        }
        for (Map.Entry<Long, HeldBlockEntity> entry : caughtUpBlockEntitiesOnTheWayIn.entrySet()) {
            HeldBlockEntity held = entry.getValue();
            LevelChunk chunk = loadedChunk(level, held.pos().getX() >> 4, held.pos().getZ() >> 4);
            if (chunk == null) {
                continue;
            }
            try {
                BlockState state = chunk.getBlockState(held.pos());
                if (!state.hasBlockEntity()) {
                    // A block update may still be on its way behind the block-entity packet.
                    continue;
                }
                if (held.type() == BlockEntityType.PISTON && state.is(Blocks.MOVING_PISTON)
                        && chunk.getBlockEntity(held.pos()) == null) {
                    // MOVING_PISTON normally receives its entity from the piston event,
                    // which must not be replayed when restoring the captured frame.
                    BlockEntity moving = snapshot.loadBlockEntity(
                            new WorldSnapshot.BlockEntityData(held.pos(), held.tag()), state, level.registryAccess());
                    if (moving != null) {
                        chunk.setBlockEntity(moving);
                        ((LevelChunkAccessor) (Object) chunk).oleland$updateBlockEntityTicker(moving);
                    }
                }
                if (applyBlockEntityData(level, held.pos(), held.type(), held.tag())) {
                    caughtUpBlockEntitiesOnTheWayIn.remove(entry.getKey(), held);
                }
            } catch (RuntimeException failure) {
                caughtUpBlockEntitiesOnTheWayIn.remove(entry.getKey(), held);
                OlelandClient.LOGGER.warn("Sandbox: could not apply the takeover block-entity data at {}",
                        held.pos(), failure);
            }
        }
    }

    /**
     * The chunk at {@code (chunkX, chunkZ)} as the level has it loaded whole, or {@code null} when it has
     * not, or has it only partly: {@link Level#getChunk} and everything built on it wait for a chunk
     * that is not whole yet. With C2ME a chunk can be asked for from inside the very event that says it
     * has been loaded, while it is still on its way to its full status, and asking then waits for what
     * cannot finish while the asker does (the sandbox's server stood still that way, with Lithium and
     * C2ME installed). So nothing of the takeover touches a chunk through this that is not whole.
     */
    public static LevelChunk loadedChunk(ServerLevel level, int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ) instanceof LevelChunk chunk
                && chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL) ? chunk : null;
    }

    /** Whether the chunk a block is in and the four beside it are loaded whole, see {@link #loadedChunk}. */
    public static boolean chunksBesideLoaded(ServerLevel level, int chunkX, int chunkZ) {
        return loadedChunk(level, chunkX, chunkZ) != null
                && loadedChunk(level, chunkX + 1, chunkZ) != null
                && loadedChunk(level, chunkX - 1, chunkZ) != null
                && loadedChunk(level, chunkX, chunkZ + 1) != null
                && loadedChunk(level, chunkX, chunkZ - 1) != null;
    }

    // Both servers continue ticking. The first remote edge can arrive before the
    // local machine has written anything, especially while waiting for Servux.
    // Keep the captured circuit and the blocks it moves on one timeline.
    private boolean localSimulation(BlockPos pos, BlockState incoming) {
        if (sandboxOwns(pos)) {
            return true;
        }
        WorldSnapshot taken = snapshot;
        if (taken == null) {
            return false;
        }
        // The payload can be a normal block many blocks away from its piston. Once
        // a moving column forks, even air from the remote explosion would corrupt it.
        if (machines.covers(pos)) {
            // During the Servux barrier the real server keeps moving payloads
            // and exploding blocks. Even a previously quiet cell belongs to the
            // frozen frame. Servux NBT and timing observations use separate paths.
            if (machines.holds(new ChunkPos(pos).toLong())) return true;
            long lastChange = RecentBlockChanges.at(pos);
            if (lastChange >= takeoverGameTime - 12 && lastChange <= takeoverGameTime) {
                return true;
            }
        }
        BlockState original = taken.getBlockState(pos);
        if (machinePart(original) || incoming != null && machinePart(incoming)) {
            return true;
        }
        // A watched block can carry a signal through its shape alone (e.g. a
        // pane next to a trapdoor). A silent remote write two ticks early
        // consumes the transition that should have notified the local observer.
        // Keep state changes on the local clock, without blocking replacement
        // of an ordinary block by a different type on the original server.
        if (incoming != null && !original.isAir() && incoming.is(original.getBlock()) && machines.covers(pos)) {
            for (Direction side : Direction.values()) {
                BlockState neighbour = taken.getBlockState(pos.relative(side));
                if (neighbour.is(Blocks.OBSERVER)
                        && neighbour.getValue(ObserverBlock.FACING) == side.getOpposite()) return true;
            }
        }
        // A sticky block carries its neighbours one block sideways. Its payload
        // can land diagonally from where the sticky block was in the snapshot.
        for (BlockPos around : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            BlockState adjacent = taken.getBlockState(around);
            if (adjacent.getBlock() instanceof PistonBaseBlock || adjacent.is(Blocks.PISTON_HEAD)
                    || adjacent.is(Blocks.MOVING_PISTON) || adjacent.is(Blocks.SLIME_BLOCK)
                    || adjacent.is(Blocks.HONEY_BLOCK) || adjacent.is(Blocks.TNT)) {
                return true;
            }
        }
        return false;
    }

    private static boolean machinePart(BlockState state) {
        return state.getBlock() instanceof PistonBaseBlock || state.is(Blocks.PISTON_HEAD)
                || state.is(Blocks.MOVING_PISTON) || state.is(Blocks.TNT)
                || state.is(Blocks.SLIME_BLOCK) || state.is(Blocks.HONEY_BLOCK)
                || state.is(Blocks.REDSTONE_BLOCK) || state.is(Blocks.REDSTONE_WIRE)
                || state.is(Blocks.COMPARATOR) || state.is(Blocks.REPEATER) || state.is(Blocks.OBSERVER)
                || state.is(Blocks.REDSTONE_TORCH) || state.is(Blocks.REDSTONE_WALL_TORCH)
                || state.is(Blocks.NOTE_BLOCK) || state.is(Blocks.REDSTONE_LAMP) || state.is(Blocks.POWERED_RAIL) || state.is(Blocks.IRON_TRAPDOOR) || state.is(Blocks.DETECTOR_RAIL);
    }

    /** Applies a real-server world change to the sandbox's world, and shows it on the screen as it comes. */
    private void applyRealWorldChange(Packet<?> packet, Runnable show) {
        if (packet instanceof ClientboundBlockUpdatePacket update) {
            BlockPos pos = update.getPos();
            BlockState state = update.getBlockState();
            if (localSimulation(pos, state)) {
                ownedRealUpdatesIgnored++;
                return;
            }
            showReal(show);
            // A mirrored change is already the real server's result: update the sandbox's copy and its
            // screen, without letting sandbox-side neighbour updates run the machine a second time.
            withSandboxServerReplayingReal(started -> {
                if (!sandboxOwns(pos)) {
                    started.sandboxLevel().setBlock(pos, state, RESTORE_STATE);
                }
            });
        } else if (packet instanceof ClientboundSectionBlocksUpdatePacket section) {
            List<BlockPos> positions = new ArrayList<>();
            List<BlockState> states = new ArrayList<>();
            int before = ownedRealUpdatesIgnored;
            section.runUpdates((pos, state) -> {
                if (localSimulation(pos, state)) {
                    ownedRealUpdatesIgnored++;
                } else {
                    positions.add(pos.immutable());
                    states.add(state);
                }
            });
            if (before == ownedRealUpdatesIgnored) {
                showReal(show);
            } else {
                // Applying and then reverting an owned position can delete a live
                // moving-piston block entity even when the final block looks identical.
                showReal(() -> {
                    for (int i = 0; i < positions.size(); i++) {
                        real.handleBlockUpdate(new ClientboundBlockUpdatePacket(positions.get(i), states.get(i)));
                    }
                });
            }
            if (!positions.isEmpty()) {
                withSandboxServerReplayingReal(started -> {
                    ServerLevel level = started.sandboxLevel();
                    for (int i = 0; i < positions.size(); i++) {
                        if (!sandboxOwns(positions.get(i))) {
                            level.setBlock(positions.get(i), states.get(i), RESTORE_STATE);
                        }
                    }
                });
            }
        } else if (packet instanceof ClientboundBlockEntityDataPacket data) {
            BlockPos pos = data.getPos();
            CompoundTag tag = data.getTag();
            var type = data.getType();
            if (type == BlockEntityType.PISTON || localSimulation(pos, null)) {
                ownedRealUpdatesIgnored++;
                return;
            }
            showReal(show);
            withSandboxServer(started -> {
                if (!sandboxOwns(pos)) {
                    applyBlockEntityData(started.sandboxLevel(), pos, type, tag);
                }
            });
        } else if (packet instanceof ClientboundBlockEventPacket event) {
            BlockPos pos = event.getPos();
            if (event.getBlock() instanceof PistonBaseBlock || localSimulation(pos, null)) {
                ownedRealUpdatesIgnored++;
                return;
            }
            var block = event.getBlock();
            int b0 = event.getB0();
            int b1 = event.getB1();
            withSandboxServer(started -> started.sandboxLevel().blockEvent(pos, block, b0, b1));
        }
    }

    /** Runs {@code action} on the sandbox's server with real-server state counted as replayed, see {@link #REPLAYING_REAL_BLOCK}; without marking it as sandbox-owned. */
    private void withSandboxServerReplayingReal(java.util.function.Consumer<SandboxServer> action) {
        withSandboxServer(started -> replayingReal(() -> action.accept(started)));
    }

    /** Runs {@code action} on the calling thread with real-server state counted as replayed, see {@link #REPLAYING_REAL_BLOCK}. */
    private static void replayingReal(Runnable action) {
        int depth = REPLAYING_REAL_BLOCK.get();
        REPLAYING_REAL_BLOCK.set(depth + 1);
        try {
            action.run();
        } finally {
            REPLAYING_REAL_BLOCK.set(depth);
        }
    }

    /**
     * On the sandbox server's thread, in the last step of the takeover: the block events its level has
     * queued since the way in began are dropped. Nothing of the sandbox ran in that time, but a block
     * the catch-up wrote next to a piston tells that piston, as a replaced block tells its neighbours,
     * and the piston asks for a stroke by the state and the signals of that moment. By the time the
     * sandbox runs, the real server has made that stroke and its packets are caught up: run, the old
     * events asked a piston already drawn in to draw back once more, which takes the block in front of
     * it away (piston clocks over the player's head lost their blocks that way, at every entry). A
     * piston that had an event is asked once what it wants now.
     */
    private void forgetTheBlockEventsQueuedOnTheWayIn(ServerLevel level) {
        ServerLevelAccessor access = (ServerLevelAccessor) level;
        Set<BlockPos> pistons = pistonsToCheck;
        java.util.function.Consumer<BlockEventData> remember = event -> {
            if (event.block() instanceof PistonBaseBlock) {
                pistons.add(event.pos().immutable());
            }
        };
        access.oleland$blockEvents().forEach(remember);
        access.oleland$blockEventsToReschedule().forEach(remember);
        access.oleland$blockEvents().clear();
        access.oleland$blockEventsToReschedule().clear();
        recheckReadyPistons(level);
    }

    private void recheckReadyPistons(ServerLevel level) {
        // Read the final comparator and container inputs, never a partially restored signal.
        var pending = pistonsToCheck.iterator();
        while (pending.hasNext()) {
            BlockPos pos = pending.next();
            if (machines.holds(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) {
                continue;
            }
            pending.remove();
            LevelChunk chunk = loadedChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null && chunk.getBlockState(pos).getBlock() instanceof PistonBaseBlock) {
                level.neighborChanged(pos, Blocks.AIR, ExperimentalRedstoneUtils.initialOrientation(level, Direction.UP, null));
            }
        }
    }

    /**
     * On the sandbox server's thread, in the last step of the takeover: a stroke that is still half
     * told is made whole, as the real server made it. The packets that empty the places the moved
     * blocks leave come first and the ones that put them where they go two ticks later, and the block
     * itself is in none of them; a change made in between left the sandbox the places empty and no
     * block (a TNT duper's redstone block was lost for good, and piston clocks over the player's head
     * lost theirs at every entry). What each stroke moves was noted as it began, see
     * {@link #noteTheStrokesThatBegin}; a stroke whose packets have told it whole is left as it is.
     */
    private void finishTheStrokesOnTheWire(SandboxServer started, ServerLevel level) {
        for (Stroke stroke : strokesOnTheWire.values()) {
            BlockPos pistonAt = stroke.piston();
            BlockState piston = stateIn(level, pistonAt);
            // Drawn in again: what came after has told it whole.
            if (piston == null || !piston.hasProperty(PistonBaseBlock.EXTENDED)
                    || !piston.getValue(PistonBaseBlock.EXTENDED)) {
                continue;
            }
            Direction facing = stroke.facing();
            BlockPos head = pistonAt.relative(facing);
            BlockState atHead = stateIn(level, head);
            if (atHead == null) {
                continue;
            }
            if (stroke.extending() && atHead.is(Blocks.PISTON_HEAD)) {
                continue;
            }
            // What the stroke moves, from the piston outwards: a block noted as it left, else one still
            // standing there whose packet had not come when the way in closed.
            List<Map.Entry<BlockPos, BlockState>> moves = new ArrayList<>();
            for (int along = stroke.extending() ? 1 : 2; along <= 12; along++) {
                BlockPos at = pistonAt.relative(facing, along);
                BlockState noted = null;
                for (Map.Entry<BlockPos, BlockState> move : stroke.moves()) {
                    if (move.getKey().equals(at)) {
                        noted = move.getValue();
                    }
                }
                BlockState standing = stateIn(level, at);
                if (noted != null) {
                    moves.add(Map.entry(at, noted));
                } else if (standing != null && isPulledOrPushed(standing)) {
                    moves.add(Map.entry(at, standing));
                } else {
                    break;
                }
            }
            Direction to = stroke.extending() ? facing : facing.getOpposite();
            for (int i = moves.size() - 1; i >= 0; i--) {
                putDown(started, level, moves.get(i).getKey().relative(to), moves.get(i).getValue());
            }
            if (stroke.extending()) {
                putDown(started, level, head, Blocks.PISTON_HEAD.defaultBlockState().setValue(PistonHeadBlock.FACING, facing)
                        .setValue(PistonHeadBlock.TYPE, piston.is(Blocks.STICKY_PISTON) ? PistonType.STICKY : PistonType.DEFAULT));
            } else {
                if (!moves.isEmpty()) {
                    putDown(started, level, moves.get(moves.size() - 1).getKey(), Blocks.AIR.defaultBlockState());
                }
                putDown(started, level, pistonAt, piston.setValue(PistonBaseBlock.EXTENDED, false));
            }
            OlelandClient.LOGGER.info("Sandbox: the {} the piston at {} had begun is finished in the sandbox, {} block(s) moved",
                    stroke.extending() ? "push" : "pull", pistonAt, moves.size());
        }
        strokesOnTheWire.clear();
    }

    /** The block at {@code pos} in the sandbox, or {@code null} where its chunk is not loaded whole: nothing is waited for here. */
    private static BlockState stateIn(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = loadedChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    /**
     * Writes a block of a stroke the sandbox finishes as the real server lands it: telling the
     * neighbours, since the packets that would have told them for it never come (a wire next to the
     * block that came home stayed off for good otherwise), and noted for what reads it.
     */
    private static void putDown(SandboxServer started, ServerLevel level, BlockPos pos, BlockState state) {
        if (stateIn(level, pos) == null) {
            return;
        }
        if (level.setBlock(pos, state, state.is(Blocks.TNT) ? RESTORE_STATE : 67)) {
            started.generator().noteBlockState(pos, state);
            started.generator().noteNeighbours(pos, level);
        }
    }

    private static boolean applyBlockEntityData(ServerLevel level, BlockPos pos,
                                                net.minecraft.world.level.block.entity.BlockEntityType<?> type, CompoundTag tag) {
        if (tag == null) {
            return false;
        }
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity == null || blockEntity.getType() != type) {
            return false;
        }
        CompoundTag asItIs = blockEntity.saveWithFullMetadata(level.registryAccess());
        asItIs.merge(tag.copy());
        BlockEntityDataCompat.normalize(asItIs, level.registryAccess());
        try (ProblemReporter.ScopedCollector collector = new ProblemReporter.ScopedCollector(blockEntity.problemPath(), OlelandClient.LOGGER)) {
            blockEntity.loadWithComponents(TagValueInput.create(collector, level.registryAccess(), asItIs));
        }
        blockEntity.setChanged();
        return true;
    }

    /**
     * Copies a real-server chunk that was not in the snapshot (terrain the real server sent after a
     * command moved the body out of the cached area) into the snapshot, shows it on the screen and
     * arranges for a sandbox chunk already loaded as void to be patched. Old snapshot chunks are
     * never replaced.
     *
     * <p>The chunk is in the snapshot at once. Its block entities are asked of through Servux as it
     * comes, and the sandbox's server lets nothing simulate in it before they are told in full, see
     * {@link ToldInFull#toldAround}: the terrain does not wait for them, the machines in it do.
     */
    private void applyNewRealTerrain(ClientboundLevelChunkWithLightPacket packet) {
        // Only a real-server teleport opens new terrain. Chunks the real server keeps streaming for the
        // ordinary view after the key are deferred like every other real-world packet; patching them into
        // the snapshot later would overwrite sandbox chunks and wake their machines.
        var permit=terrainHandoff.admit(packet.getX(),packet.getZ(),System.nanoTime());
        if(permit==null)return;
        WorldSnapshot taken = snapshot;
        if (taken == null) {
            return;
        }
        int chunkX = packet.getX();
        int chunkZ = packet.getZ();
        long key = ChunkPos.asLong(chunkX, chunkZ);
        if (taken.hasChunk(chunkX, chunkZ)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        WorldSnapshot.Chunk added = taken.readFromPacket(packet, mc.level);
        if (added == null) {
            return;
        }
        ToldInFull asking = told;
        if (asking == null && Servux.tells() && mirrors != null && mc.player != null) {
            asking = ToldInFull.startNow(mirrors, mc.level, mc.player, loadedRadius(mc), this);
            told = asking;
            if (asking != null) {
                asking.includeNewEntities(mc.player);
            }
        }
        // Not told in full before the sandbox can load it.
        if (asking != null) {
            asking.coverNewTerrain(added, chunkX, chunkZ);
        }
        publishNewRealTerrain(permit, key, chunkX,chunkZ,added);
    }

    /** Drops takeover freeze flags when a session is abandoned or returned from. */
    private void discardTakeInRuntimeState() {
        if(awaitingInitialRefresh||initialPlaying)outbox.discard();
        awaitingInitialRefresh=false;
        initialPlaying=false;
        initialPlayback.abort();
        takingInFrozen = false;
        takingInFreezeDeadlineNanos = 0L;
        pendingPointsOfInterest.clear();
    }

    private void publishNewRealTerrain(TerrainHandoff.Permit permit,long key,int chunkX,int chunkZ,WorldSnapshot.Chunk added) {
        WorldSnapshot taken = snapshot;
        if (!terrainHandoff.owns(permit)||taken==null||!taken.putNewChunk(chunkX,chunkZ,added)) {
            return;
        }
        if(terrainHandoff.publish(permit,System.nanoTime())){
            terrainPatches.put(key,added);
            int count=terrainHandoff.count();
            if(count<=3||count%50==0)OlelandClient.LOGGER.info(
                    "Sandbox: real-server terrain chunk {}, {} loaded into the snapshot ({} added since the key, {} chunks in it)",
                    chunkX,chunkZ,count,taken.chunkCount());
        }
        maybeFinishRealTeleport();
    }

    public ExecutionBackend.Profile backendProfile() {
        var run = execution;
        return run == null ? SandboxServer.PROFILE : run.profile();
    }

    /** A read-only sample for tools. Does not touch live chunk or entity data. */
    public record KernelStatus(String logic, boolean frozen, int chunks, int heldMachineChunks,
                               int queuedWakeups, boolean servux, InFull synchronization, InputEvidence.Report inputs) {}

    InputEvidence inputEvidence() { return inputs; }

    /** Null means no Servux request was registered for this position in this capture. */
    public InputEvidence.Outcome blockEvidence(BlockPos pos) {
        InputEvidence current = inputs;
        return current == null ? null : current.blocks().status(pos.asLong());
    }

    public InputEvidence.Outcome entityEvidence(int realId) {
        InputEvidence current = inputs;
        return current == null ? null : current.entities().status(realId);
    }

    /** First and last integrated server ticks sampled for NBT. Terrain still comes from the client. */
    public String integratedTickRange() {
        var source = integrated;
        if (source == null) return null;
        return source.firstTick() < 0 ? "pending" : source.firstTick() + ".." + source.lastTick();
    }

    public IntegratedInputs.Restored restoredTicks() {
        var local = integrated;
        return local == null ? null : local.restored();
    }

    public KernelStatus kernelStatus() {
        SandboxServer local = server;
        WorldSnapshot captured = snapshot;
        ToldInFull pendingData = told;
        InputEvidence evidence = inputs;
        return new KernelStatus(io.github.kelemiao.oleland.kernel.ServerLogicHost.selected(),
                takingInFrozen, captured == null ? 0 : captured.chunkCount(), machines.heldChunks(),
                local == null ? 0 : local.generator().pendingWakeups(), pendingData != null && integrated == null,
                pendingData == null ? new InFull(0, 0, 0, 0, 0, 0, 0) : pendingData.count(),
                evidence == null || captured == null ? null : evidence.report(captured.addedChunkCount(),
                        local == null ? 0 : local.generator().inferredBlockTicks()));
    }

    /** Whether takeover refresh still holds simulation; for the self-test and diagnostics. */
    public boolean isSimulationFrozenForTakeIn() {
        return takingInFrozen;
    }

    /** For the self-test: how many times the sandbox's server kept a chunk from simulating until the block entities in it were told in full. */
    public int heldUntilTold() {
        ToldInFull asking = told;
        return asking == null ? 0 : asking.held();
    }

    /**
     * For the self-test: how many milliseconds after the key (or after the last command teleport)
     * the nine chunks round the player were told in full; {@code -1} while they are not.
     */
    public long toldRoundAfterMillis() {
        ToldInFull asking = told;
        if (asking == null) {
            return -1L;
        }
        long nanos = asking.toldRoundAfterNanos();
        return nanos <= 0L ? -1L : nanos / 1_000_000L;
    }

    /** For the self-test: whether the nine chunks round the place were told in full when the sandbox last followed a real teleport. */
    public boolean teleportFollowedWhenTold() {
        return terrainHandoff.followedWhenReady();
    }

    /**
     * For the self-test: how long after the terrain round the teleport target was all in the snapshot
     * the sandbox followed it, in milliseconds; {@code -1} until it did.
     */
    public long teleportFollowDelayMillis() {
        long delay=terrainHandoff.followDelayNanos();
        return delay<0?-1L:delay/1_000_000L;
    }

    /** Squared error of the sandbox server's most recent mapped teleport, or NaN before one. */
    public double lastServerTeleportErrorSqr() {
        return lastServerTeleportErrorSqr;
    }

    private void importTeleportMobs() {
        SandboxServer started = server;
        if (returning || started == null || pendingRealTeleport != null || snapshot == null || teleportMobs.empty()) return;
        if (terrainHandoff.activeWindow(System.nanoTime())==null) {
            teleportMobs.reset();
            return;
        }
        var batch = teleportMobs.ready(snapshot);
        if (batch.isEmpty()) return;
        long serial=terrainHandoff.serial();
        var registries = levelAtSnapshot.registryAccess();
        enqueueNative(started,() -> {
            if (!returning && started == server && terrainHandoff.owns(serial)) {
                teleportMobs.spawn(batch, started.sandboxLevel(), registries);
            }
        });
    }

    /** A command of the real server teleported the real body: accept it for the real player and follow in the sandbox. */
    private void handleRealTeleport(ClientboundPlayerPositionPacket packet) {
        Stance old = body;
        if (old == null) {
            return;
        }
        Vec3 pos;
        float yRot;
        float xRot;
        if (packet.relatives().isEmpty()) {
            // Keep absolute server teleports bit-for-bit exact. Running them through a relative
            // calculation is unnecessary and can accumulate tiny differences when several packets
            // arrive while the sandbox is following a command teleport.
            pos = packet.change().position();
            yRot = packet.change().yRot();
            xRot = packet.change().xRot();
        } else {
            PositionMoveRotation before = new PositionMoveRotation(new Vec3(old.x(), old.y(), old.z()),
                    Vec3.ZERO, old.yRot(), old.xRot());
            PositionMoveRotation after = PositionMoveRotation.calculateAbsolute(before, packet.change(),
                    packet.relatives());
            pos = after.position();
            yRot = after.yRot();
            xRot = after.xRot();
        }
        if (!validBodyPose(pos.x, pos.y, pos.z, yRot, xRot)) {
            OlelandClient.LOGGER.warn("Sandbox: ignored invalid teleport");
            return;
        }
        bodyMotion = null;
        restingVelocityY = 0;
        ticksSinceTheBodySpoke = 0;
        body = new Stance(old.entityId(), pos.x, pos.y, pos.z, yRot, xRot, yRot, yRot, false, false);
        if(!withSource(Permit.SOURCE_CALLBACK,()->{
            realConnection.send(new ServerboundAcceptTeleportationPacket(packet.id()));
            standingWord=new ServerboundMovePlayerPacket.PosRot(pos.x,pos.y,pos.z,yRot,xRot,false,false);
            realConnection.send(standingWord);
        }))throw new IllegalStateException("Mapped teleport lost its actual source protocol");
        mappedRealTeleports++;
        var window=terrainHandoff.open(((int)Math.floor(pos.x))>>4,((int)Math.floor(pos.z))>>4,System.nanoTime());
        teleportMobs.reset();
        OlelandClient.LOGGER.info("Sandbox: the real server teleported the body to {} {} {} (looking {} / {}); the sandbox follows when the terrain round the target is at hand",
                pos.x, pos.y, pos.z, yRot, xRot);
        pendingRealTeleport = new RealTeleport(pos.x,pos.y,pos.z,yRot,xRot,window.serial());
        ToldInFull asking = told;
        if (asking != null) {
            // The block entities nearest the target are the ones asked of first from now on.
            asking.retarget(window.x(),window.z());
        }
        maybeFinishRealTeleport();
    }

    /**
     * The sandbox follows a teleport of the real server once the terrain of the nine chunks round the
     * target is in the snapshot, and, when the server tells in full, once their block entities are
     * told in full. Each is waited for a bounded time: without the terrain the player would be landed
     * in nothing, and without the answers the machines round them would stand still until the answers
     * came anyway, which they do, see {@link ToldInFull#toldAround}.
     */
    private void maybeFinishRealTeleport() {
        RealTeleport pending = pendingRealTeleport;
        if (pending == null) {
            return;
        }
        WorldSnapshot taken = snapshot;
        int chunkX = ((int) Math.floor(pending.x())) >> 4;
        int chunkZ = ((int) Math.floor(pending.z())) >> 4;
        boolean targetReady = taken != null && taken.hasChunk(chunkX, chunkZ);
        boolean neighboursReady=targetReady;
        if(targetReady){
            for(int dx=-1;dx<=1&&neighboursReady;dx++)for(int dz=-1;dz<=1;dz++)
                if(!taken.hasChunk(chunkX+dx,chunkZ+dz)){neighboursReady=false;break;}
        }
        ToldInFull asking=told;
        boolean toldRound=asking==null||asking.toldRound(chunkX,chunkZ);
        var decision=terrainHandoff.consider(pending.serial(),System.nanoTime(),targetReady,neighboursReady,toldRound);
        if(!decision.follows())return;
        if(decision.action()==TerrainHandoff.Action.FOLLOW_MISSING_TERRAIN){
            OlelandClient.LOGGER.warn("Sandbox: the real server did not send the terrain around teleport target {}, {} in {} ms; "
                            +"the sandbox follows with targetReady={} neighboursReady={}",
                    chunkX,chunkZ,TELEPORT_TERRAIN_WAIT_NANOS/1_000_000L,decision.centrePresent(),decision.neighboursPresent());
        }else if(decision.action()==TerrainHandoff.Action.FOLLOW_MISSING_DATA){
            OlelandClient.LOGGER.warn("Sandbox: block entities around teleport target {}, {} were not all told within {} ms; "
                            +"the sandbox follows, and nothing simulates in them until they are",
                    chunkX,chunkZ,TELEPORT_TOLD_WAIT_NANOS/1_000_000L);
        }
        pendingRealTeleport = null;
        SandboxServer started = server;
        if (started == null) {
            return;
        }
        OlelandClient.LOGGER.info("Sandbox: the terrain round the teleport target took {} ms to be at hand, and its block entities {}",
                decision.terrainWaitNanos()<0?-1L:decision.terrainWaitNanos()/1_000_000L,
                toldRound ? "were told in full before the sandbox follows" : "were not all told in full");
        long serial = pending.serial();
        enqueueNative(started,() -> {
            if (returning || server != started || !terrainHandoff.owns(serial)) {
                return;
            }
            try {
                ServerLevel level = started.sandboxLevel();
                WorldSnapshot current = snapshot;
                ServerPlayer player = theSandboxPlayer(started);
                if (current != null) {
                    // Preload and patch all prepared chunks around the landing point before the player
                    // is placed, so the first teleport tick already has complete block entities and
                    // redstone state in the ticking chunks.
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            int cx = chunkX + dx;
                            int cz = chunkZ + dz;
                            if (current.hasChunk(cx, cz)) {
                                level.getChunk(cx, cz, ChunkStatus.FULL, true);
                            }
                        }
                    }
                    patchTerrainOnServer(started);
                    // Generation can finish with the pre-answer snapshot. Deliver
                    // retained replies before the first landing packet or interaction,
                    // even if this task runs between two server tick callbacks.
                    ToldInFull landingData = told;
                    if (landingData != null) {
                        landingData.giveToChunksLoadedSince(level);
                    }
                    // Position must not reach the client before its destination chunks. Otherwise
                    // the client predicts movement through unloaded terrain (falling below the
                    // landing block) and the real body and sandbox player part ways vertically.
                    player.connection.send(new ClientboundSetChunkCacheCenterPacket(chunkX, chunkZ));
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            LevelChunk landing = level.getChunkSource().getChunkNow(chunkX + dx, chunkZ + dz);
                            if (landing != null) {
                                player.connection.send(new ClientboundLevelChunkWithLightPacket(
                                        landing, level.getLightEngine(), null, null));
                            }
                        }
                    }
                }
                player.teleportTo(level, pending.x(), pending.y(), pending.z(), Set.of(), pending.yRot(), pending.xRot(), false);
                player.setYHeadRot(pending.yRot());
                player.setYBodyRot(pending.yRot());
                player.connection.resetPosition();
                Vec3 placed = player.position();
                double error = placed.distanceToSqr(pending.x(), pending.y(), pending.z());
                lastServerTeleportErrorSqr = error;
                if (error > 1.0E-10) {
                    OlelandClient.LOGGER.warn("Sandbox: its player landed at {} instead of the real teleport target {} (error {})",
                            placed, new Vec3(pending.x(), pending.y(), pending.z()), error);
                }
                OlelandClient.LOGGER.info("Sandbox: its player followed the real server's teleport to {} {} {} (server position {})",
                        pending.x(), pending.y(), pending.z(), placed);
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: its server could not follow the real server's teleport", failure);
            }
        });
    }

    private void applyRealTime(ClientboundSetTimePacket time) {
        withSandboxServer(started -> {
            ServerLevelData data = (ServerLevelData) started.sandboxLevel().getLevelData();
            data.setGameTime(time.gameTime());
            data.setDayTime(time.dayTime());
        });
    }

    private void applyRealDifficulty(ClientboundChangeDifficultyPacket difficulty) {
        withSandboxServer(started -> started.setDifficulty(difficulty.difficulty(), difficulty.locked()));
    }

    private void applyRealWeather(ClientboundGameEventPacket event) {
        ClientboundGameEventPacket.Type type = event.getEvent();
        float param = event.getParam();
        withSandboxServer(started -> {
            ServerLevel level = started.sandboxLevel();
            ServerLevelData data = (ServerLevelData) level.getLevelData();
            if (type == ClientboundGameEventPacket.START_RAINING) {
                data.setRaining(true);
            } else if (type == ClientboundGameEventPacket.STOP_RAINING) {
                data.setRaining(false);
            } else if (type == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE) {
                float rain = Math.max(0.0F, Math.min(1.0F, param));
                level.setRainLevel(rain);
                data.setRaining(rain >= 0.2F);
            } else if (type == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE) {
                level.setThunderLevel(Math.max(0.0F, Math.min(1.0F, param)));
                data.setThundering(param > 0.0F);
            }
        });
    }

    private void withSandboxServer(java.util.function.Consumer<SandboxServer> action) {
        SandboxServer started = server;
        if (started == null) {
            return;
        }
        enqueueNative(started,() -> {
            if (returning || server != started) {
                return;
            }
            try {
                action.accept(started);
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: its server could not apply a change from the real server", failure);
            }
        });
    }

    /**
     * Whether the sandbox server may send this chunk to the client. Ordinary sandbox chunks are not sent:
     * the client already has the snapshot's copy. Terrain copied in from the real server after a command
     * teleport is sent, because the client's chunk cache ignored those far chunks while its view was
     * still around the old place.
     */
    public static boolean sandboxChunkMayBeSent(ServerLevel level, ChunkPos pos) {
        SandboxSession session = ofServer(level.getServer());
        if (session == null) {
            return false;
        }
        if (OlelandConfig.contentSource() == OlelandConfig.ContentSource.LITEMATICA) {
            // The screen shows the projection, which only the sandbox's server has: every chunk it loads
            // is sent to the client in its place.
            return true;
        }
        if (session.terrainHandoff.added(pos.toLong())) {
            return true;
        }
        WorldSnapshot taken = session.snapshot;
        return session.terrainHandoff.opened()&&taken!=null&&taken.hasChunk(pos.x,pos.z);
    }

    /** On the sandbox server's thread: patches sandbox chunks that were loaded as void before real terrain came. */
    private void patchTerrainOnServer(SandboxServer started) {
        if (terrainPatches.isEmpty() || snapshot == null) {
            return;
        }
        ServerLevel level = started.sandboxLevel();
        for (Iterator<Map.Entry<Long, WorldSnapshot.Chunk>> it = terrainPatches.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Long, WorldSnapshot.Chunk> entry = it.next();
            long key = entry.getKey();
            int chunkX = ChunkPos.getX(key);
            int chunkZ = ChunkPos.getZ(key);
            LevelChunk loaded = loadedChunk(level, chunkX, chunkZ);
            if (loaded == null) {
                continue;
            }
            if (!started.generator().wasGeneratedWhileVoid(key)) {
                // The chunk did not exist before this terrain became available. Its generator used
                // the complete staged snapshot, so patching and resending it would only duplicate
                // work and network traffic.
                it.remove();
                continue;
            }
            WorldSnapshot.Chunk current = snapshot.chunk(chunkX, chunkZ);
            if (current == null) {
                it.remove();
                continue;
            }
            try {
                started.generator().patchLoadedChunk(level, loaded, current, snapshot);
                pendingPointsOfInterest.add(key);
                ServerPlayer player = theSandboxPlayer(started);
                if (player != null && player.level() == level
                        && level.getChunkSource().chunkMap.isChunkTracked(player, chunkX, chunkZ)) {
                    // The client may already have the void copy of this chunk (or none at all): resend the
                    // patched chunk so its mesh and collision are both the real terrain again.
                    player.connection.chunkSender.markChunkPendingToSend(loaded);
                    patchedTerrainChunks++;
                    lastPatchedTerrainChunkKey = key;
                    if (patchedTerrainChunks <= 3 || patchedTerrainChunks % 50 == 0) {
                        OlelandClient.LOGGER.info("Sandbox: patched loaded void chunk {}, {} with real terrain and queued it to be resent (#{})",
                                chunkX, chunkZ, patchedTerrainChunks);
                    }
                }
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: could not patch the loaded chunk {}, {} with real terrain", chunkX, chunkZ, failure);
            }
            it.remove();
        }
    }

    /**
     * Keeps the real connection's chat state as vanilla's {@code ClientPacketListener.handlePlayerChat}
     * would have it, without writing the message on the screen: the index the next message of the real
     * server is counted with, the signature cache later messages and deletions refer to, the sender's
     * chain of messages, and the acknowledgement of the message the real server waits for. Left out
     * while the sandbox is in charge, the first message of the real server after leaving came with an
     * index the real listener had never counted up to, and the client shut the real connection on
     * itself ("Detected a missed or reordered chat message from the server"; the user's popup, 2026-12-16).
     */
    private void hearTheRealsChat(ClientboundPlayerChatPacket chat) {
        ClientPacketListenerAccessor access = (ClientPacketListenerAccessor) real;
        int expected = access.oleland$nextChatIndex();
        if (chat.globalIndex() != expected) {
            // Not to happen while every message of the real server comes this way; the server's own
            // index is gone on with rather than closing the connection over it.
            OlelandClient.LOGGER.warn("Sandbox: a chat message of the real server has index {}, {} was counted on; it is counted from its own",
                    chat.globalIndex(), expected);
        }
        access.oleland$nextChatIndex(chat.globalIndex() + 1);
        if (chat.signature() == null) {
            return;
        }
        MessageSignatureCache cache = access.oleland$messageSignatureCache();
        Optional<SignedMessageBody> body = chat.body().unpack(cache);
        if (body.isEmpty()) {
            // A body that names a signature the client has not: nothing to check it against, and nothing
            // vanilla would have accepted either. It is still acknowledged, as not shown, as vanilla does
            // with a message it cannot show.
            OlelandClient.LOGGER.warn("Sandbox: a chat message of the real server, index {}, names a signature the client has not", chat.globalIndex());
            real.markMessageAsProcessed(chat.signature(), false);
            return;
        }
        cache.push(body.get(), chat.signature());
        PlayerInfo sender = real.getPlayerInfo(chat.sender());
        if (sender == null) {
            OlelandClient.LOGGER.warn("Sandbox: a chat message of the real server, index {}, is of a player the client does not know", chat.globalIndex());
            real.markMessageAsProcessed(chat.signature(), false);
            return;
        }
        RemoteChatSession session = sender.getChatSession();
        SignedMessageLink link = session != null
                ? new SignedMessageLink(chat.index(), chat.sender(), session.sessionId())
                : SignedMessageLink.unsigned(chat.sender());
        PlayerChatMessage message = new PlayerChatMessage(link, chat.signature(), body.get(), chat.unsignedContent(), chat.filterMask());
        boolean accepted = sender.getMessageValidator().updateAndValidate(message) != null;
        real.markMessageAsProcessed(chat.signature(), accepted);
    }

    /** An answer of the real server to a question in full: the sandbox's from the moment it is asked, and never handed over. */
    boolean hearServux(Servux.Answered answered) {
        if (localSave) return false;
        ToldInFull asking = told;
        if (asking != null) {
            asking.hear(answered.bytes());
            return true;
        }
        try {
            Servux.Answer answer = Servux.read(answered.bytes());
            if (answer != null && answer.saysWhatItIs()) {
                Servux.learn(answer.tag());
                Minecraft client = Minecraft.getInstance();
                if (!returning && mirrors != null && client.level != null && client.player != null) {
                    ToldInFull started = ToldInFull.startNow(mirrors, client.level, client.player,
                            loadedRadius(client), this);
                    told = started;
                    if (started != null) {
                        started.includeNewEntities(client.player);
                    }
                }
            }
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Sandbox: what came on Servux's channel is not an answer as this reads them", failure);
        }
        return true;
    }

    /** What is noted of a packet of the real server while it goes straight to the client: the largest id of an entity, and whether its day goes on. */
    private static void noteId(Packet<?> packet) {
        if (packet instanceof ClientboundAddEntityPacket added) {
            highestRealId = Math.max(highestRealId, added.getId());
        } else if (packet instanceof ClientboundSetTimePacket time) {
            realDayTimeGoes = time.tickDayTime();
        }
    }

    /**
     * Whether a packet of the sandbox is its word of what its world is like, which it says as it moves
     * its player from where they waited into the snapshot ({@code PlayerList.sendLevelInfo}, and what
     * goes before it): the time, the weather, the difficulty and the world border.
     */
    private static boolean saysTheWorld(Packet<?> packet) {
        return packet instanceof ClientboundSetTimePacket
                || packet instanceof ClientboundChangeDifficultyPacket
                || packet instanceof ClientboundInitializeBorderPacket
                || packet instanceof ClientboundSetBorderCenterPacket
                || packet instanceof ClientboundSetBorderLerpSizePacket
                || packet instanceof ClientboundSetBorderSizePacket
                || packet instanceof ClientboundSetBorderWarningDelayPacket
                || packet instanceof ClientboundSetBorderWarningDistancePacket
                || packet instanceof ClientboundGameEventPacket event && WEATHER_EVENTS.contains(event.getEvent());
    }

    // ---------------------------------------------------------------- the one place packets are handed out

    /**
     * Hands {@code packet} of {@code listener} to the client: as vanilla would when no sandbox is in
     * charge, and as the sandbox says otherwise. Every packet the client receives comes through here,
     * the members of a bundle included.
     */
    public static void dispatch(PacketListener listener, Packet<?> packet, Runnable show) {
        var authority = inbound(listener);
        if (authority.route() == InboundAuthority.Route.DROP) return;
        if (authority.local() && isXaeroPacket(packet)) return;
        if (!authority.local() && packet instanceof ClientboundCustomPayloadPacket && installedPlay(listener)) Neb.observe(listener, packet);
        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof Servux.Answered answered) {
            if (!installedPlay(listener)) return; // queued payload from a replaced/closed protocol is not source evidence
            if (Servux.hear(authority.source(), nativeMetadata(authority, listener), answered)) return;
            if (!(answered.theirs() instanceof DiscardedPayload)) {
                // Preserve the original mod's own decoded payload through the SAME chosen native route.
                var forwarded = new ClientboundCustomPayloadPacket(answered.theirs());
                forward(authority,listener, forwarded, () -> ((Packet) forwarded).handle(listener));
            }
            return;
        }
        if (authority.source() != null && packet instanceof ClientboundCustomPayloadPacket custom
                && Neb.isAggregation(custom.payload())) {
            if (!installedPlay(listener) || Neb.hear(authority.source(), listener, custom.payload())) return;
        }
        forward(authority,listener, packet, show);
    }

    private static InboundAuthority.Decision<SandboxSession> inbound(PacketListener listener) {
        var binding = CONNECTIONS.binding(listener);
        Connection bound = binding == null ? null : binding.get();
        var result = InboundAuthority.choose(POOL.snapshot(), listener, bound,
                binding != null && binding.local() || CONNECTIONS.isLocal(bound),
                listener instanceof ClientPacketListener,
                owner -> owner.link.wire(), owner -> owner.link.play(),
                owner -> owner.realConnection, owner -> owner.real, SandboxSession::admitLocalIngress);
        var owner=result.source();
        if(owner!=null) {
            var mc=Minecraft.getInstance();
            if(mc.isSameThread() && owner.displayTarget(mc)!=NativeDisplayDriver.Target.ORIGINAL)
                return new InboundAuthority.Decision<>(listener==mc.getConnection() && installedPlay(listener)
                        ?InboundAuthority.Route.NATIVE:InboundAuthority.Route.DROP,null);
        }
        return result;
    }

    private boolean admitLocalIngress() {
        Minecraft mc = Minecraft.getInstance();
        return !returning && (!mc.isSameThread() || displayTarget(mc)==NativeDisplayDriver.Target.ORIGINAL);
    }

    /**
     * NEB's native decoder gets its listener through Connection.getPacketListener. Give
     * only this synchronous decoder thread an exact proxy; never change the global native
     * field. A concurrent Netty arrival must queue against the real listener, not enter
     * the render-thread proxy and drop/reorder a stateful aggregate.
     */
    static boolean decodeSourceAggregation(SandboxSession owner, PacketListener listener, Connection wire,
                                           PacketListener proxy, Runnable decode) {
        if (!Minecraft.getInstance().isSameThread() || !(listener instanceof ClientPacketListener source) || owner == null || owner.real != source
                || owner.realConnection != wire || source.getConnection() != wire || !installedPlay(source)
                || proxy == null || proxy == source) return false;
        var proof = new InboundAuthority.Unwrap<PacketListener,Connection>(source,wire,proxy);
        SOURCE_UNWRAP.run(proof, () -> FabricNetworking.withUnwrappedSource(source,wire,decode));
        return true;
    }

    /** Called only by the native getter injection. A different thread has no unwrap grant. */
    public static PacketListener aggregationListenerView(Connection wire,PacketListener physical) {
        return InboundAuthority.decoderView(physical,wire,SOURCE_UNWRAP.current());
    }

    public static PacketListener physicalListener(Connection wire) {
        return wire==null?null:wire instanceof Wire raw?raw.oleland$packetListener():wire.getPacketListener();
    }

    static ClientPacketListener installedNativePlay(Connection wire) {
        PacketListener current=physicalListener(wire);
        return current instanceof ClientPacketListener play?play:null;
    }

    private static boolean installedPlay(PacketListener listener) {
        if (!(listener instanceof ClientPacketListener play)) return false;
        Connection wire = play.getConnection();
        return wire.isConnected() && installedNativePlay(wire) == play && CONNECTIONS.owner(play) == wire;
    }

    private static boolean nativeMetadata(InboundAuthority.Decision<SandboxSession> authority, PacketListener listener) {
        Minecraft mc = Minecraft.getInstance();
        var source = mc == null ? null : mc.getConnection();
        return authority.route() == InboundAuthority.Route.NATIVE && source != null
                && listener == source && installedPlay(listener);
    }

    private static void forward(InboundAuthority.Decision<SandboxSession> authority, PacketListener listener, Packet<?> packet, Runnable show) {
        switch (authority.route()) {
            case DROP -> { }
            case LOCAL_CONFIG -> CONNECTIONS.handle(true, show);
            case LOCAL_PLAY -> CONNECTIONS.handle(false, () -> authority.owner().fromSandbox((ClientPacketListener)listener,packet, show));
            case REAL_SOURCE -> authority.owner().fromReal((ClientPacketListener)listener,packet, show);
            case NATIVE -> { noteId(packet); show.run(); }
        }
    }

    /**
     * Fabric/NEB may deliver an inner payload straight to an addon without a vanilla packet.
     * FabricNetworking has proved the actual addon and installed listener; do not reassign
     * the callback to the active world simply because that world is on the screen.
     */
    static void receiveFabricPayload(ClientPacketListener listener, CustomPacketPayload payload,
                                     java.util.function.Consumer<CustomPacketPayload> deliver) {
        var authority = inbound(listener);
        if (authority.route() == InboundAuthority.Route.DROP
                || authority.route() == InboundAuthority.Route.LOCAL_CONFIG) return;
        if (authority.local() && (isXaeroPayload(payload) || Neb.isNebPayload(payload))) return;
        Runnable handle = () -> {
            if (payload instanceof Servux.Answered answered) {
                if (Servux.hear(authority.source(), nativeMetadata(authority, listener), answered)
                        || answered.theirs() instanceof DiscardedPayload) return;
                deliver.accept(answered.theirs());
            } else deliver.accept(payload);
        };
        if (authority.local()) {
            CONNECTIONS.handle(false, () -> CONNECTIONS.replyFor(authority.owner(), handle));
        } else {
            CONNECTIONS.replyFor(null, authority.source() == null ? handle : () -> authority.source().showReal(handle));
        }
    }

    /** Looks up an exact local connection in one atomically published ownership frame. */
    public static SandboxSession owning(Connection connection) {
        return connection == null ? null : POOL.find(candidate -> candidate.ownsLocal(connection));
    }

    /**
     * A block of {@code level} is about to be set to {@code state}. Called for every block that changes
     * anywhere in the game, from the thread that changes it.
     *
     * <p>The world on the screen is the real one, so a change the sandbox makes to it is a change to that
     * world, and the chunk is taken down as it is now, before anything of it is different, to be put back
     * whole when the player leaves. It is heard of here and not when a packet of the sandbox arrives,
     * because the first change to a chunk is often the client's own doing, predicted before the sandbox's
     * server knows of it.
     */
    public static void blockAboutToChange(Level level, BlockPos pos, BlockState state) {
        SandboxSession session = POOL.active();
        if (level.isClientSide() && Minecraft.getInstance().level == level
                && (session == null || !session.inCharge())
                && level.getBlockState(pos) != state
                && OlelandConfig.contentSource() != OlelandConfig.ContentSource.LITEMATICA) {
            RecentBlockChanges.record(level, pos);
        }
        if (session == null || session.levelAtSnapshot != level) {
            // Not the world on the screen: none is open, or it is the sandbox's own world.
            return;
        }
        if (!session.display.visible() || session.returning || session.undo == null || level.getBlockState(pos) == state) {
            return;
        }
        session.undo.chunkAboutToChange(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /**
     * Called before the sandbox's own server changes a block. Remembers the position as sandbox-owned,
     * unless the change is merely a real-server block update being replayed into the sandbox.
     */
    public static void sandboxBlockAboutToChange(Level level, BlockPos pos, BlockState state) {
        SandboxSession session = POOL.active();
        if (session == null || !session.display.visible() || session.returning || session.server == null
                || level.getServer() != session.server || REPLAYING_REAL_BLOCK.get() > 0) {
            return;
        }
        LevelChunk chunk = level instanceof ServerLevel serverLevel
                ? loadedChunk(serverLevel, pos.getX() >> 4, pos.getZ() >> 4) : null;
        if (chunk == null || chunk.getBlockState(pos) == state) {
            return;
        }
        long key = pos.asLong();
        session.server.viaBlocks.changing(level, pos, state);
        // A sandbox edit made while the final takeover refresh is still in flight wins over any
        // real-server state that was queued for the same position earlier in the frozen window.
        session.caughtUpBlocksOnTheWayIn.remove(key);
        session.caughtUpBlockEntitiesOnTheWayIn.remove(key);
        session.sandboxChangedPositions.add(key);
    }

    /** Whether the sandbox has changed this position, so the real server's state must not overwrite it. */
    private boolean sandboxOwns(BlockPos pos) {
        return sandboxChangedPositions.contains(pos.asLong());
    }

    /** Whether a screen the sandbox's logging in wants to show is to be left out. */
    public static boolean keepScreensOff() {
        return CONNECTIONS.quiet();
    }

    /** Called after checking the live owners. A wire marked local stays local after retirement. */
    public static boolean retired(Connection connection) {
        return CONNECTIONS.isLocal(connection);
    }

    /** The connection a listener belongs to, or {@code null}. */
    public static Connection ownerOf(PacketListener listener) {
        return CONNECTIONS.owner(listener);
    }

    /** Whether {@code listener} belongs to a sandbox connection, including the background one. */
    public static boolean isSandboxListener(PacketListener listener) {
        Connection connection = ownerOf(listener);
        return connection != null && owning(connection) != null;
    }

    /** Whether this thread is currently handling a packet of any sandbox connection. */
    public static boolean isHandlingSandboxPacket() {
        return CONNECTIONS.handling();
    }

    /** Whether the screen is showing the sandbox rather than the real server's world. */
    public static boolean isSandboxInCharge() {
        SandboxSession session = POOL.active();
        return session != null && session.inCharge();
    }

    private static boolean isXaeroPacket(Packet<?> packet) {
        if (!(packet instanceof ClientboundCustomPayloadPacket custom)) {
            return false;
        }
        return isXaeroPayload(custom.payload());
    }

    private static boolean isXaeroPayload(CustomPacketPayload payload) {
        String namespace = payload.type().id().getNamespace();
        return namespace.equals("xaeroworldmap")
                || namespace.equals("xaerominimap")
                || namespace.equals("xaerolib");
    }

    public static void rememberListener(Connection connection, PacketListener listener) {
        CONNECTIONS.bind(listener, connection);
        SandboxSession session = owning(connection);
        if (session != null && listener instanceof ClientPacketListener play) {
            // The sandbox's play listener is bound to the world that is on the screen. Left alone, vanilla
            // would have it make a world of its own from the packets of the sandbox's server.
            session.link.install(connection,play,physicalListener(connection),
                    level -> ((ClientPacketListenerAccessor)play).oleland$level(level));
        }
    }

    // ---------------------------------------------------------------- client to the servers

    /**
     * Whether a packet on its way out on the real connection is kept from the real server. So it is for
     * everything while the sandbox is in charge, and from the moment the player is taken into it until
     * then, see {@link #completeInitialRefresh}; except what only answers the protocol, which the real server
     * would kick the player without and asks for on its own.
     */
    public static boolean toTheSandbox(Connection connection,Packet<?> packet){
        SandboxSession session=POOL.active();
        boolean source=session!=null&&session.realConnection==connection;
        boolean returned=returnedConnection.get()==connection&&System.nanoTime()<returnGuardUntil;
        SandboxSession scoped=speakingForMods();
        boolean scopedLocal=scoped!=null&&scoped.realConnection==connection;
        // Never allocate a routing frame for the server side of its local channel,
        // ordinary game traffic or another user's native wire. Only an owned source,
        // exact reply scope or the existing post-return movement guard needs a decision.
        if(!source&&!scopedLocal&&!(returned&&packet instanceof ServerboundMovePlayerPacket))return false;
        var client=Minecraft.getInstance();
        boolean onClient=client.isSameThread();
        Connection scopedWire=scopedLocal?scoped.link.wire():null;
        boolean scopeAvailable=scopedLocal&&!scoped.returning&&!scoped.localProtocolFinished
                &&scoped.outbound.source(connection,physicalListener(connection) instanceof ClientPacketListener play?play:null)
                &&(connection.isConnected()||scoped.detachedLocalCurrent())
                &&scopedWire!=null&&scoped.link.owns(scopedWire)&&scopedWire.isConnected()
                &&(!onClient||scoped.displayTarget(client)==NativeDisplayDriver.Target.ORIGINAL);
        var localLink=source?session.link.snapshot():null;
        Connection local=localLink==null?null:localLink.wire();
        boolean localAvailable=source&&local!=null&&session.link.owns(local)&&local.isConnected()
                &&localLink.play()!=null&&physicalListener(local)==localLink.play();
        boolean physical=source&&connection.isConnected()&&physicalListener(connection)==session.real;
        Permit permit=source?session.sourcePermit(connection):Permit.NONE;
        boolean active=source&&session.inCharge(),holding=source&&session.handoff.holding(),refresh=source&&session.awaitingInitialRefresh;
        boolean bodyWord=source&&packet==session.standingWord;
        NativeOutboundDriver.Kind kind=outboundKind(packet,onClient,active||holding||refresh);
        boolean finite=!(packet instanceof ServerboundMovePlayerPacket move)
                ||validBodyPose(move.getX(0),move.getY(0),move.getZ(0),move.getYRot(0),move.getXRot(0));
        var route=NativeOutboundDriver.decide(new NativeOutboundDriver.State(source,physical,
                !source||!onClient||session.displayTarget(client)==NativeDisplayDriver.Target.ORIGINAL,
                source&&session.localProtocolFinished,source&&session.returning,active,holding,refresh,
                source&&session.localSave,scopedLocal,scopeAvailable,localAvailable,returned,bodyWord,
                source&&session.detachedLocalCurrent()),kind,permit,finite);
        switch(route){
            case WIRE -> {return false;}
            case DROP_INVALID_MOVE -> {
                OlelandClient.LOGGER.warn("Sandbox: discarded non-finite movement (returning={}, after={})",source&&session.returning,returned);
            }
            case DROP_RETURN_MOVE -> {if(session!=null)session.blockedReturnMoves.incrementAndGet();}
            case LOCAL_SCOPED -> {if(scoped.link.owns(scopedWire)&&scopedWire.isConnected())scopedWire.send(packet);}
            case LOCAL -> {if(session.link.owns(local)&&local.isConnected())local.send(packet);}
            case COMMAND -> {
                String text=packet instanceof ServerboundChatCommandPacket plain?plain.command():((ServerboundChatCommandSignedPacket)packet).command();
                session.say(true,text);
            }
            case BUFFER -> session.outbox.packet(packet);
            case OTHER_PLAYER -> {
                if(onClient&&OlelandConfig.attackPlayers()&&packet instanceof ServerboundInteractPacket interact)
                    showTheHitOnOtherPlayer(interact,((ServerboundInteractPacketAccessor)interact).oleland$entityId());
            }
            case DROP -> { }
        }
        return true;
    }

    /** Native packet classification is an ABI adapter; the independent driver owns the route. */
    private static NativeOutboundDriver.Kind outboundKind(Packet<?> packet,boolean onClient,boolean borrowed){
        if(Neb.isAggregationPacket(packet)||packet instanceof ServerboundCustomPayloadPacket custom&&Neb.isNebPayload(custom.payload()))return NativeOutboundDriver.Kind.OPAQUE_WIRE;
        if(answersTheProtocol(packet))return NativeOutboundDriver.Kind.PROTOCOL;
        if(packet instanceof ServerboundMovePlayerPacket)return NativeOutboundDriver.Kind.MOVE;
        if(packet instanceof ServerboundChatCommandPacket||packet instanceof ServerboundChatCommandSignedPacket)return NativeOutboundDriver.Kind.RAW_COMMAND;
        if(packet instanceof ServerboundCommandSuggestionPacket)return NativeOutboundDriver.Kind.SUGGESTION;
        if(packet instanceof ServerboundAcceptTeleportationPacket)return NativeOutboundDriver.Kind.TELEPORT_ACK;
        if(Servux.isAQuestion(packet))return NativeOutboundDriver.Kind.SERVUX_QUERY;
        if(packet instanceof ServerboundInteractPacket interact&&borrowed){
            if(!onClient)return NativeOutboundDriver.Kind.UNCERTAIN_INTERACT;
            if(isOtherPlayerEntity(((ServerboundInteractPacketAccessor)interact).oleland$entityId()))return NativeOutboundDriver.Kind.OTHER_PLAYER;
        }
        return NativeOutboundDriver.Kind.INPUT;
    }

    /** 沙盒里打了别的玩家：服务端没有他们，就在屏幕上让他们的影像闪红、叫一声。 */
    private static void showTheHitOnOtherPlayer(ServerboundInteractPacket interact, int target) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        Entity other = mc.level.getEntity(target);
        if (!(other instanceof Player)) {
            return;
        }
        boolean[] attacking = {false};
        interact.dispatch(new ServerboundInteractPacket.Handler() {
            @Override
            public void onInteraction(InteractionHand hand) {
            }

            @Override
            public void onInteraction(InteractionHand hand, Vec3 location) {
            }

            @Override
            public void onAttack() {
                attacking[0] = true;
            }
        });
        if (!attacking[0]) {
            return;
        }
        other.animateHurt(mc.player.getYRot());
        mc.level.playLocalSound(other.getX(), other.getY(), other.getZ(), SoundEvents.PLAYER_HURT,
                SoundSource.PLAYERS, 1.0F, 0.8F + mc.level.random.nextFloat() * 0.4F, false);
    }

    /** Sends a question for the real server on the real connection, past the hold and past the sandbox, see {@link #toTheSandbox}. */
    void askTheRealServer(Packet<?> packet) {
        Connection connection = realConnection;
        if (connection != null && connection.isConnected()) {
            connection.send(packet);
        }
    }

    /**
     * A packet that only answers what the real server asked for on its own and carries nothing of what the
     * player did: the keep-alive, a ping, the end of a client tick, and the acknowledgement of the chat
     * messages the real server has sent, which the client owes it even while the sandbox is in charge
     * (see {@link #hearTheRealsChat}).
     */
    private static boolean answersTheProtocol(Packet<?> packet) {
        return packet instanceof ServerboundKeepAlivePacket || packet instanceof ServerboundPongPacket
                || packet instanceof ServerboundClientTickEndPacket || packet instanceof ServerboundChatAckPacket
                // Vanilla answers a finished chunk batch from the network thread, without passing through
                // PacketProcessor and so without reaching the sandbox's routing. On the real connection it
                // always answers the real server's batch, not the sandbox's: the sandbox's batch is
                // answered directly on the sandbox connection.
                || packet instanceof ServerboundChunkBatchReceivedPacket;
    }

    /**
     * Every second while the sandbox is in charge, the real server is told the body still stands where
     * it was left, with the packet a client that is still there sends when nothing moves. Without it the
     * real server hears nothing of its player at all: a server or a proxy that takes an idle player for
     * one who has gone drops the connection, though the screen shows none of it (the TSL proxy dropped
     * it 30 s into the sandbox).
     */
    private void keepTheRealServerHearingOfTheBody() {
        if (!inCharge() || body == null || remoteFailure != null || ticks == ticksAtTakeOver) {
            return;
        }
        if (bodyMotion != null) {
            letTheBodyGoOn();
            return;
        }
        if (++ticksSinceTheBodySpoke < IDLE_SAY_TICKS) {
            return;
        }
        sayTheBodyStillStands();
    }

    /**
     * One tick of the body's own motion on the real server: the jump, the fall or the glide goes on with no
     * input, against the blocks of the real world, and the real server is told where the body now is with
     * the same word a standing body says, see {@link #sayTheBodyStillStands}. Once the body has come to
     * rest on the ground, that word goes out once a second again, as for a body that stands.
     *
     * <p>Only what a body with no input does is copied here: falling, sliding to a stop, and the gentle
     * descent of a glide. Stepping up onto a block and swimming are left out; a body that runs into one of
     * those stops there, which is no worse for the real server's checks than a player walking into a wall.
     */
    private void letTheBodyGoOn() {
        BodyMotion motion = bodyMotion;
        ClientLevel level = world.level;
        if (motion == null || level == null) {
            bodyMotion = null;
            return;
        }
        Vec3 delta = new Vec3(motion.vx, motion.vy, motion.vz);
        if (motion.gliding) {
            delta = glideMovement(motion, delta);
        } else {
            delta = delta.add(0.0, -0.08, 0.0);
        }
        if (!Double.isFinite(delta.lengthSqr())) {
            bodyMotion = null;
            return;
        }
        AABB box = new AABB(motion.x - 0.3, motion.y, motion.z - 0.3, motion.x + 0.3, motion.y + 1.8, motion.z + 0.3);
        Vec3 moved = collideWithTheWorld(level, box, delta);
        if (!validBodyPose(motion.x + moved.x, motion.y + moved.y, motion.z + moved.z, motion.yRot, motion.xRot)) {
            bodyMotion = null;
            return;
        }
        motion.x += moved.x;
        motion.y += moved.y;
        motion.z += moved.z;
        boolean blockedX = delta.x != moved.x;
        boolean blockedZ = delta.z != moved.z;
        boolean blockedY = delta.y != moved.y;
        motion.horizontalCollision = blockedX || blockedZ;
        motion.onGround = blockedY && delta.y < 0.0;
        motion.vx = blockedX ? 0.0 : delta.x;
        motion.vz = blockedZ ? 0.0 : delta.z;
        motion.vy = blockedY ? 0.0 : delta.y;
        if (motion.onGround) {
            // Down: the wings are done, and the feet drag the body to a stop.
            motion.gliding = false;
            motion.vx *= 0.546;
            motion.vz *= 0.546;
            motion.vy = 0.0;
        } else if (motion.gliding) {
            motion.vx *= 0.99;
            motion.vz *= 0.99;
            motion.vy *= 0.98;
        } else {
            // In the air: the drag a falling player has.
            motion.vx *= 0.91;
            motion.vz *= 0.91;
            motion.vy *= 0.98;
        }
        Stance stance = body;
        if (stance != null) {
            body = new Stance(stance.entityId(), motion.x, motion.y, motion.z, motion.yRot, motion.xRot,
                    motion.yHeadRot, motion.yBodyRot, motion.onGround, motion.horizontalCollision);
        }
        sayTheBodyStillStands();
        if (motion.onGround && motion.vx * motion.vx + motion.vz * motion.vz < 4.0E-8) {
            // Come to rest: from here on the body is only said to still stand where it is, once a second.
            bodyMotion = null;
        }
    }

    /** LivingEntity.updateFallFlyingMovement: how a glider's speed changes in one tick, with no input. */
    private static Vec3 glideMovement(BodyMotion motion, Vec3 delta) {
        float pitch = motion.xRot * ((float) Math.PI / 180.0F);
        float yaw = -motion.yRot * ((float) Math.PI / 180.0F);
        Vec3 look = new Vec3(Mth.sin(yaw) * Mth.cos(pitch), -Mth.sin(pitch), Mth.cos(yaw) * Mth.cos(pitch));
        double flat = Math.sqrt(look.x * look.x + look.z * look.z);
        double speed = delta.horizontalDistance();
        double lift = Mth.square(Math.cos(pitch));
        delta = delta.add(0.0, -0.08 * (1.0 - lift * 0.75), 0.0);
        if (delta.y < 0.0 && flat > 0.0) {
            double d = delta.y * -0.1 * lift;
            delta = delta.add(look.x * d / flat, d, look.z * d / flat);
        }
        if (pitch < 0.0F && flat > 0.0) {
            double d = speed * (-Mth.sin(pitch)) * 0.04;
            delta = delta.add(-look.x * d / flat, d * 3.2, -look.z * d / flat);
        }
        if (flat > 0.0) {
            delta = delta.add((look.x / flat * speed - delta.x) * 0.1, 0.0,
                    (look.z / flat * speed - delta.z) * 0.1);
        }
        return delta.multiply(0.99, 0.98, 0.99);
    }

    /** Entity.collideBoundingBox: the part of {@code delta} the body gets to move, blocked by the blocks of the real world. */
    private static Vec3 collideWithTheWorld(ClientLevel level, AABB box, Vec3 delta) {
        if (delta.lengthSqr() < 1.0E-7) {
            return delta;
        }
        AABB swept = box.expandTowards(delta);
        List<VoxelShape> shapes = new ArrayList<>(level.getEntityCollisions(null, swept));
        for (VoxelShape shape : level.getBlockCollisions(null, swept)) {
            shapes.add(shape);
        }
        Vec3 moved = Vec3.ZERO;
        for (Direction.Axis axis : Direction.axisStepOrder(delta)) {
            double d = delta.get(axis);
            if (d == 0.0) {
                continue;
            }
            double e = Shapes.collide(axis, box.move(moved), shapes, d);
            moved = moved.with(axis, e);
        }
        return moved;
    }

    // Vanilla disconnects with invalid_player_movement when the current teleport
    // is acknowledged twice (awaitingPositionFromClient is already null).
    public static boolean rejectTeleportConfirmation(Connection connection, Integer previous, int id) {
        SandboxSession session = POOL.active();
        boolean real = session != null && session.realConnection == connection;
        boolean returned = returnedConnection.get() == connection && System.nanoTime() < returnGuardUntil;
        if (!real && !returned) return false;
        boolean replay=real&&session.returning&&session.sourcePermit(connection)!=Permit.RETURN_TELEPORT;
        if (replay || previous != null && previous == id) {
            OlelandClient.LOGGER.warn("Sandbox: suppressed teleport confirmation id={} previous={} restoring={}", id, previous, replay);
            return true;
        }
        OlelandClient.LOGGER.info("Sandbox: real teleport confirmation id={} afterReturn={}", id, returned);
        return false;
    }

    // Final event-loop check, after routing and any changes made by other send hooks.
    public static boolean rejectWireMove(Connection connection, Packet<?> packet) {
        if (!(packet instanceof ServerboundMovePlayerPacket move)) return false;
        SandboxSession session = POOL.active();
        boolean returned = returnedConnection.get() == connection && System.nanoTime() < returnGuardUntil;
        if (!returned && (session == null || session.realConnection != connection)) return false;
        double x = move.getX(0), y = move.getY(0), z = move.getZ(0);
        float yaw = move.getYRot(0), pitch = move.getXRot(0);
        if (!validBodyPose(x, y, z, yaw, pitch) || Math.abs(x) > 3.0E7 || Math.abs(z) > 3.0E7 || Math.abs(y) > 2.0E7) {
            OlelandClient.LOGGER.warn("Sandbox: rejected out-of-range wire move {},{},{} yaw={} pitch={}", x, y, z, yaw, pitch);
            return true;
        }
        if (returned && movesToTrace > 0) {
            movesToTrace--;
            OlelandClient.LOGGER.info("Sandbox: return move position={} rotation={} ground={} yaw={} pitch={} xyz={},{},{}",
                    move.hasPosition(), move.hasRotation(), move.isOnGround(), yaw, pitch, x, y, z);
        }
        return false;
    }

    private static boolean validBodyPose(double x, double y, double z, float yaw, float pitch) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Float.isFinite(yaw) && Float.isFinite(pitch);
    }

    /** Sends the real server the body's word that it still stands, as vanilla's client does when it has not moved for a second. */
    private void sayTheBodyStillStands() {
        Stance stance = body;
        Connection connection = realConnection;
        if (stance == null || connection == null || !connection.isConnected()) {
            return;
        }
        ticksSinceTheBodySpoke = 0;
        if (!validBodyPose(stance.x(), stance.y(), stance.z(), stance.yRot(), stance.xRot())) {
            OlelandClient.LOGGER.warn("Sandbox: refused invalid body position or rotation");
            return;
        }
        ServerboundMovePlayerPacket.PosRot word = new ServerboundMovePlayerPacket.PosRot(
                stance.x(), stance.y(), stance.z(), stance.yRot(), stance.xRot(), stance.onGround(), stance.horizontalCollision());
        standingWord = word;
        // The ordinary way to the real server, so a packet aggregator packs it too, with its stream in step.
        connection.send(word);
        idleMovesSentToTheRealServer++;
    }

    /** How many times the real server has been told, on the body's behalf, that it still stands where it was left; for the self-test. */
    public int idleMovesToTheRealServer() {
        return idleMovesSentToTheRealServer;
    }

    // ---------------------------------------------------------------- chat

    /**
     * Whether a chat message typed in the sandbox goes to the sandbox: sent unsigned, for the real
     * server's chain of signatures is not spent on the sandbox's chat.
     */
    public static boolean chatToTheSandbox(ClientPacketListener listener, String message) {
        SandboxSession active=POOL.active();
        if(active!=null&&active.real==listener&&active.sourcePermit(listener.getConnection())==Permit.NONE
                &&(active.returning||physicalListener(listener.getConnection())!=listener
                ||!listener.getConnection().isConnected()&&!active.detachedLocalCurrent()))return true;
        SandboxSession session=forTheSandbox(listener);
        if (session == null) {
            return false;
        }
        session.say(false, message);
        return true;
    }

    /** The same for a command: sent as vanilla sends one without arguments to sign. */
    public static boolean commandToTheSandbox(ClientPacketListener listener, String command) {
        SandboxSession session = POOL.active();
        if(session!=null&&session.real==listener&&session.sourcePermit(listener.getConnection())==Permit.NONE
                &&(session.returning||physicalListener(listener.getConnection())!=listener
                ||!listener.getConnection().isConnected()&&!session.detachedLocalCurrent()))return true;
        // A user can type immediately after asking to enter, before login and snapshot capture.
        if (session != null && session.localSave && session.real == listener && !session.inCharge()) {
            if (!session.returning) session.say(true, command);
            return true;
        }
        session = forTheSandbox(listener);
        if (session == null) return false;
        session.say(true, command);
        return true;
    }

    /**
     * Says it to the sandbox: at once when it is in charge, and kept while the player is on the way in.
     * Kept as the words and not as the packet, for on the way in it is not settled which server they
     * are for: should the sandbox not be entered after all, the real server gets them the way vanilla
     * would have sent them.
     */
    private void say(boolean command, String words) {
        var client=Minecraft.getInstance();
        if(!client.isSameThread()){
            client.execute(()->{if(POOL.active()==this&&!returning&&physicalListener(realConnection)==real
                    &&displayTarget(client)==NativeDisplayDriver.Target.ORIGINAL)say(command,words);});
            return;
        }
        if(!realConnection.isConnected()&&(!detachedLocalCurrent()
                ||displayTarget(client)!=NativeDisplayDriver.Target.ORIGINAL))return;
        if(command&&CommandRoute.clientOnly(words)){OlelandClient.executeLocalCommand(real,words);return;}
        if (command && CommandRoute.leaves(words,nativeCommandRoots(words))) {
            // design.md: /stop typed in the sandbox is taken as leaving the sandbox. Neither the real
            // server nor the sandbox's own server is stopped by it, and the client stays connected.
            OlelandClient.LOGGER.info("Sandbox: command /{} is taken as leaving the sandbox; no server is stopped", words);
            notifyLocal(Component.translatable("oleland.message.stop_leaves"));
            SandboxManager.requestReturn();
            return;
        }
        if (handoff.holding() || awaitingInitialRefresh || command && localSave && !display.visible()) {
            outbox.text(command, words);
            return;
        }
        if (sayToTheReal(command, words)) {
            return;
        }
        Connection local = link.wire();
        if (local != null) {
            local.send(command ? new ServerboundChatCommandPacket(words) : chatPacket(words));
        }
    }

    /**
     * Sends what the player said to the real server as the real player, when a sync setting asks for
     * it: chat when server chat is synced, and a command when server commands are synced and the real
     * player is allowed to use it. Administrator commands the real player may not use are filtered out:
     * they stay local to the sandbox.
     *
     * @return whether it went to the real server
     */
    private boolean sayToTheReal(boolean command, String words) {
        // Once explicitly detached all ordinary commands and chat belong to the
        // committed local server even if the source sync settings were enabled.
        if(detachedLocalCurrent())return false;
        var roots=command?nativeCommandRoots(words):List.<String>of();
        boolean carpet=command&&link.play()!=null&&link.play().getCommands().getRoot().getChild("player")!=null
                &&net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("carpet");
        var route=CommandRoute.resolve(command,words,roots,forwardCommands(),OlelandConfig.chatSync(),
                carpet,()->commandMayGoToTheRealServer(words));
        switch(route){
            case CLIENT_ONLY -> {OlelandClient.executeLocalCommand(real,words);return true;}
            case LEAVE -> {notifyLocal(Component.translatable("oleland.message.stop_leaves"));SandboxManager.requestReturn();return true;}
            case LOCAL -> {return false;}
            case FILTERED -> {
                filteredAdminCommands++;
                OlelandClient.LOGGER.info("Sandbox: command /{} is filtered as an administrator command and stays local",words);
                return false;
            }
            case REMOTE_CHAT -> {
                if(!withSource(Permit.SOURCE_CALLBACK,()->real.sendChat(words)))return true;
                return true;
            }
            case REMOTE_ONLY,REMOTE_AND_MIRROR -> {
                commandFeedbackUntilNanos=System.nanoTime()+COMMAND_FEEDBACK_NANOS;
                mappedRealCommands++;
                if(!withSource(Permit.SOURCE_CALLBACK,()->real.sendCommand(words)))return true;
                if(route==CommandRoute.Action.REMOTE_AND_MIRROR)mirrorTheCommandInTheSandbox(words);
                return true;
            }
        }
        return false;
    }

    /** Parsed redirect roots of the sandbox's actual native command tree. No
     * synthetic parser or remote permission assumption substitutes for this. */
    private List<String> nativeCommandRoots(String words){
        var listener=link.play();
        if(listener==null)return List.of();
        try{
            var tree=listener.getCommands();
            var parsed=tree.parse(CommandRoute.text(words),listener.getSuggestionsProvider());
            if(!parsed.getExceptions().isEmpty()||parsed.getReader().canRead())return List.of();
            var roots=new ArrayList<String>();
            for(var part=parsed.getContext();part!=null;part=part.getChild()){
                // Only contexts redirected to the actual dispatcher root start a command.
                // execute as/if/at continuations themselves are not terminal command roots.
                if(part.getRootNode()==tree.getRoot()&&!part.getNodes().isEmpty())
                    roots.add(part.getNodes().getFirst().getNode().getName());
            }
            return List.copyOf(roots);
        }catch(RuntimeException unavailable){return List.of();}
    }

    /**
     * Whether the real player is allowed to send this command: it parses fully against the real
     * server's original command tree (with the commands client mods added to it) and every node it
     * goes through may be used by the real connection's suggestion source. Commands only the sandbox
     * server gives its operator (such as /op, /gamemode, /setblock on a server where the real player is
     * not an operator) fail here and are filtered out of the mapping.
     */
    private boolean commandMayGoToTheRealServer(String command) {
        CommandDispatcher<ClientSuggestionProvider> tree = realCommands;
        if (tree == null) {
            tree = real.getCommands();
        }
        String text = command.startsWith("/") ? command.substring(1) : command;
        ClientSuggestionProvider source = real.getSuggestionsProvider();
        try {
            ParseResults<ClientSuggestionProvider> parsed = tree.parse(text, source);
            if (!parsed.getExceptions().isEmpty() || parsed.getReader().canRead()) {
                return false;
            }
            if (parsed.getContext().getNodes().isEmpty()) {
                return false;
            }
            for (ParsedCommandNode<ClientSuggestionProvider> node : parsed.getContext().getNodes()) {
                if (!node.getNode().canUse(source)) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    /** A chat message as vanilla sends one without a signature. */
    private static ServerboundChatPacket chatPacket(String message) {
        return new ServerboundChatPacket(message, Instant.now(), 0L, null,
                new LastSeenMessages.Update(0, new BitSet(), LastSeenMessages.Update.IGNORE_CHECKSUM));
    }

    private void mirrorTheCommandInTheSandbox(String command) {
        String text=CommandRoute.text(command);
        SandboxServer started = server;
        if (started == null) {
            return;
        }
        enqueueNative(started,() -> {
            if (returning || server != started) {
                return;
            }
            try {
                ServerPlayer player = theSandboxPlayer(started);
                CommandSourceStack source = player.createCommandSourceStack().withSuppressedOutput();
                Stance stance = body;
                if (stance != null) {
                    // The real command runs where the frozen real body is, not where the sandbox player
                    // walked to. Relative coordinates and the command's default position must agree.
                    source = source.withPosition(new Vec3(stance.x(), stance.y(), stance.z()))
                            .withRotation(new Vec2(stance.xRot(), stance.yRot()));
                }
                started.getCommands().performPrefixedCommand(source, text);
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.warn("Sandbox: its server could not mirror the real command /{}", text, failure);
            }
        });
    }

    /** The session that speaks for the sandbox when the client says something through {@code listener}. */
    private static SandboxSession forTheSandbox(ClientPacketListener listener) {
        SandboxSession session = POOL.active();
        return session!=null&&listener==session.real&&session.sourcePermit(listener.getConnection())==Permit.NONE
                &&physicalListener(listener.getConnection())==listener&&!session.returning
                &&(listener.getConnection().isConnected()||session.detachedLocalCurrent())
                &&(session.inCharge()||session.handoff.holding())&&session.link.wire()!=null ? session : null;
    }

    private void cancelHold() {
        handoff.abort();
        resolveInput(false);
    }

    private int resolveInput(boolean commit) {
        Connection target = commit ? link.wire() : realConnection;
        return outbox.resolve(commit, packet -> {
            if(target==null||!target.isConnected())return;
            if(commit)target.send(packet);
            else if(!localSave)withSource(Permit.CANCELLED_REMOTE_INPUT,()->target.send(packet));
        }, text -> {
            if (target == null || !target.isConnected()) return;
            if (!commit) {
                // A failed handoff must not leak an Oleland local action or a
                // protected stop command back to the original server.
                if(text.command()&&(CommandRoute.clientOnly(text.words())
                        ||CommandRoute.leaves(text.words(),nativeCommandRoots(text.words()))))return;
                if(!localSave)withSource(Permit.CANCELLED_REMOTE_INPUT,()->{
                    if(text.command())real.sendCommand(text.words());else real.sendChat(text.words());
                });
            } else if (!sayToTheReal(text.command(), text.words())) {
                target.send(text.command() ? new ServerboundChatCommandPacket(text.words()) : chatPacket(text.words()));
            }
        });
    }

    // ---------------------------------------------------------------- the sandbox server's side

    /**
     * Starts the player the sandbox's server has just made for the client under the client's id, so
     * that nothing the server says of its own player can be taken for another entity's. Called on the
     * server's thread, before anything on the server knows the player. What they carry and how they
     * are comes when they are taken in, see {@link #takeThePlayerIn}.
     */
    public static boolean startThePlayer(MinecraftServer server, Connection accepted, ServerPlayer player) {
        if(!(server instanceof SandboxServer started))return true; // ordinary native or other independent server
        SandboxSession session=ofServer(started);
        if(session==null||!started.isSameThread())return false;
        Connection client=session.link.wire();
        var identity=new net.minecraft.server.players.NameAndId(player.getGameProfile());
        if(!session.world.admission.admit(client,accepted,identity.id(),identity.name(),
                nativeMemoryPeers(client,accepted),session.world.current()&&session.sourceAdmissionCurrent()))return false;
        player.setId(session.playerId);
        return true;
    }

    private boolean sourceAdmissionCurrent(){
        return !returning&&world.sourceCurrent();
    }

    private boolean detachedLocalCurrent(){
        return world.admission.stage()==NativeHostAdmission.Stage.DETACHED&&!returning&&remoteFailure!=null
                &&POOL.active()==this&&entryReady()&&world.nativeAuthorityCurrent();
    }

    // Compare actual concurrently bound native LocalChannel endpoints in both directions.
    // No screen, logical username, remote original-server address or current global user proves the pair.
    static boolean nativeMemoryPeers(Connection client,Connection server){
        if(client==null||server==null||client==server||!client.isMemoryConnection()||!server.isMemoryConnection())return false;
        var a=((Wire)client).oleland$nativeChannel();
        var b=((Wire)server).oleland$nativeChannel();
        return a instanceof io.netty.channel.local.LocalChannel&&b instanceof io.netty.channel.local.LocalChannel
                &&a!=b&&a.parent()==null&&b.parent() instanceof io.netty.channel.local.LocalServerChannel
                &&a.isActive()&&b.isActive()&&a.localAddress()!=null&&a.remoteAddress()!=null
                &&a.localAddress().equals(b.remoteAddress())&&a.remoteAddress().equals(b.localAddress());
    }

    private boolean ownsHost(SandboxServer started,ServerPlayer player){
        if(started!=server||player==null||player.connection==null)return false;
        Connection accepted=world.admission.admittedServer();
        var identity=new net.minecraft.server.players.NameAndId(player.getGameProfile());
        return accepted!=null&&accepted.isConnected()&&physicalListener(accepted)==player.connection
                &&world.admission.ownsHost(link.wire(),accepted,identity.id(),identity.name(),world.nativeHostPeer(),
                        sourceAdmissionCurrent(),!returning&&world.sourceLost(),world.activeDisplayCurrent());
    }

    private ServerPlayer hostPlayer(SandboxServer started){
        if(started!=server||world.admission.admittedServer()==null)return null;
        var player=started.getPlayerList().getPlayer(world.admission.profile().id());
        return ownsHost(started,player)?player:null;
    }

    /** The session whose sandbox runs on {@code server}: the one asked for, or the one made ready. */
    public static SandboxSession ofServer(MinecraftServer server) {
        return server == null ? null : POOL.find(candidate -> candidate.server == server);
    }

    /**
     * The sandbox's clock and its weather are made the screen's as of now, without a word to anyone.
     * They were given the screen's at the key; the real server's went on until the sandbox was in
     * charge, a few ticks, and the sandbox's server would set them back with its next word. On the
     * client's thread.
     */
    private void alignTheWorld() {
        Minecraft mc = Minecraft.getInstance();
        long gameTime = mc.level.getGameTime();
        long dayTime = mc.level.getDayTime();
        float rain = screenState.rain();
        float thunder = screenState.thunder();
        SandboxServer started=server;
        enqueueNative(started,() -> {
            ServerLevel level=started.sandboxLevel();
            ServerLevelData data = (ServerLevelData) level.getLevelData();
            data.setGameTime(gameTime);
            data.setDayTime(dayTime);
            if (level.canHaveWeather()) {
                level.setRainLevel(rain);
                level.setThunderLevel(thunder);
            }
        });
    }

    /**
     * Once per client tick: whether the rain and the thunder on the screen have moved, and which way.
     * A client level is told its rain as one value ({@code Level.setRainLevel} sets what was and what
     * is to the same), so the only way to know which way it is going is to have seen it go there.
     */
    private static void watchTheWeather() {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            RecentBlockChanges.changeLevel(null);
            weatherLevel = null;
            return;
        }
        LevelAccessor levels = (LevelAccessor) level;
        float rain = levels.oleland$rainLevel();
        float thunder = levels.oleland$thunderLevel();
        if (level != weatherLevel) {
            // Another world: nothing has been seen moving in it.
            RecentBlockChanges.changeLevel(level);
            weatherLevel = level;
            screenRainMoved = false;
            screenThunderMoved = false;
        } else {
            if (rain != screenRain) {
                screenRainMoved = true;
                screenRainGoesUp = rain > screenRain;
            }
            if (thunder != screenThunder) {
                screenThunderMoved = true;
                screenThunderGoesUp = thunder > screenThunder;
            }
        }
        screenRain = rain;
        screenThunder = thunder;
    }

    /**
     * What changed in the inventory since the loadout was taken, at the key, is given to the sandbox's
     * player now, as the creative inventory gives it. The sandbox's server started its player with what
     * the client had then, and is telling the client so.
     */
    private void catchUpInventory(LocalPlayer player) {
        PlayerLoadout taken = loadout;
        Connection local = link.wire();
        if (taken == null || local == null) {
            return;
        }
        for (int slot = 0; slot < taken.items().size(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!taken.sameItem(slot, stack)) {
                local.send(new ServerboundSetCreativeModeSlotPacket(PlayerLoadout.menuSlot(slot), stack.copy()));
            }
        }
        int selected = player.getInventory().getSelectedSlot();
        if (selected != taken.selectedSlot()) {
            local.send(new ServerboundSetCarriedItemPacket(selected));
        }
    }

    // ---------------------------------------------------------------- leaving

    /**
     * Gives this sandbox up without its ever having been in charge: its server stops in the background,
     * and nothing of the client has to be undone. The player played the real world all along, so what
     * was kept of what they sent goes on to the real server.
     */
    private void giveUp() {
        nativeWork.retire();
        world.admission.retire();
        returning = true;
        display.close();
        Minecraft current=Minecraft.getInstance();
        if(displayTarget(current)!=NativeDisplayDriver.Target.ORIGINAL) outbox.discard();
        makingMirrors = false;
        makingLateMirrors = false;
        discardTakeInRuntimeState();
        endAsking();
        // A real server that is gone cannot be handed what the player said while the sandbox was prepared.
        cancelHold();
        server = null;
        boolean ownedActive = POOL.active() == this;
        try {
            link.retire(local -> {
                try { local.disconnect(Component.literal("Leaving the sandbox")); }
                finally { if (ownedActive) restoreCurrentAddon(local); }
            });
        } finally {
            retire(System.nanoTime());
            if (ownedActive) POOL.releaseActive(this);
        }
    }

    private void restoreCurrentAddon(Connection retiring) {
        var mc=Minecraft.getInstance();
        if (!mc.isSameThread()) { mc.execute(()->restoreCurrentAddon(retiring)); return; }
        var current=mc.getConnection();
        FabricNetworking.restore(current!=null && !CONNECTIONS.isLocal(current.getConnection())?current:null,retiring);
    }

    /** No saved body, deferred packet or synthetic input may be replayed into a successor view.
     * If only the body/controller changed, the original world still owns its captured terrain,
     * but entity IDs and player-relative packets no longer have proven ownership. Never reconnect
     * or overwrite that player. Report the limited restore rather than declaring a full return. */
    private void leaveReplacedDisplay(NativeDisplayDriver.Target target) {
        nativeWork.retire();
        world.admission.retire();
        returning=true;
        outbox.discard();
        if (target==NativeDisplayDriver.Target.ORIGINAL_WORLD_ONLY) {
            if (undo!=null) attempt(()->undo.restoreTerrainOnly(()->displayTarget(Minecraft.getInstance())!=NativeDisplayDriver.Target.DIFFERENT_WORLD),"restore original terrain without touching replacement player/entities");
            attempt(this::putTheRealCommandsBack,"restore commands to unchanged source listener");
        }
        if (deferred!=null) deferred.clear();
        nextWorld.clear(); keptTransfer=null; afterTakeOver.clear(); early.clear(); mirrors=null;
        OlelandClient.LOGGER.warn("Sandbox: view replaced ({}); did not replay the old body or packets", target);
        giveUp();
        if (target==NativeDisplayDriver.Target.ORIGINAL_WORLD_ONLY)
            notifyLocal(Component.translatable("oleland.message.server_data_not_restored"));
    }

    /**
     * Leaves the sandbox. What the sandbox changed is undone and the player is the body again, both
     * between two ticks; what the real server sent in the meantime is handed over; the sandbox's server
     * stops in the background and its world is removed once it has, see {@link #finishStopping()}.
     */
    public void returnToRemote() {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(this::returnToRemote);
            return;
        }
        if (returning || POOL.active() != this) {
            return;
        }
        if (!mc.isRunning()) {
            // Closing the window must not wait for anything.
            shutdown();
            return;
        }
        if (!display.visible()) {
            if (displayTarget(mc)!=NativeDisplayDriver.Target.ORIGINAL) outbox.discard();
            giveUp();
            return;
        }
        var destination=display.returning(mc.getConnection(),mc.level,mc.player,mc.gameMode);
        if(destination!=NativeDisplayDriver.Target.ORIGINAL) {
            leaveReplacedDisplay(destination);
            return;
        }
        var lease=display.restoration(()->displayTarget(mc));
        long exitStarted = System.nanoTime();
        nativeWork.retire();
        world.admission.retire();
        returning = true;
        SandboxEdges.refresh(mc, snapshot, false);
        discardTakeInRuntimeState();
        endAsking();
        boolean clean = true;
        long restored = exitStarted;
        try {
            clean &= attempt(lease,() -> {
                LocalPlayer player = mc.player;
                // A container the sandbox opened is closed on the client only: the real server has none to close.
                if (player.containerMenu != player.inventoryMenu) {
                    player.clientSideCloseContainer();
                }
                if(!lease.getAsBoolean())return;
                mc.gameMode.stopDestroyBlock();
                if(!lease.getAsBoolean())return;
                // 沙盒里骑的生物带不出去：沙盒新建的离开时会被移除（移除会顺带 stopRiding，并留下 60 拍
                // boardingCooldown），真世界的镜像则会让客户端出去后仍“坐”在那只真实生物上，视角跟着它走。
                // 先下来；真实身体骑的是什么，由 PlayerState.restore 放回去。
                if (player.isPassenger()) {
                    player.stopRiding();
                }
                if (lease.getAsBoolean() && entryCenter != null) mc.level.getChunkSource().updateViewCenter(entryCenter.x, entryCenter.z);
            }, "prepare the real world cache for restoration");
            clean &= attempt(lease,()->undo.restore(lease), "restore changed chunks and remove sandbox-only entities");
            EntityMirrors given = mirrors;
            mirrors = null;
            clean &= attempt(lease,() -> {
                if (given != null) {
                    // The entities of the real world as the screen had them when the sandbox took over, before
                    // the player is put back in one of them: being put back among the level's takes them out of what they rode.
                    int back = given.restore(levelAtSnapshot,lease);
                    OlelandClient.LOGGER.info("Sandbox: {} put back as they were on leaving{}, {} ms after leaving was asked for",
                            given.size(), back == 0 ? "" : ", " + back + " of them back among the level's", millisSince(exitStarted));
                }
            }, "restore the real world's entity mirrors");
            clean &= attempt(lease,() -> playerState.restore(mc,lease), "restore the player's saved state");
            clean &= attempt(lease,() -> {
                LocalPlayer player = mc.player;
                // 关界面放在恢复玩家之后：玩家若正半死不活（血量 0），setScreen(null) 会再造一个死亡界面。
                if (mc.screen != null) {
                    mc.setScreen(null);
                }
                if(!lease.getAsBoolean())return;
                if (screenState != null) {
                    // The weather and the difficulty of the screen are what they were when the sandbox took
                    // over; what the real server said of them since comes with its kept packets, next.
                    screenState.restore(mc.level);
                }
                // The body: where it stood and where it looked when the sandbox took over. The way of
                // looking is set apart from the place: vanilla's absSnapTo with it takes the angle modulo
                // 360°, and a player who has turned three times looks at 400°.
                if(!lease.getAsBoolean())return;
                player.absSnapTo(body.x(), body.y(), body.z());
                player.setYRot(body.yRot());
                player.yRotO = body.yRot();
                player.setXRot(body.xRot());
                player.xRotO = body.xRot();
                player.setYHeadRot(body.yHeadRot());
                player.yHeadRotO = body.yHeadRot();
                player.setYBodyRot(body.yBodyRot());
                player.yBodyRotO = body.yBodyRot();
                player.setOnGround(body.onGround());
                player.horizontalCollision = body.horizontalCollision();
                // Idle updates and mapped teleports both report the entire stance.
                // Restore before replay so fresh corrections from the real server win.
                MoveBaseline baseline = idleMovesSentToTheRealServer == 0 && mappedRealTeleports == 0
                        ? realMoveBaseline
                        : new MoveBaseline(body.x(), body.y(), body.z(), body.yRot(), body.xRot(),
                                body.onGround(), body.horizontalCollision(), ticksSinceTheBodySpoke);
                baseline.restore((LocalPlayerInputAccessor) player);
                player.setDeltaMovement(0, body.onGround() ? restingVelocityY : 0, 0);
            }, "put the player and the world back");
            restored = System.nanoTime();
            // From here on what the client sends goes to the real server again, and its commands are
            // the real server's, as they were before the sandbox.
            display.close();
            makingMirrors = false;
            makingLateMirrors = false;
            standingWord = null;
            pendingRealTeleport = null;
            terrainHandoff.close();
            commandFeedbackUntilNanos = 0L;
            terrainPatches.clear();
            caughtUpBlocksOnTheWayIn.clear();
            caughtUpBlockEntitiesOnTheWayIn.clear();
            afterTakeOver.clear();
            // This only removes our own dispatcher from this exact listener.
            putTheRealCommandsBack();
        } finally {
            server = null;
            try {
                link.retire(local -> {
                    try { local.disconnect(Component.literal("Leaving the sandbox")); }
                    finally { restoreCurrentAddon(local); }
                });
            } finally { retire(exitStarted); }
        }
        int handedOver = deferred.size();
        // The real server's last word of the time is as old as the sandbox is long since it came. Handed
        // over as it was, the clock would go back by as much and be set right only with the server's next
        // word, up to 19 ticks later. It is handed over as of now, and the clock goes on.
        long waited = timeKeptAtTick < 0 ? 0L : ticks - timeKeptAtTick;
        boolean noWordOfTheTime = timeKeptAtTick < 0;
        clean &= attempt(lease,() -> deferred.replay(packet -> {
            if(!lease.getAsBoolean() || installedNativePlay(realConnection)!=real || !realConnection.isConnected())return;
            if (packet instanceof ClientboundSetTimePacket time && deferred.lastClockObservation(time)) {
                packet = new ClientboundSetTimePacket(time.gameTime() + waited, time.dayTime() + (time.tickDayTime() ? waited : 0L),
                        time.tickDayTime());
            }
            var nativePacket=packet;
            Permit returningPermit=packet instanceof ClientboundPlayerPositionPacket?Permit.RETURN_TELEPORT:Permit.SOURCE_CALLBACK;
            if(!withSource(returningPermit,()->((Packet<ClientGamePacketListener>)nativePacket).handle(real)))
                throw new IllegalStateException("Deferred callback lost its exact original source protocol");
        }), "hand over what the real server sent in the meantime");
        if (noWordOfTheTime && screenState != null) {
            // The sandbox was shorter than the real server's interval between its words of the time. The
            // screen's clock is what it was as the sandbox took over, gone on since.
            long gone = ticks - ticksAtTakeOver;
            long gameTime = screenState.gameTime() + gone;
            long dayTime = screenState.dayTime() + (screenState.dayTimeGoes() ? gone : 0L);
            clean &= attempt(lease,() -> real.handleSetTime(new ClientboundSetTimePacket(gameTime, dayTime, screenState.dayTimeGoes())),
                    "set the clock to the real server's");
        }
        deferred.clear();
        Early after = keptTransfer;
        keptTransfer = null;
        undo.reportIfIncomplete();
        LocalPlayer restoredPlayer = mc.player;
        if (lease.getAsBoolean() && restoredPlayer != null && restoredPlayer.level() == levelAtSnapshot && body != null) {
            Vec3 velocity = restoredPlayer.getDeltaMovement();
            if (!Double.isFinite(velocity.lengthSqr())) {
                restoredPlayer.setDeltaMovement(Vec3.ZERO);
                OlelandClient.LOGGER.warn("Sandbox: cleared non-finite velocity after replay");
            }
            if (!validBodyPose(restoredPlayer.getX(), restoredPlayer.getY(), restoredPlayer.getZ(),
                    restoredPlayer.getYRot(), restoredPlayer.getXRot())
                    && validBodyPose(body.x(), body.y(), body.z(), body.yRot(), body.xRot())) {
                restoredPlayer.absSnapTo(body.x(), body.y(), body.z(), body.yRot(), body.xRot());
                OlelandClient.LOGGER.warn("Sandbox: restored body pose after non-finite replay");
            }
        }
        // A mod changed the native view during a restoration step or a deferred packet. Local
        // transport teardown above is unconditional; no old pose, input window, queued transfer,
        // disconnect screen or protocol callback may be installed into the successor.
        if(!lease.getAsBoolean()) {
            nextWorld.clear();keptTransfer=null;outbox.discard();
            POOL.releaseActive(this);lastExitNanos=System.nanoTime()-exitStarted;
            OlelandClient.LOGGER.warn("Sandbox: native return ownership changed during a callback; stopped restoring the outgoing view");
            return;
        }
        movesToTrace = 4;
        returnedConnection = new WeakReference<>(realConnection);
        returnGuardUntil = System.nanoTime() + 5_000_000_000L;
        if(blockedReturnMoves.get()!=0)
            OlelandClient.LOGGER.info("Sandbox: discarded {} camera moves while restoring the body",blockedReturnMoves.get());
        if (!POOL.releaseActive(this)) throw new IllegalStateException("Lost active sandbox during return");
        lastExitNanos = System.nanoTime() - exitStarted;
        OlelandClient.LOGGER.info("Sandbox left in {} ms in all: the player and the world back after {} ({}), {} packets of the real server handed over"
                        + " ({} came in while the sandbox was in charge; queue peak {})", lastExitNanos / 1_000_000L, millisBetween(exitStarted, restored), undo,
                handedOver, deferred.received(), deferred.peak());
        if (!realConnection.isConnected()) {
            // The real server is gone; show why, as vanilla would after a disconnect.
            mc.disconnect(remoteDisconnectScreen, false, false);
        } else if (localFailure != null) {
            notifyLocal(Component.translatable("oleland.message.local_connection_lost", localFailure.reason()));
        }
        if (!clean) {
            // The world is back, but the server's data may not be as the server knows it. Joining again puts it right.
            notifyLocal(Component.translatable("oleland.message.server_data_not_restored"));
        }
        if (replacingWorld()) {
            // Already on the client thread. Finish this batch before vanilla reads any
            // more packets. Its respawn handler installs the destination level first.
            OlelandClient.LOGGER.info("Sandbox: handing {} world-change packets to vanilla in order", nextWorld.size());
            while (!nextWorld.isEmpty() && realConnection.isConnected() && mc.getConnection() == real) {
                Early entry = nextWorld.removeFirst();
                if(!playbackSource(entry)) {
                    OlelandClient.LOGGER.info("Sandbox: source protocol changed; did not replay retired PLAY callbacks");
                    break;
                }
            }
            nextWorld.clear();
        } else if (after != null) {
            mc.execute(()->{if(lease.getAsBoolean())playbackSource(after);});
        }
    }

    // ---------------------------------------------------------------- once per tick

    /**
     * Drives the sandbox that is asked for, and the one being made ready; sees to the servers of
     * sandboxes that stop in the background; and sees to it that there is one made ready.
     */
    /** Whether the list of what a vehicle carries has the player among it, riding what they ride on the screen. */
    private boolean saysThePlayerRides(ClientboundSetPassengersPacket passengers) {
        LocalPlayer player = Minecraft.getInstance().player;
        Entity vehicle = player == null ? null : player.getVehicle();
        if (vehicle == null || passengers.getVehicle() != vehicle.getId()) {
            return false;
        }
        for (int passenger : passengers.getPassengers()) {
            if (passenger == player.getId()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The sandbox's server did not say in {@link #MOUNT_WAIT_TICKS} that its player rides what the player
     * rides on the screen: on that server nobody is riding, and nothing would ever move them. They are
     * taken off there too then.
     */
    private void seeWhetherTheSandboxHasThemRiding() {
        if (!awaitingMount || ticks - ticksAtTakeOver < MOUNT_WAIT_TICKS) {
            return;
        }
        awaitingMount = false;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && player.isPassenger()) {
            OlelandClient.LOGGER.warn("Sandbox: its server did not say in {} ticks that its player rides {}; the player is taken off on the screen",
                    MOUNT_WAIT_TICKS, player.getVehicle());
            player.stopRiding();
        }
    }

    // Poll only the asynchronous launch and login boundary between ticks. No
    // snapshot, player state or packet handoff outside the normal client tick.
    private void pollLogin() {
        if (link.wire() != null || returning || display.visible() || loginFailure != null || replacingWorld()) return;
        var loading = execution;
        if (server == null ? loading == null || !loading.isDone() : !server.readyForLogin()) return;
        try {
            advance();
        } catch (RuntimeException | Error failure) {
            // The normal tick owns recovery, including abandoning a parked session.
            loginFailure = failure;
        }
    }

    /**
     * Once per frame, on the client's thread: goes on making the entities of the real world for the
     * sandbox while the player is on the way in. Called where a frame is handed to the screen.
     */
    public static void frame() {
        SandboxEdges.frame(Minecraft.getInstance());
        var owners = POOL.snapshot();
        SandboxSession waiting = owners.warm();
        if (waiting != null) waiting.pollLogin();
        SandboxSession opening = owners.active();
        if (opening != null) opening.pollLogin();
        SandboxSession session = opening;
        if (session == null || session.returning || session.displayTarget(Minecraft.getInstance())!=NativeDisplayDriver.Target.ORIGINAL) {
            return;
        }
        if (session.makingMirrors) {
            session.makeTheMirrors();
        }
        if (session.makingLateMirrors) {
            session.makeTheLateMirrors();
        }
        if(session.initialPlaying)session.drainInitialPlayback();
    }

    public static void tick() {
        SandboxEdges.tick(Minecraft.getInstance());
        Neb.eachTick();
        watchTheWeather();
        Servux.tick();
        SandboxSession session = POOL.active();
        if (session!=null && !session.returning && session.displayTarget(Minecraft.getInstance())!=NativeDisplayDriver.Target.ORIGINAL) {
            SandboxManager.requestReturn();
            return;
        }
        if (session != null && session.replacingWorld()) return;
        if (session != null && !session.returning) {
            session.ticks++;
            session.advance();
            if (session.makingMirrors && System.nanoTime() - session.lastMirrorMakingNanos > MIRROR_MAKING_NO_FRAME_NANOS) {
                // No frame has come for a while, the window not being drawn: the work goes on in the tick
                // instead, so that the way in does not run out of time.
                session.makeTheMirrors();
            }
            if (session.makingLateMirrors
                    && System.nanoTime() - session.lastLateMirrorMakingNanos > MIRROR_MAKING_NO_FRAME_NANOS) {
                session.makeTheLateMirrors();
            }
            if(session.initialPlaying&&System.nanoTime()-session.lastInitialPlayback>MIRROR_MAKING_NO_FRAME_NANOS)
                session.drainInitialPlayback();
            session.completeInitialRefresh();
            session.keepTheRealServerHearingOfTheBody();
            session.payWhatTheModsWaitFor();
            session.seeWhetherTheSandboxHasThemRiding();
            session.maybeFinishRealTeleport();
            session.importTeleportMobs();
            ToldInFull asking = session.told;
            if (asking != null && session.remoteFailure == null) {
                asking.askOn();
            }
        }
        SandboxSession ready = POOL.warm();
        if (ready != null && !ready.returning) {
            try {
                ready.advance();
            } catch (RuntimeException | Error failure) {
                // Nothing of it reached the player. Another is made ready later, or not, see keepOneParked.
                if (POOL.releaseWarm(ready)) {
                    ready.giveUp();
                    parkingFailed(ready.real, failure);
                }
            }
        }
        finishStopping();
        keepOneParked();
    }

    /**
     * At the end of every tick of every server in this game, see Fabric's {@code ServerTickEvents}. The
     * sandbox's server says where its player is once they are settled, see {@link #sayWhenSettled}; for
     * any other server there is nothing to do. Called on that server's thread.
     */
    public static void serverTicked(MinecraftServer server) {
        SandboxSession open = POOL.active();
        var localInputs = open == null ? null : open.integrated;
        if (localInputs != null && !open.returning) localInputs.atTickEnd(server);
        SandboxSession session = ofServer(server);
        if (session == null) {
            return;
        }
        SandboxServer started = session.server;
        if (started != null && started == server) started.viaBlocks.tick();
        if (started == server && session.inCharge() && (session.takingInFrozen || session.awaitingInitialRefresh)
                && session.takingInFreezeDeadlineNanos != 0L
                && System.nanoTime() > session.takingInFreezeDeadlineNanos) {
            if(session.awaitingInitialRefresh){
                // A stalled client must not release a partial initial phase or deliver held edits.
                session.takingInFreezeDeadlineNanos=0L;
                Minecraft.getInstance().execute(()->{
                    if(POOL.active()==session&&!session.returning&&session.awaitingInitialRefresh){
                        session.loginFailure=new IllegalStateException("Initial native refresh or client playback stalled");
                        SandboxManager.requestReturn();
                    }
                });
            }else{
                OlelandClient.LOGGER.error(
                        "Sandbox: the takeover refresh did not finish in time; its frozen simulation is being released");
                session.releaseFrozenSimulation(started);
            }
        }
        if (session.handoff.loading() && !session.returning) {
            session.sayWhenSettled();
        }
        if (started == server) session.sendInitialRefreshFence(started);
        ToldInFull asking = session.told;
        // Servux answers carry what the screen does not know (effects, offers, attributes, block
        // entity data). While the player is being taken in, the mirror refresh below would overwrite
        // them from the screen snapshot, so keep the answers queued until refreshAll has run.
        if (asking != null && started != null && !session.takingInFrozen) {
            asking.giveWhatWaits(started.sandboxLevel());
            if (session.remoteFailure != null) {
                asking.releaseAfterDisconnect();
            }
        }
        if (started != null && !session.returning && session.inCharge() && !session.takingInFrozen) {
            session.patchTerrainOnServer(started);
            session.traceChargeSources(started.sandboxLevel());
            session.signals.tick(session);
        }
    }

    /** On the sandbox server's thread: releases takeover freezing even on a failed/lost refresh task. */
    private void releaseFrozenSimulation(SandboxServer started) {
        try {
            if (started == server && !returning) {
                started.generator().wakeOnServerTick(started.sandboxLevel(), 2048, 4_000_000L);
            }
        } catch (RuntimeException failure) {
            OlelandClient.LOGGER.warn("Sandbox: could not wake the world while releasing takeover freezing", failure);
        } finally {
            takingInFrozen = false;
            takingInFreezeDeadlineNanos = 0L;
        }
    }

    /**
     * Runs at the start of each server tick, before any world is ticked: applies every pending
     * takeover-window block and block-entity update to chunks that have become loaded.
     */
    public static void serverStartingTick(MinecraftServer server) {
        SandboxSession session = ofServer(server);
        if (session == null || session.returning) {
            return;
        }
        SandboxServer started = session.server;
        if (started == null || server != started) {
            return;
        }
        int depth = REPLAYING_REAL_BLOCK.get();
        REPLAYING_REAL_BLOCK.set(depth + 1);
        try {
            session.flushTakeInWorldState(started);
            if (session.inCharge()) {
                session.chunkTickets.update(started.sandboxLevel(), session.snapshot, OlelandConfig.forceLoadSandbox());
            }
            ToldInFull asking = session.told;
            if (asking != null) {
                // What the real server said of the block entities of chunks that were not whole yet is
                // given to them at the start of the first tick in which they are, before they simulate.
                asking.giveToChunksLoadedSince(started.sandboxLevel());
            }
            if (!session.takingInFrozen && session.inCharge()) {
                session.flushPendingPointsOfInterest(started, POINTS_OF_INTEREST_CHUNKS_A_TICK,
                        POINTS_OF_INTEREST_BUDGET_NANOS);
                Set<Long> released = session.machines.releaseReady(asking);
                if (!released.isEmpty()) {
                    session.machines.finishMotion(released, (pos, batch) -> {
                        ServerLevel level = started.sandboxLevel();
                        BlockState state = stateIn(level, pos);
                        if (session.sandboxOwns(pos) || state == null || !state.is(Blocks.MOVING_PISTON)
                                || !(level.getBlockEntity(pos) instanceof PistonMovingBlockEntity piston)
                                || !session.machines.matchesPayload(pos, piston.getMovedState())) return;
                        var motion = (PistonMovingBlockEntityAccessor) piston;
                        if (batch == 1 && motion.oleland$progress() >= 1.0F && !piston.isRemoved()) {
                            BlockState landed = piston.getMovedState();
                            if (session.chargeFrame.isEmpty() && !landed.is(Blocks.TNT)) {
                                // At progress 1 the native ticker only finishes the stroke. A silent
                                // restore here strands adjacent dust at its pre-landing power.
                                if (!chunksBesideLoaded(level, pos.getX() >> 4, pos.getZ() >> 4)) return;
                                PistonMovingBlockEntity.tick(level, pos, state, piston);
                                landed = level.getBlockState(pos);
                            } else if (!level.setBlock(pos, landed, RESTORE_STATE)) {
                                // Charge frames already include the effects of this stroke.
                                return;
                            }
                            started.generator().noteBlockState(pos, landed);
                            started.generator().noteNeighbours(pos, level);
                        } else if (batch == 2 && motion.oleland$progress() == 0.5F) {
                            motion.oleland$setProgress(1.0F);
                        }
                    });
                    session.machines.finishSignals(released, (pos, state) -> {
                        ServerLevel level = started.sandboxLevel();
                        if (session.chargeFrame.isEmpty() || session.sandboxOwns(pos)
                                || loadedChunk(level, pos.getX() >> 4, pos.getZ() >> 4) == null) return;
                        BlockState currentState = level.getBlockState(pos);
                        // Preserve wire topology and note settings. A shape change can
                        // deliberately power a TNT block without sending a neighbour update.
                        if (!currentState.is(state.getBlock())) return;
                        BlockState corrected = state.is(Blocks.REDSTONE_WIRE)
                                ? currentState.setValue(net.minecraft.world.level.block.RedStoneWireBlock.POWER,
                                        state.getValue(net.minecraft.world.level.block.RedStoneWireBlock.POWER))
                                : currentState.setValue(net.minecraft.world.level.block.NoteBlock.POWERED,
                                        state.getValue(net.minecraft.world.level.block.NoteBlock.POWERED));
                        if (currentState != corrected && level.setBlock(pos, corrected, RESTORE_STATE)) {
                            started.generator().noteNeighbours(pos, level);
                        }
                    });
                    session.checkChargeFrame(started, released);
                    session.machines.restoreLava(started.sandboxLevel(), released);
                    session.alignChargeTrains(started.sandboxLevel(), released);
                    session.recheckReadyPistons(started.sandboxLevel());
                    // Block packets are stamped before ClientLevel advances its clock. Takeover
                    // happens at END_CLIENT_TICK, one tick later than that last packet batch.
                    started.generator().wakeMachines(started.sandboxLevel(), released, session.takeoverGameTime - 1,
                            (pos, state) -> session.sandboxOwns(pos) ? 0 : session.machines.edgeDelay(pos, state),
                            session::sandboxOwns,
                            ready -> session.machines.orderObservers(ready, session.snapshot, session::sandboxOwns));
                }
                started.generator().wakeOnServerTick(started.sandboxLevel());
            }
        } finally {
            REPLAYING_REAL_BLOCK.set(depth);
        }
    }

    /**
     * A sandbox chunk has just been loaded. It is only noted: what the takeover still has to write into
     * it is written at the start of the next tick, see {@link #serverStartingTick}, and not here.
     *
     * <p>With C2ME this event comes while the chunk is still on its way to its full status, in the
     * middle of the work the server's thread does for it. Writing a block into it from here, with
     * Lithium's looking the chunk up again in every block that is set, waited for the chunk to be whole,
     * which could not happen while the event was still being handled: the sandbox's server stood still
     * (the sandbox did not take the player in within 20 s, and closing the game hung). A chunk that
     * loads during a tick does not simulate before the next one starts, and during the takeover window
     * nothing simulates at all, so nothing is lost by waiting for the tick.
     */
    public static void chunkLoaded(ServerLevel level, LevelChunk chunk) {
        SandboxServer started = level.getServer() instanceof SandboxServer server ? server : null;
        if (started == null) {
            return;
        }
        SandboxSession session = ofServer(started);
        if (session == null || session.returning || session.server != started) {
            return;
        }
        session.pendingPointsOfInterest.add(chunk.getPos().toLong());
    }

    /**
     * On the sandbox server's thread, at the start of a tick once the sandbox is in charge and its
     * simulation runs again: brings the points of interest of the chunks loaded so far in line with
     * their blocks, the ones around the player first, since the villagers there are the ones about to
     * look for a bed or a job site. A chunk not loaded at its turn is left to the event of its
     * loading again.
     */
    private void flushPendingPointsOfInterest(SandboxServer started, int maxChunks, long budgetNanos) {
        if (pendingPointsOfInterest.isEmpty()) {
            return;
        }
        ServerLevel level = started.sandboxLevel();
        int centreX = 0;
        int centreZ = 0;
        boolean aroundThePlayer = false;
        for (ServerPlayer player : started.getPlayerList().getPlayers()) {
            if (player.level() == level) {
                centreX = player.getBlockX() >> 4;
                centreZ = player.getBlockZ() >> 4;
                aroundThePlayer = true;
                break;
            }
        }
        // The set hashes its keys, so as it is the order has nothing to do with where the player is.
        List<Long> order = new ArrayList<>(pendingPointsOfInterest);
        if (aroundThePlayer) {
            int fromX = centreX;
            int fromZ = centreZ;
            order.sort(Comparator.comparingLong(key -> {
                long dx = ChunkPos.getX(key) - fromX;
                long dz = ChunkPos.getZ(key) - fromZ;
                return dx * dx + dz * dz;
            }));
        }
        long until = System.nanoTime() + budgetNanos;
        int handled = 0;
        for (Long key : order) {
            if (handled >= maxChunks || System.nanoTime() >= until) {
                return;
            }
            LevelChunk chunk = loadedChunk(level, ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk == null) {
                // Still on its way: it stays in the list and is asked for again next tick.
                continue;
            }
            if (!pendingPointsOfInterest.remove(key)) {
                continue;
            }
            handled++;
            SnapshotChunkGenerator.registerPointsOfInterest(level, chunk);
        }
    }

    /**
     * Whether this level must not simulate scheduled block or fluid ticks, random ticks, block
     * entities, block events or entities while the sandbox is taking over. Chunk tickets and player
     * connections still tick, so the sandbox's server can load and track the chunks around the player
     * and report itself settled.
     */
    public static boolean shouldFreezeForTakeIn(Level level) {
        SandboxSession session = POOL.active();
        SandboxServer started = session == null ? null : session.server;
        return session != null && session.takingInFrozen && !session.returning
                && started != null && started.sandboxLevel() == level;
    }

    /** Keep moving pistons, primed charges and their machine on the same clock on both sides of the local connection. */
    public static boolean holdMotion(Level level, BlockPos pos) {
        SandboxSession session = POOL.active();
        if (session == null || session.returning || !session.inCharge()) {
            return false;
        }
        SandboxServer started = session.server;
        if (started == null || (level != session.levelAtSnapshot && level != started.sandboxLevel())) {
            return false;
        }
        ToldInFull asking = session.told;
        ChunkPos at = new ChunkPos(pos);
        return session.takingInFrozen || session.machines.holds(at.toLong())
                || asking != null && !asking.toldRound(at.x, at.z);
    }

    /**
     * Whether the sandbox's server may let {@code chunkKey} simulate now: not until the chunk and its
     * eight neighbours are told in full of their block entities through Servux, see
     * {@link ToldInFull#toldAround}. Asked on the sandbox server's thread of everything that would
     * simulate in a chunk: block entity tickers, scheduled ticks, block events and random ticks. Of
     * any other level, of a sandbox whose server does not tell in full, and once the sandbox is left,
     * it is always so.
     */
    public static boolean chunkMayTick(ServerLevel level, long chunkKey) {
        SandboxSession session = POOL.active();
        SandboxServer started = session == null ? null : session.server;
        if (started == null || started.sandboxLevel() != level) {
            return true;
        }
        ToldInFull asking = session.told;
        return !session.machines.holds(chunkKey) && (asking == null || asking.toldAround(level, chunkKey));
    }

    /** The sandbox made ready for the next time the key is pressed, or {@code null}. */
    public static SandboxSession parked() {
        return POOL.warm();
    }

    /**
     * Gives up the sandbox made ready, if any; its server stops in the background. Another is made ready
     * after a while, see {@link #keepOneParked}. Call on the client thread.
     *
     * @return whether there was one
     */
    public static boolean giveUpTheReadyOne() {
        SandboxSession ready = POOL.detachWarm();
        if (ready == null) return false;
        ready.giveUp();
        return true;
    }

    /**
     * Gives up the sandbox that is on its way in, before it ever took over: nothing of it reached the
     * screen, and there is no real world to go back to. Call on the client thread.
     */
    static void giveUpTheEntry() {
        SandboxSession open = POOL.active();
        if (open != null && !open.inCharge()) {
            open.giveUp();
        }
    }

    /** The real world (not just the sandbox) is leaving. Called on the client thread. */
    public static void beforeRealWorldDisconnect() {
        giveUpTheReadyOne();
        if (!Minecraft.getInstance().hasSingleplayerServer()) return;
        // The real integrated server and the sandbox share mod lifecycle state.
        // Stop retired hosts before vanilla unloads the source world. Unlike returning
        // from a sandbox, leaving the actual save already has a saving screen.
        long deadline = System.nanoTime() + 10_000_000_000L;
        for (Stopping item : stopping) {
            attempt(() -> {
                long remaining = Math.max(0L, (deadline - System.nanoTime()) / 1_000_000L);
                if (!item.execution.awaitRetired(remaining))
                    throw new IllegalStateException("Sandbox still closing before source unload: " + item.execution.profile().id());
            }, "retire sandbox before closing the source world");
        }
        finishStopping();
    }

    /** Capture native observations; lifecycle, publication and retry policy belong to SessionPool. */
    private static void keepOneParked() {
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener listener = mc.getConnection();
        long now = System.nanoTime();
        SandboxSession active = POOL.active();
        boolean connected = listener != null && mc.player != null && mc.level != null
                && mc.isRunning() && listener.getConnection().isConnected() && !NativeDimensionPlan.requiresChoice(mc.level);
        var decision = POOL.warmDecision(listener, now, IndependentExperiment.busy(), connected,
                active != null && active.entryReady(), active == null ? 0 : now - active.activeNanos,
                ready -> !ready.returning && ready.stillWanted(mc));
        switch (decision) {
            case WAIT -> { }
            case DROP -> giveUpTheReadyOne();
            case CREATE -> {
                SandboxSession ready = new SandboxSession(listener, mc.player.getId(), mc.level);
                POOL.publishWarm(ready);
                try {
                    ready.beginLoading();
                } catch (RuntimeException | Error failure) {
                    if (POOL.releaseWarm(ready)) {
                        ready.giveUp();
                        parkingFailed(listener, failure);
                    }
                }
            }
        }
    }

    /** Stale callbacks cannot count against another source listener's retry budget. */
    private static void parkingFailed(ClientPacketListener source, Throwable failure) {
        int failures = POOL.noteWarmFailure(source, System.nanoTime());
        if (failures == 0) return;
        lastParkingFailure = failure;
        OlelandClient.LOGGER.warn("Could not make a sandbox ready in the background ({} of {} for this server); another is tried in {} s",
                failures, SessionPool.MAX_FAILURES, SessionPool.RETRY_DELAY / 1_000_000_000L, failure);
    }

    /** Why the last sandbox that was being made ready in the background was given up, or {@code null} if none was; for the self-test. */
    public static Throwable lastParkingFailure() {
        return lastParkingFailure;
    }

    /**
     * A sandbox's server ended before it was up: something threw as it started, a mod's handler as a rule,
     * or its world could not be made. Told apart in {@link #parkingFailed}: beside a sandbox in charge it
     * means that the mods of this installation do not take two servers at once.
     */
    static final class DidNotStart extends IllegalStateException {
        DidNotStart() {
            super("The sandbox server did not start");
        }
    }

    /** A sandbox whose server stops, or is to stop, in the background. */
    private static final class Stopping {
        final BackendRun<?> execution;
        final long leftNanos;
        boolean warned;

        Stopping(BackendRun<?> execution, long leftNanos) {
            this.execution = execution;
            this.leftNanos = leftNanos;
        }
    }

    // The client observes retirement. All shutdown and file handling belongs to the backend.
    private static final Deque<Stopping> stopping = new ArrayDeque<>();
    private static final long STOPPING_WARN_NANOS = 10_000_000_000L;

    private void retire(long leftNanos) {
        nativeWork.retire();
        var run = execution;
        execution = null;
        if (run != null) {
            stopping.addLast(new Stopping(run, leftNanos));
            run.close();
        }
    }

    private static void finishStopping() {
        var iterator = stopping.iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            long since = System.nanoTime() - item.leftNanos;
            if (item.execution.isRetired()) {
                if (attempt(() -> item.execution.awaitRetired(0), "dispose sandbox resources"))
                    OlelandClient.LOGGER.info("Sandbox: the server stopped {} ms after leaving was asked for", since / 1_000_000L);
                iterator.remove();
            } else if (!item.warned && since > STOPPING_WARN_NANOS) {
                item.warned = true;
                OlelandClient.LOGGER.warn("The sandbox's server has not stopped {} s after the player left it", since / 1_000_000_000L);
            }
        }
    }

    // ---------------------------------------------------------------- connections that close

    /**
     * The connection to the sandbox closed on its own, for example because its server crashed. Going
     * back to the real world is the only thing left to do; the reason is told there.
     */
    public static void localConnectionFailed(Connection connection) {
        SandboxSession session = owning(connection);
        if (session == null || session.returning || connection.isConnected() || connection.isConnecting()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (owning(connection) != session || session.returning) {
                return;
            }
            DisconnectionDetails details = connection.getDisconnectionDetails();
            if (session != POOL.active()) {
                // The one made ready lost its server. Nobody is in it, so nobody is disturbed.
                lostWhileWaiting(session, details);
                return;
            }
            session.noteLocalFailure(details != null ? details : new DisconnectionDetails(Component.literal("closed")));
            SandboxManager.requestReturn();
        });
    }

    /**
     * The sandbox dropped its player, or could not be entered. They go back to the real world, where
     * the reason is told.
     *
     * @param details why; {@code null} to ask the connection to the sandbox
     */
    public void sandboxDisconnected(DisconnectionDetails details) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            final DisconnectionDetails reason = details;
            mc.execute(() -> sandboxDisconnected(reason));
            return;
        }
        if (returning) {
            return;
        }
        Connection local = link.wire();
        if (details == null && local != null) {
            details = local.getDisconnectionDetails();
        }
        if (POOL.active() != this) {
            if (POOL.warm() == this) {
                // Made ready and not asked for: nobody is in it. It is given up, and another is made ready later.
                lostWhileWaiting(this, details);
            }
            return;
        }
        if (details != null) {
            noteLocalFailure(details);
        }
        SandboxManager.requestReturn();
    }

    /** The sandbox made ready is of no more use: given up, and counted. */
    private static void lostWhileWaiting(SandboxSession expected, DisconnectionDetails details) {
        if (!POOL.releaseWarm(expected)) return;
        expected.giveUp();
        parkingFailed(expected.real, new IllegalStateException("The sandbox's connection closed while it was made ready: "
                + (details == null ? "closed" : details.reason().getString())));
    }

    private void noteLocalFailure(DisconnectionDetails details) {
        localFailure = details;
    }

    /** Said on the server's thread: this sandbox's server crashed. What the player is told as they go back says so, see {@link #advance}. */
    public void serverCrashed() {
        serverCrashed = true;
    }

    /** The real server disconnected while the sandbox was in charge; its screen is kept for when the player is back. */
    public boolean remoteDisconnected(PacketListener origin,DisconnectionDetails details,Screen screen) {
        var mc=Minecraft.getInstance();
        if(origin!=real||POOL.active()!=this||returning||!inCharge()||!mc.isSameThread()
                ||!world.sourceLost()||displayTarget(mc)!=NativeDisplayDriver.Target.ORIGINAL)return false;
        OlelandClient.LOGGER.warn("Sandbox: real connection lost {} ticks after takeover, {} body updates, {} mapped teleports, Servux {}",
                ticks - ticksAtTakeOver, idleMovesSentToTheRealServer, mappedRealTeleports, inFull());
        remoteFailure=details;
        remoteDisconnectScreen=screen;
        // The real disconnect callback itself grants nothing to an unfinished
        // handoff. Only a previously committed, exact active local native pair
        // may continue independently.
        if(world.admission.stage()!=NativeHostAdmission.Stage.DETACHED
                &&(!entryReady()||!world.admission.detach(link.wire(),world.admission.admittedServer(),world.nativeHostPeer(),world.sourceLost()))){
            SandboxManager.requestReturn();
        }
        return true;
    }

    /** The game is closing: stop the sandboxes without showing anything. */
    public static void shutdown() {
        SandboxSession session = POOL.active();
        SandboxSession ready = POOL.detachWarm();
        boolean clean = true;
        for (SandboxSession open : new SandboxSession[] {session, ready}) {
            if (open != null) clean &= close(open);
        }
        // Ask all hosts to stop before waiting, including launches still queued behind one another.
        long deadline = System.nanoTime() + 10_000_000_000L;
        for (Stopping left : stopping) {
            clean &= attempt(() -> {
                long remaining = Math.max(0, (deadline - System.nanoTime()) / 1_000_000L);
                if (!left.execution.awaitRetired(remaining))
                    throw new IllegalStateException("Sandbox still closing: " + left.execution.profile().id());
            }, "stop a sandbox while the game closes");
        }
        stopping.clear();
        if (!clean) OlelandClient.LOGGER.error("A sandbox was not closed cleanly; a world may be left in {}", SandboxServer.root());
    }

    /** Nothing more is asked of the real server in full; what was heard is said for the log. */
    private void endAsking() {
        ToldInFull asking = told;
        told = null;
        if (asking != null) {
            InFull count = asking.count();
            OlelandClient.LOGGER.info("Sandbox: asked in full of {} entities and {} block entities, and heard of {} and {}; "
                            + "{} answers not read, {} questions never answered{}; {} ms after the key",
                    count.askedOfEntities(), count.askedOfBlocks(), count.toldOfEntities(), count.toldOfBlocks(), count.notRead(),
                    count.unanswered(),
                    count.waiting() == 0 ? "" : ", " + count.waiting() + " waiting still for what they were said of", millisSince(openedNanos));
            asking.end();
        }
        var localInputs = integrated;
        integrated = null;
        if (localInputs != null) localInputs.close();
        InputEvidence evidence = inputs;
        inputs = null;
        if (evidence != null) evidence.close();
    }

    /** Stops one sandbox, open or made ready, as fast as can be; whether nothing is left behind. */
    private static boolean close(SandboxSession session) {
        session.nativeWork.retire();
        session.world.admission.retire();
        session.returning = true;
        session.display.close();
        session.discardTakeInRuntimeState();
        session.endAsking();
        session.cancelHold();
        boolean clean = attempt(() -> session.link.retire(local -> local.disconnect(Component.literal("Client closing"))),
                "disconnect the sandbox while the game closes");
        session.retire(System.nanoTime());
        POOL.releaseActive(session);
        return clean;
    }

    // ---------------------------------------------------------------- for the self-test and the log

    /** When this sandbox was asked for. */
    public long openedNanos() {
        return openedNanos;
    }

    /**
     * How long after the key the sandbox's server was started, in milliseconds; {@code -1} until then,
     * and {@code 0} when it had been started before the key, the sandbox having been made ready.
     */
    public long serverUpAfterMillis() {
        return serverUpNanos == 0 ? -1L : Math.max(0L, (serverUpNanos - openedNanos) / 1_000_000L);
    }

    /** How long the client's thread was busy with getting the server of this sandbox started and in hand, in nanoseconds. */
    public long tookTheServerNanos() {
        return takingNanos;
    }

    /** How long after the key the sandbox was in charge, in milliseconds, or {@code -1} until then. */
    public long inChargeAfterMillis() {
        return activeNanos == 0 ? -1L : (activeNanos - openedNanos) / 1_000_000L;
    }

    /** How long the last leaving took, in milliseconds: from being asked for to the player being back with everything handed over. */
    public static long lastExitMillis() {
        return lastExitNanos / 1_000_000L;
    }

    /** How long leaving this sandbox took when it was asked for; for {@link SandboxManager}. */
    public boolean wasInCharge() {
        return activeNanos != 0;
    }

    public SandboxServer server() {
        return server;
    }

    /** The snapshot the sandbox was made from, or {@code null} until it was taken. */
    public WorldSnapshot snapshot() {
        return snapshot;
    }

    /** How many commands typed in the sandbox went to the real server as the real player. */
    public int mappedRealCommands() {
        return mappedRealCommands;
    }

    /** How many commands typed in the sandbox were filtered out as administrator commands. */
    public int filteredAdminCommands() {
        return filteredAdminCommands;
    }

    /** How many real-server teleports the sandbox followed. */
    public int mappedRealTeleports() {
        return mappedRealTeleports;
    }

    /** How many real-server terrain chunks were copied into the snapshot after the key. */
    public int realTerrainChunks() {
        return terrainHandoff.count();
    }

    /** How many already-loaded sandbox chunks were patched with real terrain after a teleport. */
    public int patchedTerrainChunks() {
        return patchedTerrainChunks;
    }

    /** How many real-server block/event updates were ignored because the sandbox had changed that position. */
    public int ownedRealUpdatesIgnored() {
        return ownedRealUpdatesIgnored;
    }

    /** The key ({@code ChunkPos.asLong}) of the last chunk patched with real terrain, or {@code Long.MIN_VALUE}. */
    public long lastPatchedTerrainChunkKey() {
        return lastPatchedTerrainChunkKey;
    }

    /** Whether a real-server teleport is waiting for the target chunk. */
    public boolean waitingForRealTeleportTerrain() {
        return pendingRealTeleport != null;
    }

    /** Where the body was left when the sandbox took over; {@code null} until then. */
    public Stance body() {
        return body;
    }

    /** The sandbox's listener, bound to the real world. */
    public ClientPacketListener sandboxListener() {
        return link.play();
    }

    /** The real server's listener, which is still the client's. */
    public ClientPacketListener realListener() {
        return real;
    }

    public int deferredCount() {
        return deferred == null ? 0 : deferred.size();
    }

    public int deferredPeak() {
        return deferred == null ? 0 : deferred.peak();
    }

    public int deferredReceived() {
        return deferred == null ? 0 : deferred.received();
    }

    public int deferredBlockUpdatesAt(BlockPos pos) {
        return deferred == null ? 0 : deferred.blockUpdatesAt(pos);
    }

    public int changedChunks() {
        return undo == null ? 0 : undo.changedChunks();
    }

    /** The keys ({@code ChunkPos.asLong}) of the chunks the sandbox changed, for exporting what changed. */
    public long[] changedChunkKeys() {
        return undo == null ? new long[0] : undo.changedChunkKeys();
    }

    public int addedEntities() {
        return undo == null ? 0 : undo.addedEntities();
    }

    /** The kinds of entity the sandbox's server created, each with how many. */
    public Map<EntityType<?>, Integer> createdEntities() {
        return undo == null ? Map.of() : undo.createdEntities();
    }

    public boolean waitingForChunk(int x, int z) {
        ToldInFull asking = told;
        return asking != null && !asking.told(ChunkPos.asLong(x, z));
    }

    /** What the real server has been asked in full while this sandbox is open, and what it has said; nothing when it does not tell. */
    public InFull inFull() {
        ToldInFull asking = told;
        return asking == null ? new InFull(0, 0, 0, 0, 0, 0, 0) : asking.count();
    }

    public int missingChunks() {
        return undo == null ? 0 : undo.missingChunks();
    }

    /** How many whole chunks the sandbox's server sent; the client has the real server's and shows none of them. */
    public int chunksFromSandbox() {
        return chunksFromSandbox;
    }

    /** How many of the sandbox's chunk centres, chunks and batches were handled; for the self-test. */
    public int chunkCentersFromSandbox() {
        return chunkCentersFromSandbox;
    }

    public int chunkBatchesFromSandbox() {
        return chunkBatchesFromSandbox;
    }

    public int chunksDroppedFromSandbox() {
        return chunksDroppedFromSandbox;
    }

    /** How many of the sandbox's light updates were shown to the client. */
    public int lightsShown() {
        return lightsShown;
    }

    /** How many of the sandbox's packets spoke of an entity that was there before it; {@code 0} unless something is wrong. */
    public int foreignTouches() {
        return foreignTouches;
    }

    /** Tells the player something, wherever they are. */
    public static void notifyLocal(Component message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(message, false);
            } else {
                OlelandClient.LOGGER.info("{}", message.getString());
            }
        });
    }

    /**
     * Whether the sandbox has seen {@code connection} to the real server close and keeps its screen for
     * when the player is back. Vanilla has the game mode finish such a disconnect on every tick until it
     * is done, and while the sandbox is in charge it is not: the disconnect was seen the first time, and
     * the sandbox goes on.
     */
    public static boolean keepsTheRealServersDisconnect(Connection connection) {
        SandboxSession session = POOL.active();
        return session != null && session.inCharge() && session.remoteFailure != null && session.realConnection == connection;
    }

    /** The real server disconnected while the sandbox was in charge: said in the sandbox, where the player may stay. */
    public static void notifyRemoteDisconnected(DisconnectionDetails details) {
        notifyLocal(Component.translatable("oleland.message.remote_disconnected", details.reason()));
    }

    private static boolean attempt(NativeDisplayDriver.Restoration lease,Runnable action,String what) {
        if(!lease.getAsBoolean())return false;
        boolean success=attempt(action,what);
        return lease.getAsBoolean() && success;
    }
    private static boolean attempt(Runnable action, String what) {
        try {
            action.run();
            return true;
        } catch (RuntimeException | Error failure) {
            OlelandClient.LOGGER.error("Could not {}", what, failure);
            return false;
        }
    }

    private static long millisSince(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
    }

    private static long millisBetween(long fromNanos, long toNanos) {
        return (toNanos - fromNanos) / 1_000_000L;
    }

}
