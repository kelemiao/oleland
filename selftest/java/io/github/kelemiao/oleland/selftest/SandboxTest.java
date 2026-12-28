package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.InputEvidence;
import io.github.kelemiao.oleland.compat.OlelandExitScreen;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.mixin.session.ClientLevelAccessor;
import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.mixin.session.CreeperAccessor;
import io.github.kelemiao.oleland.mixin.session.FabricAddonAccessor;
import io.github.kelemiao.oleland.mixin.session.LevelRendererAccessor;
import io.github.kelemiao.oleland.mixin.session.MinecraftAccessor;
import io.github.kelemiao.oleland.mixin.session.OptionsAccessor;
import io.github.kelemiao.oleland.sandbox.FabricCurrentAddons;
import io.github.kelemiao.oleland.sandbox.FrameClock;
import io.github.kelemiao.oleland.sandbox.DeferredPacketsRegression;
import io.github.kelemiao.oleland.sandbox.BlockEntityDataCompatRegression;
import io.github.kelemiao.oleland.sandbox.PacketRoutes;
import io.github.kelemiao.oleland.sandbox.RemoteTransient;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.Servux;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import io.github.kelemiao.oleland.selftest.JoinWorld.Marker;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.impl.networking.client.ClientConfigurationNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientNetworkingImpl;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Scenario "sandbox": open and close the sandbox a number of times while connected to the test
 * server, and show each time that the sandbox takes over without anything on the screen changing,
 * that what is done in it stays in it, and that the real world is as it was afterwards.
 *
 * <p>{@link JoinWorld} joins and waits for three markers the launcher places around the player: gold to
 * the east, diamond to the west, emerald to the north. Each iteration presses the key and looks at what
 * is the same before and after the sandbox takes over: the world, the player, the game mode's object,
 * the connection, what is drawn on the screen, the camera, the registries and their tags. In the sandbox
 * the gold marker is removed by a command, the diamond one is broken by hand, a stone taken from the
 * creative inventory is placed by hand, and the player walks off and turns. Leaving has to undo all of
 * that and put the player back where the body stood, looking where it looked. In the first iteration a
 * block falls from the sky in the real world while the sandbox is open: it must not show before the
 * player is back, and must show then. The player looks somewhere else each time, at angles that go past
 * ±180° after a few turns; in the second iteration the key is pressed while the player is up in the
 * air from a jump.
 *
 * <p>A sandbox is made ready in the background while the player is on the server: from the second
 * iteration on the key finds one waiting, and the sandbox is in charge within a tick or two. The first
 * iteration is given none, so that the other way is seen too: asked for before one is ready, the
 * sandbox is made from the key on. Before the key the test sees that the one made ready is of no
 * account to the game: nothing is open, Fabric API's addon is the real server's, and the sandbox's
 * player waits in a dimension of the sandbox's own.
 *
 * <p>Nothing is held while the sandbox is prepared: the game goes on. The longest pause between two
 * frames is measured from the key to some ticks after the sandbox is in charge, and again around
 * leaving. At the end a command shows that the real server still answers, and the launcher, which reads
 * the markers from the server afterwards, shows that nothing done in the sandbox reached it.
 *
 * <p>Every clientbound packet class of the game is held against the sandbox's routing table once.
 *
 * <p>The sandbox's server is to have the world as the screen has it, and the screen is its from the
 * moment it takes over: in the {@link #RAIN_ITERATION}third iteration it rains, the world is hard, has
 * a border of its own and the player is quick when the key is pressed, and the time, the weather and
 * the difficulty are changed by commands in the sandbox; the one after comes while the rain is still
 * going down.
 */
final class SandboxTest implements Stage {
    private static final int SETTLE_TICKS = 20;
    /**
     * Ticks in a row the picture on the screen may take to show where the player turned and be still,
     * after which the test says so. Counted in a row, and not from the turn: a sandbox made ready is
     * waited for in between, for as long as it takes (run 178), and one tick in which something is
     * drawn again after that is no "never still".
     */
    private static final int LOOK_WAIT_TICKS = 100;
    /**
     * How often, in ticks, a server sets its clients' time to its own: {@code MinecraftServer.tickChildren}
     * sends {@code ClientboundSetTimePacket} every 20th tick, and the client sets its day time and game
     * time to what it says ({@code ClientLevel.setTimeFromServer}). The clock is looked at for what the
     * sandbox does beyond that, see {@code time-does-not-jump}.
     */
    private static final int TIME_SYNC_TICKS = 20;
    /**
     * Ticks for which the sections on the screen have to stay the same before the key is pressed. The
     * renderer brings sections into view a frame or two after it has drawn the ones they are seen through.
     */
    private static final int PICTURE_SETTLE_TICKS = 5;
    /** Ticks to be in the sandbox each time, beyond what the actions in it need. */
    private static final int STAY_TICKS = 40;
    /** Ticks for what the player does in the sandbox to be answered. */
    private static final int ACTION_WAIT_TICKS = 200;
    private static final int DELETE_WAIT_TICKS = 40;
    /** Threads that may come and go between two iterations without meaning a leak. */
    private static final int THREAD_SLACK = 2;
    /**
     * Threads of pools that vanilla shares, so that their number follows the work of the last minute or
     * how many worlds were loaded so far, not how many sandboxes are open. {@code Netty Local IO} is the
     * event loop group of the memory channel: each world loaded starts up to three more of its threads,
     * and they stay. The group has twice as many as the processor has cores at most.
     */
    private static final List<String> POOL_THREAD_PREFIXES = List.of(
            "Worker-Main-", "ForkJoinPool.commonPool-worker-", "IO-Worker-", "Netty Local IO #");
    private static final String LOCAL_IO_PREFIX = "Netty Local IO #";
    /** The iteration in which the key is pressed while the body is up in the air. The one after the last, QUICK, is never it. */
    private static final int JUMP_ITERATION = 2;
    /** Ticks after the jump at which the key is pressed: the body is well off the ground by then. */
    private static final int AIRBORNE_TICKS = 3;
    /**
     * How long after the key the sandbox may take to be in charge when one was made ready. Nothing is seen
     * of that time: the world on the screen goes on as it is. The sandbox's server moves its player in at
     * once; then it has to end a tick, at the latest the one after, before the chunks around the player
     * tick and are the player's, and a frame brings the word, see acts-at-once. Measured 89 to 140 ms; six
     * ticks leave room for a machine that is busy with other things.
     */
    private static final long AT_ONCE_MILLIS = 300L;
    /** How long the client's thread may be busy with the server of a sandbox being started for it. */
    private static final long SERVER_STARTED_APART_MILLIS = 5L;
    /** Ticks the test waits for a sandbox to be made ready in the background before it says so. */
    private static final int READY_WAIT_TICKS = 200;
    /** Where the stone of {@code acts-at-once} is put: over the player's head, out of the way of everything else. */
    private static final int AT_ONCE_ABOVE = 4;
    private static final int AT_ONCE_WAIT_TICKS = 20;
    /** What the launcher calls the world it leaves behind for {@code leftovers-swept}. */
    private static final String LEFTOVER = "sandbox-00000000-0000-4000-8000-000000000001";
    /**
     * Ticks to be in the sandbox after entering from the air. The server kicks a body that hovers after
     * 80, and a body that sends nothing keeps hovering as far as the server can tell.
     */
    private static final int HOVER_TICKS = 100;
    private static final float LOOK_TOLERANCE = 1.0e-3f;
    /** The player does not move between two ticks before the sandbox takes over, so where they are is known exactly. */
    private static final double STILL_TOLERANCE = 1.0e-10;
    /** How far the sandbox's server may have its player from where the client has them: it goes by what arrived last. */
    private static final double SERVER_TOLERANCE = 1.0e-3;
    /** How many ticks back the client's positions are kept, to find the one the sandbox's server speaks of; and how long to wait for it to speak of any. */
    private static final int POSITIONS_KEPT = 12;
    private static final int SERVER_WAIT_TICKS = 40;
    /**
     * How long the screen may go without a new frame around the sandbox taking over, or around leaving.
     * A hundredth of a second is a dropped frame or two, which nobody sees; the first time, the classes
     * of a server have to be loaded, and a few more may go.
     */
    private static final long FRAME_LIMIT_MILLIS = 100L;
    private static final long FIRST_FRAME_LIMIT_MILLIS = 400L;
    private static final long OPEN_TIMEOUT_MILLIS = 120_000L;
    private static final long COMMAND_TIMEOUT_MILLIS = 30_000L;
    private static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    /** How far the reported day time may have advanced since the server applied the command. */
    private static final long TIME_TOLERANCE_TICKS = 100L;
    private static final long DAY_LENGTH_TICKS = 24000L;
    /**
     * How many sections may be drawn again although nothing changed in them. The world goes on drawing a
     * section again here and there for light that arrives late or a block a random tick changed.
     */
    private static final int FEW_REDRAWN = 4;
    /** Beyond this share of the sections, "a few" is no longer few. */
    private static final int TWENTIETH = 20;
    /**
     * Sections around one whose light changed: light passes section borders, so vanilla has a section and
     * its 26 neighbours drawn again.
     */
    private static final int LIGHT_NEIGHBOURHOOD = 27;
    /** What changes a block in an iteration: the gold marker removed, the diamond one broken, a stone placed, and in the first iteration the real server's block. */
    private static final int CHANGES_PER_ITERATION = 4;
    /** Blocks east of the player where the real server's block lands, and how far above the ground it starts. */
    private static final int SERVER_CHANGE_AWAY = 7;
    private static final int SERVER_CHANGE_ABOVE = 24;
    /** How many chunks away, on both axes, the block is that the sandbox is to have beyond the reach it once had. */
    private static final int FAR_CHUNKS = 5;
    /**
     * The iteration in which it rains when the key is pressed, and the world is hard, has a border of its
     * own and the player is quick: the sandbox's server is to have all of that, as the screen does. In the
     * sandbox the time, the weather and the difficulty are then changed by commands, which are to show on
     * the screen, and not to outlast the sandbox.
     */
    private static final int RAIN_ITERATION = 3;
    /** The iteration after it: the weather, the difficulty and the border are put back, and the key comes while the rain is still going down. */
    private static final int CLEAR_ITERATION = RAIN_ITERATION + 1;
    /**
     * The iteration in which the real world has a cow, an armour stand and an item frame near the player
     * when the key is pressed. The sandbox's server is to have them too, by their own ids: a command in
     * the sandbox moves the stand and changes the frame's item, and both show; the cow is killed and is
     * gone. On leaving all three are as they were.
     */
    private static final int MOB_ITERATION = CLEAR_ITERATION + 1;
    /** How far an entity may be from where it is expected: a client's entity arrives where the server says over a few ticks. */
    private static final double WHERE_TOLERANCE = 0.3;
    /** Where the armour stand is moved to by a command in the sandbox, from where it stood. Away from where the player walks later. */
    private static final double STAND_STEP_X = 2.0;
    private static final double STAND_STEP_Z = 1.0;
    /**
     * The mob iteration asks for a second cow, with a mind of its own, this many blocks south of the player, and gives the
     * player wheat. In the sandbox the player takes the wheat in hand: the cow is to come to it, and to stop two and a half
     * blocks off, as the game has it. It is given this long.
     *
     * <p>It may stroll before the key: it stood three blocks off when the key was pressed in run 228, and nearly made the
     * check pass without its coming. It is to be at least {@link #AWAKE_COW_LEAST} from the player then, and at most
     * {@link #AWAKE_COW_MOST}, wheat being worth following from ten blocks; when it is not, it is put back where it was
     * asked for and waited for again.
     */
    private static final int AWAKE_COW_AWAY = 7;
    private static final double AWAKE_COW_LEAST = 5.0;
    private static final double AWAKE_COW_MOST = 9.5;
    private static final double COME_NEAR = 3.5;
    private static final int COME_WAIT_TICKS = 200;
    /** How near the wolf is to be before the player uses it, and how long it is given to stand up. */
    private static final double PET_NEAR = 3.0;
    private static final int PET_WAIT_TICKS = 40;
    /**
     * The player carries a sword with this much sharpness when the key is pressed, in every iteration.
     * An enchantment is an entry of a registry a data pack fills, and the client and the sandbox's server
     * each have their own: the sandbox's player is to have the sword with the same enchantment.
     */
    private static final int ENCHANTED_LEVEL = 5;
    /** A server-only enchantment from the launcher's test data pack, which a fresh vanilla sandbox would not have. */
    private static final Identifier CUSTOM_ENCHANTMENT = Identifier.fromNamespaceAndPath("oleland", "frostbite");
    private static final int CUSTOM_ENCHANTED_LEVEL = 3;
    /** What a player carries, not what they wear: the slots looked through for the sword. */
    private static final int SLOTS_CARRIED = 36;
    /**
     * The iteration in which the player sits in a minecart when the key is pressed. On the screen they
     * are in it still as the sandbox takes over, and the sandbox's player is in it too; the sandbox
     * lets them off when asked; and on leaving they are in it again, where the real server kept the body.
     */
    private static final int RIDE_ITERATION = MOB_ITERATION + 1;
    /** How long to wait for the sandbox to let the player off once asked. */
    private static final int DISMOUNT_WAIT_TICKS = 60;
    /**
     * The iteration in which the real world has a crowd round the player when the key is pressed: of
     * nearly every kind there is, a ring of them, some with a variety a data pack fills in, a trim or an
     * enchantment, which are entries of registries; a painting on a wall, an item frame on a pillar, a
     * donkey on a leash. All are the same objects after the sandbox took over, where they stood; the
     * sandbox's server has every one of them by its id and of its kind, with the attributes the steed was
     * made to have and what was said of the armour stand; a command in the sandbox moves those that stand; and on leaving all are
     * where they were, whatever went on among them there, for they come to life in the sandbox.
     */
    private static final int CROWD_ITERATION = RIDE_ITERATION + 1;
    /**
     * The iterations in which the server tells in full, as one with Servux does: the one after the
     * crowd in the second generation of its protocol, the one after that in the first. What the screen
     * is not told of three standing round the player and of a chest, the server says, as the test has
     * it say, and the sandbox's server is to have it: a trade, an effect, how hard one hits, what the
     * chest holds. And it is to keep what it knows better, where one is and how whole, against what
     * the answer says of that. The real server has no Servux, and hears the questions without a word:
     * a server without it takes no offence either.
     */
    private static final int TOLD_ITERATION = CROWD_ITERATION + 1;
    private static final int TOLD_FIRST_GENERATION = TOLD_ITERATION + 1;
    /** How far from the player the three stand, and where the chest is, to the east and to the south. */
    private static final int TOLD_AWAY = 4;
    private static final int CHEST_EAST = 3;
    private static final int CHEST_SOUTH = 1;
    /** What the cow is told to be: quick for this long, and with so much taken in over its health. */
    private static final int QUICK_FOR = 1200;
    private static final float ABSORPTION_TOLD = 7.0F;
    /** How hard the zombie is told to hit, where one made by the game hits for three. */
    private static final double DAMAGE_TOLD = 9.5;
    /** The experience the villager is told to have made. */
    private static final int TRADES_XP = 5;
    /** Ticks after the last question was written before the asking is taken to be over. */
    private static final int ASKING_QUIET_TICKS = 3;
    /** The answers that are not the sandbox's to make anything of: one cut short, one of another kind, one of what was never asked. */
    private static final int NOT_THE_SANDBOXS = 3;
    /**
     * What is summoned for the crowd, round the player: the kind, what else is said of it, and how high
     * above the ground it is put. The animals have no mind of their own on the real server, so that they
     * keep their places till the key.
     */
    private static final String[][] CROWD = {
            // Animals, with varieties that are not the first one a world has.
            {"cow", "{NoAI:1b,Silent:1b,variant:\"minecraft:warm\"}", "0"},
            {"mooshroom", "{NoAI:1b,Silent:1b}", "0"},
            {"pig", "{NoAI:1b,Silent:1b,variant:\"minecraft:cold\"}", "0"},
            // With its mind, sitting because it was told to: one without a mind does not stand again when its owner uses it.
            {"wolf", "{Silent:1b,variant:\"minecraft:ashy\",Owner:[I;%d,%d,%d,%d],Sitting:1b}", "0"},
            {"cat", "{NoAI:1b,Silent:1b,variant:\"minecraft:black\",Owner:[I;%d,%d,%d,%d]}", "0"},
            {"ocelot", "{NoAI:1b,Silent:1b}", "0"},
            {"fox", "{NoAI:1b,Silent:1b}", "0"},
            {"panda", "{NoAI:1b,Silent:1b}", "0"},
            {"polar_bear", "{NoAI:1b,Silent:1b}", "0"},
            // Quick and a high jumper: said as the 1.21.11 way of keeping attributes, under "attributes", with "id" and "base".
            // The old way, a list under "Attributes" with "Name" and "Base", is not read at all, and nothing says so (run 215).
            {"horse", "{NoAI:1b,Silent:1b,Tame:1b,attributes:[{id:\"minecraft:movement_speed\",base:0.4d},"
                    + "{id:\"minecraft:jump_strength\",base:0.9d}]}", "0"},
            {"donkey", "{NoAI:1b,Silent:1b}", "0"},
            {"mule", "{NoAI:1b,Silent:1b}", "0"},
            {"skeleton_horse", "{NoAI:1b,Silent:1b}", "0"},
            {"zombie_horse", "{NoAI:1b,Silent:1b}", "0"},
            {"camel", "{NoAI:1b,Silent:1b}", "0"},
            {"llama", "{NoAI:1b,Silent:1b}", "0"},
            {"trader_llama", "{NoAI:1b,Silent:1b}", "0"},
            {"goat", "{NoAI:1b,Silent:1b}", "0"},
            {"frog", "{NoAI:1b,Silent:1b,variant:\"minecraft:warm\"}", "0"},
            {"armadillo", "{NoAI:1b,Silent:1b}", "0"},
            {"sniffer", "{NoAI:1b,Silent:1b}", "0"},
            {"bat", "{NoAI:1b,Silent:1b}", "3"},
            {"bee", "{NoAI:1b,Silent:1b}", "2"},
            {"allay", "{NoAI:1b,Silent:1b}", "2"},
            {"happy_ghast", "{NoAI:1b,Silent:1b}", "5"},
            // On fire, and one that fire cannot do away with: of fire the screen is told only that it burns, not for how long, and it
            // is to burn on in the sandbox.
            {"iron_golem", "{NoAI:1b,Silent:1b,Invulnerable:1b,Fire:32767s}", "0"},
            {"copper_golem", "{NoAI:1b,Silent:1b}", "0"},
            // With a trade: what is said of a villager is registry entries inside what is synced of it. They are the game's built-in
            // ones, the same objects for the screen and for the sandbox in one game, so they cross as they are (run 235), unlike a cow's.
            {"villager", "{NoAI:1b,Silent:1b,VillagerData:{type:\"minecraft:snow\",profession:\"minecraft:farmer\",level:2}}", "0"},
            // What is hunted stands by what hunts nothing: the cat, the ocelot and the fox are round the other side,
            // and nothing of the crowd is to be done away with before the sandbox's server has been heard of it.
            {"chicken", "{NoAI:1b,Silent:1b,variant:\"minecraft:cold\"}", "0"},
            {"parrot", "{NoAI:1b,Silent:1b}", "0"},
            {"turtle", "{NoAI:1b,Silent:1b}", "0"},
            // What is out to get a player.
            // What burns in the sun wears a helmet, or the real server does away with it while the sandbox is open (run 213: the bogged,
            // 16 of health, was burnt up in 16 seconds). It is said as the 1.21.11 way, under "equipment" by the slot's name; a list under
            // "ArmorItems" is not read, and nothing says so (run 216). A phantom burns too and has no head for one, and a strider dries
            // out on land: not asked for.
            {"zombie", "{NoAI:1b,Silent:1b,IsBaby:1b,equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}", "0"},
            {"husk", "{NoAI:1b,Silent:1b}", "0"},
            {"drowned", "{NoAI:1b,Silent:1b}", "0"},
            {"zombie_villager", "{NoAI:1b,Silent:1b,equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}", "0"},
            {"skeleton", "{NoAI:1b,Silent:1b,equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}", "0"},
            {"bogged", "{NoAI:1b,Silent:1b,equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}", "0"},
            {"stray", "{NoAI:1b,Silent:1b,equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}", "0"},
            {"wither_skeleton", "{NoAI:1b,Silent:1b}", "0"},
            // With a long fuse, that the real server does without it neither: lit before the key, it is the sandbox's that bursts.
            // It hangs in the air, without gravity, so that its bursting there shakes nothing loose, no block and no drop (run 238). A
            // creeper bursts where it stands, and the fiercest of its rays go nearly five blocks: at four the ground was still reached
            // (run 240, one block dropped); at six it is not.
            // Its fuse is "Fuse", with a capital: written "fuse" it is not read, and the real server's burst too (run 239).
            {"creeper", "{NoAI:1b,Silent:1b,Fuse:32767s,NoGravity:1b}", "6"},
            {"spider", "{NoAI:1b,Silent:1b}", "0"},
            {"cave_spider", "{NoAI:1b,Silent:1b}", "0"},
            {"slime", "{NoAI:1b,Silent:1b,size:3}", "0"},
            {"witch", "{NoAI:1b,Silent:1b}", "0"},
            {"pillager", "{NoAI:1b,Silent:1b}", "0"},
            {"vindicator", "{NoAI:1b,Silent:1b}", "0"},
            {"evoker", "{NoAI:1b,Silent:1b}", "0"},
            {"illusioner", "{NoAI:1b,Silent:1b}", "0"},
            {"blaze", "{NoAI:1b,Silent:1b}", "2"},
            {"magma_cube", "{NoAI:1b,Silent:1b,size:2}", "0"},
            {"ghast", "{NoAI:1b,Silent:1b}", "6"},
            // By the name the game has for it: ender_mite is no entity, and the server says nothing of it (run 228).
            {"endermite", "{NoAI:1b,Silent:1b}", "0"},
            {"silverfish", "{NoAI:1b,Silent:1b}", "0"},
            {"piglin", "{NoAI:1b,Silent:1b}", "0"},
            {"piglin_brute", "{NoAI:1b,Silent:1b}", "0"},
            {"zombified_piglin", "{NoAI:1b,Silent:1b}", "0"},
            {"hoglin", "{NoAI:1b,Silent:1b}", "0"},
            {"breeze", "{NoAI:1b,Silent:1b}", "0"},
            {"warden", "{NoAI:1b,Silent:1b}", "0"},
            {"giant", "{NoAI:1b,Silent:1b}", "0"},
            // What is not alive.
            {"armor_stand", "{Small:1b,NoBasePlate:1b}", "0"},
            {"armor_stand", "{ShowArms:1b,Invisible:1b}", "0"},
            {"item_frame", "{Facing:1b,Item:{id:\"minecraft:diamond\",count:1}}", "0"},
            {"item_frame", "{Facing:1b,Item:{id:\"minecraft:emerald\",count:3},ItemRotation:3b}", "0"},
            {"item", "{Item:{id:\"minecraft:stick\",count:1}}", "0"},
            {"item", "{Item:{id:\"minecraft:enchanted_book\",count:1,components:{\"minecraft:stored_enchantments\":{\"minecraft:efficiency\":3}}}}", "0"},
            {"item", "{Item:{id:\"minecraft:diamond_chestplate\",count:1,components:{\"minecraft:trim\":{material:\"minecraft:redstone\",pattern:\"minecraft:bolt\"}}}}", "0"},
            {"item", "{Item:{id:\"minecraft:player_head\",count:1}}", "0"},
            {"oak_boat", "{}", "0"},
            {"bamboo_raft", "{}", "0"},
            {"oak_chest_boat", "{}", "0"},
            {"minecart", "{}", "0"},
            {"chest_minecart", "{}", "0"},
            {"hopper_minecart", "{}", "0"},
            {"tnt_minecart", "{}", "0"},
            {"spawner_minecart", "{}", "0"},
            {"tnt", "{fuse:32767}", "0"},
            {"experience_orb", "{value:7}", "0"},
            {"experience_orb", "{value:3}", "0"},
            {"arrow", "{Motion:[0.0d,-0.05d,0.0d]}", "0.5"},
            {"spectral_arrow", "{Motion:[0.0d,-0.05d,0.0d]}", "0.5"},
            {"trident", "{Motion:[0.0d,-0.05d,0.0d]}", "0.5"},
            {"area_effect_cloud", "{Radius:1.0f,Duration:1200,potion_contents:{potion:\"minecraft:swiftness\"}}", "0"},
            {"interaction", "{width:1.0f,height:2.0f}", "0"},
            {"block_display", "{block_state:{Name:\"minecraft:diamond_block\"}}", "0"},
            {"item_display", "{item:{id:\"minecraft:grass_block\",count:1}}", "0"},
            {"text_display", "{text:'\"Oleland\"',billboard:\"center\"}", "1"},
    };
    /** How many are put up for the crowd besides: a painting, an item frame on a pillar, a leash knot on a fence, and a donkey tied to it. */
    private static final int CROWD_BESIDES = 4;
    /** The rings the crowd stands on, round the player, in blocks; near and far by turns, so that they do not jostle each other. */
    private static final int[] CROWD_RADII = {12, 18};
    /** How many of the crowd's commands go in a tick: no more than a player with a key macro would send. */
    private static final int CROWD_PER_TICK = 24;
    /** How many ticks after the return what was summoned is done away with once more, for what the sweep before dropped. */
    private static final int SWEEPS_AFTER_RETURN = 3;
    /** How far the real server has its entities from the player for them to be taken for the crowd. */
    private static final double CROWD_REACH = 64.0;
    /** Ticks for the whole crowd to have come, and to stand still where the real server has put them, before the key. */
    private static final int CROWD_WAIT_TICKS = 300;
    /** Ticks after what was said of the steed and the armour stand, for the screen to have it. */
    private static final int CROWD_TOLD_TICKS = 15;
    /** Ticks in a row in which no one of the crowd has moved, before the key. */
    private static final int CROWD_STILL_TICKS = 3;
    /** How far into its swelling the creeper is to have been seen by the screen when the key is pressed, and how long that is waited for. */
    private static final int CREEPER_SWOLLEN_BEFORE_KEY = 10;
    private static final int CREEPER_LIT_WAIT_TICKS = 40;
    /** How far an entity of the crowd may be from where it is expected. */
    private static final double CROWD_TOLERANCE = 0.5;
    private static final double CROWD_STEP = 1.0;
    /** What the steed's pace and its jump were made to be, and the sharpness of the sword the armour stand was given. */
    private static final double STEED_SPEED = 0.4;
    private static final double STEED_JUMP = 0.9;
    private static final int SWORD_SHARPNESS = 3;
    /** How wide the world border is made before the key in the rainy iteration: small enough to be told from the default. */
    private static final int SMALL_BORDER = 64;
    /** How long the world border is by default, as wide as a world gets. */
    private static final int WHOLE_WORLD = 59999968;
    /** For how many seconds the player is made quick before the rainy iteration: long enough for the rain to come up first. */
    private static final int QUICK_SECONDS = 30;
    /**
     * Ticks the test waits for the rain to be up, or gone, once asked for: the level moves by a hundredth
     * a tick, so five seconds for the whole way. The same again is how long the commands of the rainy
     * iteration may take to show in the sandbox.
     */
    private static final int WEATHER_WAIT_TICKS = 300;
    /**
     * How far the rain may have moved between the last tick before the sandbox took over and its first
     * one in charge: it goes down while it clears, by a hundredth a tick, and the way in takes a few ticks.
     */
    private static final float RAIN_TOLERANCE = 0.1f;
    /** The day time asked for in the sandbox in the rainy iteration: night. */
    private static final long NIGHT = 18000L;
    /**
     * Ticks after the command by which the sandbox must have told its client of the time it was asked
     * for: it does so with its sync, every {@link #TIME_SYNC_TICKS}, see {@code MinecraftServer.tickChildren}.
     */
    private static final int TIME_SHOWN_TICKS = TIME_SYNC_TICKS + 5;
    /**
     * How far the day time may go back, and on, between the last tick of the sandbox and the first one
     * back in the real world. The real server's last word of the time is handed over as of now, so it
     * goes on by a tick or two; the two servers' clocks are not the client's to the tick, and a server
     * that is not on this machine adds its latency.
     */
    private static final long TIME_STEP_BACK_LIMIT = 3L;
    /**
     * By how much the rain goes up or down in a tick, in {@code ServerLevel.advanceWeatherCycle}: a
     * hundredth, so five seconds from dry to raining.
     */
    private static final float RAIN_PER_TICK = 0.01f;
    /**
     * How many ticks' worth of rain the sandbox's world may be behind the screen as the sandbox takes
     * over: it was given the rain at the key, and the real server's went on until the sandbox was in
     * charge. Measured four (run 196).
     */
    private static final int ADOPTION_SLACK_TICKS = 8;
    private static final long TIME_STEP_ON_LIMIT = 25L;

    private enum Part {
        BASELINE,
        STOCK,
        TURN,
        PREPARING,
        IN_SANDBOX,
        COMMAND,
        ACT,
        LEAVING,
        VERIFY_REAL,
        /** Once, after the last sandbox: the key at once, while the next one is still being made ready. */
        QUICK,
        /** Once, after QUICK: a sandbox is left as the next one is in its configuration, until that really comes to pass. */
        COLLIDING,
        /** Once, after COLLIDING: the key itself, held down, let go of, and pressed again. */
        KEY,
        /** Once, after KEY: the sandbox made ready meanwhile is kept from letting the client in, and is to be given up in time; then another is made ready. */
        STUCK_LOGIN,
        /** Once, after STUCK_LOGIN: the server of the sandbox in charge is crashed on purpose, and the player is to be back in the real world with nothing left behind. */
        SERVER_CRASH,
        /** Once, after SERVER_CRASH: a server is made not to start beside a sandbox in charge, as with Xaero's mods; from then on no server beside another's, and the next one still ready soon after leaving. */
        ONE_AT_A_TIME,
        WAIT_LAUNCHER
    }

    private Part part = Part.BASELINE;
    private final Path ackFile;
    private final int iterations;
    private int partTicks;
    /** Counts from 1. */
    private int iteration = 1;
    private List<Marker> markers = List.of();

    private ClientLevel realLevel;
    private LocalPlayer realPlayer;
    private MultiPlayerGameMode realMode;
    private ClientPacketListener realListener;
    private net.minecraft.client.multiplayer.ClientAdvancements beforeEntry;
    private GameType realModeType;
    private Map<String, Integer> threadsBefore;
    /** Taken after the first return: the first sandbox starts threads that are shared from then on. */
    private Map<String, Integer> threadsSettled;
    // Actual pools that already had live workers before the first sandbox.
    // Never exempt a new pool merely because a thread name resembles one.
    private final java.util.Set<java.util.concurrent.ForkJoinPool> preexistingJoinPools=
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private int settledPreexistingWorkers;
    private SandboxServer server;
    private Path serverDirectory;
    /**
     * The first of the two quick entries, see QUICK, once the next one is asked for while its server is
     * still stopping: its server and world are looked for at the return from the next entry.
     * {@code null} at any other time.
     */
    private SandboxServer leftBehind;
    private Path leftBehindDirectory;
    private int leftBehindIteration;
    /** Where the player looks when the key is pressed. */
    private float lookYaw;
    private float lookPitch;
    /** Ticks gone by since the player was made to jump, in the iteration that presses the key in the air. */
    private int jumpTicks;
    /** Whether the airborne iteration has checked that creative flight refuses entry. */
    private boolean flyingRefusalChecked;
    /** What is written over the window. It says how the game is connected and must not change because a sandbox opens. */
    private String title = "";
    /**
     * What the renderer had drawn for each chunk section when the key was pressed: the mesh objects
     * themselves. A section that is drawn again gets another mesh, so this tells a section that was kept
     * from one that was drawn all over.
     */
    private Map<Long, SectionMesh> meshesBefore = Map.of();
    /** The sections on the screen when the key was pressed: those in the renderer's list of what to draw whose mesh has something to draw. */
    private Set<Long> drawnBefore = Set.of();
    /** The sections on the screen at the end of the last tick in which they had stopped changing, and for how many ticks. */
    private Set<Long> settledScreen = Set.of();
    private int settledTicks;
    /** Ticks in a row in which the picture on the screen was not ready for the key; see {@link #LOOK_WAIT_TICKS}. */
    private int pictureTicks;
    /** Where the player stood and looked at the end of the last tick before the sandbox took over. */
    private Vec3 lastPos = Vec3.ZERO;
    private float lastYaw;
    private float lastPitch;
    private long lastDayTime;
    private long lastGameTime;
    /** Where the player stood when the key was pressed. */
    private Vec3 pressedAt = Vec3.ZERO;
    private long tookOverDayTime;
    private long tookOverGameTime;
    private long firstOpenMillis;
    /** Where the body was left when the sandbox took over. */
    private Vec3 bodyPos = Vec3.ZERO;
    /** What the player had before the sandbox, to have again afterwards. */
    private List<ItemStack> inventoryBefore = List.of();
    /** The commands the real server let the player use when the key was pressed; the same are to be back on leaving. */
    private CommandDispatcher<ClientSuggestionProvider> commandsBefore;
    /** Whether the sandbox's player was checked to be its operator, and the commands of its world to be in the player's hand. */
    private boolean opChecked;
    /** A block on the ground some way off, as the client had it when the key was pressed. */
    private BlockPos farPos;
    private BlockState farBefore;
    /** What the sandbox's server has there, read on its own thread once it has loaded that chunk. */
    private ServerReading<BlockState> farState;
    private boolean farChecked;
    /** Whether the cost of copying a chunk at the worst was noted; once is enough. */
    private boolean copyCostNoted;
    private int selectedBefore;
    private float healthBefore;
    private int experienceBefore;
    private int chatBefore;
    private float rainBefore;
    private boolean rainingBefore;
    /** Counts the ticks of the client, to tell how many went by between two moments. */
    private long ticks;
    private long ticksAtKey;
    private long ticksAtTakeOver;
    /** The world as the screen had it when the key was pressed. */
    private Difficulty difficultyAtKey;
    private long dayTimeAtKey;
    /** The same when the sandbox took over, and in the last tick of it. */
    private WorldOnScreen screenAtTakeOver;
    private WorldOnScreen screenAtLeaving;
    private long ticksAtLeaving;
    /** What the sandbox's server has of the world, read on its own thread. */
    private ServerReading<WorldOnServer> worldOnServer;
    private boolean worldAnswered;
    /** Whether the world is as this iteration wants it before the key; see {@link #theWorldIsAsAsked}. */
    private boolean weatherReady;
    /** Where the border was centred and how wide it was before the rainy iteration made it its own. */
    private double[] borderBefore;
    private double borderX;
    private double borderZ;
    /** Whether the three commands of the rainy iteration have shown on the screen. */
    private boolean timeShown;
    private boolean weatherShown;
    private boolean peaceShown;
    /** In the rainy iteration the sandbox is stayed in longer than usual; the pause around entering is read as of the usual moment. */
    private long pauseAtStay;
    /** The three entities of the mob iteration as the client has them, and where they stood when the key was pressed. */
    private Entity cow;
    private Entity stand;
    private Entity frame;
    private Vec3 cowWhere;
    private Vec3 standWhere;
    private Vec3 frameWhere;
    private boolean summoned;
    /** Where the three stood on the tick before, to tell when they stand still; {@code null} until seen. */
    private Vec3[] seenSpots;
    /** What the sandbox's server has of them, read on its own thread. */
    private ServerReading<boolean[]> entitiesOnServer;
    private boolean entitiesAnswered;
    private boolean standMoved;
    private boolean frameChanged;
    private boolean killAsked;
    private boolean cowGone;
    /** The slot the sword with the enchantment is in when the key is pressed, and what the sandbox's server has of the enchantment, read on its own thread. */
    private int swordSlot;
    private ServerReading<Integer> enchantmentOnServer;
    private boolean enchantmentAnswered;
    private ServerReading<Integer> customEnchantmentOnServer;
    private boolean customEnchantmentAnswered;
    /** A dropped stick the real server is asked to do away with in the tick of the key, which it does at once, and whether it was gone when the sandbox took over. */
    private Entity doomed;
    private Vec3 doomedWhere;
    /** A chicken asked after the same way, which dies first and is gone a second later. */
    private Entity chicken;
    private boolean doomedGoneAtTakeOver;
    /** The second cow of the mob iteration, with a mind of its own, as the client has it, and where it stood at the key. */
    private Entity awake;
    private Vec3 awakeWhere;
    /** Whether the player has taken the wheat in hand in the sandbox, and whether the cow with a mind of its own has come to it. */
    private boolean wheatTaken;
    private boolean cowCame;
    /** What the screen has of the two cows' minds at the key: whether each is without one. */
    private boolean cowMindless;
    private boolean awakeMindless;
    private boolean commandsSent;
    /** What the sandbox's server said last of the entities of the mob iteration; written on its thread. */
    private volatile boolean[] entitiesLastAnswer;
    /** The minecart of the riding iteration as the client has it, and how far that iteration has got. */
    private Entity cart;
    private Vec3 riderSpot;
    private boolean mounted;
    private boolean rideAnswered;
    private ServerReading<Boolean> rideOnServer;
    private boolean letOffAsked;
    private int letOffAskedAt;
    private boolean letOff;
    /** What is said for the crowd, and how much of it has been sent. */
    private List<String> crowdCommands = List.of();
    private int crowdSent;
    /** Whether the crowd has come, has been told of the steed and the armour stand, and stands still; and where the player stood when it was asked for. */
    private boolean crowdAskedFor;
    private boolean crowdTold;
    private int crowdToldAt;
    private Vec3[] crowdSpots;
    private int crowdStill;
    private boolean crowdSettled;
    private BlockPos crowdFrom;
    /** Where the body stood before the player got into the minecart, and whether the real server has been asked to put it back there. */
    private Vec3 stoodBeforeTheCart;
    private boolean putBackAsked;
    /** The crowd as the client has it when the key is pressed, and where each stood. */
    private List<Entity> crowd = List.of();
    private List<Vec3> crowdWhere = List.of();
    private final Map<Integer, Difficulty> firstCrowdDifficulty = new ConcurrentHashMap<>();
    private ServerReading<CrowdOnServer> crowdOnServer;
    /** The last answer of the sandbox's server about the crowd: the one taken in the tick that gives up is of a reading just asked for. */
    private CrowdOnServer crowdLastAnswer;
    private boolean crowdAnswered;
    private boolean crowdMovedAsked;
    private boolean crowdMoved;
    /**
     * The steed and the baby zombie of the crowd, as the client has them; how many of the crowd are on a
     * leash; and what was done to the two in the sandbox. For the helmet it is the zombie and not the
     * bogged, whose helmet the sun wears down as it keeps the bogged from burning: the real server says
     * so again meanwhile, and the helmet would come back without the sandbox's doing (run 220).
     */
    private LivingEntity steed;
    private LivingEntity helmeted;
    private int leashedOnes;
    /** The two tamed ones of the crowd as the client has them; what the sandbox's server said last of the wolf's owner, read on its own thread; and whether it has said. */
    private LivingEntity pet;
    private LivingEntity kitten;
    private ServerReading<String> petsOwnerOnServer;
    private boolean petAnswered;
    /** The villager of the crowd as the client has it, what is said of it by name, what the sandbox's server said of its own, read on its own thread, and whether it has said. */
    private LivingEntity villager;
    private String villagerSaid;
    private ServerReading<String> villagerOnServer;
    private boolean villagerAnswered;
    /** The burning one and the creeper of the crowd as the client has them, and how far the creeper had swollen when the key was pressed. */
    private LivingEntity burning;
    private Creeper creeper;
    private int swellingAtKey;
    private int swellingAtTakeOver;
    /** How the lighting of the creeper before the key has got: asked for, and when; and how many ticks the screen has counted since. */
    private boolean creeperLit;
    private int creeperLitAt;
    /** The server that answers for the real one in the told iterations; {@code null} in the others. */
    private PretendServux pretend;
    /** The villager, the cow and the zombie of the told iterations as the client has them, and where the chest is. */
    private Entity trader;
    private Entity toldCow;
    private Entity hitter;
    private BlockPos chest;
    /** Where the three stood when the key was pressed. */
    private List<Vec3> toldWhere = List.of();
    /** How whole the three were as the key was pressed, for a message. */
    private String toldWholeAtKey = "";
    private boolean toldOnesCome;
    /** What the sandbox's server has of what it was told in full, read on its own thread; what it said last, and whether both of it has been seen. */
    private ServerReading<ToldOnServer> toldOnServer;
    private ToldOnServer toldLast;
    /** The tick of the sandbox at which its server last had all four, the reading of then, and the tick at which it first had not all of them. */
    private int toldAllThereTick;
    private ToldOnServer toldAllThereLast;
    private int toldMissingTick;
    private boolean toldSeen;
    private boolean keptSeen;
    /** Whether the questions were seen to be as the server's generation has them, and to pass the hold the sandbox keeps. */
    private boolean questionsLookedAt;
    /** Whether the sandbox's hold was seen to let a question through to the real server and nothing else. */
    private boolean theHoldLookedAt;
    /** How many questions the client's connection had written when the key was pressed. */
    private int questionsAtKey;
    /** Whether the chest of the real world was opened after leaving, when, and whether it was seen into. */
    private boolean realChestOpened;
    private int realChestOpenedAt;
    private boolean realChestChecked;
    /** What the sandbox's server has of what is not told of the two, read on its own thread, and whether it has said. */
    private ServerReading<int[]> untoldOnServer;
    private boolean untoldAnswered;
    /** How far the player's use of the wolf in the sandbox has got: brought near, used, stood up. */
    private boolean petBrought;
    private boolean petUsed;
    private boolean petObeyed;
    private int petUsedAt;
    /** What the game said on the client of the player's use of the wolf, and how the wolf is on the sandbox's server when it has not shown, read on its own thread. */
    private InteractionResult petUsedHow;
    private ServerReading<String> wolfOnServer;
    private boolean crowdChangedAsked;
    private boolean crowdChanged;
    private Entity retrackSource, retrackReplacement;
    private volatile boolean retrackSent;
    private volatile String retrackFailure;
    private int retrackStarted;
    /** Where a command in the sandbox put every armour stand: a block east of where the player stood. */
    private Vec3 crowdStandsAt;
    /** Whether the return has been looked at, and how many more sweeps of what was summoned are to follow. */
    private boolean returnLookedAt;
    private int sweepsLeft;
    /** A tag of the game's own registry, the dimension type and the world's registries: they must be the same objects throughout. */
    private HolderSet.Named<Block> tagBefore;
    private Object dimensionTypeBefore;
    private Object registriesBefore;
    private long entryPause;
    private long exitPause;
    private long entryPauseTotal;
    private long exitPauseTotal;
    private long openMillisTotal;
    private long exitMillisTotal;
    private long returnStarted;
    /** Where a block the real server places lands while the sandbox is open, in the first iteration. */
    private BlockPos serverChange;
    /** Whether the real server's block was seen to be kept for the way back, in the first iteration. */
    private boolean changeChecked;
    /** Whether the block above the emerald marker, where a stone is placed in the sandbox, was seen to be air. */
    private boolean roomChecked;
    private boolean deferredPacketsChecked;
    private boolean blockEntityDataCompatChecked;
    private boolean xaeroPayloadChecked;
    private boolean xaeroParkedPayloadChecked;
    private boolean leftoverChecked;
    /** Where the player stood when the markers were taken down, and whether they have been moved to where the player stands since. */
    private BlockPos markersFrom;
    private boolean markersMoved;
    private boolean timeRequested;
    private long timeTarget;
    /** How far the player got with what they do in the sandbox, and from which tick the answer is waited for. */
    private int actStep;
    private int actWaitFrom;
    /** Where the player was put when they walked off: two blocks away, where there is room to stand. */
    private Vec3 stepTo = Vec3.ZERO;
    /** Where the client has had its player these last ticks since walking off, the oldest first. */
    private final Deque<Vec3> positionsHad = new ArrayDeque<>();
    /** Whether the key was pressed with a sandbox made ready, as is so from the second iteration on. */
    private boolean pressedWithOneReady;
    /** Whether what has to be so before the key was seen to be, once per iteration; see {@link #readyForTheKey}. */
    private boolean readyChecked;
    /**
     * How long the sandbox may take to be in charge when the key came while it was still being made ready.
     * It is begun the moment the last one is left and takes half a second to be ready, a little more on
     * a busy machine; a server started from the key on takes two.
     */
    private static final long WAIT_FOR_READY_MILLIS = 1500L;
    /** Ticks QUICK waits for a sandbox to be being made, and for the picture to be still, before it presses anyway. */
    private static final int QUICK_WAIT_TICKS = 40;
    /** The sandbox that was being made ready when QUICK pressed the key. */
    private SandboxSession beingMade;
    private boolean beingMadeHadServer;
    /** Whether the one entry that comes while the next sandbox is still being made ready has been made. */
    private boolean quickAgain;
    /** Whether the second of the two quick entries has been made, see QUICK. */
    private boolean quickSecond;
    /** When leaving the last sandbox was asked for, in nanoseconds of the game's clock; the next one is to be made ready before that. */
    private long lastLeftNanos;
    /** How long the first of the two quick entries stays in the sandbox. */
    private static final int SHORT_STAY_TICKS = 3;
    /** The longest the screen went without a new frame from the entry read to leaving. */
    private long stayPause;
    /** Ticks KEY may let the sandbox take to be in charge, or gone, with the key held down. */
    private static final int KEY_WAIT_TICKS = 120;
    /** How long the key is held down on end, in the sandbox and out of it. */
    private static final int KEY_HOLD_TICKS = 10;
    /** How many ticks after the key is pressed again the sandbox may take to be left. */
    private static final int KEY_LEAVES_WITHIN_TICKS = 3;
    /** Where the part KEY is with the key: down or up, and in the sandbox or out of it. */
    private enum KeyAt {
        /** Held down since before the key was struck: on the way in. */
        DOWN_GOING_IN,
        DOWN_IN,
        UP_IN,
        /** Pressed again, and held: opens the exit screen (0.2.4). */
        DOWN_GOING_OUT,
        /** Held in the sandbox with the exit screen open, until Discard is pressed. */
        DOWN_IN_EXIT_SCREEN,
        /** Discard was pressed; waiting for the sandbox to be gone while the key is still held. */
        DOWN_CLICKED_DISCARD,
        DOWN_OUT,
        UP_OUT,
        DOWN_GOING_IN_AGAIN,
        DOWN_IN_AGAIN,
        UP_IN_AGAIN,
        PLAIN_LEAVING
    }
    private KeyAt keyAt = KeyAt.DOWN_GOING_IN;
    /** Ticks since the part KEY came to where it is. */
    private int keyTicks;
    /** The sandbox made ready in the background while the first of the part KEY was in charge, as it was left. */
    private SandboxSession nextWhenLeft;
    /** Whether the part KEY has been gone through. */
    private boolean keyTried;
    /** Whether the part COLLIDING has been gone through. */
    private boolean collided;
    /** How many sandboxes the part COLLIDING has entered and left, counting the one just left. */
    private int collisions;
    /** Ticks the part COLLIDING is where it is. */
    private int collideTicks;
    /** How many entries the part COLLIDING may make until its leaving falls in the next sandbox's configuration. */
    private static final int COLLISION_TRIES = 8;
    /** Ticks the part COLLIDING waits in a sandbox for the next one to be found in its configuration, and for one to be ready. */
    private static final int COLLISION_WAIT_TICKS = 40;
    /** Ticks the part COLLIDING waits for the world to be still again after a leaving. */
    private static final int COLLISION_SETTLE_TICKS = 40;
    /** Where the part COLLIDING is. */
    private enum Colliding {
        /** Out of the sandbox: the next sandbox is waited for, then the key. */
        PRESS,
        /** On the way in. */
        GOING_IN,
        /** In charge: the next sandbox is watched for its configuration, then the key again. */
        INSIDE,
        /** On the way out. */
        GOING_OUT,
        /** Out again: the world is waited for to be still before the next entry, or the end. */
        SETTLING,
        /** The next sandbox, left in its configuration, is waited for to be made ready. */
        SURVIVED
    }
    private Colliding colliding = Colliding.PRESS;
    /** The sandbox made ready in the background as the part COLLIDING is leaving one, and whether it was in its configuration then. */
    private SandboxSession nextAtLeaving;
    private boolean configuringAtLeaving;
    /** Whether the next sandbox was in its configuration still, the moment after the sandbox was left. */
    private boolean configuringAfterLeaving;
    /** Fabric API's configuration addon as the key came: the next sandbox's when that one was in its configuration then. */
    private ClientConfigurationNetworkAddon configurationAddonAtKey;
    /** Whether the server of the sandbox made ready meanwhile was kept where run 275's window is up to a leaving, see {@link #holdTheNext}. */
    private volatile boolean heldTheNext;
    /** Whether a leaving of the part COLLIDING fell in the next sandbox's configuration. */
    private boolean hit;
    /** Whether the part COLLIDING asked to leave at the start of the tick, see {@link #tickStart}. */
    private boolean askedAtStart;
    /**
     * Whether the server of the sandbox made ready meanwhile is to be kept where run 275's window is,
     * see {@link #holdTheNext}. Written on the client's thread, read on that server's network thread.
     */
    private volatile boolean holdingTheNext;
    /** The server of the sandbox made ready meanwhile whose configuration is to be kept, see {@link #holdTheNext}; {@code null} when none is. */
    private volatile SandboxServer heldFor;
    /** How long at the most the server of the sandbox made ready meanwhile is kept, see {@link #holdTheNext}: in case nothing lets it go on. The part STUCK_LOGIN keeps it for longer. */
    private volatile long holdMillis = 5_000L;
    /** Whether the event at which the server is kept is listened for, see {@link #holdTheNext}. */
    private boolean listeningForTheNext;
    /** Where the part STUCK_LOGIN is. */
    private enum Stuck {
        /** A sandbox is entered and left, and the next one's server kept before its login begins. */
        FINDING,
        /** The next sandbox's server is kept from letting the client in: the sandbox is to be given up in time. */
        HELD,
        /** Given up: another is waited for to be made ready. */
        GONE
    }
    private Stuck stuck = Stuck.FINDING;
    private int stuckTicks;
    /** The sandbox made ready meanwhile whose login is kept from coming to an end in the part STUCK_LOGIN. */
    private SandboxSession stuckSandbox;
    /** What had kept a sandbox from being made ready before the one of the part STUCK_LOGIN began logging in; the failure noted then is another. */
    private Throwable failureBefore;
    /** Ticks the part STUCK_LOGIN waits for it to be given up: the time a login may take, and a margin. */
    private static final int STUCK_WAIT_TICKS = 260;
    /** Ticks the part STUCK_LOGIN waits for another to be made ready then: ten seconds after a failure, and the making. */
    private static final int STUCK_ANOTHER_TICKS = 320;
    /** How long the part STUCK_LOGIN keeps a server at the most, in milliseconds. */
    private static final long STUCK_HOLD_MILLIS = 40_000L;
    /** How far the server of the sandbox made ready lets its player see and simulates, read on its own thread. */
    private ServerReading<int[]> waitingReach;
    /** The same for the sandbox in charge. */
    private ServerReading<int[]> reachInCharge;
    /** Whether the server in charge has said how far it sees. */
    private boolean reachAnswered;
    /** Whether the server in charge has the chunks around its player at hand, read on its own thread in the first tick of the sandbox; see in-charge-when-settled. */
    private ServerReading<Boolean> settledAtOnce;
    /** Whether the server in charge has said so. */
    private boolean settledChecked;
    /** What the sandbox's server says of where its player waits, asked on its own thread. */
    private ServerReading<ResourceKey<Level>> waitingIn;
    /** The stone put over the player's head by a command in the first tick of the sandbox, and whether it was seen. */
    private BlockPos atOnce;
    private boolean atOnceChecked;
    private boolean threadsCountedAtTheEnd;
    /** Where the sandbox's server has its one player, asked of the server on its own thread; the client's thread does not wait for the answer. */
    private ServerReading<Vec3> playersPosition;
    /** Whether the server has said where it started its player. */
    private boolean stanceAnswered;

    /**
     * Creates the scenario.
     *
     * @param ackFile    the file the launcher creates when the game may close
     * @param iterations how often the sandbox is opened and closed
     */
    SandboxTest(Path ackFile, int iterations) {
        this.ackFile = ackFile;
        this.iterations = iterations;
    }

    @Override
    public String name() {
        return "sandbox/" + part.name();
    }

    @Override
    public long timeoutMillis() {
        return switch (part) {
            case PREPARING -> OPEN_TIMEOUT_MILLIS;
            case COMMAND, ACT, WAIT_LAUNCHER -> COMMAND_TIMEOUT_MILLIS;
            default -> DEFAULT_TIMEOUT_MILLIS;
        };
    }

    /** The markers of this scenario, placed once the client is in the world. */
    List<Marker> markers(Minecraft mc, SelfTestRun run) {
        BlockPos pos = mc.player.blockPosition();
        markersFrom = pos.immutable();
        markers = List.of(
                JoinWorld.goldMarker(mc, run),
                new Marker("diamond", Blocks.DIAMOND_BLOCK, pos.west(2)),
                new Marker("emerald", Blocks.EMERALD_BLOCK, pos.north(2)));
        return markers;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        partTicks++;
        ticks++;
        switch (part) {
            case BASELINE -> {
                JoinWorld.requireInWorld(mc, run);
                if (!leftoverChecked) {
                    // The launcher left a world of a sandbox where the game keeps them, as an earlier run
                    // of the game leaves one behind when it crashes or is killed. Nothing is left to do
                    // that by hand: the game removes what it finds there when it starts.
                    leftoverChecked = true;
                    Path leftover = SandboxServer.root().resolve(LEFTOVER);
                    boolean there = Files.exists(leftover);
                    run.check("leftovers-swept", !there, "a world left behind where the game keeps those of sandboxes, "
                            + leftover + ", " + (there ? "is still there" : "is gone"));
                    Path unknown = SandboxServer.root().resolve("sandbox-unowned-leftover").resolve("keep");
                    run.check("unowned-leftover-preserved", Files.isRegularFile(unknown),
                            "unowned sandbox-prefixed path still exists");

                }
                if (!markersMoved) {
                    // The launcher has had the player stand on the test spot since the markers were taken down, round
                    // wherever they stood when they came into the world, and moved the markers by the difference.
                    markersMoved = true;
                    markers = JoinWorld.movedTo(markers, markersFrom, mc);
                }
                if (!deferredPacketsChecked) {
                    deferredPacketsChecked = true;
                    String failure = DeferredPacketsRegression.failure(mc.level, mc.player.blockPosition());
                    run.check("deferred-section-updates", failure == null, failure == null
                            ? "all three positions in a section update survived and the later update won"
                            : failure);
                }
                if (!blockEntityDataCompatChecked) {
                    blockEntityDataCompatChecked = true;
                    String failure = BlockEntityDataCompatRegression.failure(mc.level.registryAccess());
                    run.check("servux-nested-item-components", failure == null, failure == null
                            ? "unknown enchantments and item components were removed while known data and removal markers survived"
                            : failure);
                }
                if (!roomChecked) {
                    // Above the emerald marker is where a stone is placed in the sandbox. The launcher clears
                    // it after placing the markers, for the soak leaves blocks around the player's spot and
                    // the test world is kept between runs; that may still be on its way.
                    BlockPos aboveEmerald = markers.get(2).pos().above();
                    if (!mc.level.getBlockState(aboveEmerald).isAir()) {
                        if (partTicks < 100) {
                            return this;
                        }
                        run.check("room-above-the-markers", false, "above the emerald marker is still " + mc.level.getBlockState(aboveEmerald));
                    }
                    roomChecked = true;
                    run.check("room-above-the-markers", true, "above the emerald marker is air");
                }
                if (partTicks >= SETTLE_TICKS) {
                    takeBaseline(mc, run);
                    // The player has something to lose: what the sandbox does to the inventory has to be undone.
                    // What an earlier run left in the first slot goes first; the test world is kept between runs.
                    mc.getConnection().sendCommand("item replace entity @s hotbar.0 with minecraft:air");
                    // What an earlier run left of the sword with the enchantment goes first.
                    mc.getConnection().sendCommand("clear @s minecraft:diamond_sword");
                    mc.getConnection().sendCommand("give @s minecraft:stone 5");
                    mc.getConnection().sendCommand("give @s minecraft:diamond_sword[minecraft:enchantments={\"minecraft:sharpness\":"
                            + ENCHANTED_LEVEL + ",\"oleland:frostbite\":" + CUSTOM_ENCHANTED_LEVEL + "}]");
                    // The test world is kept between runs, and an earlier one may have stopped in the rainy
                    // iteration: the weather, the difficulty, the border and the player's effects are put back,
                    // and what the mob iteration summoned does not stay: an earlier run may have stopped in it.
                    putTheWorldBack(mc);
                    mc.getConnection().sendCommand("kill @e[type=!minecraft:player]");
                    return advance(Part.STOCK);
                }
            }
            case STOCK -> {
                JoinWorld.requireInWorld(mc, run);
                ItemStack stack = mc.player.getInventory().getItem(0);
                int sword = whereTheSwordIs(mc);
                if (stack.is(Blocks.STONE.asItem()) && stack.getCount() == 5 && sword >= 0) {
                    swordSlot = sword;
                    run.note("the player carries " + stack + " in the first slot, and a sword with sharpness "
                            + ENCHANTED_LEVEL + " in slot " + swordSlot);
                    return advance(Part.TURN);
                }
                if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("player-stocked", false, "the first slot holds " + stack + " after asking for five stones; the sword with sharpness "
                            + ENCHANTED_LEVEL + " is " + (sword < 0 ? "nowhere in the inventory" : "in slot " + sword));
                }
            }
            case TURN -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks == 1) {
                    settledScreen = Set.of();
                    settledTicks = 0;
                    pictureTicks = 0;
                    readyChecked = false;
                    weatherReady = false;
                    if (rainyIteration()) {
                        // It rains, it is hard, the world has a border of its own and the player is quick. The
                        // rain takes five seconds to come up: the sandbox's server is to have all of that, as
                        // the screen does, when the key is pressed.
                        WorldBorder border = mc.level.getWorldBorder();
                        borderBefore = new double[]{border.getCenterX(), border.getCenterZ(), border.getSize()};
                        borderX = mc.player.getBlockX();
                        borderZ = mc.player.getBlockZ();
                        // With a decimal point: a whole number is taken as the middle of that block.
                        mc.player.connection.sendCommand("worldborder center " + borderX + " " + borderZ);
                        mc.player.connection.sendCommand("worldborder set " + SMALL_BORDER);
                        mc.player.connection.sendCommand("difficulty hard");
                        mc.player.connection.sendCommand("effect give @s minecraft:speed " + QUICK_SECONDS + " 0");
                        mc.player.connection.sendCommand("weather rain");
                    } else if (iteration == CLEAR_ITERATION && !quickAgain) {
                        // Asked to stop a moment ago: the key is to come while the rain is still going down.
                        putTheWorldBack(mc);
                    } else if (mobIteration()) {
                        // Three things of the real world near the player: an animal, something that does not
                        // move by itself, and something hanging on a block. The frame lies on the floor where
                        // the player stands, on the block they stand on. The cow has no mind of its own on
                        // the real server, so that it keeps out of the player's way there.
                        cow = null;
                        stand = null;
                        frame = null;
                        doomed = null;
                        awake = null;
                        summoned = false;
                        seenSpots = null;
                        // A second cow, south of the player, with a mind of its own, and wheat in the player's pocket. In the sandbox the
                        // player is to take the wheat in hand, and it is to come. Not in hand until then, or it would come on the real server.
                        mc.player.connection.sendCommand("give @s minecraft:wheat 1");
                        mc.player.connection.sendCommand("summon minecraft:cow ~ ~ ~-" + AWAKE_COW_AWAY + " {Silent:1b,Tags:[\"oleland_awake\"]}");
                        mc.player.connection.sendCommand("summon minecraft:cow ~ ~ ~3 {NoAI:1b,Silent:1b}");
                        mc.player.connection.sendCommand("summon minecraft:armor_stand ~2 ~ ~3");
                        // On the floor where the player stands. What hangs in a block is summoned with the place and the block it hangs in:
                        // the block is looked for near where the entity is as it is read, which is nowhere until it is told, and the
                        // server puts an error in its log for it (run 230).
                        Vec3 whereThePlayerStands = mc.player.position();
                        mc.player.connection.sendCommand("summon minecraft:item_frame " + whereThePlayerStands.x + " " + whereThePlayerStands.y + " " + whereThePlayerStands.z
                                + " {Pos:[" + whereThePlayerStands.x + "," + whereThePlayerStands.y + "," + whereThePlayerStands.z + "],Facing:1b,block_pos:[I;"
                                + (int) Math.floor(whereThePlayerStands.x) + "," + (int) Math.floor(whereThePlayerStands.y) + "," + (int) Math.floor(whereThePlayerStands.z)
                                + "],Item:{id:\"minecraft:diamond\",count:1}}");
                        // And two the real server is asked to do away with just as the key is pressed. The stick is
                        // gone from it at once; the chicken a second later, for it dies first, and what it drops is
                        // made meanwhile. Whether each word comes before the sandbox takes over, which takes a few
                        // ticks, or in the meantime is not the test's to say, and both are to end the same way:
                        // gone after leaving, and nowhere but the screen until the word comes.
                        chicken = null;
                        mc.player.connection.sendCommand("summon minecraft:chicken ~-2 ~ ~3 {NoAI:1b,Silent:1b}");
                        mc.player.connection.sendCommand("summon minecraft:item ~-3 ~ ~1 {Item:{id:\"minecraft:stick\",count:1}}");
                    } else if (ridingIteration()) {
                        // Something to ride in: the player gets in, and is in it when the key is pressed.
                        cart = null;
                        riderSpot = null;
                        mounted = false;
                        stoodBeforeTheCart = mc.player.position();
                        putBackAsked = false;
                        mc.player.connection.sendCommand("summon minecraft:minecart ~ ~ ~2");
                        putBackAsked = false;
                    } else if (crowdIteration()) {
                        // A crowd round the player of nearly every kind of entity there is. Sent a few commands at a time, below.
                        crowdCommands = theCrowdCommands(mc);
                        crowdSent = 0;
                        crowdAskedFor = false;
                        crowdTold = false;
                        crowdSpots = null;
                        crowdStill = 0;
                        crowdSettled = false;
                        creeperLit = false;
                        creeperLitAt = 0;
                    } else if (toldIteration()) {
                        // Three standing round the player, and a chest with something in it on the real server's word alone: what the screen
                        // is not told of them the sandbox's server is told, see theServerTellsInFull.
                        trader = null;
                        toldCow = null;
                        hitter = null;
                        chest = null;
                        toldOnesCome = false;
                        pretend = null;
                        realChestOpened = false;
                        realChestChecked = false;
                        mc.player.connection.sendCommand("setblock ~" + CHEST_EAST + " ~ ~" + CHEST_SOUTH + " minecraft:chest");
                        // Where the zombie is to stand is cleared first: the world is used again between runs, and in run 252 the zombie
                        // stood in a gold block with an iron block at its head, left there by another scenario four blocks west.
                        mc.player.connection.sendCommand("setblock ~-" + TOLD_AWAY + " ~ ~ minecraft:air");
                        mc.player.connection.sendCommand("setblock ~-" + TOLD_AWAY + " ~1 ~ minecraft:air");
                        mc.player.connection.sendCommand("summon minecraft:villager ~ ~ ~-" + TOLD_AWAY + " {NoAI:1b,Silent:1b}");
                        mc.player.connection.sendCommand("summon minecraft:cow ~ ~ ~" + TOLD_AWAY + " {NoAI:1b,Silent:1b}");
                        // With a helmet, that the sun does not do away with it before the key.
                        mc.player.connection.sendCommand("summon minecraft:zombie ~-" + TOLD_AWAY + " ~ ~ {NoAI:1b,Silent:1b,"
                                + "equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}");
                    }
                    // The player looks somewhere else every time. The angle is not wrapped: it goes on past
                    // ±180° after enough turns, and the sandbox has to cope with that.
                    lookYaw = yawFor(iteration);
                    lookPitch = pitchFor(iteration);
                    mc.player.setYRot(lookYaw);
                    mc.player.setXRot(lookPitch);
                    return this;
                }
                if (crowdIteration() && crowdSent < crowdCommands.size()) {
                    int until = Math.min(crowdSent + CROWD_PER_TICK, crowdCommands.size());
                    for (; crowdSent < until; crowdSent++) {
                        mc.player.connection.sendCommand(crowdCommands.get(crowdSent));
                    }
                }
                // A person turns, sees where they look, and presses afterwards: the test presses once the
                // last picture drawn shows the new look. Ticks can pass without a frame in between, so
                // ticks are not what to count.
                boolean drawn = Math.abs(Mth.wrapDegrees(mc.gameRenderer.getMainCamera().yRot() - lookYaw)) < LOOK_TOLERANCE
                        && Math.abs(mc.gameRenderer.getMainCamera().xRot() - lookPitch) < LOOK_TOLERANCE;
                if (!drawn) {
                    if (++pictureTicks > LOOK_WAIT_TICKS) {
                        run.check("picture-shows-the-look#" + iteration, false, "the player looks " + lookYaw + "° / " + lookPitch
                                + "°; the last picture drawn shows " + mc.gameRenderer.getMainCamera().yRot() + "° / "
                                + mc.gameRenderer.getMainCamera().xRot() + "° after " + pictureTicks + " ticks");
                    }
                    return this;
                }
                if (!worldIsStill(mc)) {
                    // The real world is still drawing something again, or still applying light it received.
                    if (++pictureTicks > LOOK_WAIT_TICKS) {
                        run.check("world-becomes-still#" + iteration, false, "after " + pictureTicks + " ticks in a row: left to compile="
                                + mc.levelRenderer.getSectionRenderDispatcher().getCompileQueueSize() + ", waiting to be uploaded="
                                + mc.levelRenderer.getSectionRenderDispatcher().getToUpload() + ", light updates waiting="
                                + ((ClientLevelAccessor) mc.level).oleland$lightUpdates().size() + ", light work="
                                + mc.level.getChunkSource().getLightEngine().hasLightWork() + ", chunks the server shows that are not on the client="
                                + notShownYet(mc, ((OptionsAccessor) mc.options).oleland$serverRenderDistance(), null));
                    }
                    return this;
                }
                // What is on the screen has to have stopped changing as well: the renderer works out what
                // can be seen a little at a time, and a section it has just drawn can bring others into view.
                Set<Long> onScreen = drawnSections(mc);
                if (onScreen.equals(settledScreen)) {
                    settledTicks++;
                } else {
                    settledScreen = onScreen;
                    settledTicks = 1;
                }
                if (settledTicks < PICTURE_SETTLE_TICKS) {
                    if (++pictureTicks > LOOK_WAIT_TICKS) {
                        run.check("picture-settles#" + iteration, false, "after " + pictureTicks + " ticks in a row the sections on the screen are"
                                + " still changing: " + onScreen.size() + " now");
                    }
                    return this;
                }
                pictureTicks = 0;
                if (!weatherReady && !theWorldIsAsAsked(mc)) {
                    // The rain takes five seconds to come up, or to go; the rest comes at once. It is
                    // waited for before the sandbox made ready is looked at, so that that is looked at
                    // right before the key: another is made ready in the meantime, as after any wait.
                    if (partTicks > WEATHER_WAIT_TICKS) {
                        run.check("world-as-asked#" + iteration, false, howTheWorldIs(mc));
                    }
                    return this;
                }
                weatherReady = true;
                if (mobIteration() && !summoned) {
                    // Waited for before the sandbox made ready is looked at, as the weather is.
                    if (!summonsAreSettled(mc)) {
                        if (partTicks > WEATHER_WAIT_TICKS) {
                            run.check("summons-arrive#" + iteration, false, "a cow, an armour stand and an item frame were asked for "
                                    + partTicks + " ticks ago; the client has " + (cow == null ? "no cow" : "the cow at " + cow.position())
                                    + ", " + (stand == null ? "no armour stand" : "the armour stand at " + stand.position()) + " and "
                                    + (frame == null ? "no item frame" : "the item frame at " + frame.position()) + " and "
                                    + (chicken == null ? "no chicken" : "the chicken at " + chicken.position()) + " and "
                                    + (doomed == null ? "no stick" : "the stick at " + doomed.position()) + " and "
                                    + (awake == null ? "no second cow" : "the second cow at " + awake.position()));
                        }
                        return this;
                    }
                    double awakeAway = awake.position().distanceTo(mc.player.position());
                    if (awakeAway < AWAKE_COW_LEAST || awakeAway > AWAKE_COW_MOST) {
                        // It strolled. Put back where it was asked for, and waited for again: it is to come from a good way off.
                        mc.player.connection.sendCommand("tp @e[tag=oleland_awake,limit=1] ~ ~ ~-" + AWAKE_COW_AWAY);
                        seenSpots = null;
                        return this;
                    }
                    summoned = true;
                }
                if (ridingIteration() && !mounted) {
                    // Also waited for before the sandbox made ready is looked at.
                    if (!sitsStillInIt(mc)) {
                        if (partTicks > WEATHER_WAIT_TICKS) {
                            run.check("sits-in-the-cart#" + iteration, false, "a minecart was summoned " + partTicks + " ticks ago; the client has "
                                    + (cart == null ? "none" : "one at " + cart.position()) + ", and the player "
                                    + (mc.player.getVehicle() == null ? "rides nothing" : "rides " + mc.player.getVehicle()));
                        }
                        return this;
                    }
                    mounted = true;
                }
                if (crowdIteration() && !crowdSettled) {
                    if (!theCrowdHasCome(mc)) {
                        if (partTicks > CROWD_WAIT_TICKS) {
                            crowdSettled = true;
                            run.check("crowd-comes#" + iteration, false, howTheCrowdStands(mc));
                        }
                        return this;
                    }
                    if (!crowdTold) {
                        tellTheCrowd(mc);
                        return this;
                    }
                    if (partTicks - crowdToldAt < CROWD_TOLD_TICKS) {
                        return this;
                    }
                    if (!theCrowdStandsStill(mc)) {
                        crowdStill = 0;
                        if (partTicks > CROWD_WAIT_TICKS) {
                            crowdSettled = true;
                            run.note("the crowd does not stand still " + partTicks + " ticks after it was asked for; the key comes as it is");
                        }
                        return this;
                    }
                    if (++crowdStill < CROWD_STILL_TICKS) {
                        return this;
                    }
                    crowdSettled = true;
                }
                if (crowdIteration() && !creeperLit) {
                    // Lit as flint and steel lights one, a little before the key: the screen is to have seen it swelling for ten ticks,
                    // and the sandbox's creeper is to be as far along when it takes over. Its fuse is long, so the real server does
                    // without it neither: only the sandbox's bursts, and only as a creeper made by the game would.
                    creeperLit = true;
                    creeperLitAt = partTicks;
                    mc.player.connection.sendCommand("data merge entity @e[tag=oleland_crowd,type=minecraft:creeper,limit=1] {ignited:1b}");
                    return this;
                }
                if (crowdIteration() && howFarTheCreeperHasSwollen(theCreeperOnTheScreen(mc)) < CREEPER_SWOLLEN_BEFORE_KEY) {
                    // The command takes a tick to be read, and the screen one more to hear of it.
                    if (partTicks - creeperLitAt > CREEPER_LIT_WAIT_TICKS) {
                        Creeper lit = theCreeperOnTheScreen(mc);
                        run.check("creeper-lit#" + iteration, false, "the creeper was lit " + (partTicks - creeperLitAt) + " ticks ago, and the screen has "
                                + (lit == null ? "no creeper" : "it swelling for " + howFarTheCreeperHasSwollen(lit) + " ticks, told to swell " + lit.getSwellDir()
                                        + " ways, lit=" + lit.isIgnited()));
                    }
                    return this;
                }
                if (toldIteration() && !toldOnesCome) {
                    // Waited for before the sandbox made ready is looked at, as the others are.
                    if (!theToldOnesHaveCome(mc)) {
                        if (partTicks > WEATHER_WAIT_TICKS) {
                            run.check("told-ones-come#" + iteration, false, "a villager, a cow, a zombie and a chest were asked for " + partTicks
                                    + " ticks ago; the client has " + (trader == null ? "no villager" : "the villager at " + trader.position()) + ", "
                                    + (toldCow == null ? "no cow" : "the cow at " + toldCow.position()) + ", "
                                    + (hitter == null ? "no zombie" : "the zombie at " + hitter.position()) + ", and at " + chest + " "
                                    + mc.level.getBlockState(chest));
                        }
                        return this;
                    }
                    toldOnesCome = true;
                    theServerTellsInFull(mc, run);
                    return this;
                }
                if (!readyChecked) {
                    if (!readyForTheKey(mc, run)) {
                        // A sandbox is being made ready in the background since the last one was left.
                        return this;
                    }
                    // Asked once. The player is in the air for a few ticks before the key, and the test
                    // comes back here every tick of it.
                    readyChecked = true;
                }
                if (iteration == JUMP_ITERATION) {
                    if (jumpTicks < AIRBORNE_TICKS) {
                        if (jumpTicks == 0) {
                            mc.player.jumpFromGround();
                        }
                        jumpTicks++;
                        return this;
                    }
                }
                return press(mc, run);
            }
            case PREPARING -> {
                JoinWorld.requireInWorld(mc, run);
                if (toldIteration() && pretend != null) {
                    // The server answers what was asked of it while the player is on the way in: the questions go out from the tick after the key.
                    pretend.answer();
                }
                if (!SandboxManager.isActive()) {
                    run.check("sandbox-opens#" + iteration, false, "it was asked for " + partTicks + " ticks ago and nothing is on its way: "
                            + SandboxSession.lastFailure());
                }
                if (SandboxManager.state() != SandboxManager.State.ACTIVE) {
                    // The sandbox is being made ready. Nothing of that is to show: the world is the real one and goes on.
                    boolean goesOn = mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode
                            && mc.getConnection() == realListener && mc.screen == null && mc.getSingleplayerServer() == null;
                    run.check("world-goes-on-while-preparing#" + iteration, goesOn, "level is the real one=" + (mc.level == realLevel)
                            + ", player=" + (mc.player == realPlayer) + ", game mode=" + (mc.gameMode == realMode) + ", screen=" + mc.screen
                            + ", singleplayerServer=" + mc.getSingleplayerServer() + ", after " + partTicks + " ticks");
                    lastPos = mc.player.position();
                    lastYaw = mc.player.getYRot();
                    lastPitch = mc.player.getXRot();
                    lastDayTime = mc.level.getDayTime();
                    lastGameTime = mc.level.getGameTime();
                    rainBefore = mc.level.getRainLevel(1.0F);
                    rainingBefore = mc.level.isRaining();
                    chatBefore = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
                    return this;
                }
                tookOver(mc, run);
                return advance(Part.IN_SANDBOX);
            }
            case IN_SANDBOX -> {
                requireInSandbox(mc, run);
                if (!xaeroPayloadChecked) {
                    xaeroPayloadChecked = true;
                    SandboxSession session = SandboxSession.current();
                    boolean[] shown = {false};
                    Packet<?> id = new ClientboundCustomPayloadPacket(
                            new DiscardedPayload(Identifier.fromNamespaceAndPath("xaeroworldmap", "main")));
                    SandboxSession.dispatch(session.sandboxListener(), id, () -> shown[0] = true);
                    run.check("xaero-channel-kept-out#" + iteration, !shown[0],
                            "the sandbox's XAero channel " + (shown[0] ? "reached the client" : "was kept out"));
                }
                if (quickAgain && !quickSecond) {
                    // The first of the two quick entries: it was taken at once, and is left again after a few
                    // ticks, so that the one after it is still being made when the key comes again, see QUICK.
                    if (partTicks < SHORT_STAY_TICKS) {
                        return this;
                    }
                    return advance(Part.LEAVING);
                }
                if (toldIteration() && pretend != null) {
                    // The server answers what was asked of it, through the game's own reading of what comes. Most was answered on the way in, see
                    // PREPARING: a server that is not on this machine would take as long as the way in does.
                    pretend.answer();
                }
                if (toldIteration() && !questionsLookedAt && pretend != null) {
                    // Looked at once the asking is over, or once it has had long enough to be.
                    boolean allAsked = pretend.quietTicks() >= ASKING_QUIET_TICKS && pretend.askedOf(trader.getId()) && pretend.askedOf(toldCow.getId())
                            && pretend.askedOf(hitter.getId()) && pretend.askedAt(chest);
                    if (allAsked || partTicks > ACTION_WAIT_TICKS) {
                        questionsLookedAt = true;
                        SandboxSession.InFull inFull = SandboxSession.current().inFull();
                        run.check("questions-in-the-servers-words#" + iteration, allAsked && pretend.malformed() == 0 && inFull.askedOfEntities() == pretend.entitiesAskedOnce()
                                        && inFull.askedOfBlocks() == pretend.blocksAskedOnce(),
                                "protocol " + Servux.version() + ": the sandbox asked of " + inFull.askedOfEntities() + " entities and " + inFull.askedOfBlocks()
                                        + " block entities, and the server read questions of " + pretend.entitiesAskedOnce() + " and " + pretend.blocksAskedOnce()
                                        + " different ones (" + pretend.entitiesAsked() + " and " + pretend.blocksAsked() + " questions, asked again where unanswered)"
                                        + (pretend.malformed() == 0 ? ", each as its generation has them" : "; " + pretend.malformed() + " of them not as its generation has them")
                                        + ", " + partTicks + " ticks into the sandbox");
                    }
                }
                if (toldIteration() && questionsLookedAt && !theHoldLookedAt) {
                    theHoldLookedAt = true;
                    // While the sandbox is on, what the client sends is kept from the real server. A question for it is not, and nothing else is not.
                    Connection toTheRealServer = realListener.getConnection();
                    boolean questionKept = SandboxSession.toTheSandbox(toTheRealServer,
                            new ServerboundCustomPayloadPacket(new Servux.Question(Servux.ofAnEntity(1, Servux.version()), false)));
                    boolean elseKept = SandboxSession.toTheSandbox(toTheRealServer, new ServerboundMovePlayerPacket.StatusOnly(mc.player.onGround(), false));
                    run.check("questions-pass-the-hold#" + iteration, !questionKept && elseKept, "while the sandbox is in charge, a question for the real server is "
                            + (questionKept ? "kept from it" : "let through to it") + ", and another packet of the client's " + (elseKept ? "is kept from it" : "goes to it too"));
                }
                if (toldIteration() && !(toldSeen && keptSeen) && server != null) {
                    // What the sandbox's server has of what the screen was not told, read on its own thread. Asked anew until all of it is there: an
                    // answer comes a tick or two after its question, and one for a block may wait for the sandbox to have its chunk.
                    toldOnServer.ask(server, () -> whatWasToldOnTheServer(server));
                    ToldOnServer there = toldOnServer.take();
                    if (there != null) {
                        toldLast = there;
                        // For a message, when all four were last to be found, what was read then, and when one first was not.
                        if (there.allThere()) {
                            toldAllThereTick = partTicks;
                            toldAllThereLast = there;
                        } else if (toldMissingTick < 0) {
                            toldMissingTick = partTicks;
                        }
                        if (!toldSeen && there.told()) {
                            toldSeen = true;
                            run.check("told-in-full#" + iteration, true, there.how() + ", " + partTicks + " ticks into the sandbox; the server speaks protocol "
                                    + Servux.version());
                        }
                        if (!keptSeen && there.keptApart()) {
                            keptSeen = true;
                            run.check("what-the-sandbox-knows-better#" + iteration, true, there.howKept() + ", " + partTicks
                                    + " ticks into the sandbox, though the answer said otherwise");
                        }
                    }
                    if (partTicks > ACTION_WAIT_TICKS) {
                        if (!toldSeen) {
                            toldSeen = true;
                            String why = toldLast == null ? "the sandbox's server has said nothing in " + partTicks + " ticks" : toldLast.how();
                            if (toldLast != null && !toldLast.allThere()) {
                                why += "; all four were last found at tick " + toldAllThereTick + ", one first not at " + toldMissingTick
                                        + ", and then it was: " + (toldAllThereLast == null ? "nothing read" : toldAllThereLast.how());
                            }
                            run.check("told-in-full#" + iteration, false, why + ", " + partTicks + " ticks into the sandbox; the server speaks protocol "
                                    + Servux.version());
                        }
                        if (!keptSeen) {
                            keptSeen = true;
                            run.check("what-the-sandbox-knows-better#" + iteration, false, "not kept as it was " + partTicks + " ticks into the sandbox: "
                                    + (toldLast == null ? "nothing said" : toldLast.howKept()));
                        }
                    }
                }
                if (mobIteration() && entitiesAnswered && !commandsSent) {
                    // Once the sandbox's server has been heard to have them where the screen had them. By commands to
                    // the sandbox, as a player would: the stand somewhere else, another item in the frame.
                    commandsSent = true;
                    mc.player.connection.sendCommand("tp @e[type=minecraft:armor_stand,distance=..12] "
                            + (standWhere.x + STAND_STEP_X) + " " + standWhere.y + " " + (standWhere.z + STAND_STEP_Z));
                    mc.player.connection.sendCommand("data merge entity @e[type=minecraft:item_frame,limit=1] {Item:{id:\"minecraft:emerald\",count:1}}");
                }
                if (mobIteration() && entitiesAnswered && !wheatTaken) {
                    // As a key of the hotbar does: the slot is chosen here, and the game mode tells the sandbox so in its next tick. To the
                    // sandbox the player is its own, wheat in hand: the cow with a mind of its own is to come to it.
                    wheatTaken = true;
                    mc.player.getInventory().setSelectedSlot(theSlotWithWheat(mc));
                }
                if (mobIteration() && wheatTaken) {
                    cowHasCome(mc, run);
                }
                if (!enchantmentAnswered && server != null) {
                    // What the sandbox's server has of the enchantment, read on its own thread: the same sword with the
                    // same sharpness. What it holds is said in the terms of its own registries or it cannot say it at all.
                    enchantmentOnServer.ask(server, () -> theEnchantmentOnTheServer(server));
                    Integer level = enchantmentOnServer.take();
                    if (level != null) {
                        enchantmentAnswered = true;
                        run.check("sandbox-has-the-enchantment" + tag(), level == ENCHANTED_LEVEL, "the sandbox's server has sharpness " + level
                                + " on the sword it has, " + partTicks + " ticks after taking over; the client had " + ENCHANTED_LEVEL + " in slot " + swordSlot);
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        enchantmentAnswered = true;
                        run.check("sandbox-has-the-enchantment" + tag(), false, "the sandbox's server did not say in " + partTicks
                                + " ticks what enchantment it has on the sword");
                    }
                }
                if (!customEnchantmentAnswered && server != null) {
                    // The server-only entry and the tag it refers to must both be in the sandbox registry.
                    // Otherwise the whole stack would have lost the component while crossing into the world.
                    customEnchantmentOnServer.ask(server, () -> theCustomEnchantmentOnTheServer(server));
                    Integer level = customEnchantmentOnServer.take();
                    if (level != null) {
                        customEnchantmentAnswered = true;
                        run.check("sandbox-has-the-server-enchantment" + tag(), level == CUSTOM_ENCHANTED_LEVEL,
                                "the sandbox's server has oleland:frostbite " + level + " on the sword it has, "
                                        + partTicks + " ticks after taking over; the client had " + CUSTOM_ENCHANTED_LEVEL
                                        + " in slot " + swordSlot);
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        customEnchantmentAnswered = true;
                        run.check("sandbox-has-the-server-enchantment" + tag(), false,
                                "the sandbox's server did not say in " + partTicks
                                        + " ticks what server-only enchantment it has on the sword");
                    }
                }
                if (mobIteration() && !entitiesAnswered && server != null) {
                    // What the sandbox's server has of them, read on its own thread: the same entities, by the same
                    // ids, where the screen had them; and the chicken only if the real server had not done away with
                    // it by now. Asked anew until they are so: their chunks are still loading, and what the real server
                    // did away with takes a moment to go from the sandbox too.
                    entitiesOnServer.ask(server, () -> theEntitiesOnTheServer(server));
                    boolean[] onServer = entitiesOnServer.take();
                    if (onServer != null && onServer[0] && onServer[1] && onServer[2] && onServer[3] && onServer[4]) {
                        entitiesAnswered = true;
                        run.check("sandbox-has-the-entities#" + iteration, true, "the sandbox's server has the cow, the armour stand and the item frame by their ids, where the screen had them, the second cow too, and "
                                + (doomedGoneAtTakeOver ? "no stick, the real server having done away with it before" : "the stick, which the real server had not done away with yet"));
                        run.check("cows-keep-their-minds#" + iteration, onServer[5] && onServer[6], "the sandbox's server has the two cows with their minds as the screen has them: without one="
                                + word(onServer, 5) + ", with one=" + word(onServer, 6));
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        entitiesAnswered = true;
                        boolean[] last = entitiesLastAnswer;
                        run.check("sandbox-has-the-entities#" + iteration, false, "the sandbox's server has the cow=" + word(last, 0) + ", the armour stand=" + word(last, 1)
                                + ", the item frame=" + word(last, 2) + ", the second cow=" + word(last, 4) + " by their ids and where the screen had them, and the stick=" + word(last, 3)
                                + ", which is " + (doomedGoneAtTakeOver ? "not " : "") + "to be there, " + partTicks + " ticks after taking over");
                        run.check("cows-keep-their-minds#" + iteration, false, "the sandbox's server has the two cows with their minds as the screen has them: without one="
                                + word(last, 5) + ", with one=" + word(last, 6));
                    }
                }
                if (crowdIteration() && !crowdAnswered && server != null) {
                    // What the sandbox's server has of the crowd, read on its own thread: every one by its id and of its kind, and what was
                    // said of the steed and of the armour stand. Not where the screen had them: in the sandbox they have a mind of their
                    // own and have walked off by now. Asked anew until they are all there: their chunks are still being made.
                    crowdOnServer.ask(server, () -> theCrowdOnTheServer(server));
                    CrowdOnServer there = crowdOnServer.take();
                    if (there != null) {
                        crowdLastAnswer = there;
                    }
                    if ((there != null && there.isAllThere()) || partTicks > ACTION_WAIT_TICKS) {
                        long matching = firstCrowdDifficulty.values().stream().filter(d -> d == difficultyAtKey).count();
                        run.check("crowd-difficulty-at-first-load#" + iteration, matching == crowd.size(),
                                matching + " of " + crowd.size() + " loaded with " + difficultyAtKey
                                        + " on the first load, observed " + new java.util.HashSet<>(firstCrowdDifficulty.values()));
                    }
                    if (there != null && there.isAllThere()) {
                        crowdAnswered = true;
                        run.check("sandbox-has-the-crowd#" + iteration, true, "the sandbox's server has " + crowd.size()
                                + " entities of the crowd by their ids and of their kinds, with the steed as quick and as high a jumper as it was made, the armour stand armed and the leashed donkey tied, "
                                + partTicks + " ticks after taking over; the sandbox was in charge " + SandboxSession.current().inChargeAfterMillis() + " ms after the key");
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        crowdAnswered = true;
                        run.check("sandbox-has-the-crowd#" + iteration, false, crowdLastAnswer + ", " + partTicks + " ticks after taking over");
                    }
                }
                if (crowdIteration() && !untoldAnswered && server != null) {
                    // What the sandbox's server has of what is not told of the two, read on its own thread: the golem with fire left, and the
                    // creeper as far into its swelling as the screen had counted at the key. Asked anew until both are there: their chunks
                    // are still being made, and it is soon, for the creeper bursts twenty ticks after taking over.
                    untoldOnServer.ask(server, () -> whatIsNotToldOnTheServer(server));
                    int[] told = untoldOnServer.take();
                    if (told != null || partTicks > ACTION_WAIT_TICKS) {
                        untoldAnswered = true;
                        run.check("fire-carried-into-sandbox#" + iteration, told != null && told[0] > 0, "the golem was shown burning as the key was pressed, and "
                                + partTicks + " ticks after taking over the sandbox's server has " + (told == null ? "neither of them yet" : "it with " + told[0] + " ticks of fire left")
                                + "; of fire the screen is told only that it burns");
                        run.check("creeper-keeps-its-swelling#" + iteration,
                                told != null && told[1] >= swellingAtTakeOver && told[1] <= swellingAtTakeOver + partTicks + 2,
                                "the creeper had swollen for " + swellingAtKey + " ticks at the key and " + swellingAtTakeOver
                                        + " when the sandbox took over, and " + partTicks
                                        + " ticks after taking over the sandbox's server has it at " + (told == null ? "nothing yet" : told[1]));
                    }
                }
                if (crowdIteration() && crowdAnswered && !villagerAnswered && server != null) {
                    // What the sandbox's server has of the villager, read on its own thread: the same kind, trade and level as the screen, by
                    // name, with the entries the sandbox's own registries have by those names. They are the game's built-in registries,
                    // which the screen reads the villager by too: the same objects are to come out, as they do without a word said again
                    // (run 235). A cow's variety is of a registry the server sends, and the screen has its own of: that is said again.
                    villagerOnServer.ask(server, () -> theVillagerOnTheServer(server));
                    String said = villagerOnServer.take();
                    if (said != null || partTicks > ACTION_WAIT_TICKS) {
                        villagerAnswered = true;
                        run.check("sandbox-has-the-villager#" + iteration, (villagerSaid + ", said in the sandbox's own registries").equals(said),
                                "the screen had a villager of " + villagerSaid + "; the sandbox's server has " + (said == null ? "said nothing in " + partTicks + " ticks" : said)
                                + ", " + partTicks + " ticks after taking over");
                    }
                }
                if (crowdIteration() && crowdAnswered && !petAnswered && server != null) {
                    // Whom the sandbox's wolf has for its owner, read on its own thread. It is told by name only, and is to be the sandbox's own
                    // player there, as it is the player on the screen: never an object of the client's. Asked anew until it has said.
                    petsOwnerOnServer.ask(server, () -> thePetsOwnerOnTheServer(server));
                    String owner = petsOwnerOnServer.take();
                    if (owner != null || partTicks > ACTION_WAIT_TICKS) {
                        petAnswered = true;
                        String said = "the sandbox's wolf has for its owner "
                                + (owner == null ? "nothing said in " + partTicks + " ticks" : owner.isEmpty() ? "the sandbox's own player" : owner) + ", " + partTicks
                                + " ticks into the sandbox; on the screen it is the player's own, and the client had looked its owner up before the key";
                        run.check("pet-knows-its-owner-in-sandbox#" + iteration, owner != null && owner.isEmpty(), said);
                    }
                }
                if (crowdIteration() && petAnswered && !petBrought) {
                    // The wolf sat when the sandbox took over. A player would not use it from across the field: it is brought near
                    // by a command, where ~ is the player's own place.
                    petBrought = true;
                    mc.player.connection.sendCommand("tp @e[type=minecraft:wolf,distance=..40,limit=1] ~1.5 ~ ~-1.5");
                }
                if (crowdIteration() && petBrought && !petUsed && pet.position().distanceTo(mc.player.position()) < PET_NEAR) {
                    // Used as a player does, with the hand: the sandbox's server is to know its own player as the wolf's owner,
                    // for a wolf stands up only for its owner. The wolf on the screen is the client's own object; what the
                    // sandbox says of it comes back to that.
                    petUsed = true;
                    petUsedAt = partTicks;
                    petUsedHow = mc.gameMode.interact(mc.player, pet, InteractionHand.MAIN_HAND);
                }
                if (crowdIteration() && petUsed && !petObeyed) {
                    if (!sits(pet)) {
                        petObeyed = true;
                        run.check("pet-obeys-in-sandbox#" + iteration, true, "the wolf sat when the sandbox took over; the player used it at " + pet.position()
                                + ", " + petUsedAt + " ticks into the sandbox, and it stood up " + (partTicks - petUsedAt) + " ticks later");
                    } else if (partTicks > petUsedAt + PET_WAIT_TICKS && server != null) {
                        // What has not shown is said with how the wolf is on the sandbox's server, read on its own thread.
                        wolfOnServer.ask(server, () -> howTheWolfIsOnTheServer(server));
                        String how = wolfOnServer.take();
                        if (how != null) {
                            petObeyed = true;
                            run.check("pet-obeys-in-sandbox#" + iteration, false, "the wolf still sits " + (partTicks - petUsedAt) + " ticks after the player used it at "
                                    + pet.position() + " in the sandbox, " + partTicks + " ticks in, the game having said " + petUsedHow + " of the use; on the sandbox's server "
                                    + how + "; on the screen " + howTheWolfIsOnTheScreen(pet, mc)
                                    + ". A wolf stands up only for its owner, and the sandbox's wolf is to have the sandbox's own player for one");
                        }
                    }
                }
                if (crowdIteration() && crowdAnswered && !crowdMovedAsked) {
                    // By a command to the sandbox, as a player would: every armour stand one block east.
                    crowdMovedAsked = true;
                    // With ~ in it, the place is the player's: every one of them is put a block east of where the player stands.
                    crowdStandsAt = mc.player.position().add(CROWD_STEP, 0.0, 0.0);
                    mc.player.connection.sendCommand("tp @e[type=minecraft:armor_stand,distance=..40] ~" + CROWD_STEP + " ~ ~");
                }
                if (crowdIteration() && crowdMovedAsked && !crowdMoved) {
                    List<Entity> still = new ArrayList<>();
                    for (int i = 0; i < crowd.size(); i++) {
                        if (crowd.get(i) instanceof ArmorStand && crowd.get(i).position().distanceToSqr(crowdStandsAt) > CROWD_TOLERANCE * CROWD_TOLERANCE) {
                            still.add(crowd.get(i));
                        }
                    }
                    if (still.isEmpty()) {
                        crowdMoved = true;
                        run.check("crowd-moves#" + iteration, true, "every armour stand of the crowd is where a command in the sandbox put them, "
                                + crowdStandsAt + ", " + partTicks + " ticks into the sandbox");
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        crowdMoved = true;
                        run.check("crowd-moves#" + iteration, false, still.size() + " armour stands of the crowd are not where the command put them, "
                                + crowdStandsAt + ": " + still);
                    }
                }
                if (crowdIteration() && crowdMoved && !crowdChangedAsked) {
                    // By commands to the sandbox, as a player would: the steed under an effect, another helmet on the baby zombie. The
                    // screen's own objects are what the sandbox's word reaches; on leaving they are as they were.
                    crowdChangedAsked = true;
                    mc.player.connection.sendCommand("effect give @e[type=minecraft:horse,distance=..40,limit=1] minecraft:speed 30 0");
                    mc.player.connection.sendCommand("item replace entity @e[type=minecraft:zombie,distance=..40,limit=1] armor.head with minecraft:golden_helmet");
                }
                if (crowdIteration() && crowdChangedAsked && !crowdChanged) {
                    boolean quickened = isQuickerThanItsBase(steed);
                    boolean rehelmed = helmeted != null && helmeted.getItemBySlot(EquipmentSlot.HEAD).is(Items.GOLDEN_HELMET);
                    if (quickened && rehelmed) {
                        crowdChanged = true;
                        run.check("crowd-changes-in-sandbox#" + iteration, true, "the steed's pace is " + paceOf(steed) + " on a base of "
                                + baseOf(steed) + " and the baby zombie wears " + helmeted.getItemBySlot(EquipmentSlot.HEAD) + ", " + partTicks + " ticks into the sandbox");
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        crowdChanged = true;
                        run.check("crowd-changes-in-sandbox#" + iteration, false, howTheTwoAre(steed, helmeted) + ", " + partTicks + " ticks into the sandbox");
                    }
                }
                if (ridingIteration() && !rideAnswered && server != null) {
                    // Whether the sandbox's player rides, read on its server's own thread.
                    rideOnServer.ask(server, () -> theRideOnTheServer(server));
                    Boolean riding = rideOnServer.take();
                    if (riding != null) {
                        rideAnswered = true;
                        run.check("sandbox-player-rides#" + iteration, riding, "the sandbox's player " + (riding ? "rides the minecart" : "is on foot")
                                + " " + partTicks + " ticks after taking over, the player having been in it when the key was pressed");
                    } else if (partTicks > ACTION_WAIT_TICKS) {
                        rideAnswered = true;
                        run.check("sandbox-player-rides#" + iteration, false, "the sandbox's server did not say in " + partTicks + " ticks whether its player rides");
                    }
                }
                if (ridingIteration() && rideAnswered && !letOffAsked) {
                    // As a player would who has had enough of it: the sandbox is asked to let them off, and the screen is to follow.
                    letOffAsked = true;
                    letOffAskedAt = partTicks;
                    mc.player.connection.sendCommand("ride @s dismount");
                }
                if (!stanceAnswered) {
                    // Where the sandbox's server has its player, compared with where the body was left. The
                    // client's thread does not wait for the answer: the server may be busy with its chunks.
                    Vec3 onServer = playersPosition.take();
                    if (onServer != null) {
                        stanceAnswered = true;
                        // An airborne body goes on falling tick by tick; the server's first reading may be a tick or two behind the body's current stance.
                        double stanceLimit = (iteration == JUMP_ITERATION && !quickAgain) ? 1.5 : SERVER_TOLERANCE;
                        run.check("server-starts-where-the-body-is" + tag(), onServer.distanceToSqr(bodyPos) < stanceLimit * stanceLimit,
                                "the body was left at " + bodyPos + "; the sandbox's server has its player at " + onServer);
                    } else if (partTicks > 100) {
                        run.check("server-starts-where-the-body-is" + tag(), false, "the sandbox's server did not say in " + partTicks
                                + " ticks where its player is; it is " + (server == null ? "gone" : "up with " + server.getPlayerCount() + " player(s)"));
                    }
                }
                if (!worldAnswered && server != null) {
                    // What the sandbox's server has of the world, read on its own thread: it is to be what the
                    // screen had when the sandbox took over. Asked before the commands of the rainy iteration
                    // are sent below, and they change it: asked after them, the server now and then ran them
                    // first, and the day time was the night asked for (run 318).
                    worldOnServer.ask(server, () -> theWorldOnTheServer(server));
                    WorldOnServer onServer = worldOnServer.take();
                    if (onServer == null) {
                        if (partTicks > ACTION_WAIT_TICKS) {
                            worldAnswered = true;
                            run.check("sandbox-has-the-world" + tag(), false, "the sandbox's server did not say in " + partTicks
                                    + " ticks what it has of the world");
                        }
                    } else {
                        worldAnswered = true;
                        askTheServerChecks(mc, run, onServer);
                    }
                }
                if (rainyIteration() && partTicks == 1) {
                    // By commands to the sandbox, as a player would who wants to see their build at night and
                    // dry: the screen is the sandbox's from now on, so all three are to show.
                    mc.player.connection.sendCommand("time set " + NIGHT);
                    mc.player.connection.sendCommand("weather clear");
                    mc.player.connection.sendCommand("difficulty peaceful");
                }
                if (partTicks == 1) {
                    // The first thing done in the sandbox is done in the first tick of it: a block is put
                    // over the player's head by a command. The sandbox's server has had its player in the
                    // snapshot for a tick at most, and the chunks around them are still being made.
                    atOnce = mc.player.blockPosition().above(AT_ONCE_ABOVE);
                    atOnceChecked = false;
                    mc.player.connection.sendCommand("setblock " + atOnce.getX() + " " + atOnce.getY() + " " + atOnce.getZ() + " minecraft:stone");
                }
                if (!opChecked && server != null) {
                    // The sandbox's world is the player's own: they are its operator, and every command of
                    // it is theirs to send. The client parses a command with the tree of the listener the
                    // player types it at, which stays the real server's; left as it was, a command the real
                    // server never let them use is refused before it is sent, as /op was (run 382).
                    opChecked = true;
                    PermissionSet permissions = theSandboxPlayer(server).permissions();
                    boolean op = permissions instanceof LevelBasedPermissionSet level
                            && level.level().isEqualOrHigherThan(PermissionLevel.GAMEMASTERS);
                    run.check("sandbox-player-is-op#" + iteration, op, op
                            ? "the sandbox's player is its operator: " + permissionName(permissions)
                            : "the sandbox's player has only " + permissionName(permissions) + ", so the commands of a player who runs the world are refused");
                    boolean commands = mc.player.connection.getCommands().getRoot().getChild("op") != null;
                    ClientPacketListener sandboxNow = SandboxSession.current() == null ? null : SandboxSession.current().sandboxListener();
                    run.check("sandbox-commands-in-hand#" + iteration, commands, commands
                            ? "the commands of the screen are the sandbox's, /op among them"
                            : "the commands of the screen are still the real server's: /op is not among them; the player has " + permissionName(permissions)
                                    + "; the sandbox server's dispatcher has /op " + (server.getCommands().getDispatcher().getRoot().getChild("op") != null)
                                    + ", /gamemode " + (server.getCommands().getDispatcher().getRoot().getChild("gamemode") != null)
                                    + "; its listener has /op " + (sandboxNow != null && sandboxNow.getCommands().getRoot().getChild("op") != null)
                                    + "; the screen's tree: " + mc.player.connection.getCommands().getRoot().getChildren().stream().map(n -> n.getName()).sorted().toList());
                }
                if (!reachAnswered && server != null) {
                    // In charge, the sandbox reaches as far as the real server let the player see and be simulated,
                    // and not as far as this client's own settings would have its singleplayer worlds go.
                    int[] reach = reachInCharge.take();
                    if (reach != null) {
                        reachAnswered = true;
                        int sees = ((OptionsAccessor) mc.options).oleland$serverRenderDistance();
                        int simulates = ((ClientPacketListenerAccessor) realListener).oleland$serverSimulationDistance();
                        run.check("sandbox-sees-as-far#" + iteration, reach[0] == sees && (simulates <= 0 || reach[1] == simulates),
                                "the real server lets the player see " + sees + " chunks far and simulates " + simulates
                                        + "; the sandbox's server sees " + reach[0] + " and simulates " + reach[1]);
                    } else if (partTicks > 100) {
                        reachAnswered = true;
                        run.check("sandbox-sees-as-far#" + iteration, false, "the sandbox's server did not say in " + partTicks + " ticks");
                    }
                }
                if (!settledChecked && server != null) {
                    // In charge, the sandbox's server has the chunks around its player at hand from the first tick
                    // on, see SandboxSession.sayWhenSettled: what is done in them is told back from then on. A
                    // sandbox that came to be in charge on a statement of where the player is that the server
                    // made of its own accord, as it does as the player mounts what they ride, has not, and a block
                    // set in the first tick is never told (run 279). Read at the first tick, before two ticks of
                    // the server could have made it so.
                    Boolean atHand = settledAtOnce.take();
                    if (atHand != null) {
                        settledChecked = true;
                        run.check("in-charge-when-settled#" + iteration, atHand, atHand
                                ? "the sandbox's server has the chunks around its player at hand " + partTicks + " tick(s) into the sandbox"
                                : "the sandbox's server has not the chunks around its player at hand " + partTicks + " tick(s) into the sandbox, the sandbox having been in charge "
                                        + SandboxSession.current().inChargeAfterMillis() + " ms after the key");
                    } else if (partTicks > 100) {
                        settledChecked = true;
                        run.check("in-charge-when-settled#" + iteration, false, "the sandbox's server did not say in " + partTicks + " ticks");
                    }
                }
                if (!farChecked && server != null) {
                    // The snapshot has every chunk the client had around it, as far as the server let it see, and
                    // the sandbox's server loads what was in them. The screen keeps the client's own chunks, so
                    // whatever is on it beyond the snapshot would be ground to the eye and void underfoot.
                    WorldSnapshot snapshot = SandboxSession.current().snapshot();
                    int sees = ((OptionsAccessor) mc.options).oleland$serverRenderDistance();
                    int shown = chunksTheServerShows(sees);
                    farState.ask(server, () -> theSandboxHas(server, farPos));
                    BlockState onServer = farState.take();
                    if (onServer != null || partTicks > ACTION_WAIT_TICKS) {
                        farChecked = true;
                        List<String> notInSnapshot = new ArrayList<>();
                        int without = notShownYet(mc, sees, notInSnapshot);
                        run.check("snapshot-as-wide-as-loaded#" + iteration, snapshot.radiusChunks() >= sees && without == 0 && onServer == farBefore,
                                "the server lets the client see " + sees + " chunks far, which is " + shown + " chunks; the snapshot was taken "
                                + snapshot.radiusChunks() + " far and has " + snapshot.chunkCount() + " chunks; " + without + " of those " + shown
                                + " are not in it" + (notInSnapshot.isEmpty() ? "" : ": " + notInSnapshot) + "; the client had " + farBefore
                                + " on the ground at " + farPos + " when the key was pressed, and the sandbox's server has "
                                + (onServer == null ? "not loaded that chunk" : onServer) + " there " + partTicks + " ticks after taking over");
                    }
                }
                if (atOnce != null && !atOnceChecked) {
                    if (mc.level.getBlockState(atOnce).is(Blocks.STONE)) {
                        atOnceChecked = true;
                        run.check("acts-at-once" + tag(), true, "a stone put over the player's head by a command in the first tick of the"
                                + " sandbox is on the screen in its tick " + partTicks);
                        mc.player.connection.sendCommand("setblock " + atOnce.getX() + " " + atOnce.getY() + " " + atOnce.getZ() + " minecraft:air");
                    } else if (partTicks > AT_ONCE_WAIT_TICKS) {
                        atOnceChecked = true;
                        run.check("acts-at-once" + tag(), false, "a stone was asked for over the player's head in the first tick; after "
                                + partTicks + " ticks there is " + mc.level.getBlockState(atOnce) + " at " + atOnce);
                    }
                }
                if (iteration == 1 && partTicks == 1) {
                    // Something changes in the real world now that the sandbox is open. A block falls from
                    // the sky and lands a second or so later, next to the player; it is the real server that
                    // places it, from the launcher's console, which is not the client's way to the server.
                    run.state("SANDBOX_CHANGE", "x", Integer.toString(serverChange.getX()),
                            "y", Integer.toString(serverChange.getY() + SERVER_CHANGE_ABOVE), "z", Integer.toString(serverChange.getZ()));
                }
                if (iteration == JUMP_ITERATION && !quickAgain && partTicks == HOVER_TICKS) {
                    // Long enough for the real server to have kicked a hovering body.
                    boolean connected = realListener.getConnection().isConnected();
                    run.check("not-kicked-for-hovering#" + iteration, connected,
                            "the real server's connection after " + partTicks + " ticks in the sandbox: connected=" + connected);
                }
                if (iteration == 1 && !changeChecked && SandboxSession.current().deferredBlockUpdatesAt(serverChange) > 0) {
                    // The real server's block has landed and what it said is kept for the way back. It is not on the screen.
                    changeChecked = true;
                    BlockState shown = mc.level.getBlockState(serverChange);
                    run.check("real-change-kept#1", !shown.is(Blocks.DIAMOND_BLOCK), "the real server changed " + serverChange
                            + " while the sandbox is open, and the screen shows " + shown);
                }
                if (rainyIteration() && partTicks == STAY_TICKS) {
                    pauseAtStay = FrameClock.longestPauseMillis();
                }
                if (partTicks == STAY_TICKS) {
                    // The body is left frozen on the real server, and the screen sends nothing of it there
                    // while the sandbox is in charge. A client that is still there tells its server once a
                    // second that it still stands where it was; without that the real server, or a proxy in
                    // front of it, drops the player for being idle though the screen shows none of it.
                    SandboxSession inTheSandbox = SandboxSession.current();
                    int idleWords = inTheSandbox == null ? -1 : inTheSandbox.idleMovesToTheRealServer();
                    run.check("body-still-heard#" + iteration, idleWords >= 2, "the real server was told the body still stands " + idleWords
                            + " time(s) in " + partTicks + " ticks in the sandbox, as a client that is still there tells it every second");
                }
                // The rainy iteration stays until its three commands have shown, see commandsShown.
                boolean shown = (!rainyIteration() || commandsShown(mc, run, partTicks > STAY_TICKS + WEATHER_WAIT_TICKS))
                        && (!mobIteration() || mobsActed(mc, run, partTicks > STAY_TICKS + WEATHER_WAIT_TICKS))
                        && (!ridingIteration() || letOff(mc, run))
                        && (!crowdIteration() || crowdAnswered && crowdMoved && crowdChanged && petObeyed)
                        && (!toldIteration() || toldSeen && keptSeen && questionsLookedAt);
                if (partTicks >= STAY_TICKS && (iteration != 1 || changeChecked) && shown) {
                    if (iteration == 1) {
                        run.check("real-change-kept#1", changeChecked, "the real server's block was to land at " + serverChange
                                + " while the sandbox is open");
                    }
                    // Day time goes on as game time does: nothing sets one without the other while the sandbox
                    // is open. In the rainy iteration the day time was set by a command, which is that's doing.
                    if (!rainyIteration()) {
                        run.check("time-goes-on" + tag(), mc.level.getDayTime() - tookOverDayTime == mc.level.getGameTime() - tookOverGameTime,
                                "since the sandbox took over the game time went on by " + (mc.level.getGameTime() - tookOverGameTime)
                                        + " and the day time by " + (mc.level.getDayTime() - tookOverDayTime));
                    }
                    // A moment after the sandbox took over: the pause between two frames around it is known by
                    // now. In the rainy iteration it was read at that moment, see above, so that the longer
                    // stay adds nothing to it.
                    entryPause = pauseAtStay > 0L ? pauseAtStay : FrameClock.longestPauseMillis();
                    if (!quickAgain) {
                        // The one asked for while it was being made ready waited for its server; it is not
                        // one of the others.
                        entryPauseTotal += entryPause;
                    }
                    run.check("no-stutter-when-entering" + tag(), entryPause <= frameLimit(), "the longest the screen went without a new frame"
                            + " from the key to " + partTicks + " ticks after the sandbox took over: " + entryPause + " ms, ending "
                            + ((FrameClock.longestPauseEndedNanos() - SandboxSession.current().openedNanos()) / 1_000_000L)
                            + " ms after the key; the sandbox was in"
                            + " charge " + SandboxSession.current().inChargeAfterMillis() + " ms after the key");
                    SandboxSession session = SandboxSession.current();
                    var view = realListener.getAdvancements();
                    var inheritedNodes = beforeEntry.getTree().nodes();
                    run.check("advancement-view" + tag(), view != beforeEntry && view == realListener.getAdvancements()
                            && !inheritedNodes.isEmpty() && inheritedNodes.stream().allMatch(node -> {
                                var local = view.getTree().get(node.holder().id());
                                return local != null && local != node;
                            }), "independent sandbox view inherits " + inheritedNodes.size() + " nodes");
                    run.note("entry " + iteration + ": in charge " + session.inChargeAfterMillis() + " ms after the key, its server started after "
                            + session.serverUpAfterMillis() + " ms; " + partTicks + " ticks later the longest pause between frames was "
                            + entryPause + " ms; " + session.snapshot().chunkCount() + " chunks in the snapshot");
                    // From here to leaving: whether what goes on in the sandbox, and the next one being made
                    // ready in the background meanwhile, holds a frame back, see stayPause.
                    FrameClock.mark();
                    if (!quickAgain) {
                        openMillisTotal += session.inChargeAfterMillis();
                    }
                    run.state("SANDBOX", "iteration", Integer.toString(iteration), "millis", Long.toString(session.inChargeAfterMillis()));
                    if (iteration == 1) {
                        mc.player.connection.sendCommand(
                                "setblock " + markers.get(0).pos().getX() + " " + markers.get(0).pos().getY() + " " + markers.get(0).pos().getZ()
                                        + " minecraft:air");
                        return advance(Part.COMMAND);
                    }
                    actStep = 0;
                    return advance(Part.ACT);
                }
            }
            case COMMAND -> {
                requireInSandbox(mc, run);
                BlockPos gold = markers.get(0).pos();
                if (mc.level.getBlockState(gold).isAir()) {
                    run.check("sandbox-command#1", true, "the gold marker was removed in the sandbox, by a command to its server");
                    actStep = 0;
                    return advance(Part.ACT);
                }
                if (partTicks > ACTION_WAIT_TICKS) {
                    run.check("sandbox-command#1", false, "the gold marker is still " + mc.level.getBlockState(gold) + " after " + partTicks + " ticks");
                }
            }
            case ACT -> {
                requireInSandbox(mc, run);
                if (crowdIteration() && retrackSource != null) {
                    Entity visible = mc.level.getEntity(retrackSource.getId());
                    if (retrackFailure != null) run.check("native-tracker-retrack",false,retrackFailure);
                    if (retrackSent && visible != null && visible != retrackSource && !visible.isRemoved()
                            && retrackSource.isRemoved() && visible.getUUID().equals(retrackSource.getUUID())
                            && visible.getType()==retrackSource.getType()) {
                        retrackReplacement = visible;
                        run.check("native-tracker-retrack",true,
                                "native untrack/re-track produced exact vanilla replacement with same UUID/type");
                        return advance(Part.LEAVING);
                    }
                    if (partTicks-retrackStarted>ACTION_WAIT_TICKS)
                        run.check("native-tracker-retrack",false,"native sent="+retrackSent+", visible="+visible);
                    return this;
                }
                if (act(mc, run)) {
                    if (crowdIteration()) {
                        retrackSource = crowd.stream().filter(e -> e instanceof ArmorStand && !e.isRemoved()
                                && mc.level.getEntity(e.getId())==e).findFirst().orElseThrow();
                        retrackStarted = partTicks;
                        int id=retrackSource.getId();
                        java.util.UUID uuid=retrackSource.getUUID();
                        var owner=SandboxSession.current();
                        var nativeServer=owner.server();
                        nativeServer.execute(()->{
                            try {
                                var host=theSandboxPlayer(nativeServer);
                                var nativeLevel=nativeServer.sandboxLevel();
                                var trackerMap=((io.github.kelemiao.oleland.mixin.session.ChunkMapAccessor)
                                        nativeLevel.getChunkSource().chunkMap).oleland$trackedEntities();
                                var tracker=(io.github.kelemiao.oleland.mixin.session.TrackedEntityAccessor)trackerMap.get(id);
                                if (tracker==null || tracker.oleland$entity()!=nativeLevel.getEntity(id)
                                        || !tracker.oleland$entity().getUUID().equals(uuid)
                                        || !tracker.oleland$seenBy().contains(host.connection))
                                    throw new IllegalStateException("Expected actual native owner tracking mirror");
                                tracker.oleland$removePlayer(host);
                                if(tracker.oleland$seenBy().contains(host.connection))
                                    throw new IllegalStateException("Native untrack did not remove host");
                                tracker.oleland$updatePlayer(host);
                                if(!tracker.oleland$seenBy().contains(host.connection))
                                    throw new IllegalStateException("Native re-track did not restore host");
                                retrackSent=true;
                            } catch(RuntimeException|Error problem){retrackFailure=problem.toString();}
                        });
                        return this;
                    }
                    return advance(Part.LEAVING);
                }
                if (partTicks > actWaitFrom + ACTION_WAIT_TICKS) {
                    run.check("sandbox-action" + tag(), false, whatIsWrong(mc));
                }
            }
            case LEAVING -> {
                if (partTicks == 1) {
                    requireInSandbox(mc, run);
                    whatTheSandboxSent(run);
                    if (toldIteration()) {
                        run.note("told, iteration " + iteration + ": " + toldWholeAtKey + "; the sandbox lasted " + (ticks - ticksAtTakeOver) + " ticks");
                    }
                    screenAtLeaving = WorldOnScreen.of(mc.level);
                    ticksAtLeaving = ticks;
                    returnStarted = System.nanoTime();
                    lastLeftNanos = returnStarted;
                    stayPause = FrameClock.longestPauseMillis();
                    // The next sandbox is made ready in the background meanwhile, see SandboxSession.keepOneParked:
                    // nothing of it is to hold a frame back.
                    run.check("no-stutter-while-in" + tag(), stayPause <= FRAME_LIMIT_MILLIS, "the longest the screen went without a new frame"
                            + " from the entry read to leaving, after " + (ticks - ticksAtTakeOver) + " ticks in the sandbox: " + stayPause
                            + " ms; at most " + FRAME_LIMIT_MILLIS + " ms");
                    if (iteration == JUMP_ITERATION && !quickAgain) {
                        // The body went on falling and has come to rest on the ground: where it lies now is
                        // where the player is put back when the sandbox is left.
                        SandboxSession.Stance rest = SandboxSession.current().body();
                        if (rest != null) {
                            bodyPos = new Vec3(rest.x(), rest.y(), rest.z());
                        }
                    }
                    FrameClock.mark();
                    returnLookedAt = false;
                    sweepsLeft = 0;
                    SandboxManager.requestReturn();
                    return this;
                }
                if (partTicks == 2) {
                    // The request was carried out at the end of the tick before, in the tick after it was made.
                    left(mc, run);
                    return this;
                }
                JoinWorld.requireInWorld(mc, run);
                if (partTicks == 4) {
                    exitPause = FrameClock.longestPauseMillis();
                    if (!quickAgain) {
                        exitPauseTotal += exitPause;
                    }
                    run.check("no-stutter-when-leaving" + tag(), exitPause <= frameLimit(), "the longest the screen went without a new frame"
                            + " from asking to leave to " + partTicks + " ticks after: " + exitPause + " ms; leaving itself took "
                            + SandboxSession.lastExitMillis() + " ms in the tick");
                    return advance(Part.VERIFY_REAL);
                }
            }
            case VERIFY_REAL -> {
                JoinWorld.requireInWorld(mc, run);
                // Back in the real world: only what changed may have been drawn again. The world has to be
                // still first, and the sandbox's server to have stopped and its world to be gone.
                boolean still = worldIsStill(mc) && mc.levelRenderer.getSectionRenderDispatcher().getToUpload() == 0;
                boolean gone = serverDirectory == null || Files.notExists(serverDirectory);
                // The first of the two quick entries, see QUICK: the next one is asked for as soon as the player
                // is back, as one does who leaves and comes straight back, and not once the server of this one
                // has stopped and its world is removed, which is done in the background meanwhile. Its server and
                // world are looked for at the return from the next entry, see leftBehind. Waited for here, the
                // next one was ready by the time the key came again now and then (run 319), and so the waiting
                // for one that is still being made ready, which is what the part is about, was not tried.
                boolean carrying = quickAgain && !quickSecond;
                if ((!still || !gone && !carrying) && partTicks < DELETE_WAIT_TICKS) {
                    return this;
                }
                if (!carrying && leftBehind != null) {
                    boolean stopped = leftBehind.isShutdown();
                    run.check("quick-first-server-stopped#" + leftBehindIteration, stopped && Files.notExists(leftBehindDirectory),
                            "at the return from the sandbox that was waited for, the server of the one before is " + (stopped ? "stopped" : "still running")
                                    + " and the directory of its world " + (Files.notExists(leftBehindDirectory) ? "is gone" : "is still there: " + leftBehindDirectory));
                    leftBehind = null;
                }
                if (carrying && leftBehind == null) {
                    leftBehind = server;
                    leftBehindDirectory = serverDirectory;
                    leftBehindIteration = iteration;
                }
                // Looked at once. The ticks after may be taken by the sweeps, see below.
                if (!returnLookedAt) {
                    int redrawn = redrawnSince(meshesBefore, mc);
                    int allowed = fewRedrawn() + CHANGES_PER_ITERATION * LIGHT_NEIGHBOURHOOD;
                    run.check("few-sections-redrawn-after-return" + tag(), redrawn <= allowed,
                            "nothing changed in most of the world, yet " + redrawn + " of " + meshesBefore.size()
                                    + " sections were drawn all over again to show the real world: " + redrawnWhich(meshesBefore, mc));
                    run.note(carrying
                            ? "after leaving " + iteration + ": the player is back " + elapsedMillis(returnStarted) + " ms after leaving was asked for"
                                    + ", the sandbox's server still stopping"
                            : "after leaving " + iteration + ": the sandbox's server stopped and its world was gone " + elapsedMillis(returnStarted)
                                    + " ms after leaving was asked for");
                    inspectReturned(mc, run);
                    returnLookedAt = true;
                    if (crowdIteration()) {
                        run.check("native-tracker-retrack-return", retrackSource!=null && retrackReplacement!=null
                                        && mc.level.getEntity(retrackSource.getId())==retrackSource
                                        && !retrackSource.isRemoved() && retrackReplacement.isRemoved(),
                                "only exact temporary native replacement removed; original borrowed source object restored");
                        takeTheCrowdDown(mc);
                    }
                    if (mobIteration() || ridingIteration() || crowdIteration() || toldIteration()) {
                        // The test world is kept between runs: what was summoned does not stay in it, nor
                        // what those drop when done away with. So once more each tick for a few ticks after:
                        // what this sweep drops. In run 211 the inventory was not as it had been after
                        // the riding iteration, with what the sweep before had dropped lying where the
                        // body sat.
                        mc.player.connection.sendCommand("kill @e[type=!minecraft:player]");
                        sweepsLeft = SWEEPS_AFTER_RETURN;
                    }
                }
                if (sweepsLeft > 0) {
                    sweepsLeft--;
                    mc.player.connection.sendCommand("kill @e[type=!minecraft:player]");
                    return this;
                }
                if (toldIteration() && !realChestChecked) {
                    if (!realChestOpened) {
                        // As a player does once they are back: the hand on the chest in the real world. What is in it there is the real server's
                        // to say, and nothing the sandbox was told is to have got to it.
                        realChestOpened = true;
                        realChestOpenedAt = partTicks;
                        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(chest), Direction.UP, chest, false));
                        return this;
                    }
                    if (mc.player.containerMenu instanceof ChestMenu opened) {
                        Container container = opened.getContainer();
                        List<String> inIt = new ArrayList<>();
                        for (int i = 0; i < container.getContainerSize(); i++) {
                            if (!container.getItem(i).isEmpty()) {
                                inIt.add(container.getItem(i).toString());
                            }
                        }
                        mc.player.closeContainer();
                        realChestChecked = true;
                        run.check("real-chest-untouched#" + iteration, container.getContainerSize() == 27 && inIt.isEmpty(), "the chest at " + chest
                                + " in the real world holds " + (inIt.isEmpty() ? "nothing" : String.join(", ", inIt)) + ", " + (partTicks - realChestOpenedAt)
                                + " ticks after the player put their hand on it, the sandbox having been told it holds three diamonds and two emeralds");
                        doneWithTheToldOnes(mc);
                    } else if (partTicks > realChestOpenedAt + DELETE_WAIT_TICKS) {
                        realChestChecked = true;
                        run.check("real-chest-untouched#" + iteration, false, "the chest at " + chest + " was not opened " + (partTicks - realChestOpenedAt)
                                + " ticks after the player put their hand on it in the real world; the screen is " + mc.screen);
                        doneWithTheToldOnes(mc);
                    }
                    return this;
                }
                if (stoodBeforeTheCart != null) {
                    // The body got into the minecart before the key, two blocks off the spot the launcher had it stand
                    // on, and is on foot there now that the cart is gone. It is put back on the spot, or the launcher
                    // reads a move of the body that is the test's own (run 217), and the markers are round the spot.
                    if (mc.player.position().distanceToSqr(stoodBeforeTheCart) < STILL_TOLERANCE) {
                        stoodBeforeTheCart = null;
                    } else {
                        if (!putBackAsked) {
                            putBackAsked = true;
                            mc.player.connection.sendCommand("tp @s " + stoodBeforeTheCart.x + " " + stoodBeforeTheCart.y + " " + stoodBeforeTheCart.z);
                        } else if (partTicks > DELETE_WAIT_TICKS) {
                            stoodBeforeTheCart = null;
                            run.check("body-back-on-the-spot#" + iteration, false, "the real server was asked to put the player back at "
                                    + stoodBeforeTheCart + "; the player is at " + mc.player.position());
                        }
                        return this;
                    }
                }
                if (iteration < iterations) {
                    iteration++;
                    return advance(Part.TURN);
                }
                if (!quickAgain) {
                    // A player who leaves and comes straight back. Two entries follow the last one: the
                    // next sandbox was made ready while the last was in use, so the first is taken at once
                    // and left again after a few ticks; the one after that is still being made when the key
                    // comes again, and the player is not to wait for a second server beside it. See QUICK.
                    quickAgain = true;
                    iteration++;
                    return advance(Part.QUICK);
                }
                if (!quickSecond) {
                    quickSecond = true;
                    return advance(Part.QUICK);
                }
                if (!collided) {
                    // A sandbox is left as the next one logs in, see COLLIDING.
                    collided = true;
                    return advance(Part.COLLIDING);
                }
                if (!keyTried) {
                    // Last the key itself, as a finger is with it: see KEY.
                    keyTried = true;
                    return advance(Part.KEY);
                }
                return sandboxesDone(run);
            }
            case COLLIDING -> {
                JoinWorld.requireInWorld(mc, run);
                return collide(mc, run);
            }
            case KEY -> {
                JoinWorld.requireInWorld(mc, run);
                // The key is held down from before the sandbox is in charge until after it is left, let
                // go of, and pressed again: see theKey. The first tick is left alone, so that a key struck
                // for the check of the part before has been seen to.
                if (partTicks == 1) {
                    return this;
                }
                if (partTicks == 2) {
                    SelfTest.holdSandboxKey();
                    return this;
                }
                return theKey(run);
            }
            case STUCK_LOGIN -> {
                JoinWorld.requireInWorld(mc, run);
                return stuckLogin(run);
            }
            case SERVER_CRASH -> {
                JoinWorld.requireInWorld(mc, run);
                return serverCrash(mc, run);
            }
            case ONE_AT_A_TIME -> {
                JoinWorld.requireInWorld(mc, run);
                return oneAtATime(mc, run);
            }
            case QUICK -> {
                JoinWorld.requireInWorld(mc, run);
                // Two entries one after the other, after the last sandbox was left. The first comes at once:
                // the next sandbox was made ready while the last one was in use, and is taken as it is. It is
                // left again after a few ticks, see IN_SANDBOX. The second comes at once after that: the one
                // after it has been being made ready only since that leaving, and is waited for: the player is
                // not to wait for a second server to be started beside it.
                if (partTicks == 1) {
                    beingMade = SandboxSession.parked();
                    pressedWithOneReady = false;
                    return this;
                }
                if (!quickSecond) {
                    if (SandboxSession.oneServerAtATime() && partTicks < QUICK_WAIT_TICKS) {
                        // With one server at a time the next sandbox's server waits for the last one to
                        // end; its world data is already being prepared and it is ready within the
                        // usual second. Wait for it rather than press before it can be taken.
                        SandboxSession next = SandboxSession.parked();
                        if (next != null) {
                            beingMade = next;
                        }
                        if (next == null || !next.isReady()) {
                            return this;
                        }
                    } else if (beingMade == null && partTicks < QUICK_WAIT_TICKS) {
                        return this;
                    }
                    boolean ready = beingMade != null && beingMade == SandboxSession.parked() && beingMade.isReady();
                    run.check("pressed-with-the-next-ready", ready, beingMade == null ? "no sandbox was made ready " + partTicks
                            + " ticks after the last one was left" : "the sandbox made for the next time is " + (beingMade.isReady() ? "ready" : "still being made")
                            + ", " + partTicks + " ticks after leaving");
                    pressedWithOneReady = ready;
                    beingMadeHadServer = beingMade != null && beingMade.server() != null;
                    return press(mc, run);
                }
                if (beingMade == null && partTicks < QUICK_WAIT_TICKS) {
                    return this;
                }
                if (!worldIsStill(mc) && partTicks < QUICK_WAIT_TICKS) {
                    // What the sandbox finds on the screen is to be still, as before any other entry.
                    return this;
                }
                boolean making = beingMade != null && beingMade == SandboxSession.parked() && !beingMade.isReady();
                run.check("pressed-while-one-is-being-made" + tag(), making, beingMade == null ? "no sandbox is being made ready "
                        + partTicks + " ticks after the last one was left" : "the sandbox made since the last one was left is "
                        + (beingMade.isReady() ? "ready already" : "being made ready, its server "
                        + (beingMade.server() == null ? "not started yet" : "started")) + ", " + partTicks + " ticks after leaving");
                beingMadeHadServer = beingMade != null && beingMade.server() != null;
                return press(mc, run);
            }
            case WAIT_LAUNCHER -> {
                // The launcher asks the server where the player's body is and whether the markers are still
                // there, see SANDBOX_DONE. The game stays open until that is answered.
                JoinWorld.requireInWorld(mc, run);
                if (!(ackFile == null || Files.exists(ackFile))) {
                    return this;
                }
                if (!threadsCountedAtTheEnd) {
                    if (!anotherIsReady(mc, run)) {
                        return this;
                    }
                    countThreads(mc, run, iteration);
                    threadsCountedAtTheEnd = true;
                }
                if (!timeRequested) {
                    timeRequested = true;
                    requestTime(mc, run);
                } else {
                    long sinceTarget = Math.floorMod(mc.level.getDayTime() - timeTarget, DAY_LENGTH_TICKS);
                    if (sinceTarget <= TIME_TOLERANCE_TICKS) {
                        run.check("real-server-answers", true, "day time is " + timeTarget + " as requested");
                        // The shared group starts threads as worlds are loaded and keeps them, but only
                        // up to its size: this tells a lazily started pool from a thread that leaks.
                        int limit = 2 * Runtime.getRuntime().availableProcessors();
                        int localIo = countNamed(threadNames(), List.of(LOCAL_IO_PREFIX));
                        run.check("local-io-threads-bounded", localIo <= limit,
                                localIo + " of at most " + limit + " threads of the memory channel's group are running after "
                                        + iteration + " sandboxes");
                        return null;
                    }
                }
            }
        }
        return this;
    }

    /**
     * What is to be so before the key is pressed. From the second iteration on, a sandbox has been made
     * ready in the background since the last one was left, and the key takes that one. Nothing of it is
     * to show: no sandbox is open, Fabric API's addon is still the real server's, and the sandbox's
     * player waits in a dimension of the sandbox world's own, not in the snapshot. The threads are
     * counted then too, when that one is up and logged into and no other is there. In the first
     * iteration there is to be none: one is made from the key on, which is how it goes whenever the key
     * comes before a sandbox is ready.
     */
    private boolean readyForTheKey(Minecraft mc, SelfTestRun run) {
        SandboxSession ready = SandboxSession.parked();
        if (iteration == 1) {
            if (ready != null && SandboxSession.giveUpTheReadyOne()) {
                run.note("a sandbox was already being made ready; it is given up, so that the first one is made from the key on");
            }
            pressedWithOneReady = false;
            return true;
        }
        if (!readyNow(mc, run, ready, "sandbox-ready-before-the-key#" + iteration)) {
            return false;
        }
        if (!xaeroParkedPayloadChecked) {
            xaeroParkedPayloadChecked = true;
            boolean[] shown = {false};
            Packet<?> id = new ClientboundCustomPayloadPacket(
                    new DiscardedPayload(Identifier.fromNamespaceAndPath("xaeroworldmap", "main")));
            SandboxSession.dispatch(ready.sandboxListener(), id, () -> shown[0] = true);
            run.check("xaero-channel-kept-out-while-parked", !shown[0],
                    "the parked sandbox's XAero channel " + (shown[0] ? "reached the client" : "was kept out"));
        }
        // It was made although the server has not got tags its world was read against, and what it read
        // stayed out of the game's registries, see ServerWithoutTags.
        ServerWithoutTags.stillLacking(run, "tags-stay-apart-before-the-key#" + iteration);
        ServerWithoutTags.hasWhatTheVanillaWorldNeeds(ready.server(), run, "ready-sandbox-has-what-vanilla-needs#" + iteration);
        if (waitingIn == null) {
            waitingIn = new ServerReading<>();
        }
        SandboxServer waiting = ready.server();
        if (waitingReach == null) {
            waitingReach = new ServerReading<>();
        }
        waitingIn.ask(waiting, () -> thePlayersDimension(waiting));
        waitingReach.ask(waiting, () -> theServersReach(waiting));
        ResourceKey<Level> in = waitingIn.peek();
        int[] reach = waitingReach.peek();
        if (in == null || reach == null) {
            // Asked; an answer that has come waits for the other. They are not taken one at a time:
            // taken, that one is asked anew and answered a tick after the other, every tick, and the
            // two never come together (run 176 waited 120 s so, runs 172 and 177 128 and 77 ticks).
            return false;
        }
        waitingIn.take();
        waitingReach.take();
        run.check("no-sandbox-open-before-the-key#" + iteration, SandboxSession.current() == null && !SandboxManager.isActive(),
                "session=" + SandboxSession.current() + ", state=" + SandboxManager.state());
        run.check("addon-stays-the-real-servers#" + iteration, addonConnection() == realListener.getConnection(), "connection="
                + addonConnection() + ", the real server's=" + realListener.getConnection());
        run.check("sandbox-waits-apart#" + iteration, in != mc.level.dimension(), "the player is in " + mc.level.dimension()
                + "; the sandbox's server has its player in " + in);
        // While it waits there is nothing around its player but the floor they stand on. A server that saw
        // as far as the real one would have the machine make a world of that size, and keep it, for as long
        // as the player is on the server and for nothing.
        run.check("sandbox-waits-small#" + iteration, reach[0] == SandboxServer.PARKED_DISTANCE && reach[1] == SandboxServer.PARKED_DISTANCE,
                "while it waits the sandbox's server lets its player see " + reach[0] + " chunks far and simulates " + reach[1]
                        + "; it is made to " + SandboxServer.PARKED_DISTANCE);
        countThreads(mc, run, iteration - 1);
        pressedWithOneReady = true;
        return true;
    }

    /** After the last sandbox: another is made ready, and with it the threads are as after the first. */
    private boolean anotherIsReady(Minecraft mc, SelfTestRun run) {
        if (!readyNow(mc, run, SandboxSession.parked(), "sandbox-ready-after-the-last#" + iterations)) {
            return false;
        }
        ServerWithoutTags.stillLacking(run, "tags-stay-apart-after-the-last");
        run.check("back-to-no-sandbox", SandboxSession.current() == null && !SandboxManager.isActive(),
                "session=" + SandboxSession.current() + ", state=" + SandboxManager.state());
        return true;
    }

    /** Waits, up to {@link #READY_WAIT_TICKS}, for the sandbox made ready to be up and logged into; says so if it never is. */
    private boolean readyNow(Minecraft mc, SelfTestRun run, SandboxSession ready, String name) {
        if (ready == null || !ready.isReady()) {
            if (partTicks > READY_WAIT_TICKS) {
                run.check(name, false, "no sandbox was made ready in " + partTicks + " ticks: "
                        + (ready == null ? "none is being made" : "one is, and its server is "
                        + (ready.server() == null ? "not started yet" : "started with " + ready.server().getPlayerCount() + " player(s)")));
            }
            return false;
        }
        run.check(name, true, "one has been made ready: its server is up with " + ready.server().getPlayerCount()
                + " player(s), the client is logged into it, and the game goes on in the real world");
        return true;
    }

    /**
     * The threads there are with one sandbox made ready and none open, after {@code sandboxes} of them
     * were left. The first count is the measure for the others: the threads of the sandbox that was
     * left are to be gone by then, and the one made ready has the same few as any other.
     */
    private void countThreads(Minecraft mc, SelfTestRun run, int sandboxes) {
        var live=Thread.getAllStackTraces();
        Map<String,Integer> threads=new TreeMap<>();
        int knownWorkers=0;
        for(Thread thread:live.keySet()){
            threads.merge(thread.getName(),1,Integer::sum);
            if(thread instanceof java.util.concurrent.ForkJoinWorkerThread worker
                    &&preexistingJoinPools.contains(worker.getPool())
                    &&POOL_THREAD_PREFIXES.stream().noneMatch(thread.getName()::startsWith))knownWorkers++;
        }
        // Existing actual object identity, not a name pattern, is the evidence
        // these are not newly created sandbox-owned pools. Verify their native
        // configured bound independently instead of enlarging THREAD_SLACK.
        boolean poolsBounded=preexistingJoinPools.stream().allMatch(pool->pool.getPoolSize()<=pool.getParallelism());
        run.check("preexisting-forkjoin-pools-bounded#"+sandboxes,poolsBounded,
                preexistingJoinPools.stream().map(pool->System.identityHashCode(pool)+": "+pool.getPoolSize()+"/"+pool.getParallelism()).toList()
                        +"; "+knownWorkers+" actual pre-entry workers excluded");
        if (threadsSettled == null) {
            threadsSettled = threads;
            settledPreexistingWorkers=knownWorkers;
            run.note("threads: " + count(threadsBefore) + " before the first sandbox, " + count(threadsSettled)
                    + " after leaving it with another made ready. New since the baseline: " + difference(threadsSettled, threadsBefore));
            return;
        }
        run.note("threads after " + sandboxes + " sandboxes, with another made ready: " + difference(threads, threadsSettled));
        // Threads of the shared pools are left out: the bounded check at the end covers them.
        int own = count(threads)-countNamed(threads,POOL_THREAD_PREFIXES)-knownWorkers;
        int settled = count(threadsSettled)-countNamed(threadsSettled,POOL_THREAD_PREFIXES)-settledPreexistingWorkers;
        if(own>settled+THREAD_SLACK){
            for(var entry:live.entrySet()){
                Thread thread=entry.getKey();
                if(!threadsSettled.containsKey(thread.getName())
                        &&POOL_THREAD_PREFIXES.stream().noneMatch(thread.getName()::startsWith)
                        &&!(thread instanceof java.util.concurrent.ForkJoinWorkerThread worker&&preexistingJoinPools.contains(worker.getPool())))
                    run.note("unclassified new thread "+thread.getName()+" "+java.util.Arrays.stream(entry.getValue()).limit(8).toList());
            }
        }
        run.check("threads-settled#" + sandboxes, own <= settled+THREAD_SLACK,
                own + " threads after " + sandboxes + " sandboxes, " + settled
                        + " after the first (native shared + proven bounded pre-entry ForkJoin workers excluded; unchanged slack)");
    }

    /** What the sandbox's server has at {@code pos}, or {@code null} while it has not loaded that chunk. */
    private static BlockState theSandboxHas(SandboxServer server, BlockPos pos) {
        ServerLevel level = (ServerLevel) server.getPlayerList().getPlayers().get(0).level();
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null ? null : level.getBlockState(pos);
    }

    /**
     * Notes what copying a chunk costs at the worst: each of its sections full of blocks of more kinds
     * than the smallest palettes hold, so that each is stored in full. The world of the test is flat, and
     * its chunks copy almost for nothing; this is the measure for a world that is not.
     */
    private static void noteTheCostOfACopy(Minecraft mc, SelfTestRun run) {
        LevelChunkSection packed = new LevelChunkSection(mc.level.palettedContainerFactory());
        List<BlockState> states = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (!state.isAir() && states.size() < 300) {
                    states.add(state);
                }
            }
        }
        Random random = new Random(1);
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    packed.setBlockState(x, y, z, states.get(random.nextInt(states.size())));
                }
            }
        }
        int sections = mc.level.getSectionsCount();
        for (int i = 0; i < 2 * sections; i++) {
            packed.copy();
        }
        long started = System.nanoTime();
        int chunks = 20;
        for (int i = 0; i < chunks * sections; i++) {
            packed.copy();
        }
        long perChunk = (System.nanoTime() - started) / chunks;
        int seen = 2 * 16 + 1;
        run.note("a chunk of " + sections + " sections, each full of blocks of " + states.size() + " kinds, takes " + perChunk / 1_000 + " µs to copy:"
                + " " + perChunk * seen * seen / 1_000_000 + " ms for the " + seen * seen + " chunks a player is shown 16 chunks around them");
    }

    /** How far the server of the sandbox lets its player see, and how far it simulates: {view, simulation}. */
    private static int[] theServersReach(SandboxServer server) {
        return new int[]{server.getPlayerList().getViewDistance(), server.getPlayerList().getSimulationDistance()};
    }

    /** In which dimension the server of the sandbox has its one player; it has none, or is gone, when this throws. */
    private static ResourceKey<Level> thePlayersDimension(SandboxServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.size() != 1) {
            throw new IllegalStateException("the sandbox's server has " + players.size() + " player(s)");
        }
        return players.get(0).level().dimension();
    }

    /** The connection of the addon Fabric API hands out for the client now. */
    private static Connection addonConnection() {
        ClientPlayNetworkAddon addon = ClientNetworkingImpl.getClientPlayAddon();
        return addon == null ? null : ((FabricAddonAccessor) (Object) addon).oleland$connection();
    }

    /** The configuration addon Fabric API holds as the current one; {@code null} when it holds none. */
    private static ClientConfigurationNetworkAddon fabricsConfigurationAddon() {
        return ((FabricCurrentAddons) (Object) new ClientNetworkingImpl()).oleland$configurationAddon();
    }

    /** The last sandbox is over: what was measured is summed up for the launcher to read. */
    private Stage sandboxesDone(SelfTestRun run) {
        run.note("opened " + iterations + " sandboxes, and once more while the next was still being made ready; each of the "
                + iterations + " was in charge " + openMillisTotal / iterations + " ms after the key on"
                + " average (the first " + firstOpenMillis + " ms), and leaving took " + exitMillisTotal / iterations + " ms in the tick"
                + " on average; the longest the screen went without a new frame was at the most " + entryPauseTotal / iterations
                + " ms around entering and " + exitPauseTotal / iterations + " ms around leaving, on average");
        run.state("SANDBOX_DONE", "iterations", Integer.toString(iteration));
        return advance(Part.WAIT_LAUNCHER);
    }

    /**
     * In the part COLLIDING, in the sandbox: the next sandbox is looked for at the first moment of the
     * tick. The one whose server is up and whose login has not begun is kept where its window will be
     * before its login begins, at the end of this tick or of a later one, see {@link #holdTheNext}. And
     * the key comes at once when the next sandbox is in its configuration, which lasts until its server
     * is let go on. A leaving asked for here is made at the end of this very tick.
     */
    @Override
    public void tickStart(Minecraft mc) {
        if (part == Part.STUCK_LOGIN) {
            if (stuck == Stuck.FINDING) {
                // The server of the sandbox being made ready is kept before its login begins, see stuckLogin.
                SandboxSession next = SandboxSession.parked();
                if (next != null && next.server() != null && !next.isLoggingIn()) {
                    holdMillis = STUCK_HOLD_MILLIS;
                    holdTheNext(next);
                }
            }
            return;
        }
        if (part != Part.COLLIDING || colliding != Colliding.INSIDE) {
            return;
        }
        nextAtLeaving = SandboxSession.parked();
        if (nextAtLeaving != null && nextAtLeaving.server() != null && !nextAtLeaving.isLoggingIn()) {
            holdTheNext(nextAtLeaving);
        }
        configuringAtLeaving = nextAtLeaving != null && nextAtLeaving.isConfiguring();
        if (configuringAtLeaving) {
            configurationAddonAtKey = fabricsConfigurationAddon();
            SandboxManager.requestReturn();
            askedAtStart = true;
        }
    }

    /**
     * Has the server of {@code next} kept where the window of run 275 is once its login comes there,
     * until the leaving is made, see {@link #holdTheNextsServer}. Said before the login begins when it
     * can be: the window is a few thread's turns from one end to the other, too short to be caught
     * once the login is under way.
     */
    private void holdTheNext(SandboxSession next) {
        SandboxServer its = next.server();
        if (its == null) {
            return;
        }
        heldFor = its;
        holdingTheNext = true;
        if (!listeningForTheNext) {
            ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register(this::holdTheNextsServer);
            listeningForTheNext = true;
        }
    }

    /**
     * Where the window of run 275 is, on the network thread of the sandbox made ready meanwhile. Fabric
     * API has the server say what channels it has in the configuration as soon as the client is logged
     * in, and the client answers; when the answer is in, this event comes, and after it the server goes
     * on with what it has to say in the configuration: its version, its brand, the channels it has in
     * the game. The client takes Fabric API's current configuration addon to read all of it by. Left a
     * sandbox between the two, and the addon cleared in the place of the real server's as leaving one
     * used to do, what came after found nobody to read it: the channels of the game in run 275
     * ({@code getNegotiatedVersion()} on {@code null}), the version in run 310. So the server is kept
     * here while {@link #holdingTheNext} is set, and let go once the leaving is made.
     */
    private void holdTheNextsServer(ServerConfigurationPacketListener handler, MinecraftServer server) {
        SandboxServer its = heldFor;
        if (its == null || its != server || !holdingTheNext) {
            return;
        }
        heldTheNext = true;
        long until = System.nanoTime() + holdMillis * 1_000_000L;
        while (holdingTheNext && System.nanoTime() < until) {
            Thread.onSpinWait();
        }
    }

    /** Lets the login of the sandbox made ready meanwhile go on from where it was kept, see {@link #holdTheNext}. */
    private void letTheNextGoOn() {
        holdingTheNext = false;
    }

    /**
     * The part STUCK_LOGIN, one tick. A sandbox made ready in the background is kept from letting the
     * client in: its server is held where the window of run 275 is, see {@link #holdTheNextsServer}, so
     * that the login never comes to an end while the connection is open. Nothing else would ever say that
     * such a sandbox is lost, and it would be the one asked for next, and waited for until the entry ran
     * out of time, a minute long. It is to be given up by itself once a login's time is over, and another
     * made ready after it.
     *
     * <p>To have a sandbox logging in meanwhile, one made ready is entered and left: the next is made
     * ready while one is in use, see {@code SandboxSession.keepOneParked}.
     */
    private Stage stuckLogin(SelfTestRun run) {
        stuckTicks++;
        SandboxSession next = SandboxSession.parked();
        switch (stuck) {
            case FINDING -> {
                if (stuckTicks == 1) {
                    heldTheNext = false;
                }
                if (heldTheNext && next != null && next.isLoggingIn()) {
                    run.check("stuck-login-held", true, "the sandbox made ready meanwhile began logging in and its server is kept from saying what it"
                            + " has to say after the client's answer, " + stuckTicks + " ticks into the part");
                    stuckSandbox = next;
                    failureBefore = SandboxSession.lastParkingFailure();
                    stuck = Stuck.HELD;
                    stuckTicks = 0;
                } else if (stuckTicks >= READY_WAIT_TICKS + COLLISION_WAIT_TICKS) {
                    letTheNextGoOn();
                    run.check("stuck-login-held", false, "in " + stuckTicks + " ticks no sandbox made ready meanwhile was kept from letting the client in: "
                            + (next == null ? "none is being made ready" : "the one waiting for the key is " + (next.isReady() ? "ready" : "being made ready")
                                    + ", its server " + (heldTheNext ? "kept" : "not kept")));
                    return sandboxesDone(run);
                } else if (!heldTheNext) {
                    SandboxManager.State state = SandboxManager.state();
                    if (state == SandboxManager.State.ACTIVE) {
                        SandboxManager.requestReturn();
                    } else if (state == SandboxManager.State.IDLE && next != null && next.isReady()) {
                        SandboxManager.enter();
                    }
                }
            }
            case HELD -> {
                boolean still = next == stuckSandbox;
                if (still && stuckTicks < STUCK_WAIT_TICKS) {
                    return this;
                }
                letTheNextGoOn();
                Throwable failure = SandboxSession.lastParkingFailure();
                boolean forTakingTooLong = failure != null && failure != failureBefore
                        && String.valueOf(failure.getMessage()).contains("did not let the client in within");
                run.check("stuck-login-given-up", !still && forTakingTooLong, still
                        ? "the sandbox made ready meanwhile is still the one waiting for the key " + stuckTicks + " ticks after its login began, "
                                + (stuckSandbox.isReady() ? "ready by now" : "still logging in") + "; the failure noted: " + failure
                        : "it is no longer the one waiting for the key " + stuckTicks + " ticks after its login began; the failure noted: " + failure);
                stuck = Stuck.GONE;
                stuckTicks = 0;
            }
            case GONE -> {
                boolean ready = next != null && next.isReady();
                if (!ready && stuckTicks < STUCK_ANOTHER_TICKS) {
                    return this;
                }
                run.check("another-made-ready-after-stuck", ready, ready
                        ? "another sandbox is made ready " + stuckTicks + " ticks after the stuck one was given up"
                        : "no sandbox is made ready " + stuckTicks + " ticks after the stuck one was given up: "
                                + (next == null ? "none is being made" : "the one being made is not ready"));
                return advance(Part.SERVER_CRASH);
            }
        }
        return this;
    }

    /**
     * The part COLLIDING, one tick. A sandbox is entered, and left while the sandbox made ready
     * meanwhile is in its configuration: the sandbox's server has said who the client is, the client has
     * made its configuration listener, and Fabric API holds that listener's addon as the current one
     * until the server has said what its world is made of and the two have told each other their
     * channels. Leaving a sandbox used to clear the addon in the place of the real server's, and the
     * next sandbox's configuration came to nothing: a packet arrived with nobody to read it (run 275).
     * The window in which that is so is the server's turn between its two words, a few changes of
     * thread, and a leaving made at the end of a tick does not fall in it by itself (runs 305, 307 and
     * 309, the old clearing put back). So the next sandbox's server is kept in the window from before
     * its login begins, see {@link #holdTheNext}, and let go as the leaving is made. Should the keeping
     * have come too late for that, it is tried again until the leaving falls in the configuration.
     */
    private Stage collide(Minecraft mc, SelfTestRun run) {
        collideTicks++;
        SandboxManager.State state = SandboxManager.state();
        switch (colliding) {
            case PRESS -> {
                SandboxSession next = SandboxSession.parked();
                if ((next == null || !next.isReady()) && collideTicks < COLLISION_WAIT_TICKS) {
                    return this;
                }
                run.check("collide-pressed-with-one-ready#" + (collisions + 1), next != null && next == SandboxSession.parked() && next.isReady(),
                        next == null ? "no sandbox is being made ready " + collideTicks + " ticks after the last one was left"
                                : "the sandbox made meanwhile is " + (next.isReady() ? "ready" : "still being made ready") + ", " + collideTicks
                                + " ticks after the last one was left");
                SandboxManager.enter();
                colliding = Colliding.GOING_IN;
                collideTicks = 0;
                heldTheNext = false;
            }
            case GOING_IN -> {
                if (state != SandboxManager.State.ACTIVE) {
                    if (collideTicks < COLLISION_WAIT_TICKS) {
                        return this;
                    }
                    run.check("collide-opens#" + (collisions + 1), false, "nothing is in charge " + collideTicks + " ticks after the key: "
                            + SandboxSession.lastFailure());
                }
                requireInSandbox(mc, run);
                run.check("collide-opens#" + (collisions + 1), true, "in charge " + SandboxSession.current().inChargeAfterMillis() + " ms after the key");
                colliding = Colliding.INSIDE;
                collideTicks = 0;
            }
            case INSIDE -> {
                if (askedAtStart) {
                    // Asked for at the start of this tick, see tickStart, and carried out at the end of
                    // it before this: the sandbox is left by now, and the next one's server still kept.
                    askedAtStart = false;
                    configuringAfterLeaving = nextAtLeaving != null && nextAtLeaving.isConfiguring();
                    letTheNextGoOn();
                    colliding = Colliding.GOING_OUT;
                    collideTicks = 0;
                    return this;
                }
                SandboxSession next = SandboxSession.parked();
                if (next != null && next.isLoggingIn() && !holdingTheNext) {
                    // Begun at the end of this tick, just before, without its having been seen coming at the
                    // start of the tick: it may be too late to keep its server in the window, and is tried.
                    holdTheNext(next);
                }
                nextAtLeaving = next;
                configuringAtLeaving = nextAtLeaving != null && nextAtLeaving.isConfiguring();
                if (!configuringAtLeaving && collideTicks < COLLISION_WAIT_TICKS) {
                    return this;
                }
                requireInSandbox(mc, run);
                configurationAddonAtKey = fabricsConfigurationAddon();
                SandboxManager.requestReturn();
                colliding = Colliding.GOING_OUT;
                collideTicks = 0;
            }
            case GOING_OUT -> {
                if (state != SandboxManager.State.IDLE) {
                    if (collideTicks < COLLISION_WAIT_TICKS / 4) {
                        return this;
                    }
                    run.check("collide-leaves#" + (collisions + 1), false, "not left " + collideTicks + " ticks after the key: " + SandboxSession.lastFailure());
                }
                if (holdingTheNext) {
                    // Left at the end of a tick that did not begin with the key: kept until now.
                    configuringAfterLeaving = nextAtLeaving != null && nextAtLeaving.isConfiguring();
                    letTheNextGoOn();
                }
                collisions++;
                if (configuringAfterLeaving) {
                    // Said while the next sandbox is still in its configuration, before anything of what its
                    // server says after the window could show: the addon it reads by is the one it had.
                    ClientConfigurationNetworkAddon addon = fabricsConfigurationAddon();
                    run.check("nexts-configuration-addon-kept#" + collisions, addon != null && addon == configurationAddonAtKey, addon == null
                            ? "Fabric API holds no configuration addon, although the next sandbox is in its configuration: the leaving cleared the one it had"
                            : addon == configurationAddonAtKey ? "Fabric API's configuration addon is the next sandbox's own still"
                                    : "Fabric API's configuration addon is another one than the next sandbox had as the key came");
                }
                // Whether it fell in the configuration or not, the sandbox made ready meanwhile is to be no worse for the leaving.
                SandboxSession now = SandboxSession.parked();
                run.check("next-kept-through-leaving#" + collisions, now == nextAtLeaving && now != null, now == nextAtLeaving
                        ? "the sandbox made ready meanwhile is still the one waiting for the key, " + (nextAtLeaving.isReady() ? "ready already" : "still being made ready")
                        : "the sandbox made ready meanwhile as the one before was left is gone: " + (now == null ? "none is waiting for the key" : "another is")
                                + "; the failure noted: " + SandboxSession.lastFailure());
                run.check("no-failure-of-the-next#" + collisions, SandboxSession.lastFailure() == null, "the failure noted: " + SandboxSession.lastFailure());
                // In the window: the server of the next sandbox was kept in it, and the leaving was made meanwhile.
                // A leaving that finds the next sandbox in its configuration without the keeping proves nothing:
                // the window is only its server's turn, and the leaving then mostly comes after it (runs 305, 307).
                boolean inTheWindow = heldTheNext && SandboxSession.lastLeavingFellInAConfiguration();
                if (SandboxSession.oneServerAtATime()) {
                    // The next sandbox's server is started only after the sandbox in charge has ended,
                    // so it cannot be in its configuration while that one is being left. The window
                    // this part guards against cannot open; the next sandbox still has to come through.
                    hit = true;
                    run.check("left-in-the-nexts-configuration", true,
                            "one server at a time is in force: the next sandbox's server is started only after this one has ended, "
                                    + "so the leaving cannot fall in its configuration; the sandbox made meanwhile is still the one waiting for the key");
                } else if (inTheWindow) {
                    hit = true;
                    run.check("left-in-the-nexts-configuration", true, "after " + collisions + " " + (collisions == 1 ? "entry" : "entries")
                            + ": the next sandbox was " + (configuringAtLeaving ? "seen" : "not seen") + " in its configuration as the key came and was "
                            + (configuringAfterLeaving ? "still in it" : "out of it") + " the moment after; Fabric API held its configuration addon"
                            + " as the sandbox was left; its server was kept in the window, between what it says of the configuration and what it"
                            + " says after the client's answer, from before the leaving until after it");
                } else if (collisions >= COLLISION_TRIES) {
                    run.check("left-in-the-nexts-configuration", false, "in " + collisions + " entries the leaving never fell in the window with the next sandbox's server kept in it"
                            + (heldTheNext ? "": ": its server was never kept there in time"));
                } else {
                    run.note("the leaving of entry " + collisions + " did not fall in the window with the next sandbox's server kept in it"
                            + (heldTheNext ? ": Fabric API held no configuration addon as the sandbox was left"
                                    : SandboxSession.lastLeavingFellInAConfiguration()
                                            ? ": its server was not kept there in time, although the next sandbox was in its configuration" : "")
                            + "; tried again");
                }
                colliding = Colliding.SURVIVED;
                collideTicks = 0;
            }
            case SETTLING -> {
                // What the leaving had drawn again is to be off the renderer's hands before the next entry.
                if (!(worldIsStill(mc) && mc.levelRenderer.getSectionRenderDispatcher().getToUpload() == 0) && collideTicks < COLLISION_SETTLE_TICKS) {
                    return this;
                }
                if (hit) {
                    keyTried = true;
                    return advance(Part.KEY);
                }
                colliding = Colliding.PRESS;
                collideTicks = 0;
            }
            case SURVIVED -> {
                boolean ready = nextAtLeaving != null && nextAtLeaving == SandboxSession.parked() && nextAtLeaving.isReady();
                if (!ready && collideTicks < COLLISION_WAIT_TICKS) {
                    return this;
                }
                run.check("next-came-through#" + collisions, ready, ready ? "the sandbox made ready meanwhile is made ready, " + collideTicks
                        + " ticks after the one before was left, and is the one waiting for the key"
                        : "the sandbox made ready meanwhile as the one before was left is " + (nextAtLeaving == null ? "gone" : nextAtLeaving == SandboxSession.parked()
                                ? "still not ready" : "no longer the one waiting for the key") + ", " + collideTicks + " ticks after; the failure noted: "
                                + SandboxSession.lastFailure());
                run.check("no-failure-of-the-next-at-the-end#" + collisions, SandboxSession.lastFailure() == null, "the failure noted: " + SandboxSession.lastFailure());
                colliding = Colliding.SETTLING;
                collideTicks = 0;
            }
        }
        return this;
    }

    /** The first action must not leave. The separate confirmation key commits the discard. */
    private static boolean confirmDiscard(Minecraft mc) {
        return mc.screen instanceof OlelandExitScreen exit
                && exit.keyPressed(new KeyEvent('D', 0, 0)) && mc.screen == exit
                && SandboxManager.state() == SandboxManager.State.ACTIVE
                && exit.keyPressed(new KeyEvent('Y', 0, 0));
    }

    /**
     * The part KEY, one tick. The key is held down on the way in: that is not to take the entry back.
     * Held down in the sandbox: that is not to leave it. Let go of, and pressed again: that leaves it,
     * and held down after that, it is not to ask for the sandbox again. Let go of, and pressed once
     * more: it opens the sandbox as at first.
     *
     * <p>Found by hand on 2026-12-13, and by no run before it: the key was held a moment while the
     * sandbox was still on its way in; every repeat of it asked for the sandbox and took it back, and
     * the player was told four times over that the sandbox could not be opened, "unknown reason".
     */
    private Stage theKey(SelfTestRun run) {
        Minecraft mc = Minecraft.getInstance();
        keyTicks++;
        SandboxManager.State state = SandboxManager.state();
        boolean in = state == SandboxManager.State.ACTIVE;
        boolean out = state == SandboxManager.State.IDLE;
        String how = "the state is " + state + ", the failure " + SandboxSession.lastFailure();
        switch (keyAt) {
            case DOWN_GOING_IN -> {
                if (in) {
                    run.check("key-held-opens", true, "the sandbox was in charge " + keyTicks + " ticks after the key went down, and has been held ever since");
                    keyAt = KeyAt.DOWN_IN;
                    keyTicks = 0;
                } else if (out || keyTicks > KEY_WAIT_TICKS) {
                    keyDoesNot(run, "key-held-opens", (out ? "the entry is gone " : "nothing was in charge ") + keyTicks
                            + " ticks after the key went down, and held ever since; " + how);
                }
            }
            case DOWN_IN -> {
                if (!in) {
                    keyDoesNot(run, "key-held-stays-in", "the sandbox is not in charge " + keyTicks + " ticks after it came to be, the key held ever since; " + how);
                }
                // Let go of the key three ticks or so after the next sandbox began logging in, and the sandbox is left then:
                // leaving while another logs in is what did for that other in run 275, see next-survives-leaving.
                SandboxSession next = SandboxSession.parked();
                boolean loggingIn = next != null && next.isLoggingIn();
                boolean oneAtATime = SandboxSession.oneServerAtATime();
                if ((loggingIn || oneAtATime) && keyTicks >= KEY_HOLD_TICKS) {
                    run.check("key-held-stays-in", true, "still in charge " + keyTicks + " ticks after it came to be, the key held down all the while;"
                            + (loggingIn ? " the next sandbox began logging in " + keyTicks + " ticks after it came to be"
                                    : " one server at a time is in force: the next sandbox's server waits for this one to end"));
                    SelfTest.releaseHeldKey();
                    keyAt = KeyAt.UP_IN;
                    keyTicks = 0;
                } else if (keyTicks > KEY_WAIT_TICKS) {
                    keyDoesNot(run, "key-held-stays-in", "the next sandbox " + (next == null ? "was not begun" : next.server() == null ? "got no server"
                            : "did not begin logging in") + " within " + keyTicks + " ticks, so the key was not let go of; " + how);
                }
            }
            case UP_IN -> {
                if (!in) {
                    keyDoesNot(run, "key-let-go-stays-in", "the sandbox is not in charge " + keyTicks + " ticks after the key was let go of; " + how);
                } else if (keyTicks >= 2) {
                    run.check("key-let-go-stays-in", true, "still in charge " + keyTicks + " ticks after the key was let go of");
                    SelfTest.holdSandboxKey();
                    keyAt = KeyAt.DOWN_GOING_OUT;
                    keyTicks = 0;
                }
            }
            case DOWN_GOING_OUT -> {
                if (!in) {
                    keyDoesNot(run, "key-held-stays-in", "the sandbox left " + keyTicks
                            + " ticks after the key was pressed again in it, before the exit screen was seen; " + how);
                } else if (mc.screen instanceof OlelandExitScreen) {
                    run.check("key-pressed-opens-exit-screen", true, "the key pressed in the sandbox opened " + mc.screen.getClass().getSimpleName()
                            + " " + keyTicks + " ticks later, the key held since");
                    keyAt = KeyAt.DOWN_IN_EXIT_SCREEN;
                    keyTicks = 0;
                } else if (keyTicks > KEY_LEAVES_WITHIN_TICKS + KEY_WAIT_TICKS) {
                    keyDoesNot(run, "key-pressed-opens-exit-screen", "no exit screen " + keyTicks
                            + " ticks after the key was pressed again in the sandbox, and held since; " + how);
                }
            }
            case DOWN_IN_EXIT_SCREEN -> {
                if (!in || !(mc.screen instanceof OlelandExitScreen)) {
                    keyDoesNot(run, "key-held-stays-in-exit-screen", "the sandbox or its exit screen changed " + keyTicks
                            + " ticks after the key was pressed again, the key held down all the while; " + how);
                } else if (keyTicks >= KEY_HOLD_TICKS) {
                    run.check("key-held-stays-in-exit-screen", true, "still in the sandbox with the exit screen open " + keyTicks
                            + " ticks after the key was pressed again, held down all the while");
                    boolean clicked = confirmDiscard(mc);
                    run.check("exit-screen-discard-pressed", clicked, clicked
                            ? "the Discard button of the exit screen was pressed"
                            : "no Discard button was found on " + mc.screen);
                    keyAt = KeyAt.DOWN_CLICKED_DISCARD;
                    keyTicks = 0;
                }
            }
            case DOWN_CLICKED_DISCARD -> {
                if (out) {
                    run.check("key-held-leaves", keyTicks <= KEY_LEAVES_WITHIN_TICKS,
                            "the sandbox was left " + keyTicks + " ticks after Discard was pressed, the key still held; " + how);
                    run.check("exit-screen-closed", mc.screen == null, "screen after leaving through the exit screen: " + mc.screen);
                    // The next sandbox was made ready in the background meanwhile. Leaving is not to do for it: in run 275
                    // the one that was logging in at that very moment lost its connection, and nothing said so.
                    nextWhenLeft = SandboxSession.parked();
                    boolean madeMeanwhile = nextWhenLeft != null
                            && (nextWhenLeft.server() != null || SandboxSession.oneServerAtATime());
                    run.check("next-made-in-the-meantime", madeMeanwhile, nextWhenLeft == null
                            ? "no sandbox was being made ready while the one before was in charge for " + keyTicks + " ticks and more"
                            : "the next sandbox was made in the meantime, its server " + (nextWhenLeft.isReady() ? "ready already"
                                    : nextWhenLeft.server() != null ? "started" : "waiting for this one to end"));
                    keyAt = KeyAt.DOWN_OUT;
                    keyTicks = 0;
                } else if (keyTicks > KEY_LEAVES_WITHIN_TICKS + KEY_WAIT_TICKS) {
                    keyDoesNot(run, "key-held-leaves", "not left " + keyTicks + " ticks after Discard was pressed; " + how);
                }
            }
            case DOWN_OUT -> {
                if (!out) {
                    keyDoesNot(run, "key-held-stays-out", "not out " + keyTicks + " ticks after the sandbox was left, the key held down all the while; " + how);
                } else if (mc.screen != null) {
                    keyDoesNot(run, "key-held-stays-out", "a screen is open " + keyTicks + " ticks after the sandbox was left: " + mc.screen);
                } else if (keyTicks >= KEY_HOLD_TICKS) {
                    run.check("key-held-stays-out", true, "still out " + keyTicks + " ticks after the sandbox was left, the key held down all the while");
                    run.check("next-survives-leaving", SandboxSession.parked() == nextWhenLeft, "the sandbox made in the meantime is "
                            + (SandboxSession.parked() == nextWhenLeft ? "still the one waiting for the key" : "gone: " + SandboxSession.parked()
                                    + " is there now, and the one that was made in the meantime is " + nextWhenLeft));
                    SelfTest.releaseHeldKey();
                    keyAt = KeyAt.UP_OUT;
                    keyTicks = 0;
                }
            }
            case UP_OUT -> {
                if (!out) {
                    keyDoesNot(run, "key-let-go-stays-out", "not out " + keyTicks + " ticks after the key was let go of; " + how);
                } else if (keyTicks >= 2) {
                    run.check("key-let-go-stays-out", true, "still out " + keyTicks + " ticks after the key was let go of");
                    SelfTest.holdSandboxKey();
                    keyAt = KeyAt.DOWN_GOING_IN_AGAIN;
                    keyTicks = 0;
                }
            }
            case DOWN_GOING_IN_AGAIN -> {
                if (in) {
                    run.check("key-pressed-again-opens", true, "the sandbox was in charge " + keyTicks + " ticks after the key went down again");
                    keyAt = KeyAt.DOWN_IN_AGAIN;
                    keyTicks = 0;
                } else if (out || keyTicks > KEY_WAIT_TICKS) {
                    keyDoesNot(run, "key-pressed-again-opens", (out ? "nothing was asked for " : "nothing was in charge ") + keyTicks
                            + " ticks after the key went down again; " + how);
                }
            }
            case DOWN_IN_AGAIN -> {
                if (!in) {
                    keyDoesNot(run, "key-pressed-again-stays-in", "the sandbox is not in charge " + keyTicks + " ticks after it came to be again, the key held ever since; " + how);
                } else if (keyTicks >= 3) {
                    run.check("key-pressed-again-stays-in", true, "still in charge " + keyTicks + " ticks after it came to be again");
                    SelfTest.releaseHeldKey();
                    keyAt = KeyAt.UP_IN_AGAIN;
                    keyTicks = 0;
                }
            }
            case UP_IN_AGAIN -> {
                if (!in) {
                    keyDoesNot(run, "key-let-go-stays-in-again", "the sandbox is not in charge " + keyTicks + " ticks after the key was let go of again; " + how);
                } else if (keyTicks >= 2) {
                    run.check("key-let-go-stays-in-again", true, "still in charge " + keyTicks + " ticks after the key was let go of again");
                    SandboxManager.requestReturn();
                    keyAt = KeyAt.PLAIN_LEAVING;
                    keyTicks = 0;
                }
            }
            case PLAIN_LEAVING -> {
                if (out) {
                    run.check("key-then-plain-leave", keyTicks <= KEY_LEAVES_WITHIN_TICKS, "the sandbox was left " + keyTicks
                            + " ticks after it was asked for without the key, which had let go of it; " + how);
                    run.note("the key: held down it opened the sandbox and kept it; pressed again and held it left the sandbox and kept it left;"
                            + " let go of, it opened the sandbox again");
                    return advance(Part.STUCK_LOGIN);
                } else if (keyTicks > KEY_LEAVES_WITHIN_TICKS + KEY_WAIT_TICKS) {
                    keyDoesNot(run, "key-then-plain-leave", "not left " + keyTicks + " ticks after it was asked for without the key; " + how);
                }
            }
        }
        return this;
    }

    /** What the part KEY found not as it should be: the key is let go of, and the check says so. */
    private static void keyDoesNot(SelfTestRun run, String check, String how) {
        SelfTest.releaseHeldKey();
        run.check(check, false, how);
    }

    /** The key is pressed. The game goes on; the sandbox is in charge from the end of some later tick. */
    private Stage press(Minecraft mc, SelfTestRun run) {
        boolean onGroundBefore = mc.player.onGround();
        String whereBefore = String.valueOf(mc.player.position());
        // Read before the sandbox is on its way: what is on the screen has stopped changing by now.
        title = ((MinecraftAccessor) mc).oleland$title();
        meshesBefore = meshesOf(mc);
        drawnBefore = drawnSections(mc);
        lastPos = mc.player.position();
        pressedAt = lastPos;
        lastYaw = mc.player.getYRot();
        lastPitch = mc.player.getXRot();
        lastDayTime = mc.level.getDayTime();
        beforeEntry = mc.getConnection().getAdvancements();
        FrameClock.mark();
        ticksAtKey = ticks;
        questionsAtKey = Servux.questions();
        dayTimeAtKey = mc.level.getDayTime();
        difficultyAtKey = mc.level.getDifficulty();
        if (iteration == 1) {
            // Where the real server's block is to land while the sandbox is open, see IN_SANDBOX.
            BlockPos column = mc.player.blockPosition().east(SERVER_CHANGE_AWAY);
            serverChange = column.atY(mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ()));
        }
        inventoryBefore = inventoryOf(mc.player);
        commandsBefore = mc.player.connection.getCommands();
        selectedBefore = mc.player.getInventory().getSelectedSlot();
        healthBefore = mc.player.getHealth();
        experienceBefore = mc.player.experienceLevel;
        // Taken here too, and not only in the last tick before the sandbox takes over: with one made
        // ready that may be before the test's next tick (run 209), and then the number of the iteration
        // before would be the one compared with.
        chatBefore = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
        // Ground five chunks off on both axes: within what the server lets the client see, and beyond the
        // nine by nine chunks the sandbox once stopped at.
        BlockPos farColumn = mc.player.blockPosition().offset(FAR_CHUNKS * 16, 0, FAR_CHUNKS * 16);
        farPos = farColumn.atY(mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, farColumn.getX(), farColumn.getZ()) - 1);
        farBefore = mc.level.getBlockState(farPos);
        if (!copyCostNoted) {
            copyCostNoted = true;
            noteTheCostOfACopy(mc, run);
        }
        if (mobIteration()) {
            cowWhere = cow.position();
            standWhere = stand.position();
            frameWhere = frame.position();
            doomedWhere = doomed.position();
            awakeWhere = awake.position();
            cowMindless = ((Mob) cow).isNoAi();
            awakeMindless = ((Mob) awake).isNoAi();
            // Said to the real server in the tick of the key. It is answered within a tick or two; whether that is before the sandbox
            // takes over, which takes a few, or after, is not the test's to say.
            mc.player.connection.sendCommand("kill @e[type=minecraft:chicken,distance=..8]");
            mc.player.connection.sendCommand("kill @e[type=minecraft:item,distance=..8]");
        }
        if (crowdIteration()) {
            // Every one of them as the client has it now, by id: what is to be the same after the sandbox took over, and after leaving.
            crowd = theCrowd(mc);
            crowdWhere = crowd.stream().map(Entity::position).toList();
            var crowdIds = crowd.stream().map(Entity::getId).collect(java.util.stream.Collectors.toUnmodifiableSet());
            ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
                if (level.getServer() instanceof SandboxServer && crowdIds.contains(entity.getId())) {
                    firstCrowdDifficulty.putIfAbsent(entity.getId(), level.getDifficulty());
                }
            });
            steed = theOneOf(crowd, EntityType.HORSE);
            helmeted = theOneOf(crowd, EntityType.ZOMBIE);
            // The two tamed ones of the crowd. As the game does when the player uses their pet, the wolf's owner is looked up on the client here:
            // from now on what the client holds for it is the player by object. The cat's is not looked up, so that both ways of it are seen.
            pet = theOneOf(crowd, EntityType.WOLF);
            kitten = theOneOf(crowd, EntityType.CAT);
            villager = theOneOf(crowd, EntityType.VILLAGER);
            villagerSaid = villager instanceof Villager trades ? saidOf(trades.getVillagerData()) : "no villager";
            burning = theOneOf(crowd, EntityType.IRON_GOLEM);
            creeper = theCreeperOnTheScreen(mc);
            swellingAtKey = howFarTheCreeperHasSwollen(creeper);
            run.check("screen-sees-what-is-not-told#" + iteration, burning != null && burning.isOnFire() && swellingAtKey >= CREEPER_SWOLLEN_BEFORE_KEY,
                    "as the key is pressed the golem is shown burning=" + (burning != null && burning.isOnFire()) + ", and the creeper has swollen for "
                            + swellingAtKey + " ticks as the screen counts it");
            run.check("pets-are-the-players#" + iteration, isTamedByThePlayer(pet, mc) && kitten instanceof TamableAnimal cat && cat.isTame(),
                    "the wolf is tamed and has the player for its owner=" + isTamedByThePlayer(pet, mc) + ", the cat is tamed=" + (kitten instanceof TamableAnimal cat && cat.isTame()));
            leashedOnes = 0;
            for (Entity one : crowd) {
                if (one instanceof Leashable leashed && leashed.getLeashHolder() != null) {
                    leashedOnes++;
                }
            }
            run.note("the crowd: " + crowd.size() + " entities round the player when the key is pressed, " + partTicks + " ticks after it was asked for, "
                    + leashedOnes + " of them on a leash");
        }
        if (toldIteration()) {
            toldWhere = List.of(trader.position(), toldCow.position(), hitter.position());
            // For a message: how whole each is as the real server has them now, and what is under and round the zombie: in run 252 it lost a
            // point of health every ten ticks, on the real server and in the sandbox alike.
            toldWholeAtKey = "at the key the screen had the villager " + whole(trader) + ", the cow " + whole(toldCow) + ", the zombie " + whole(hitter)
                    + ", day time " + mc.level.getDayTime() + ", raining " + mc.level.isRaining() + "; under and round the zombie: "
                    + roundAbout(mc, hitter.blockPosition());
            // Whole, as they were summoned: in run 252 the zombie had lost a point already, standing in a block another scenario had left there.
            run.check("told-ones-whole#" + iteration, atFullHealth(trader) && atFullHealth(toldCow) && atFullHealth(hitter), toldWholeAtKey);
        }
        if (ridingIteration()) {
            run.check("pressed-while-riding#" + iteration, mc.player.getVehicle() == cart, "the player "
                    + (mc.player.getVehicle() == null ? "rides nothing" : "rides " + mc.player.getVehicle()) + " as the key is pressed; the minecart is " + cart);
        }
        if (iteration == JUMP_ITERATION && !quickAgain && !flyingRefusalChecked) {
            flyingRefusalChecked = true;
            // Creative flight hovering on the real server cannot be left to BodyMotion: the body would
            // stay frozen in mid-air. Entry must be refused, while a jump still opens at once.
            mc.player.getAbilities().flying = true;
            boolean refused = SandboxManager.enter();
            boolean stayedOut = SandboxManager.state() == SandboxManager.State.IDLE && !SandboxSession.isActive();
            mc.player.getAbilities().flying = false;
            run.check("flying-entry-refused#" + iteration, !refused && stayedOut,
                    "while flying: opened=" + refused + ", state=" + SandboxManager.state()
                            + ", active=" + SandboxSession.isActive());
        }
        boolean opened = SandboxManager.enter();
        if (iteration == JUMP_ITERATION && !quickAgain) {
            // The body is in the air. Its fall goes on through BodyMotion while the sandbox is open; a body
            // that then sent nothing would hover as far as the real server can tell and be kicked for flying.
            run.check("asked-for-in-the-air#" + iteration, !onGroundBefore, "on the ground=" + onGroundBefore + " at " + whereBefore);
            run.check("opens-in-the-air#" + iteration, opened, "open=" + opened + ", active=" + SandboxSession.isActive()
                    + ", failure=" + SandboxSession.lastFailure());
        } else {
            run.check("sandbox-opens#" + iteration, opened, SandboxSession.lastFailure() == null ? "nothing held the game up"
                    : SandboxSession.lastFailure().toString());
        }
        return advance(Part.PREPARING);
    }

    /** The first tick in which the sandbox is in charge: nothing on the screen has changed. */
    /**
     * What the sandbox's server said about chunks while it was in charge. The client has the world's
     * chunks, and they are the real server's: the sandbox's server loads its own copies around its
     * player, and what it says of them is not the world on the screen. Outside the snapshot its world is
     * void, whose light would show every cave and every shade beyond it fully lit.
     */
    private void whatTheSandboxSent(SelfTestRun run) {
        SandboxSession session = SandboxSession.current();
        // Light only spreads as far as fifteen blocks: an update is the sandbox's doing only in a chunk
        // where a block changed, or next to one.
        int allowed = session.changedChunks() == 0 ? 0 : 9 * session.changedChunks();
        run.check("light-only-around-changes" + tag(), session.lightsShown() <= allowed,
                "the sandbox changed " + session.changedChunks() + " chunks and sent " + session.lightsShown()
                        + " light updates, which were shown to the client");
        run.check("no-chunks-from-the-sandbox" + tag(), session.chunksFromSandbox() == 0,
                "the sandbox's server sent " + session.chunksFromSandbox() + " whole chunks while it was in charge");
    }

    private void tookOver(Minecraft mc, SelfTestRun run) {
        SandboxSession session = SandboxSession.current();
        if (crowdIteration()) {
            swellingAtTakeOver = howFarTheCreeperHasSwollen(theCreeperOnTheScreen(mc));
        }
        ClientPacketListener sandboxListener = session.sandboxListener();
        run.check("same-world" + tag(), mc.level == realLevel, "level=" + mc.level + ", real=" + realLevel);
        run.check("same-player" + tag(), mc.player == realPlayer, "player=" + mc.player + ", real=" + realPlayer);
        run.check("same-game-mode-object" + tag(), mc.gameMode == realMode, "game mode object=" + mc.gameMode + ", real=" + realMode);
        run.check("same-connection" + tag(), mc.getConnection() == realListener, "connection=" + mc.getConnection() + ", real=" + realListener);
        run.check("no-local-server" + tag(), mc.getSingleplayerServer() == null, "singleplayerServer=" + mc.getSingleplayerServer());
        run.check("no-screen" + tag(), mc.screen == null, "screen=" + mc.screen);
        run.check("same-camera" + tag(), mc.getCameraEntity() == realPlayer, "camera=" + mc.getCameraEntity());
        run.check("sandbox-listener-bound-to-the-world" + tag(), sandboxListener != null && sandboxListener != realListener
                && ((ClientPacketListenerAccessor) sandboxListener).oleland$level() == realLevel, "listener=" + sandboxListener + ", its level="
                + (sandboxListener == null ? null : ((ClientPacketListenerAccessor) sandboxListener).oleland$level()));
        run.check("creative-mode" + tag(), mc.gameMode.getPlayerMode() == GameType.CREATIVE, "game mode=" + mc.gameMode.getPlayerMode());
        run.check("real-connection-kept" + tag(), realListener.getConnection().isConnected(), "connection=" + realListener.getConnection());
        // From the second iteration on a sandbox was made ready before the key: the player is taken
        // into it at the end of the tick of the key, and it is in charge a tick or two later. In the
        // first there was none, and one was made from the key on.
        long afterKey = session.inChargeAfterMillis();
        run.check("made-ready-first" + tag(), session.wasReady() == pressedWithOneReady, "the sandbox was made ready before the key="
                + session.wasReady() + ", the key was pressed with one made ready=" + pressedWithOneReady + "; it was in charge "
                + afterKey + " ms after the key");
        // Starting a server is done in the background: on the client's thread it held a frame back each time a
        // sandbox was prepared, 8 to 19 ms (runs 267 and 272), and most of all when the next one was prepared
        // while one was in charge.
        long onTheClient = session.tookTheServerNanos() / 1_000_000L;
        run.check("server-started-apart" + tag(), onTheClient <= SERVER_STARTED_APART_MILLIS, "the client's thread was busy " + onTheClient
                + " ms with the server of the sandbox being started and taken; at most " + SERVER_STARTED_APART_MILLIS + " ms");
        if (pressedWithOneReady) {
            run.check("in-charge-at-once" + tag(), afterKey <= AT_ONCE_MILLIS, "the sandbox was in charge " + afterKey
                    + " ms after the key, " + partTicks + " ticks after the end of the one in which it was pressed; at most "
                    + AT_ONCE_MILLIS + " ms");
            if (lastLeftNanos != 0) {
                // Made ready while the last one was still in use, and not only once it was left: a player
                // who leaves and comes straight back is not to wait for it.
                long madeReady = session.madeReadyNanos();
                boolean before = madeReady != 0 && madeReady < lastLeftNanos;
                // With the default one-server-at-a-time rule the next sandbox's server is rightly
                // started only once the last one has ended; its world data is still prepared ahead
                // and it is ready within the usual second.
                long afterLeaving = madeReady == 0 ? Long.MAX_VALUE : (madeReady - lastLeftNanos) / 1_000_000L;
                boolean oneAtATime = SandboxSession.oneServerAtATime();
                boolean allowedAfterLeaving = oneAtATime && madeReady != 0 && afterLeaving <= 3_000L;
                run.check("made-ready-before-leaving" + tag(), before || allowedAfterLeaving,
                        "the sandbox was made ready " + (madeReady == 0 ? "never"
                                : Math.abs(madeReady - lastLeftNanos) / 1_000_000L + " ms " + (before ? "before" : "after")
                                + " leaving the last one was asked for")
                                + (oneAtATime ? " (one server at a time is in force: the next server waits for the last one to end)" : ""));
            }
        } else if (quickAgain) {
            // Asked for while this very sandbox was still being made ready, see QUICK. It is the one in
            // charge, and no other server was started beside it; what it took is the rest of its making ready.
            run.check("took-the-one-being-made" + tag(), session == beingMade, "the sandbox in charge is the one that was being made"
                    + " ready=" + (session == beingMade));
            run.check("in-charge-after-the-wait" + tag(), afterKey <= WAIT_FOR_READY_MILLIS, "the sandbox was in charge " + afterKey
                    + " ms after the key, pressed while it was being made ready, its server " + (beingMadeHadServer ? "started" : "not started yet")
                    + "; at most " + WAIT_FOR_READY_MILLIS + " ms");
        }
        run.check("nothing-kept-back" + tag(), !session.isHolding(), "what the client sends is "
                + (session.isHolding() ? "still kept back" + " from both servers" : "going to the sandbox"));

        SandboxSession.Stance body = session.body();
        boolean moving = iteration == JUMP_ITERATION && !quickAgain;
        // In the air the jump or fall goes on between the last tick and this one; the screen is not
        // snapped back. A grounded body is to stay exactly where it stood.
        double moveLimit = moving ? 1.0 : STILL_TOLERANCE;
        boolean stayed = body != null && mc.player.position().distanceToSqr(lastPos) < moveLimit
                && mc.player.getYRot() == lastYaw && mc.player.getXRot() == lastPitch;
        run.check("player-stays" + tag(), stayed, "the player stood at " + lastPos + " at the end of the last tick; now " + mc.player.position()
                + ", looking " + mc.player.getYRot() + "° / " + mc.player.getXRot() + "°; the body was left " + body);
        bodyPos = body == null ? Vec3.ZERO : new Vec3(body.x(), body.y(), body.z());
        run.check("look-unchanged" + tag(), realPlayer.getYRot() == lookYaw && realPlayer.getXRot() == lookPitch,
                "was looking " + lookYaw + "° / " + lookPitch + "°, is " + realPlayer.getYRot() + "° / " + realPlayer.getXRot() + "°");
        // The sandbox's server tells the client what its player carries, as it does any player who logs in.
        // Its player was started with what the client's carried, so that is nothing new.
        run.check("inventory-kept" + tag(), sameInventory(realPlayer, inventoryBefore)
                && realPlayer.getInventory().getSelectedSlot() == selectedBefore,
                "the first slot held " + (inventoryBefore.isEmpty() ? "?" : inventoryBefore.get(0)) + " before and holds "
                        + realPlayer.getInventory().getItem(0) + "; the selected slot was " + selectedBefore + " and is "
                        + realPlayer.getInventory().getSelectedSlot());
        run.check("health-and-experience-kept" + tag(), realPlayer.getHealth() == healthBefore && realPlayer.experienceLevel == experienceBefore,
                "health " + realPlayer.getHealth() + " (before " + healthBefore + "), experience level " + realPlayer.experienceLevel + " (before "
                        + experienceBefore + ")");
        server = session.server();
        serverDirectory = server.directory();
        playersPosition = new ServerReading<>();
        playersPosition.ask(server, () -> thePlayersPosition(server));
        reachInCharge = new ServerReading<>();
        reachInCharge.ask(server, () -> theServersReach(server));
        settledAtOnce = new ServerReading<>();
        settledAtOnce.ask(server, () -> SandboxSession.isSettled(server));
        settledChecked = false;
        farState = new ServerReading<>();
        farChecked = false;
        opChecked = false;
        stanceAnswered = false;
        reachAnswered = false;

        // What is on the screen: the same sections, drawn from the same meshes.
        Set<Long> now = drawnSections(mc);
        Set<Long> gone = new TreeSet<>(drawnBefore);
        gone.removeAll(now);
        Set<Long> added = new TreeSet<>(now);
        added.removeAll(drawnBefore);
        run.check("sections-on-screen-unchanged" + tag(), gone.isEmpty() && added.isEmpty(), drawnBefore.size() + " sections were on the screen"
                + " when the key was pressed; " + now.size() + " are now; no longer: " + sections(gone) + "; new: " + sections(added));
        run.check("meshes-kept" + tag(), redrawnSince(meshesBefore, mc) <= fewRedrawn(), "of " + meshesBefore.size() + " sections drawn before, "
                + redrawnSince(meshesBefore, mc) + " are drawn from another mesh now: " + redrawnWhich(meshesBefore, mc));
        run.check("view-complete" + tag(), mc.levelRenderer.getVisibleSections().isEmpty() || mc.levelRenderer.getSectionRenderDispatcher().getCompileQueueSize() == 0,
                "left to compile=" + mc.levelRenderer.getSectionRenderDispatcher().getCompileQueueSize());
        run.check("title-unchanged" + tag(), title.equals(((MinecraftAccessor) mc).oleland$title()), "the window said \"" + title + "\", it says \""
                + ((MinecraftAccessor) mc).oleland$title() + "\"");

        // The sandbox's server does not set the time, see sandbox-time-dropped: the clock goes on as the
        // client's own, a tick a tick. The real server does set it, to its own, every TIME_SYNC_TICKS: that
        // goes on as it would without the sandbox, so one of its intervals is allowed. After a sandbox is
        // left, the latest time packet of the real server is handed over as it was, up to 19 ticks old,
        // and the server's next one makes up for it (run 180: 6 in one tick, in the tick of the key).
        long sinceLastTick = mc.level.getDayTime() - lastDayTime;
        run.check("time-does-not-jump" + tag(), Math.abs(sinceLastTick) <= TIME_SYNC_TICKS, "day time was " + lastDayTime + " at the end of the"
                + " last tick and is " + mc.level.getDayTime() + "; the real server may set it by up to " + TIME_SYNC_TICKS + " ticks in either way,"
                + " the game time went from " + lastGameTime + " to " + mc.level.getGameTime());
        // The sandbox's server has the weather of the screen from the moment it takes the player in, and
        // says nothing of its own on the way in: the rain is as it was at the end of the last tick. It goes
        // down while it clears, by a hundredth a tick, and the way in takes a few ticks.
        float rainNow = mc.level.getRainLevel(1.0F);
        run.check("weather-unchanged" + tag(), Math.abs(rainNow - rainBefore) <= RAIN_TOLERANCE && mc.level.isRaining() == rainingBefore,
                "rain level was " + rainBefore + " and " + (rainingBefore ? "raining" : "not raining") + " at the end of the last tick; now "
                + rainNow + " and " + (mc.level.isRaining() ? "raining" : "not raining"));
        run.check("difficulty-unchanged" + tag(), mc.level.getDifficulty() == difficultyAtKey, "the difficulty was " + difficultyAtKey
                + " when the key was pressed and is " + mc.level.getDifficulty());

        // The registries are the real server's: the sandbox's world did not write its own tags into them.
        run.check("tags-kept" + tag(), BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE) == tagBefore, "the tag "
                + BlockTags.MINEABLE_WITH_PICKAXE + " is " + System.identityHashCode(BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE))
                + " now and was " + System.identityHashCode(tagBefore));
        // Every tag of them is as the server said it, and those the server has not got are still not there,
        // although the sandbox's world was read against its own: see ServerWithoutTags.
        ServerWithoutTags.stillLacking(run, "tags-stay-apart" + tag());
        ServerWithoutTags.hasWhatTheVanillaWorldNeeds(server, run, "sandbox-has-what-vanilla-needs" + tag());
        run.check("registries-kept" + tag(), mc.level.dimensionType() == dimensionTypeBefore && mc.level.registryAccess() == registriesBefore,
                "the dimension type is the same=" + (mc.level.dimensionType() == dimensionTypeBefore) + ", the registries are the same="
                        + (mc.level.registryAccess() == registriesBefore));
        int chatNow = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages().size();
        run.check("chat-kept" + tag(), chatNow == chatBefore, "the chat held " + chatBefore + " messages before and holds " + chatNow);
        tookOverDayTime = mc.level.getDayTime();
        tookOverGameTime = mc.level.getGameTime();
        screenAtTakeOver = WorldOnScreen.of(mc.level);
        ticksAtTakeOver = ticks;
        worldOnServer = new ServerReading<>();
        worldAnswered = false;
        timeShown = weatherShown = peaceShown = false;
        pauseAtStay = 0L;
        standMoved = false;
        frameChanged = false;
        killAsked = false;
        cowGone = false;
        wheatTaken = false;
        cowCame = false;
        entitiesAnswered = false;
        enchantmentAnswered = false;
        enchantmentOnServer = new ServerReading<>();
        customEnchantmentAnswered = false;
        customEnchantmentOnServer = new ServerReading<>();
        if (mobIteration()) {
            // The entities of the real world are the same objects still: nothing of them was swapped as the sandbox took over.
            run.check("entities-kept#" + iteration, mc.level.getEntity(cow.getId()) == cow && mc.level.getEntity(stand.getId()) == stand
                    && mc.level.getEntity(frame.getId()) == frame && mc.level.getEntity(awake.getId()) == awake,
                    "the cow is the same object=" + (mc.level.getEntity(cow.getId()) == cow) + ", the armour stand=" + (mc.level.getEntity(stand.getId()) == stand)
                            + ", the item frame=" + (mc.level.getEntity(frame.getId()) == frame) + ", the second cow=" + (mc.level.getEntity(awake.getId()) == awake));
            entitiesOnServer = new ServerReading<>();
            // Whether the real server's word about the stick came by now.
            doomedGoneAtTakeOver = doomed.isRemoved();
        }
        commandsSent = false;
        entitiesLastAnswer = null;
        rideAnswered = false;
        letOffAsked = false;
        letOff = false;
        if (crowdIteration()) {
            // Every one of them the same object still, where it stood: the crowd is not what the taking over shows.
            List<Entity> wrong = crowdNotAsTheyWere(mc, crowd, crowdWhere, CROWD_TOLERANCE, false);
            run.check("crowd-kept#" + iteration, wrong.isEmpty(), wrong.size() + " of " + crowd.size() + " are not the same objects where they stood: " + wrong);
            crowdOnServer = new ServerReading<>();
            crowdAnswered = false;
            crowdMovedAsked = false;
            crowdMoved = false;
            crowdChangedAsked = false;
            crowdChanged = false;
            petsOwnerOnServer = new ServerReading<>();
            petAnswered = false;
            villagerOnServer = new ServerReading<>();
            villagerAnswered = false;
            untoldOnServer = new ServerReading<>();
            untoldAnswered = false;
            petBrought = false;
            petUsed = false;
            petObeyed = false;
            wolfOnServer = new ServerReading<>();
        }
        SandboxSession.InFull inFull = session.inFull();
        if (!toldIteration()) {
            var inputs = session.kernelStatus().inputs();
            run.check("no-servux-evidence" + tag(), inputs != null && inputs.blocks().accepted() == 0
                            && inputs.entities().accepted() == 0 && inputs.blocks().unresolved() == 0
                            && inputs.entities().unresolved() == 0, "capture without Servux " + inputs);
        }
        // Of a server that does not tell: nothing was asked of it, and it was asked whether it tells at all. From the second iteration
        // on it has been asked twice over: once, and once more a second later. The first may come too soon after the join for that.
        boolean askedAright = toldIteration() ? inFull.askedOfEntities() >= 3
                : inFull.askedOfEntities() == 0 && Servux.questions() == questionsAtKey && (iteration < 2 || Servux.registrations() >= 2);
        run.check("asks-only-where-told" + tag(), askedAright, toldIteration() ? "the server says it tells in full; the sandbox has asked of " + inFull.askedOfEntities() + " entities by now"
                : "the server says nothing on Servux's channel; the sandbox has asked of " + inFull.askedOfEntities() + " entities, and the client's connection wrote "
                + (Servux.questions() - questionsAtKey) + " questions since the key, having asked " + Servux.registrations() + " times whether the server tells");
        if (toldIteration()) {
            // The three the same objects still, where they stood: the telling is not what the taking over shows.
            List<Entity> told = List.of(trader, toldCow, hitter);
            List<Entity> wrong = crowdNotAsTheyWere(mc, told, toldWhere, WHERE_TOLERANCE, false);
            run.check("told-ones-kept#" + iteration, wrong.isEmpty(), wrong.size() + " of the three are not the same objects where they stood: " + wrong);
            toldOnServer = new ServerReading<>();
            toldLast = null;
            toldSeen = false;
            keptSeen = false;
            toldAllThereTick = -1;
            toldMissingTick = -1;
            toldAllThereLast = null;
            questionsLookedAt = false;
            theHoldLookedAt = false;
        }
        if (ridingIteration()) {
            // Nothing of the player's being in the minecart changed as the sandbox took over.
            run.check("still-riding#" + iteration, mc.player.getVehicle() == cart && mc.level.getEntity(cart.getId()) == cart, "the player "
                    + (mc.player.getVehicle() == null ? "rides nothing" : "rides " + mc.player.getVehicle()) + " as the sandbox took over; the minecart is "
                    + (mc.level.getEntity(cart.getId()) == cart ? "the same object" : "not on the screen as it was"));
            rideOnServer = new ServerReading<>();
        }
        if (iteration == 1) {
            firstOpenMillis = session.inChargeAfterMillis();
        }
    }

    /** What the player does in the sandbox, as a person would; whether all of it is done and answered. */
    private boolean act(Minecraft mc, SelfTestRun run) {
        BlockPos diamond = markers.get(1).pos();
        BlockPos emerald = markers.get(2).pos();
        BlockPos above = emerald.above();
        LocalPlayer player = mc.player;
        if (actStep == 0) {
            actStep = 1;
            actWaitFrom = partTicks;
            mc.gameMode.startDestroyBlock(diamond, Direction.UP);
            // A stone is taken from the creative inventory into the first slot of the hotbar, the way
            // that screen does it: the slot is set here, and the server is told, which does not echo it.
            ItemStack stone = new ItemStack(Blocks.STONE);
            player.inventoryMenu.getSlot(36).set(stone);
            mc.gameMode.handleCreativeModeItemAdd(stone, 36);
            return false;
        }
        if (actStep == 1) {
            if (!mc.level.getBlockState(diamond).isAir() || !player.getInventory().getItem(0).is(Items.STONE)) {
                return false;
            }
            actStep = 2;
            actWaitFrom = partTicks;
            run.check("break-by-hand" + tag(), true, "the diamond marker was broken by hand in the sandbox");
            run.check("pick-item" + tag(), true, "a stone was taken from the creative inventory into the first slot");
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(above), Direction.UP, emerald, false);
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            return false;
        }
        if (actStep == 2) {
            if (!mc.level.getBlockState(above).is(Blocks.STONE)) {
                return false;
            }
            actStep = 3;
            actWaitFrom = partTicks;
            run.check("place-by-hand" + tag(), true, "a stone was placed on the emerald marker by hand");
            // And then the player walks off and turns, to a place with room for them.
            // Two blocks off from where the key was pressed, and not from wherever the player has got to: the wolf of the crowd has
            // been on its feet since it was used, and shoves the player about meanwhile (run 242: shoved 0.9 blocks off, and two
            // blocks on from there were not two from where the key was pressed). The height is the player's now: at the key they sat
            // in the minecart, 0.4125 above their feet (run 243).
            Vec3 stepTo = JoinWorld.roomToStand(mc, player, new Vec3(pressedAt.x, player.getY(), pressedAt.z));
            this.stepTo = stepTo;
            positionsHad.clear();
            player.setPos(stepTo.x, stepTo.y, stepTo.z);
            player.setYRot(lookYaw + 90.0f);
            player.setXRot(0.0f);
            return false;
        }
        if (partTicks < actWaitFrom + 10) {
            return false;
        }
        SandboxSession session = SandboxSession.current();
        // Where the client has had its player these last ticks. The server's word is of a tick or two ago, and in the crowd the wolf
        // may keep the player on the move the whole time: in run 251 the server had them 0.09 from where they stood as its word came.
        positionsHad.addLast(player.position());
        while (positionsHad.size() > POSITIONS_KEPT) {
            positionsHad.removeFirst();
        }
        // Asked anew every tick until the server has said where it has its player now: where the client has had them lately.
        playersPosition.ask(server, () -> thePlayersPosition(server));
        Vec3 onServer = playersPosition.take();
        if (onServer == null) {
            return false;
        }
        boolean there = positionsHad.stream().anyMatch(had -> had.distanceTo(onServer) < SERVER_TOLERANCE);
        if (!there && partTicks <= actWaitFrom + 10 + SERVER_WAIT_TICKS) {
            return false;
        }
        Vec3 now = player.position();
        run.check("walked-away" + tag(), now.distanceTo(pressedAt) > 1.9, "the player stood at " + pressedAt + ", was put at " + stepTo
                + ", and is at " + now + "; the block at their feet there is " + mc.level.getBlockState(BlockPos.containing(stepTo)));
        run.check("moves-reach-the-sandbox" + tag(), there, "the player is at " + now + " in the sandbox and its server has them at " + onServer
                + ", the client having had them at " + positionsHad + " these last " + positionsHad.size() + " ticks");
        // In the mob iteration the cow is killed in the sandbox: what it drops, and the experience, are the sandbox's.
        run.check("nothing-of-the-real-world-touched" + tag(), session.foreignTouches() == 0 && (mobIteration() || session.addedEntities() == 0),
                session.foreignTouches() + " packets of the sandbox spoke of an entity that was there before it, and it created "
                        + session.addedEntities() + " entities " + session.createdEntities());
        run.check("few-chunks-changed" + tag(), session.changedChunks() <= 3 && session.missingChunks() == 0, session.changedChunks()
                + " chunks changed, " + session.missingChunks() + " of them not loaded");
        if (toldIteration()) {
            SandboxSession.InFull inFull = session.inFull();
            var evidence = session.kernelStatus().inputs();
            run.check("servux-replies-counted-once#" + iteration, evidence != null
                            && evidence.entities().accepted() == 3 && evidence.blocks().accepted() == 1
                            && session.entityEvidence(toldCow.getId()) == InputEvidence.Outcome.APPLIED,
                    "corrected and repeated replies " + evidence);
            run.check("answers-are-the-sandboxs#" + iteration, inFull.toldOfEntities() == 3 && inFull.toldOfBlocks() == 1 && inFull.notRead() == NOT_THE_SANDBOXS
                            && inFull.waiting() == 0,
                    "asked of " + inFull.askedOfEntities() + " entities and " + inFull.askedOfBlocks() + " block entities; the sandbox was given what was said of "
                            + inFull.toldOfEntities() + " and " + inFull.toldOfBlocks() + ", and " + inFull.notRead() + " answers were made nothing of, of "
                            + NOT_THE_SANDBOXS + " that were not the sandbox's; " + inFull.waiting() + " were waiting still for what they were said of");
        }
        return true;
    }

    private String whatIsWrong(Minecraft mc) {
        BlockPos diamond = markers.get(1).pos();
        BlockPos above = markers.get(2).pos().above();
        return "step " + actStep + ": the diamond marker is " + mc.level.getBlockState(diamond) + ", the first slot holds "
                + mc.player.getInventory().getItem(0) + ", above the emerald marker is " + mc.level.getBlockState(above) + "; the sandbox's server is "
                + (server == null ? "gone" : "up with " + server.getPlayerCount() + " player(s)");
    }

    /** The iterations in which the server tells in full through Servux; never the one after the last. */
    private boolean toldIteration() {
        return (iteration == TOLD_ITERATION || iteration == TOLD_FIRST_GENERATION) && !quickAgain;
    }

    /**
     * Whether the three and the chest have come to the client. The three are taken down as they do, each the
     * first of its kind near the player that is alive: those of the iteration before may be on their way out still,
     * done away with once the last sandbox was left, and are gone from the sandbox twenty ticks after the key (run 250).
     */
    private boolean theToldOnesHaveCome(Minecraft mc) {
        if (trader == null || toldCow == null || hitter == null) {
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity.distanceTo(mc.player) > 2 * TOLD_AWAY || !entity.isAlive()) {
                    continue;
                }
                if (entity.getType() == EntityType.VILLAGER && trader == null) {
                    trader = entity;
                }
                if (entity.getType() == EntityType.COW && toldCow == null) {
                    toldCow = entity;
                }
                if (entity.getType() == EntityType.ZOMBIE && hitter == null) {
                    hitter = entity;
                }
            }
        }
        if (chest == null) {
            chest = mc.player.blockPosition().east(CHEST_EAST).south(CHEST_SOUTH);
        }
        return trader != null && toldCow != null && hitter != null && mc.level.getBlockState(chest).is(Blocks.CHEST);
    }

    /**
     * The server says what it is, as one with Servux does when asked: from here the sandbox asks of
     * every entity and block entity as it is entered, and this answers.
     */
    private void theServerTellsInFull(Minecraft mc, SelfTestRun run) {
        int spoken = iteration == TOLD_FIRST_GENERATION ? 1 : 2;
        pretend = new PretendServux(spoken, mc.level.registryAccess(), realListener);
        pretend.of(trader.getId(), traderTold());
        // Of the cow it says first what is true of another kind, which is not the sandbox's to make anything of.
        // A second valid reply for the same key must neither reload the cow nor count twice.
        pretend.of(toldCow.getId(), cowAsAnotherKind(), cowTold(), cowTold());
        pretend.of(hitter.getId(), hitterTold());
        // Of the chest too it says first what is true of another kind of block entity.
        pretend.of(chest, chestAsAnotherKind(), chestTold());
        pretend.saysWhatItIs();
        run.check("server-says-what-it-is#" + iteration, Servux.tells() && Servux.version() == spoken, "asked whether it tells in full, the server answered, and the client has "
                + (Servux.tells() ? "that it tells, in the words of protocol " + Servux.version() : "nothing (" + Servux.telling() + ")"));
    }

    /** What the server says in full of the villager: one trade, an emerald for a diamond, and the experience it has made. */
    private static CompoundTag traderTold() {
        CompoundTag told = new CompoundTag();
        told.putString("id", "minecraft:villager");
        MerchantOffers offers = new MerchantOffers();
        offers.add(new MerchantOffer(new ItemCost(Items.EMERALD), new ItemStack(Items.DIAMOND), 3, TRADES_XP, 0.0F));
        told.put("Offers", MerchantOffers.CODEC.encodeStart(NbtOps.INSTANCE, offers).getOrThrow());
        told.putInt("Xp", TRADES_XP);
        return told;
    }

    /** Of the cow, but as a pig: an answer the sandbox is to make nothing of. */
    private static CompoundTag cowAsAnotherKind() {
        CompoundTag told = new CompoundTag();
        told.putString("id", "minecraft:pig");
        told.putFloat("Health", 1.0F);
        return told;
    }

    /**
     * What the server says in full of the cow: quick, to stay though far away, with some taken in over
     * its health; and, of what the sandbox knows better, other than it is: elsewhere, on its way, and
     * nearly done for.
     */
    private static CompoundTag cowTold() {
        CompoundTag told = new CompoundTag();
        told.putString("id", "minecraft:cow");
        ListTag effects = new ListTag();
        effects.add(MobEffectInstance.CODEC.encodeStart(NbtOps.INSTANCE, new MobEffectInstance(MobEffects.SPEED, QUICK_FOR, 1)).getOrThrow());
        told.put("active_effects", effects);
        told.putBoolean("PersistenceRequired", true);
        told.putFloat("AbsorptionAmount", ABSORPTION_TOLD);
        told.put("Pos", listOf(100.0));
        told.put("Motion", listOf(5.0));
        told.putFloat("Health", 1.0F);
        return told;
    }

    private static ListTag listOf(double number) {
        ListTag list = new ListTag();
        for (int i = 0; i < 3; i++) {
            list.add(DoubleTag.valueOf(number));
        }
        return list;
    }

    /** What the server says in full of the zombie: how hard it hits. */
    private static CompoundTag hitterTold() {
        CompoundTag told = new CompoundTag();
        told.putString("id", "minecraft:zombie");
        CompoundTag damage = new CompoundTag();
        damage.putString("id", "minecraft:attack_damage");
        damage.putDouble("base", DAMAGE_TOLD);
        ListTag attributes = new ListTag();
        attributes.add(damage);
        told.put("attributes", attributes);
        return told;
    }

    /** Of the chest, but as a barrel, with something in it: an answer the sandbox is to make nothing of. */
    private static CompoundTag chestAsAnotherKind() {
        CompoundTag told = new CompoundTag();
        told.putString("id", "minecraft:barrel");
        ListTag items = new ListTag();
        items.add(inSlot(5, "minecraft:gold_ingot", 7));
        told.put("Items", items);
        return told;
    }

    /** What the server says in full of the chest: what it holds; and, of where it is, other than it is. */
    private static CompoundTag chestTold() {
        CompoundTag told = new CompoundTag();
        told.putString("id", "minecraft:chest");
        ListTag items = new ListTag();
        items.add(inSlot(0, "minecraft:diamond", 3));
        items.add(inSlot(1, "minecraft:emerald", 2));
        told.put("Items", items);
        told.putInt("x", 100000);
        told.putInt("y", 100000);
        told.putInt("z", 100000);
        return told;
    }

    private static CompoundTag inSlot(int slot, String of, int count) {
        CompoundTag in = new CompoundTag();
        in.putByte("Slot", (byte) slot);
        in.putString("id", of);
        in.putInt("count", count);
        return in;
    }

    /** On the sandbox server's thread: what it has of what it was told in full of the four, and whether what it knew better is as it was. */
    private ToldOnServer whatWasToldOnTheServer(SandboxServer server) {
        ServerLevel level = server.sandboxLevel();
        Entity ofTheTrader = trader == null ? null : level.getEntity(trader.getId());
        Entity ofTheCow = toldCow == null ? null : level.getEntity(toldCow.getId());
        Entity ofTheHitter = hitter == null ? null : level.getEntity(hitter.getId());
        BlockEntity ofTheChest = chest == null ? null : level.getBlockEntity(chest);
        String notYet = "not all of the four are the sandbox's yet: " + howItIs("the villager", level, trader) + "; " + howItIs("the cow", level, toldCow)
                + "; " + howItIs("the zombie", level, hitter) + "; the chest's block entity "
                + (ofTheChest == null ? "none, the block there being " + level.getBlockState(chest) : BlockEntityType.getKey(ofTheChest.getType()))
                + "; the player at " + level.players().getFirst().position();
        if (!(ofTheTrader instanceof Villager trades) || !(ofTheCow instanceof Mob cow) || !(ofTheHitter instanceof LivingEntity brute) || ofTheChest == null) {
            return new ToldOnServer(false, notYet, false, notYet, false);
        }
        MerchantOffers offers = trades.getOffers();
        ItemStack sells = offers.size() == 1 ? offers.get(0).getResult() : ItemStack.EMPTY;
        MobEffectInstance quick = cow.getEffect(MobEffects.SPEED);
        Container container = ofTheChest instanceof Container holds ? holds : null;
        ItemStack first = container != null && container.getContainerSize() == 27 ? container.getItem(0) : ItemStack.EMPTY;
        ItemStack second = container != null && container.getContainerSize() == 27 ? container.getItem(1) : ItemStack.EMPTY;
        double damage = brute.getAttributeValue(Attributes.ATTACK_DAMAGE);
        boolean told = offers.size() == 1 && sells.is(Items.DIAMOND) && trades.getVillagerXp() == TRADES_XP
                && quick != null && quick.getAmplifier() == 1 && quick.getDuration() <= QUICK_FOR && quick.getDuration() >= QUICK_FOR / 2
                && cow.isPersistenceRequired() && cow.getAbsorptionAmount() == ABSORPTION_TOLD && damage == DAMAGE_TOLD
                && container != null && first.is(Items.DIAMOND) && first.getCount() == 3 && second.is(Items.EMERALD) && second.getCount() == 2;
        String how = "the villager has " + offers.size() + " offer(s)" + (sells.isEmpty() ? "" : ", the first selling " + sells) + ", and "
                + trades.getVillagerXp() + " experience; the cow is " + (quick == null ? "under no effect" : "quick " + (quick.getAmplifier() + 1) + " for "
                + quick.getDuration() + " more ticks") + ", " + (cow.isPersistenceRequired() ? "stays" : "does not stay") + " though far away, and has "
                + cow.getAbsorptionAmount() + " taken in over its health; the zombie hits for " + damage + ", has " + brute.getHealth() + " of "
                + brute.getMaxHealth() + ", is " + (brute.isOnFire() ? "on fire, with " + brute.getRemainingFireTicks() + " ticks of it left" : "not on fire")
                + ", wears " + brute.getItemBySlot(EquipmentSlot.HEAD) + " on its head and stands at " + brute.position() + "; the chest is "
                + (container == null ? "no container" : "a container of " + container.getContainerSize() + " places") + " holding " + first + " and " + second
                + " in its first two";
        Vec3 stood = toldWhere.size() == 3 ? toldWhere.get(1) : Vec3.ZERO;
        boolean keptApart = ofTheCow.position().distanceToSqr(stood) <= WHERE_TOLERANCE * WHERE_TOLERANCE && cow.getHealth() == cow.getMaxHealth()
                && ofTheChest.getBlockPos().equals(chest);
        String howKept = "the cow is at " + ofTheCow.position() + " on the sandbox's server, and stood at " + stood + " as the key was pressed; its health is "
                + cow.getHealth() + " of " + cow.getMaxHealth() + "; the chest's block entity is at " + ofTheChest.getBlockPos() + ", the chest being at " + chest;
        return new ToldOnServer(told, how, keptApart, howKept, true);
    }

    /** For a message: what the sandbox's server has of an entity as the screen has it, or that it has nothing. */
    private static String howItIs(String saidOf, ServerLevel level, Entity onScreen) {
        if (onScreen == null) {
            return saidOf + " is not on the screen";
        }
        Entity there = level.getEntity(onScreen.getId());
        return saidOf + " with id " + onScreen.getId() + " is " + (there == null ? "not found by the level" : "found as " + there.getType()
                + (there.isRemoved() ? ", removed" : "") + ", " + (there.isAlive() ? "alive with " + ((LivingEntity) there).getHealth() + " of "
                + ((LivingEntity) there).getMaxHealth() : "not alive"));
    }

    /** For a message: the blocks under an entity, where it stands, at its head, and on either side of it. */
    private static List<String> roundAbout(Minecraft mc, BlockPos at) {
        List<String> blocks = new ArrayList<>();
        blocks.add("below " + mc.level.getBlockState(at.below()));
        blocks.add("feet " + mc.level.getBlockState(at));
        blocks.add("head " + mc.level.getBlockState(at.above()));
        for (Direction side : Direction.Plane.HORIZONTAL) {
            blocks.add(side + " " + mc.level.getBlockState(at.relative(side)));
        }
        return blocks;
    }

    /** For a message: how whole a living one is, and whether it is on fire. */
    private static String whole(Entity entity) {
        if (!(entity instanceof LivingEntity living)) {
            return String.valueOf(entity.isAlive());
        }
        return "at " + living.getHealth() + " of " + living.getMaxHealth() + (entity.isOnFire() ? ", on fire" : "");
    }

    /** Whether a living one has all the health it can have. */
    private static boolean atFullHealth(Entity entity) {
        return entity instanceof LivingEntity living && living.getHealth() == living.getMaxHealth();
    }

    /** The chest does not stay in the test world, and the server is asked anew whether it tells: the next iteration is to find one that says nothing. */
    private void doneWithTheToldOnes(Minecraft mc) {
        mc.player.connection.sendCommand("setblock " + chest.getX() + " " + chest.getY() + " " + chest.getZ() + " minecraft:air");
        Servux.askAgain();
        pretend = null;
    }

    /** The iteration in which the real world has entities near the player and the sandbox acts on them; never the one after the last. */
    private boolean mobIteration() {
        return iteration == MOB_ITERATION && !quickAgain;
    }

    /**
     * Whether the three entities summoned for the mob iteration have arrived at the client and stand still:
     * where they are is taken down when the key is pressed. Standing still is that they are where they were
     * the tick before, and not the client's word of whether they are on the ground: of a remote entity that
     * is only what a packet last said, and an entity that never moved has said nothing (run 200). Takes
     * them down as they arrive.
     */
    private boolean summonsAreSettled(Minecraft mc) {
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity.getType() == EntityType.COW && cow != null && entity != cow) {
                // The cow with a mind of its own is whichever cow is not the other one, wherever it has strolled to by now
                // (run 231: sought within eight blocks and south of the player, it was nowhere to be found). It is put back
                // where it was asked for before the key when that is not a good way off.
                awake = entity;
                continue;
            }
            if (entity.distanceToSqr(mc.player) > 64.0) {
                continue;
            }
            if (entity.getType() == EntityType.COW) {
                // The one north of the player has no mind of its own, and stays where it was asked for.
                if (cow == null && entity.getZ() > mc.player.getZ()) {
                    cow = entity;
                }
            } else if (stand == null && entity.getType() == EntityType.ARMOR_STAND) {
                stand = entity;
            } else if (frame == null && entity.getType() == EntityType.ITEM_FRAME) {
                frame = entity;
            } else if (chicken == null && entity.getType() == EntityType.CHICKEN) {
                chicken = entity;
            } else if (doomed == null && entity.getType() == EntityType.ITEM) {
                doomed = entity;
            }
        }
        if (cow == null || stand == null || frame == null || chicken == null || doomed == null || awake == null) {
            seenSpots = null;
            return false;
        }
        Vec3[] now = new Vec3[]{cow.position(), stand.position(), frame.position(), chicken.position(), doomed.position(), awake.position()};
        boolean still = seenSpots != null;
        for (int i = 0; i < now.length && still; i++) {
            still = seenSpots[i].distanceToSqr(now[i]) < 1.0e-8;
        }
        seenSpots = now;
        return still;
    }

    /** The inventory slot holding a diamond sword with the enchantment, or -1. */
    private static int whereTheSwordIs(Minecraft mc) {
        Holder<Enchantment> sharpness = sharpnessOf(mc.level.registryAccess());
        for (int i = 0; i < SLOTS_CARRIED; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(Items.DIAMOND_SWORD) && EnchantmentHelper.getItemEnchantmentLevel(sharpness, stack) == ENCHANTED_LEVEL) {
                return i;
            }
        }
        return -1;
    }

    private static Holder<Enchantment> sharpnessOf(HolderLookup.Provider registries) {
        return registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS);
    }

    /** The sandbox's one player; it has none, or more than one, when this throws. */
    private static ServerPlayer theSandboxPlayer(SandboxServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.size() != 1) {
            throw new IllegalStateException("the sandbox's server has " + players.size() + " player(s)");
        }
        return players.get(0);
    }

    /** What a permission set is called in the log, for a check that failed. */
    private static String permissionName(PermissionSet permissions) {
        return permissions instanceof LevelBasedPermissionSet level ? level.level().getSerializedName() : String.valueOf(permissions);
    }

    /** The sharpness on a diamond sword the sandbox's player carries, at its most; 0 when there is no such sword. Read on its own thread. */
    private static int theEnchantmentOnTheServer(SandboxServer server) {
        ServerPlayer player = theSandboxPlayer(server);
        Holder<Enchantment> sharpness = sharpnessOf(player.level().registryAccess());
        int level = 0;
        for (int i = 0; i < SLOTS_CARRIED; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(Items.DIAMOND_SWORD)) {
                level = Math.max(level, EnchantmentHelper.getItemEnchantmentLevel(sharpness, stack));
            }
        }
        return level;
    }

    /** The server-only enchantment on a diamond sword the sandbox's player carries. Read on the server's thread. */
    private static int theCustomEnchantmentOnTheServer(SandboxServer server) {
        ServerPlayer player = theSandboxPlayer(server);
        Holder<Enchantment> custom = player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, CUSTOM_ENCHANTMENT));
        int level = 0;
        for (int i = 0; i < SLOTS_CARRIED; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(Items.DIAMOND_SWORD)) {
                level = Math.max(level, EnchantmentHelper.getItemEnchantmentLevel(custom, stack));
            }
        }
        return level;
    }

    /**
     * What the sandbox's server has of the mob iteration's entities: whether each is there, of its kind, where the screen had
     * it; and whether the two cows are without a mind of its own, and with one, as the screen had them at the key. Read on its own thread.
     */
    private boolean[] theEntitiesOnTheServer(SandboxServer server) {
        ServerLevel level = theSandboxPlayer(server).level();
        boolean[] has = new boolean[]{isWhereTheServerHas(level, cow, cowWhere), isWhereTheServerHas(level, stand, standWhere),
                isWhereTheServerHas(level, frame, frameWhere), isWhereTheServerHas(level, doomed, doomedWhere) == !doomedGoneAtTakeOver,
                isWhereTheServerHas(level, awake, awakeWhere), hasItsMindAsTheScreenHas(level, cow, cowMindless),
                hasItsMindAsTheScreenHas(level, awake, awakeMindless)};
        entitiesLastAnswer = has;
        return has;
    }

    /** Whether what the sandbox's server has of a mob is without a mind of its own, or with one, as the screen had it at the key. Read on the server's thread. */
    private static boolean hasItsMindAsTheScreenHas(ServerLevel level, Entity onScreen, boolean mindless) {
        Entity onServer = level.getEntity(onScreen.getId());
        return onServer instanceof Mob mob && mob.isNoAi() == mindless;
    }

    /** The hotbar slot with the wheat in it; the first, if it is nowhere. */
    private static int theSlotWithWheat(Minecraft mc) {
        for (int slot = 0; slot < 9; slot++) {
            if (mc.player.getInventory().getItem(slot).is(Items.WHEAT)) {
                return slot;
            }
        }
        return 0;
    }

    /**
     * Whether the cow with a mind of its own has come to the wheat in the player's hand, and the one without has stayed where
     * it stood. Says so when it has, and once when it has not in {@link #COME_WAIT_TICKS} ticks.
     */
    private boolean cowHasCome(Minecraft mc, SelfTestRun run) {
        if (cowCame) {
            return true;
        }
        boolean come = awake.position().distanceTo(mc.player.position()) < COME_NEAR;
        boolean stayed = cow.position().distanceToSqr(cowWhere) < WHERE_TOLERANCE * WHERE_TOLERANCE;
        if (come && stayed) {
            // And the hand back to the slot it had at the key: what is done by hand later in the sandbox is done with a stone in it (run 226).
            mc.player.getInventory().setSelectedSlot(selectedBefore);
            run.check("cow-comes-in-sandbox#" + iteration, true, "the cow with a mind of its own came from " + awakeWhere + " to " + awake.position() + ", "
                    + partTicks + " ticks into the sandbox, to the wheat in the player's hand; the one without stayed at " + cow.position());
        } else if (partTicks > COME_WAIT_TICKS) {
            mc.player.getInventory().setSelectedSlot(selectedBefore);
            run.check("cow-comes-in-sandbox#" + iteration, false, "the cow with a mind of its own is at " + awake.position() + ", was at " + awakeWhere
                    + ", and the player holds " + mc.player.getMainHandItem() + ", " + partTicks + " ticks into the sandbox; the one without a mind is at "
                    + cow.position() + ", was at " + cowWhere);
        } else {
            return false;
        }
        cowCame = true;
        return true;
    }

    private static String word(boolean[] answer, int i) {
        return answer == null ? "?" : String.valueOf(answer[i]);
    }

    /** The iteration in which the real world has a crowd round the player at the key; never the one after the last. */
    private boolean crowdIteration() {
        return iteration == CROWD_ITERATION && !quickAgain;
    }

    /** What the sandbox's server has of the crowd, read on its own thread. */
    private record CrowdOnServer(int there, int of, List<Entity> missing, boolean steed, boolean armed, boolean tied, String said) {
        boolean isAllThere() {
            return of > 0 && there == of && steed && armed && tied;
        }

        @Override
        public String toString() {
            return "the sandbox's server has " + there + " of " + of + ", not there: " + missing + "; the steed is quick and jumps high=" + steed
                    + ", the armour stand is armed=" + armed + ", what is on a leash is tied=" + tied + (said.isEmpty() ? "" : "; " + said);
        }
    }

    /**
     * Whom the sandbox's wolf of the crowd has for its owner, read on the server's thread: an empty string when it is the
     * sandbox's own player, and what else it is when not.
     */
    private String thePetsOwnerOnTheServer(SandboxServer server) {
        ServerPlayer player = theSandboxPlayer(server);
        if (!(player.level().getEntity(pet.getId()) instanceof TamableAnimal wolf)) {
            return "no wolf there";
        }
        return howTheOwnerIs(wolf, player);
    }

    /** What is said of a villager: its kind, its trade and its level, the entries by name. */
    private static String saidOf(VillagerData data) {
        return named(data.type()) + " " + named(data.profession()) + " " + data.level();
    }

    private static String named(Holder<?> entry) {
        return entry.unwrapKey().map(key -> key.identifier().toString()).orElse("?");
    }

    /**
     * What the sandbox's server has of the villager, read on the server's thread: as what is said of it on the screen when it is
     * as the screen had it, and whether its kind and trade are the entries the sandbox's own registries have by those names.
     * Those are the game's built-in registries, which the screen reads the villager by as well.
     */
    private String theVillagerOnTheServer(SandboxServer server) {
        ServerPlayer player = theSandboxPlayer(server);
        if (!(player.level().getEntity(villager.getId()) instanceof Villager trades)) {
            return "no villager";
        }
        VillagerData data = trades.getVillagerData();
        HolderLookup.Provider registries = player.level().registryAccess();
        boolean itsKind = data.type().unwrapKey().flatMap(key -> registries.lookupOrThrow(Registries.VILLAGER_TYPE).get(key)).map(kind -> kind == data.type()).orElse(false);
        boolean itsTrade = data.profession().unwrapKey().flatMap(key -> registries.lookupOrThrow(Registries.VILLAGER_PROFESSION).get(key)).map(trade -> trade == data.profession()).orElse(false);
        return saidOf(data) + (itsKind && itsTrade ? ", said in the sandbox's own registries" : ", the screen's own entries");
    }

    /** How the wolf is on the sandbox's server: tamed, owned by the sandbox's player, sitting, and what the player holds there. Read on the server's thread. */
    private String howTheWolfIsOnTheServer(SandboxServer server) {
        ServerPlayer player = theSandboxPlayer(server);
        if (!(player.level().getEntity(pet.getId()) instanceof TamableAnimal wolf)) {
            return "there is no wolf";
        }
        return "the wolf is tamed=" + wolf.isTame() + ", owned by the sandbox's player=" + wolf.isOwnedBy(player) + ", sitting=" + wolf.isInSittingPose()
                + ", and the player holds " + player.getMainHandItem();
    }

    /** How the wolf is on the screen: tamed, owned by the player, sitting. */
    private static String howTheWolfIsOnTheScreen(Entity animal, Minecraft mc) {
        if (!(animal instanceof TamableAnimal wolf)) {
            return "not there as a tamed animal";
        }
        return "the wolf is tamed=" + wolf.isTame() + ", owned by the player=" + wolf.isOwnedBy(mc.player) + ", sitting=" + wolf.isInSittingPose();
    }

    /** The creeper near the player on the screen, or {@code null}. */
    private static Creeper theCreeperOnTheScreen(Minecraft mc) {
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof Creeper lit && entity.distanceToSqr(mc.player) <= CROWD_REACH * CROWD_REACH) {
                return lit;
            }
        }
        return null;
    }

    /**
     * How far the creeper's swelling has gone on the screen, in ticks: the screen counts it along with the server, and shows the
     * part of thirty less two that it has got to. {@code -1} when there is no creeper.
     */
    private static int howFarTheCreeperHasSwollen(Creeper lit) {
        return lit == null ? -1 : Math.round(lit.getSwelling(1.0F) * (30 - 2));
    }

    /**
     * What the sandbox's server has of what is not told of the two, read on the server's thread: the ticks of fire the golem has
     * left, and how far the creeper's swelling has gone. {@code null} until both are there: their chunks are still being made.
     */
    private int[] whatIsNotToldOnTheServer(SandboxServer server) {
        ServerLevel level = theSandboxPlayer(server).level();
        Entity golem = level.getEntity(burning.getId());
        Entity lit = level.getEntity(creeper.getId());
        if (golem == null || lit == null) {
            return null;
        }
        return new int[]{golem.getRemainingFireTicks(), lit instanceof Creeper one ? ((CreeperAccessor) one).oleland$swell() : -1};
    }

    /** Whether the tamed animal on the screen is sitting, as its synced data says. */
    private static boolean sits(Entity animal) {
        return animal instanceof TamableAnimal tamed && tamed.isInSittingPose();
    }

    /** Whether the tamed animal on the screen is tamed and has the player for its owner, looked up as the game does when the player uses it. */
    private static boolean isTamedByThePlayer(Entity animal, Minecraft mc) {
        return animal instanceof TamableAnimal tamed && tamed.isTame() && tamed.getOwner() == mc.player;
    }

    /** Whom a tamed animal has for its owner, for a message: the one given, nobody, or another object, and whether that is in a level of the client's. */
    private static String howTheOwnerIs(TamableAnimal animal, Entity theOne) {
        LivingEntity owner = animal.getOwner();
        return owner == null ? "nobody" : owner == theOne ? "" : "another object (" + owner.getClass().getSimpleName() + " " + owner.getName().getString()
                + ") in a level that is on the client side=" + owner.level().isClientSide();
    }

    /** The one of the crowd of that kind, or {@code null}. */
    private static LivingEntity theOneOf(List<Entity> crowd, EntityType<?> type) {
        for (Entity one : crowd) {
            if (one.getType() == type && one instanceof LivingEntity living) {
                return living;
            }
        }
        return null;
    }

    private static double baseOf(LivingEntity living) {
        return living == null ? 0.0 : living.getAttributeBaseValue(Attributes.MOVEMENT_SPEED);
    }

    private static double paceOf(LivingEntity living) {
        return living == null ? 0.0 : living.getAttributeValue(Attributes.MOVEMENT_SPEED);
    }

    /** Whether the living one's pace is well above the base of it: an effect on it, as far as the screen can tell. */
    private static boolean isQuickerThanItsBase(LivingEntity living) {
        return living != null && paceOf(living) > baseOf(living) * 1.1;
    }

    /** How the steed's pace and the baby zombie's helmet are; for a message. */
    private static String howTheTwoAre(LivingEntity steed, LivingEntity helmeted) {
        return (steed == null ? "there is no steed" : "the steed's pace is " + paceOf(steed) + " on a base of " + baseOf(steed)) + " and the baby zombie wears "
                + (helmeted == null ? "nothing, there being no baby zombie" : String.valueOf(helmeted.getItemBySlot(EquipmentSlot.HEAD)));
    }

    /** All that is said for the crowd, in the order it is to be sent: the crowd itself on two rings round the player, and what goes up for some of it. */
    private List<String> theCrowdCommands(Minecraft mc) {
        List<String> commands = new ArrayList<>();
        int x = mc.player.getBlockX();
        int y = mc.player.getBlockY();
        int z = mc.player.getBlockZ();
        crowdFrom = new BlockPos(x, y, z);
        UUID owner = mc.player.getUUID();
        for (int i = 0; i < CROWD.length; i++) {
            String[] one = CROWD[i];
            double angle = Math.PI * 2 * i / CROWD.length;
            int radius = CROWD_RADII[i % CROWD_RADII.length];
            double toX = round(Math.cos(angle) * radius);
            double toZ = round(Math.sin(angle) * radius);
            String spot = "~" + toX + " ~" + one[2] + " ~" + toZ;
            // The wolf and the cat are the player's own: their owner is said as four ints.
            String said = one[1].formatted((int) (owner.getMostSignificantBits() >> 32), (int) owner.getMostSignificantBits(),
                    (int) (owner.getLeastSignificantBits() >> 32), (int) owner.getLeastSignificantBits());
            String tag = one[0].equals("horse") ? "oleland_steed" : one[1].contains("NoBasePlate") ? "oleland_stand" : "";
            if (one[0].equals("item_frame")) {
                // It lies on the floor there: the block it hangs in is the one it is summoned at. That is said too, and the place
                // with it, as with the one under the player's feet.
                Vec3 at = mc.player.position().add(toX, Double.parseDouble(one[2]), toZ);
                said = said.substring(0, said.length() - 1) + ",Pos:[" + at.x + "," + at.y + "," + at.z + "],block_pos:[I;"
                        + (int) Math.floor(at.x) + "," + (int) Math.floor(at.y) + "," + (int) Math.floor(at.z) + "]}";
            }
            commands.add(summon(one[0], spot, said, tag));
        }
        // A wall with a painting on it, to the east; a pillar with an item frame on it, to the west; and a fence with a leash on
        // it, to the south, that a donkey is tied to. The leash is said as the place of the fence.
        commands.add("setblock " + (x + 5) + " " + y + " " + (z - 1) + " minecraft:stone");
        commands.add("setblock " + (x + 5) + " " + y + " " + (z - 2) + " minecraft:stone");
        commands.add("setblock " + (x + 5) + " " + (y + 1) + " " + (z - 1) + " minecraft:stone");
        commands.add("setblock " + (x + 5) + " " + (y + 1) + " " + (z - 2) + " minecraft:stone");
        commands.add("setblock " + (x - 5) + " " + y + " " + (z - 1) + " minecraft:stone");
        commands.add("setblock " + (x - 1) + " " + y + " " + (z + 5) + " minecraft:oak_fence");
        // The painting hangs in the block before the wall's north bottom block: the game works the box of a painting out from
        // the block it hangs in, and one of even size covers that block and the ones counter-clockwise of it and above, so this
        // one covers the wall, two by two (hung a block higher it had a wall only half behind it, and was done away with: run 230).
        // A painting's facing is the game's old number, west being 1; as a word it is not read, and the server says so. The frame
        // hangs in the block before the pillar and looks north; the pillar is to its south.
        commands.add(summon("painting", (x + 4.5) + " " + (y + 0.5) + " " + (z - 1.5),
                "{Pos:[" + (x + 4.5) + "," + (y + 0.5) + "," + (z - 1.5) + "],facing:1b,block_pos:[I;" + (x + 4) + "," + y + "," + (z - 2)
                        + "],variant:\"minecraft:bust\"}", ""));
        commands.add(summon("item_frame", (x - 4.5) + " " + (y + 0.5) + " " + (z - 1.5),
                "{Pos:[" + (x - 4.5) + "," + (y + 0.5) + "," + (z - 1.5) + "],Facing:2b,block_pos:[I;" + (x - 5) + "," + y + "," + (z - 2)
                        + "],Item:{id:\"minecraft:clock\",count:1}}", ""));
        commands.add(summon("leash_knot", (x - 1) + " " + y + " " + (z + 5), "{}", ""));
        // Tied to the fence, as the 1.21.11 way of keeping a leash says it: under "leash", the knot's place. The old way, a "Leash" compound
        // with X, Y and Z, is not read, and nothing says so (run 219: nothing of the crowd was on a leash).
        commands.add(summon("donkey", "~-2 ~ ~5", "{NoAI:1b,Silent:1b,leash:[I;" + (x - 1) + "," + y + "," + (z + 5) + "]}", ""));
        return commands;
    }

    /** A summon with what else is said of it. Tags are the server's alone: the client is not told of them. */
    private static String summon(String kind, String spot, String said, String tag) {
        String tags = "\"oleland_crowd\"" + (tag.isEmpty() ? "" : ",\"" + tag + "\"");
        return "summon minecraft:" + kind + " " + spot + " " + said.substring(0, said.length() - 1) + (said.length() > 2 ? "," : "") + "Tags:[" + tags + "]}";
    }

    private static double round(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /** The crowd as the client has it: every entity but players within the reach of the player, by id. */
    private static List<Entity> theCrowd(Minecraft mc) {
        List<Entity> found = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof net.minecraft.world.entity.player.Player) && entity.distanceToSqr(mc.player) <= CROWD_REACH * CROWD_REACH) {
                found.add(entity);
            }
        }
        found.sort(Comparator.comparingInt(Entity::getId));
        return List.copyOf(found);
    }

    private static Vec3[] theCrowdSpots(Minecraft mc) {
        List<Entity> ones = theCrowd(mc);
        Vec3[] spots = new Vec3[ones.size()];
        for (int i = 0; i < spots.length; i++) {
            spots[i] = ones.get(i).position();
        }
        return spots;
    }

    /** Whether the whole crowd has come to the client. */
    private boolean theCrowdHasCome(Minecraft mc) {
        if (crowdAskedFor) {
            // Every kind asked for is to be there, and as many as were asked for: a count by itself is made up of anything
            // that happens to be near the player (run 228: the endermite was never summoned, and nothing said so).
            return theCrowdLacks(mc).isEmpty() && theCrowd(mc).size() >= CROWD.length + CROWD_BESIDES;
        }
        crowdAskedFor = true;
        return false;
    }

    /** Which kinds asked for are not near the player, a word said of a name that is no entity's. */
    private static List<String> theCrowdLacks(Minecraft mc) {
        Set<EntityType<?>> kinds = new HashSet<>();
        for (Entity entity : theCrowd(mc)) {
            kinds.add(entity.getType());
        }
        List<String> missing = new ArrayList<>();
        for (String[] one : CROWD) {
            String kind = one[0];
            EntityType<?> type = EntityType.byString("minecraft:" + kind).orElse(null);
            if (type == null || !kinds.contains(type)) {
                missing.add(kind + (type == null ? " (no such kind)" : ""));
            }
        }
        for (String kind : new String[]{"painting", "leash_knot"}) {
            if (!kinds.contains(EntityType.byString("minecraft:" + kind).orElseThrow())) {
                missing.add(kind);
            }
        }
        return missing;
    }

    /** Whether no one of the crowd has moved since the tick before: what is taken down at the key is to be still then. */
    private boolean theCrowdStandsStill(Minecraft mc) {
        Vec3[] now = theCrowdSpots(mc);
        boolean still = crowdSpots != null && crowdSpots.length == now.length;
        for (int i = 0; i < now.length && still; i++) {
            still = now[i].distanceToSqr(crowdSpots[i]) < 1.0e-8;
        }
        crowdSpots = now;
        return still;
    }

    /** Says of the armour stand what it wears and holds, as a player would by commands. The steed was made quick and a high jumper when it was summoned. */
    private void tellTheCrowd(Minecraft mc) {
        crowdTold = true;
        crowdToldAt = partTicks;
        mc.player.connection.sendCommand("item replace entity @e[tag=oleland_stand,limit=1] armor.head with minecraft:diamond_helmet");
        mc.player.connection.sendCommand("item replace entity @e[tag=oleland_stand,limit=1] armor.chest with minecraft:iron_chestplate");
        mc.player.connection.sendCommand("item replace entity @e[tag=oleland_stand,limit=1] weapon.mainhand with minecraft:diamond_sword[minecraft:enchantments={\"minecraft:sharpness\":" + SWORD_SHARPNESS + "}]");
        mc.player.connection.sendCommand("item replace entity @e[tag=oleland_stand,limit=1] weapon.offhand with minecraft:shield");
    }

    /** How many of the crowd the client has, and which kinds are not there; for when it does not come. */
    private String howTheCrowdStands(Minecraft mc) {
        return "the client has " + theCrowd(mc).size() + " entities near the player, of " + (CROWD.length + CROWD_BESIDES) + " asked for, " + partTicks
                + " ticks after they were asked for; not there: " + theCrowdLacks(mc);
    }

    /**
     * What the sandbox's server has of the crowd, read on its own thread: every one by its id and of its
     * kind; and, read from the sandbox's own copy of them, what was said of the steed and of the armour stand.
     */
    private CrowdOnServer theCrowdOnTheServer(SandboxServer server) {
        ServerLevel level = theSandboxPlayer(server).level();
        List<Entity> missing = new ArrayList<>();
        int there = 0;
        boolean steed = false;
        boolean armed = false;
        // Nothing on a leash on the screen would make this true by itself: so it is false until something on the screen is tied.
        boolean tied = leashedOnes > 0;
        String said = "";
        for (Entity onScreen : crowd) {
            Entity onServer = level.getEntity(onScreen.getId());
            if (onServer == null || onServer.getType() != onScreen.getType()) {
                missing.add(onScreen);
                continue;
            }
            there++;
            if (onScreen.getType() == EntityType.HORSE && onServer instanceof LivingEntity living) {
                // The base, and not the value: an attribute's value has the modifiers in it, and what the sandbox's world
                // does to the steed's by then is its own.
                double pace = living.getAttributeBaseValue(Attributes.MOVEMENT_SPEED);
                double jump = living.getAttributeBaseValue(Attributes.JUMP_STRENGTH);
                boolean asMade = Math.abs(pace - STEED_SPEED) < 1.0e-9 && Math.abs(jump - STEED_JUMP) < 1.0e-9;
                steed |= asMade;
                said += "the steed's pace is " + pace + " and its jump " + jump + "; ";
            }
            if (onScreen instanceof Leashable leashed && leashed.getLeashHolder() != null) {
                // What it is tied to came with it: a donkey on a leash, knotted to a fence.
                Entity holder = onServer instanceof Leashable onTheLeash ? onTheLeash.getLeashHolder() : null;
                boolean toTheSame = holder != null && holder.getId() == leashed.getLeashHolder().getId();
                said += "the leashed " + onScreen.getType().toShortString() + " is tied to "
                        + (holder == null ? "nothing" : holder.getType().toShortString() + " " + holder.getId()) + ", on the screen to "
                        + leashed.getLeashHolder().getId() + "; ";
                tied &= toTheSame;
            }
            if (onScreen.getType() == EntityType.BOGGED && onServer instanceof LivingEntity living) {
                // What a mob of the crowd wears came with it: the bogged's helmet, without which it burns up in the sun.
                ItemStack wears = living.getItemBySlot(EquipmentSlot.HEAD);
                boolean helmet = wears.is(Items.LEATHER_HELMET);
                said += "the bogged wears " + wears + "; ";
                if (!helmet) {
                    return new CrowdOnServer(there, crowd.size(), missing, steed, armed, tied, said);
                }
            }
            if (onScreen instanceof ArmorStand stand && stand.isSmall() && onServer instanceof LivingEntity living) {
                ItemStack holds = living.getItemBySlot(EquipmentSlot.MAINHAND);
                ItemStack wears = living.getItemBySlot(EquipmentSlot.HEAD);
                boolean sword = holds.is(Items.DIAMOND_SWORD)
                        && EnchantmentHelper.getItemEnchantmentLevel(sharpnessOf(level.registryAccess()), holds) == SWORD_SHARPNESS;
                boolean helmet = wears.is(Items.DIAMOND_HELMET);
                armed |= sword && helmet;
                said += "the armour stand wears " + wears + " and holds " + holds + "; ";
            }
        }
        return new CrowdOnServer(there, crowd.size(), missing, steed, armed, tied, said);
    }

    /**
     * Those of a list of entities that are not the same objects on the screen now, where each of them
     * stood, within {@code tolerance}. The orbs are left out of the place when {@code orbsDrift} is set.
     */
    private static List<Entity> crowdNotAsTheyWere(Minecraft mc, List<Entity> ones, List<Vec3> where, double tolerance, boolean orbsDrift) {
        List<Entity> wrong = new ArrayList<>();
        for (int i = 0; i < ones.size(); i++) {
            Entity entity = ones.get(i);
            Entity now = mc.level.getEntity(entity.getId());
            boolean place = orbsDrift && entity.getType() == EntityType.EXPERIENCE_ORB
                    || now != null && now.position().distanceToSqr(where.get(i)) <= tolerance * tolerance;
            if (now != entity || !place) {
                wrong.add(entity);
            }
        }
        return wrong;
    }

    /** How those of a list of entities that are not the same objects where each of them stood differ from as they were, for a message. */
    private static List<String> howTheyDiffer(Minecraft mc, List<Entity> ones, List<Vec3> where, List<Entity> wrong) {
        List<String> said = new ArrayList<>();
        for (Entity entity : wrong) {
            int i = ones.indexOf(entity);
            Entity now = mc.level.getEntity(entity.getId());
            String which = entity.getType().toShortString() + " " + entity.getId();
            if (now == null) {
                said.add(which + " is out of the level, " + (entity.isRemoved() ? "removed=" + entity.getRemovalReason() : "not removed") + ", last at " + entity.position());
            } else if (now != entity) {
                said.add(which + " is another object now, at " + now.position() + "; the old one is at " + entity.position()
                        + (entity.isRemoved() ? ", removed=" + entity.getRemovalReason() : ", not removed"));
            } else {
                said.add(which + " is at " + now.position() + ", was at " + (i < 0 ? "?" : where.get(i)));
            }
        }
        return said;
    }

    /** What went up for the crowd goes down again, with what hung on it: the test world is kept between runs. */
    private void takeTheCrowdDown(Minecraft mc) {
        int x = crowdFrom.getX();
        int y = crowdFrom.getY();
        int z = crowdFrom.getZ();
        mc.player.connection.sendCommand("fill " + (x + 5) + " " + y + " " + (z - 2) + " " + (x + 5) + " " + (y + 1) + " " + (z - 1) + " minecraft:air");
        mc.player.connection.sendCommand("setblock " + (x - 5) + " " + y + " " + (z - 1) + " minecraft:air");
        mc.player.connection.sendCommand("setblock " + (x - 1) + " " + y + " " + (z + 5) + " minecraft:air");
    }

    /** The iteration in which the player is in a minecart at the key; never the one after the last. */
    private boolean ridingIteration() {
        return iteration == RIDE_ITERATION && !quickAgain;
    }

    /**
     * Whether the player is in the minecart and sits still. As the client comes to see the minecart, the
     * real server is asked, as a player asks who has no mouse, to put them in it; then it is waited for
     * the screen to show them there, where they do not move.
     */
    private boolean sitsStillInIt(Minecraft mc) {
        if (cart == null) {
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity.getType() == EntityType.MINECART && entity.distanceToSqr(mc.player) < 64.0) {
                    cart = entity;
                    break;
                }
            }
            if (cart == null) {
                return false;
            }
            mc.player.connection.sendCommand("ride @s mount @e[type=minecraft:minecart,limit=1,distance=..5]");
            return false;
        }
        if (mc.player.getVehicle() != cart) {
            return false;
        }
        Vec3 where = mc.player.position();
        boolean still = riderSpot != null && riderSpot.distanceToSqr(where) < 1.0e-8;
        riderSpot = where;
        return still;
    }

    /** Whether the sandbox's player rides the minecart, read on its server's own thread. */
    private boolean theRideOnTheServer(SandboxServer server) {
        Entity vehicle = theSandboxPlayer(server).getVehicle();
        return vehicle != null && vehicle.getId() == cart.getId();
    }

    /** Whether the sandbox has let the player off once asked; says so once it has, and once it has not after {@link #DISMOUNT_WAIT_TICKS}. */
    private boolean letOff(Minecraft mc, SelfTestRun run) {
        if (letOff) {
            return true;
        }
        int waited = partTicks - letOffAskedAt;
        Entity riding = mc.player.getVehicle();
        if (riding == null) {
            letOff = true;
            run.check("let-off-by-the-sandbox#" + iteration, true, "the player is on foot " + partTicks + " ticks into the sandbox, " + waited
                    + " ticks after asking the sandbox to let them off");
        } else if (waited > DISMOUNT_WAIT_TICKS) {
            letOff = true;
            run.check("let-off-by-the-sandbox#" + iteration, false, "the player is still on " + riding + " " + waited + " ticks after asking the sandbox to let them off");
        }
        return letOff;
    }

    private static boolean isWhereTheServerHas(ServerLevel level, Entity onScreen, Vec3 where) {
        Entity onServer = level.getEntity(onScreen.getId());
        return onServer != null && onServer.getType() == onScreen.getType()
                && onServer.position().distanceToSqr(where) < WHERE_TOLERANCE * WHERE_TOLERANCE;
    }

    /**
     * Whether what was done to the entities in the sandbox has shown on the screen: the stand where the
     * command put it, another item in the frame, and the cow gone once it was killed. Says so once each
     * has, and once when {@code givenUp} and one has not.
     */
    private boolean mobsActed(Minecraft mc, SelfTestRun run, boolean givenUp) {
        if (!standMoved && stand.position().distanceToSqr(new Vec3(standWhere.x + STAND_STEP_X, standWhere.y, standWhere.z + STAND_STEP_Z))
                < WHERE_TOLERANCE * WHERE_TOLERANCE) {
            standMoved = true;
            run.check("entity-moves-on-screen#" + MOB_ITERATION, true, "the armour stand is at " + stand.position() + ", where a command in the sandbox put it, " + partTicks + " ticks in");
        }
        if (!frameChanged && ((ItemFrame) frame).getItem().is(Items.EMERALD)) {
            frameChanged = true;
            run.check("frame-item-shows#" + MOB_ITERATION, true, "the item frame holds " + ((ItemFrame) frame).getItem() + ", merged into it by a command in the sandbox, " + partTicks + " ticks in");
        }
        // Last, once the cow with a mind of its own has come: both cows then.
        if (standMoved && frameChanged && cowCame && !killAsked) {
            killAsked = true;
            mc.player.connection.sendCommand("kill @e[type=minecraft:cow]");
        }
        if (killAsked && !cowGone && mc.level.getEntity(cow.getId()) == null) {
            cowGone = true;
            run.check("cow-gone-in-sandbox#" + MOB_ITERATION, true, "the cow is gone from the screen " + partTicks + " ticks in, killed by a command in the sandbox");
        }
        if (givenUp) {
            if (!standMoved) {
                standMoved = true;
                run.check("entity-moves-on-screen#" + MOB_ITERATION, false, "the armour stand is at " + stand.position() + " " + partTicks + " ticks into the sandbox; a command in the sandbox was to put it at "
                        + (standWhere.x + STAND_STEP_X) + " " + standWhere.y + " " + (standWhere.z + STAND_STEP_Z));
            }
            if (!frameChanged) {
                frameChanged = true;
                run.check("frame-item-shows#" + MOB_ITERATION, false, "the item frame holds " + ((ItemFrame) frame).getItem() + " " + partTicks + " ticks into the sandbox; an emerald was merged into it by a command in the first");
            }
            if (!killAsked) {
                killAsked = true;
                mc.player.connection.sendCommand("kill @e[type=minecraft:cow]");
            }
            if (!cowGone) {
                cowGone = true;
                run.check("cow-gone-in-sandbox#" + MOB_ITERATION, false, "the cow is still on the screen " + partTicks + " ticks into the sandbox after being killed by a command");
            }
            return true;
        }
        return standMoved && frameChanged && cowGone;
    }

    /** The iteration in which it rains at the key and the sandbox's world is changed by commands; never the one after the last. */
    private boolean rainyIteration() {
        return iteration == RAIN_ITERATION && !quickAgain;
    }

    /** Puts the test world back as the iterations want it before the key: dry, normal, no border in sight, no effect on the player. */
    private void putTheWorldBack(Minecraft mc) {
        double x = borderBefore == null ? 0.0 : borderBefore[0];
        double z = borderBefore == null ? 0.0 : borderBefore[1];
        double size = borderBefore == null ? WHOLE_WORLD : borderBefore[2];
        mc.player.connection.sendCommand("weather clear");
        mc.player.connection.sendCommand("difficulty normal");
        mc.player.connection.sendCommand("effect clear @s minecraft:speed");
        mc.player.connection.sendCommand("worldborder center " + x + " " + z);
        mc.player.connection.sendCommand("worldborder set " + (long) size);
    }

    /** Whether the real world is as this iteration wants it before the key. */
    private boolean theWorldIsAsAsked(Minecraft mc) {
        float rain = mc.level.getRainLevel(1.0F);
        if (rainyIteration()) {
            WorldBorder border = mc.level.getWorldBorder();
            return mc.level.isRaining() && rain >= 1.0F && mc.level.getDifficulty() == Difficulty.HARD && border.getSize() == SMALL_BORDER
                    && Math.abs(border.getCenterX() - borderX) < 1.0e-6 && Math.abs(border.getCenterZ() - borderZ) < 1.0e-6
                    && mc.player.hasEffect(MobEffects.SPEED);
        }
        if (iteration == CLEAR_ITERATION && !quickAgain) {
            // The rain was just now asked to stop, and goes down from full: nothing to wait for.
            return mc.level.getDifficulty() == Difficulty.NORMAL;
        }
        return !mc.level.isRaining() && rain == 0.0F && mc.level.getDifficulty() == Difficulty.NORMAL;
    }

    private String howTheWorldIs(Minecraft mc) {
        WorldBorder border = mc.level.getWorldBorder();
        return "rain level " + mc.level.getRainLevel(1.0F) + " (" + (mc.level.isRaining() ? "raining" : "not raining") + "), difficulty "
                + mc.level.getDifficulty() + ", border " + border.getSize() + " wide at " + border.getCenterX() + " / " + border.getCenterZ()
                + ", player quick=" + mc.player.hasEffect(MobEffects.SPEED);
    }

    /**
     * What the sandbox's server has of the world, read on its own thread once the sandbox is in charge.
     */
    private void askTheServerChecks(Minecraft mc, SelfTestRun run, WorldOnServer onServer) {
        WorldOnScreen screen = screenAtTakeOver;
        run.check("sandbox-has-the-weather" + tag(), Math.abs(onServer.rain() - screen.rain()) <= RAIN_TOLERANCE
                && onServer.raining() == screen.raining() && Math.abs(onServer.thunder() - screen.thunder()) <= RAIN_TOLERANCE,
                "the screen had rain level " + screen.rain() + " (" + (screen.raining() ? "raining" : "not raining") + ") and thunder "
                        + screen.thunder() + " when the sandbox took over; its server has rain level " + onServer.rain() + " ("
                        + (onServer.raining() ? "raining" : "not raining") + ") and thunder " + onServer.thunder());
        run.check("sandbox-has-the-time" + tag(), Math.abs(onServer.dayTime() - screen.dayTime()) <= TIME_SYNC_TICKS
                && Math.abs(onServer.gameTime() - screen.gameTime()) <= TIME_SYNC_TICKS && onServer.timeGoes(),
                "the screen had day time " + screen.dayTime() + " and game time " + screen.gameTime() + " when the sandbox took over; its server has "
                        + onServer.dayTime() + " and " + onServer.gameTime() + ", and the day time " + (onServer.timeGoes() ? "goes" : "stands"));
        run.check("sandbox-has-the-difficulty" + tag(), onServer.difficulty() == screen.difficulty(), "the screen had difficulty "
                + screen.difficulty() + " when the sandbox took over; its server's world is " + onServer.difficulty());
        // The weather of the sandbox's world does not change on its own: rain would come to the screen
        // from the sandbox's own cycle, which is not the real server's.
        run.check("sandbox-weather-stays" + tag(), !onServer.weatherGoes(), "the weather of the sandbox's world changes on its own (rule "
                + "advance_weather is " + onServer.weatherGoes() + ")");
        if (rainyIteration()) {
            run.check("sandbox-has-the-border#" + iteration, onServer.borderSize() == SMALL_BORDER
                    && Math.abs(onServer.borderX() - screen.borderX()) < 1.0e-6 && Math.abs(onServer.borderZ() - screen.borderZ()) < 1.0e-6,
                    "the screen had a border " + screen.borderSize() + " wide at " + screen.borderX() + " / " + screen.borderZ()
                            + " when the sandbox took over; its server's world has one " + onServer.borderSize() + " wide at " + onServer.borderX()
                            + " / " + onServer.borderZ());
            run.check("sandbox-has-the-effect#" + iteration, onServer.quick(), "the player is quick on the screen; the sandbox's server's player "
                    + (onServer.quick() ? "is" : "is not"));
        }
    }

    /**
     * Whether the three commands of the rainy iteration have shown on the screen. They are said to once
     * they have, and once when {@code givenUp} and they have not.
     */
    private boolean commandsShown(Minecraft mc, SelfTestRun run, boolean givenUp) {
        if (timeShown && weatherShown && peaceShown) {
            return true;
        }
        long sinceNight = Math.floorMod(mc.level.getDayTime() - NIGHT, DAY_LENGTH_TICKS);
        if (!timeShown && sinceNight <= TIME_SHOWN_TICKS) {
            timeShown = true;
            run.check("time-command-shows#" + RAIN_ITERATION, true, "the day time is " + mc.level.getDayTime() + ", " + NIGHT
                    + " as asked for by a command in the sandbox, " + partTicks + " ticks in");
        }
        if (!peaceShown && mc.level.getDifficulty() == Difficulty.PEACEFUL) {
            peaceShown = true;
            run.check("difficulty-command-shows#" + RAIN_ITERATION, true, "the difficulty is " + mc.level.getDifficulty()
                    + ", as asked for by a command in the sandbox, " + partTicks + " ticks in");
        }
        if (!weatherShown && !mc.level.isRaining() && mc.level.getRainLevel(1.0F) == 0.0F) {
            weatherShown = true;
            run.check("weather-command-shows#" + RAIN_ITERATION, true, "the rain level is " + mc.level.getRainLevel(1.0F)
                    + ", the weather being asked to clear by a command in the sandbox, " + partTicks + " ticks in");
        }
        if (givenUp) {
            if (!timeShown) {
                timeShown = true;
                run.check("time-command-shows#" + RAIN_ITERATION, false, "the day time is " + mc.level.getDayTime() + " " + partTicks
                        + " ticks into the sandbox; " + NIGHT + " was asked for in the first");
            }
            if (!peaceShown) {
                peaceShown = true;
                run.check("difficulty-command-shows#" + RAIN_ITERATION, false, "the difficulty is " + mc.level.getDifficulty() + " " + partTicks
                        + " ticks into the sandbox; peaceful was asked for in the first");
            }
            if (!weatherShown) {
                weatherShown = true;
                run.check("weather-command-shows#" + RAIN_ITERATION, false, "the rain level is " + mc.level.getRainLevel(1.0F) + " ("
                        + (mc.level.isRaining() ? "raining" : "not raining") + ") " + partTicks + " ticks into the sandbox; the weather was asked to clear in the first");
            }
            return true;
        }
        return false;
    }

    /** What the sandbox's server has of the world; read on its own thread. */
    private static WorldOnServer theWorldOnTheServer(SandboxServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.size() != 1) {
            throw new IllegalStateException("the sandbox's server has " + players.size() + " player(s)");
        }
        ServerPlayer player = players.get(0);
        ServerLevel level = (ServerLevel) player.level();
        GameRules rules = level.getGameRules();
        WorldBorder border = level.getWorldBorder();
        return new WorldOnServer(level.getRainLevel(1.0F), level.isRaining(), level.getThunderLevel(1.0F), level.getDifficulty(),
                level.getDayTime(), level.getGameTime(), rules.get(GameRules.ADVANCE_TIME),
                rules.get(GameRules.ADVANCE_WEATHER), border.getCenterX(), border.getCenterZ(), border.getSize(),
                player.hasEffect(MobEffects.SPEED));
    }

    /** The world as a level has it: the screen, or the server of the sandbox. */
    /**
     * What the sandbox's server has of what it was told in full, read on its own thread.
     *
     * @param told      whether all that the server said of the four is there
     * @param how       what it has of each
     * @param keptApart whether what the sandbox knew better is as it was: where the cow is and how whole, and where the chest's block entity is
     */
    private record ToldOnServer(boolean told, String how, boolean keptApart, String howKept, boolean allThere) {
    }

    private record WorldOnScreen(float rain, boolean raining, float thunder, Difficulty difficulty, long dayTime, long gameTime,
                                 double borderX, double borderZ, double borderSize) {
        static WorldOnScreen of(ClientLevel level) {
            WorldBorder border = level.getWorldBorder();
            return new WorldOnScreen(level.getRainLevel(1.0F), level.isRaining(), level.getThunderLevel(1.0F), level.getDifficulty(),
                    level.getDayTime(), level.getGameTime(), border.getCenterX(), border.getCenterZ(), border.getSize());
        }
    }

    /** The same, with what only the server knows: whether its clock and its weather go on by themselves. */
    private record WorldOnServer(float rain, boolean raining, float thunder, Difficulty difficulty, long dayTime, long gameTime,
                                 boolean timeGoes, boolean weatherGoes, double borderX, double borderZ, double borderSize, boolean quick) {
    }

    /** In the first tick after leaving was carried out: the player is the body again and the sandbox's doing is gone. */
    private void left(Minecraft mc, SelfTestRun run) {
        LocalPlayer player = mc.player;
        run.check("left-in-the-tick-after" + tag(), !SandboxSession.isActive() && SandboxManager.state() == SandboxManager.State.IDLE,
                "session=" + SandboxSession.current() + ", state=" + SandboxManager.state());
        run.check("same-world-after" + tag(), mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode,
                "level is the real one=" + (mc.level == realLevel) + ", player=" + (mc.player == realPlayer) + ", game mode=" + (mc.gameMode == realMode));
        run.check("same-connection-after" + tag(), mc.getConnection() == realListener && realListener.getConnection().isConnected(),
                "listener=" + mc.getConnection() + ", connected=" + realListener.getConnection().isConnected());
        run.check("no-local-server-after" + tag(), mc.getSingleplayerServer() == null, "singleplayerServer=" + mc.getSingleplayerServer());
        run.check("no-screen-after" + tag(), mc.screen == null, "screen=" + mc.screen);
        run.check("back-at-the-body" + tag(), player.position().distanceToSqr(bodyPos) < STILL_TOLERANCE && player.getYRot() == lastYaw
                && player.getXRot() == lastPitch, "the body was left at " + bodyPos + " looking " + lastYaw + "° / " + lastPitch + "°; the player is at "
                + player.position() + " looking " + player.getYRot() + "° / " + player.getXRot() + "°");
        run.check("mode-restored" + tag(), mc.gameMode.getPlayerMode() == realModeType, "game mode=" + mc.gameMode.getPlayerMode()
                + ", before=" + realModeType);
        BlockState gold = mc.level.getBlockState(markers.get(0).pos());
        BlockState diamond = mc.level.getBlockState(markers.get(1).pos());
        BlockState above = mc.level.getBlockState(markers.get(2).pos().above());
        BlockState emerald = mc.level.getBlockState(markers.get(2).pos());
        run.check("sandbox-edits-discarded" + tag(), gold.is(Blocks.GOLD_BLOCK) && diamond.is(Blocks.DIAMOND_BLOCK) && above.isAir()
                && emerald.is(Blocks.EMERALD_BLOCK), "gold marker: " + gold + ", diamond marker: " + diamond + ", above the emerald marker: "
                + above + ", emerald marker: " + emerald);
        if (iteration == 1) {
            BlockState landed = mc.level.getBlockState(serverChange);
            run.check("real-change-after-return#1", landed.is(Blocks.DIAMOND_BLOCK), "the real server changed " + serverChange
                    + " while the sandbox was open; the screen shows " + landed + " now");
        }
        run.check("inventory-restored" + tag(), sameInventory(player, inventoryBefore) && player.getInventory().getSelectedSlot() == selectedBefore,
                "the first slot holds " + player.getInventory().getItem(0) + ", before " + (inventoryBefore.isEmpty() ? "?" : inventoryBefore.get(0))
                        + whatChangedInTheInventory(player));
        run.check("health-and-experience-restored" + tag(), player.getHealth() == healthBefore && player.experienceLevel == experienceBefore,
                "health " + player.getHealth() + " (before " + healthBefore + "), experience level " + player.experienceLevel + " (before "
                        + experienceBefore + ")");
        // The real server's word of the world is back on the screen: its clock, as of now; and in the rainy
        // iteration the rain, the time and the difficulty that were changed in the sandbox are undone.
        long sinceTheSandbox = mc.level.getDayTime() - screenAtLeaving.dayTime();
        if (rainyIteration()) {
            long realDayTime = dayTimeAtKey + (ticks - ticksAtKey);
            run.check("real-time-again#" + RAIN_ITERATION, Math.abs(mc.level.getDayTime() - realDayTime) <= TIME_STEP_ON_LIMIT,
                    "the day time was set to " + NIGHT + " in the sandbox; the real server's was " + dayTimeAtKey + " when the key was pressed, "
                            + (ticks - ticksAtKey) + " ticks ago, and the screen has " + mc.level.getDayTime());
            run.check("real-weather-again#" + RAIN_ITERATION, mc.level.isRaining() && mc.level.getRainLevel(1.0F) >= 1.0F - RAIN_TOLERANCE,
                    "it was made to stop raining in the sandbox, and the real server rains on; the screen has rain level "
                            + mc.level.getRainLevel(1.0F));
            run.check("real-difficulty-again#" + RAIN_ITERATION, mc.level.getDifficulty() == Difficulty.HARD,
                    "it was made peaceful in the sandbox, and the real server's world is hard; the screen has " + mc.level.getDifficulty());
        } else {
            // The last word of the real server is up to TIME_SYNC_TICKS old when it is handed over. It is
            // handed over as of now: the clock goes on, and does not go back.
            run.check("time-does-not-step-back" + tag(), -TIME_STEP_BACK_LIMIT <= sinceTheSandbox && sinceTheSandbox <= TIME_STEP_ON_LIMIT,
                    "day time was " + screenAtLeaving.dayTime() + " in the last tick of the sandbox and is " + mc.level.getDayTime()
                            + " in the first tick back in the real world: " + sinceTheSandbox);
        }
        if (mobIteration()) {
            // The stand was moved and the frame's item changed in the sandbox, and the cow was killed there: all three
            // are the same objects still, where they were and as they were when the sandbox took over.
            Entity cowNow = mc.level.getEntity(cow.getId());
            Entity standNow = mc.level.getEntity(stand.getId());
            Entity frameNow = mc.level.getEntity(frame.getId());
            Entity awakeNow = mc.level.getEntity(awake.getId());
            // The second cow walked off to the wheat in the sandbox, and was killed there with the first: it is where it stood too.
            run.check("entities-back#" + iteration, cowNow == cow && cow.position().distanceToSqr(cowWhere) < WHERE_TOLERANCE * WHERE_TOLERANCE
                            && standNow == stand && stand.position().distanceToSqr(standWhere) < WHERE_TOLERANCE * WHERE_TOLERANCE
                            && frameNow == frame && ((ItemFrame) frame).getItem().is(Items.DIAMOND)
                            && frameNow.position().distanceToSqr(frameWhere) < WHERE_TOLERANCE * WHERE_TOLERANCE
                            && awakeNow == awake && awake.position().distanceToSqr(awakeWhere) < WHERE_TOLERANCE * WHERE_TOLERANCE,
                    "the cow with a mind of its own " + (awakeNow == null ? "is gone" : (awakeNow == awake ? "" : "is another object, ") + "is at " + awakeNow.position())
                            + ", was at " + awakeWhere + "; the cow " + (cowNow == null ? "is gone" : (cowNow == cow ? "" : "is another object, ") + "is at " + cowNow.position()) + ", was at " + cowWhere
                            + "; the armour stand " + (standNow == null ? "is gone" : (standNow == stand ? "" : "is another object, ") + "is at " + standNow.position())
                            + ", was at " + standWhere + "; the item frame " + (frameNow == null ? "is gone" : (frameNow == frame ? "" : "is another object, ") + "holds "
                            + ((ItemFrame) frameNow).getItem()) + ", held a diamond");
        }
        if (crowdIteration()) {
            // What went on among them in the sandbox is not the real server's doing: every one is the same object still, and where it stood
            // but the orbs, which are where the real server has them by now.
            List<Entity> wrong = crowdNotAsTheyWere(mc, crowd, crowdWhere, WHERE_TOLERANCE, true);
            run.check("crowd-back#" + iteration, wrong.isEmpty(), wrong.size() + " of " + crowd.size() + " are not back as they were: " + howTheyDiffer(mc, crowd, crowdWhere, wrong));
            // And as they were in what the sandbox changed in them: the steed not quicker than its base any more, the baby zombie's own helmet back.
            boolean asTheyWere = !isQuickerThanItsBase(steed) && helmeted != null && helmeted.getItemBySlot(EquipmentSlot.HEAD).is(Items.LEATHER_HELMET);
            run.check("crowd-as-it-was#" + iteration, asTheyWere, howTheTwoAre(steed, helmeted)
                    + " in the first tick back in the real world; in the sandbox the steed was made quicker and the baby zombie given a golden helmet");
            // And whose they are on the screen again. What the sandbox's server found by the name of the cat's owner it found first in its own
            // level; none of that is to be what the screen holds now.
            String wolvesOwner = pet instanceof TamableAnimal wolf ? howTheOwnerIs(wolf, mc.player) : "no wolf";
            String catsOwner = kitten instanceof TamableAnimal cat ? howTheOwnerIs(cat, mc.player) : "no cat";
            // And the wolf sits again, as it did at the key.
            boolean sittingAgain = pet instanceof TamableAnimal wolf && wolf.isInSittingPose();
            run.check("pets-still-the-players#" + iteration, wolvesOwner.isEmpty() && catsOwner.isEmpty() && sittingAgain, "in the first tick back in the real world the wolf's owner on the screen is "
                    + (wolvesOwner.isEmpty() ? "the player" : wolvesOwner) + " and the cat's is " + (catsOwner.isEmpty() ? "the player" : catsOwner) + "; the wolf sits again=" + sittingAgain
                    + "; both are the player's own and the wolf sat at the key");
        }
        if (mobIteration()) {
            // The real server did away with the stick and the chicken, before the sandbox took over or in the meantime: the screen has them no longer.
            run.check("killed-ones-gone#" + iteration, mc.level.getEntity(doomed.getId()) == null && mc.level.getEntity(chicken.getId()) == null, "the stick is "
                    + (mc.level.getEntity(doomed.getId()) == null ? "gone" : "still on the screen") + " and the chicken "
                    + (mc.level.getEntity(chicken.getId()) == null ? "is gone" : "is still on the screen") + " in the first tick back in the real world; the real server was asked to do away with them"
                    + " in the tick of the key, and the stick was " + (doomedGoneAtTakeOver ? "gone" : "still there") + " when the sandbox took over");
        }
        if (ridingIteration()) {
            // The real server has had the body in the minecart all along: the player is in it again on the screen.
            run.check("riding-again#" + iteration, mc.player.getVehicle() == cart, "the player "
                    + (mc.player.getVehicle() == null ? "rides nothing" : "rides " + mc.player.getVehicle()) + " in the first tick back in the real world; the minecart is "
                    + (mc.level.getEntity(cart.getId()) == cart ? "the same object" : "gone"));
            // The minecart is done away with what else was summoned, in VERIFY_REAL, after the player has been
            // looked at where the body stood: done away with here it would let them down to the ground first
            // (run 210), which is what the real server does to whom it takes out from under.
        }
        if (iteration == CLEAR_ITERATION && !quickAgain) {
            // The rain was going down when the key came, and went on going down in the sandbox at the same
            // pace: its world was given not only how much rain there was, but which way it was going.
            float behind = Math.max(0.0F, ADOPTION_SLACK_TICKS * RAIN_PER_TICK - (ticksAtLeaving - ticksAtTakeOver) * RAIN_PER_TICK);
            run.check("rain-goes-on-going-down#" + iteration, screenAtLeaving.rain() <= screenAtTakeOver.rain() + behind,
                    "the rain level was " + screenAtTakeOver.rain() + " when the sandbox took over and is " + screenAtLeaving.rain() + " in its last tick, "
                            + (ticksAtLeaving - ticksAtTakeOver) + " ticks later; at " + RAIN_PER_TICK + " a tick it is at most "
                            + (screenAtTakeOver.rain() + behind));
        }
        if (!quickAgain) {
            exitMillisTotal += SandboxSession.lastExitMillis();
        }
    }

    /** The packets that were on their way when the player came back are applied by now; the server of the sandbox is gone. */
    private void inspectReturned(Minecraft mc, SelfTestRun run) {
        run.check("back-in-world" + tag(), mc.level != null && mc.player != null, "level=" + mc.level + ", player=" + mc.player + ", screen=" + mc.screen);
        run.check("still-the-same-world" + tag(), mc.level == realLevel && mc.player == realPlayer && mc.gameMode == realMode && mc.getConnection() == realListener,
                "level is the real one=" + (mc.level == realLevel) + ", player=" + (mc.player == realPlayer) + ", listener is the real one="
                        + (mc.getConnection() == realListener));
        BlockState gold = mc.level.getBlockState(markers.get(0).pos());
        BlockState diamond = mc.level.getBlockState(markers.get(1).pos());
        BlockState above = mc.level.getBlockState(markers.get(2).pos().above());
        run.check("world-unchanged-by-the-sandbox" + tag(), gold.is(Blocks.GOLD_BLOCK) && diamond.is(Blocks.DIAMOND_BLOCK) && above.isAir()
                && mc.level.getBlockState(markers.get(2).pos()).is(Blocks.EMERALD_BLOCK), "gold marker: " + gold + ", diamond marker: " + diamond
                + ", above the emerald marker: " + above);
        boolean unmoved = mc.player.position().distanceToSqr(bodyPos) < STILL_TOLERANCE;
        run.check("position-unchanged" + tag(), unmoved, "the body was left at " + bodyPos + ", the player is at " + mc.player.position());
        run.check("tags-kept-after" + tag(), BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE) == tagBefore, "the tag " + BlockTags.MINEABLE_WITH_PICKAXE
                + (BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE) == tagBefore ? " is the same object as before" : " is another object now"));
        ServerWithoutTags.stillLacking(run, "tags-stay-apart-after" + tag());
        // Not said for the one whose server was still stopping as the next was asked for, see VERIFY_REAL.
        if (leftBehind == null) {
            run.check("sandbox-server-stopped" + tag(), server.isShutdown(), "thread alive=" + !server.isShutdown());
            run.check("sandbox-world-deleted" + tag(), Files.notExists(serverDirectory), "the directory of its world " + (Files.notExists(serverDirectory) ? "is gone" : "is still there: " + serverDirectory));
        }
        // The threads are counted before the next key is pressed, see readyForTheKey: a sandbox is made
        // ready as soon as this one is left, and the count is worth comparing once it is up.
        // The window must still say what it said in the real world.
        run.check("title-after-return" + tag(), title.equals(((MinecraftAccessor) mc).oleland$title()), "the window said \"" + title + "\", it says \""
                + ((MinecraftAccessor) mc).oleland$title() + "\"");
        boolean realCommandsBack = mc.player.connection.getCommands() == commandsBefore;
        run.check("commands-of-the-real-server-back" + tag(), realCommandsBack, realCommandsBack
                ? "the commands of the screen are the real server's again, as they were when the key was pressed"
                : "the commands of the screen are not the real server's: the sandbox's tree is still in the player's hand");
    }

    /**
     * Every packet class the game has for the client is named in the sandbox's routing table, and none of
     * them is missing from the list of the real server's packets that are over when the player is back
     * without being in that table too. Read from where the game's classes are loaded from.
     */
    private void checkRoutes(Minecraft mc, SelfTestRun run) {
        List<Class<?>> packets;
        try {
            packets = clientboundPacketClasses();
        } catch (IOException | URISyntaxException | ReflectiveOperationException e) {
            run.check("packet-classes-readable", false, e.toString());
            throw new IllegalStateException("unreachable: a failed check ends the scenario");
        }
        List<String> unrouted = new ArrayList<>();
        for (Class<?> type : packets) {
            if (PacketRoutes.of(type) == null) {
                unrouted.add(type.getName());
            }
        }
        run.check("every-packet-routed", unrouted.isEmpty() && !packets.isEmpty(), packets.size() + " clientbound packet classes in the game"
                + ", " + PacketRoutes.namedClasses() + " named in the routing table; not routed: " + unrouted);
        List<String> transientNotPackets = new ArrayList<>();
        for (Class<?> type : packets) {
            if (PacketRoutes.of(type) == PacketRoutes.Handling.DROP && RemoteTransient.isType(type)) {
                transientNotPackets.add(type.getSimpleName());
            }
        }
        run.check("transient-classes-exist", transientNotPackets.isEmpty(), "named in both tables: " + transientNotPackets);
        // Once the sandbox is in charge, the time on the screen is its server's to say, as any server's is
        // its client's: its clock was made the screen's when the player was taken in, see
        // sandbox-has-the-time, and a /time set in the sandbox is to show. What it says on the way in is
        // left out, see SandboxSession.fromSandbox.
        run.check("sandbox-time-shows", PacketRoutes.of(ClientboundSetTimePacket.class) == PacketRoutes.Handling.APPLY,
                "what becomes of the sandbox's time packet once the sandbox is in charge: " + PacketRoutes.of(ClientboundSetTimePacket.class));
    }

    /** Every concrete class of the game that is a clientbound packet. */
    private static List<Class<?>> clientboundPacketClasses() throws IOException, URISyntaxException, ReflectiveOperationException {
        URL source = ClientboundLoginPacket.class.getProtectionDomain().getCodeSource().getLocation();
        String game = "net/minecraft/network/protocol/game/Clientbound";
        String common = "net/minecraft/network/protocol/common/Clientbound";
        List<String> names = new ArrayList<>();
        Path root = Path.of(source.toURI());
        if (Files.isDirectory(root)) {
            for (String prefix : List.of(game, common)) {
                Path directory = root.resolve(prefix);
                if (!Files.isDirectory(directory)) {
                    continue;
                }
                try (Stream<Path> files = Files.list(directory)) {
                    for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".class")).toList()) {
                        names.add(prefix + "/" + file.getFileName());
                    }
                }
            }
        } else {
            try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(root))) {
                for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    String name = entry.getName();
                    if (name.startsWith(game) || name.startsWith(common)) {
                        names.add(name);
                    }
                }
            }
        }
        names.sort(String::compareTo);
        List<Class<?>> packets = new ArrayList<>();
        for (String name : names) {
            String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
            Class<?> type = Class.forName(className, false, SandboxTest.class.getClassLoader());
            if (!Modifier.isAbstract(type.getModifiers()) && Packet.class.isAssignableFrom(type)) {
                packets.add(type);
            }
        }
        return packets;
    }

    // ---------------------------------------------------------------- a crash of the sandbox's server, and two servers at once

    /** Where the part SERVER_CRASH is. */
    private enum Crash {
        /** A sandbox made ready is entered. */
        ENTERING,
        /** In charge: some ticks in, its server is crashed on purpose. */
        IN,
        /** The player is to be back in the real world by themselves. */
        AFTER,
        /** The crashed server's thread is to end, its world to be gone, and no report to be in the game's folder. */
        AFTER_GONE,
        /** Another is made ready and entered: the sandbox is as it was after the crash. */
        AGAIN,
        /** ...and left again. */
        AGAIN_LEFT
    }

    private Crash crash = Crash.ENTERING;
    private int crashTicks;
    /** Ticks the sandbox is in charge before its server is crashed: the next one's making begins meanwhile. */
    private static final int CRASH_AFTER_TICKS = 12;
    /** Ticks the part SERVER_CRASH waits for the player to be back: the connection closes at once, and a tick or two later they go back. */
    private static final int CRASH_BACK_TICKS = 40;
    /** Ticks the part SERVER_CRASH waits for the crashed server's thread to end and its world to be gone. */
    private static final int CRASH_GONE_TICKS = 120;
    /** The server that is crashed on purpose in the part SERVER_CRASH, and the world it was put in charge of. */
    private volatile SandboxServer serverToCrash;
    private SandboxServer crashedServer;
    private Vec3 whereCrashed;
    private float yawCrashed;
    private float pitchCrashed;
    /** What Oleland says of a crash of the sandbox's server with the player in it: the launcher is told to expect it in the log. */
    private static final String CRASH_WHILE_IN_IT = "The sandbox server crashed while the player was in it.";

    /** Where the part ONE_AT_A_TIME is. */
    private enum Turns {
        /** A sandbox made ready is entered; the next one's server is to be made not to start beside it. */
        ENTERING,
        /** In charge: that server is made not to start, and the sandbox in charge is to go on as if nothing had happened. */
        BESIDE,
        /** Left: the next one's server is to start only now, and to be ready soon after the leaving. */
        LEFT,
        /** In again with that one: no other server is to run beside it while it is in charge, though the next one is being made. */
        IN_AGAIN,
        /** Left again: the next one is to be made ready after it too. */
        LAST,
        /** In once more with that one, and out. */
        LAST_IN,
        LAST_LEFT
    }

    private Turns turns = Turns.ENTERING;
    private int turnsTicks;
    /** Ticks the part ONE_AT_A_TIME waits for the server made not to start beside one in charge to have been found out. */
    private static final int TURNS_FOUND_TICKS = 100;
    /** Ticks the part ONE_AT_A_TIME waits for a sandbox to be made ready after a leaving. */
    private static final int TURNS_READY_TICKS = 60;
    /** Ticks the sandbox is in charge in the part IN_AGAIN before it is looked whether a server was started beside it: long after the next one's making began. */
    private static final int TURNS_BESIDE_TICKS = 40;
    /**
     * Ticks the sandbox is in charge in the part IN_AGAIN before it is looked once more: much longer than
     * the next one's world takes to load, and than any limit on the waiting for its server would be. A
     * sandbox in charge is no fault to wait out: the player may stay in it as long as they like, and the
     * next one's server is not started meanwhile. Fourteen seconds.
     */
    private static final int TURNS_LONG_TICKS = 280;
    /** Whether a server that starts beside a sandbox in charge is made not to start, as Xaero's library makes one (run 327); see {@link #listenToServers}. */
    private volatile boolean crashTheNextBeside;
    /** The server that was made not to start, see {@link #crashTheNextBeside}; {@code null} until one was. */
    private volatile MinecraftServer crashedBeside;
    /** Whether Fabric's events of servers are listened for, for the parts SERVER_CRASH and ONE_AT_A_TIME. */
    private boolean listeningToServers;
    /** For each sandbox server, how often the mods were told that it is stopping and that it is stopped. */
    private final Map<MinecraftServer, AtomicInteger[]> toldOfTheEnd = new ConcurrentHashMap<>();
    /** How many files the game's crash-reports folder had before a sandbox's server was crashed on purpose. */
    private int crashReportsBefore;
    /** The servers of the sandboxes of the part ONE_AT_A_TIME that were left, to wait for their ends. */
    private SandboxServer turnsServer;
    private Throwable failureBeforeTurns;
    /** Ticks after the leaving at which the sandbox made ready then was ready, see {@link #oneAtATime}. */
    private int readyAfterLeavingTicks = -1;
    private int readyAfterTheEndTicks = -1;
    /** Whether two servers of sandboxes were seen running at once from the first leaving in the part ONE_AT_A_TIME on, and what was seen. */
    private boolean twoSeen;
    private String twoSeenDetail = "";
    /** Whether the server of a sandbox made ready after a leaving was started before the one before it had ended. */
    private boolean startedBeforeTheEnd;
    /** Whether the check that the sandbox of the part ONE_AT_A_TIME is in charge was made. */
    private boolean turnsInChargeSaid;
    /** Whether the check that the sandbox entered after the crash is in charge was made, and the same for the third entry of the part ONE_AT_A_TIME. */
    private boolean againInChargeSaid;
    private boolean thirdInChargeSaid;
    /** Whether, as the first sandbox of the part ONE_AT_A_TIME was left, the server of the next one was started already. */
    private boolean startedBeside;
    /** Whether one server at a time was already in force before this part began (it is the default). */
    private boolean turnsAlreadyEnforced;

    /** How many files are in the game's crash-reports folder. */
    private static int filesInCrashReports() {
        Path folder = Minecraft.getInstance().gameDirectory.toPath().resolve("crash-reports");
        if (!Files.isDirectory(folder)) {
            return 0;
        }
        try (var files = Files.list(folder)) {
            return (int) files.count();
        } catch (IOException failure) {
            return -1;
        }
    }

    /** The servers of sandboxes that run at this moment: the client has no other thread of that name while it is on a server. */
    private static int sandboxServersRunning() {
        return countNamed(threadNames(), List.of("Server thread"));
    }

    /**
     * Listens for what Fabric says of servers from now on. A sandbox's server is crashed on purpose when
     * {@link #serverToCrash} names it, at the start of one of its ticks, as a mod's handler would. A server
     * that starts beside a sandbox in charge while {@link #crashTheNextBeside} is set is made not to start
     * at all: that is what Xaero's minimimap and world map do, whose library throws "Multiple servers
     * running at once is not supported!" (run 327). And every sandbox server is counted when the mods are
     * told that it is stopping and that it is stopped.
     */
    private void listenToServers() {
        if (listeningToServers) {
            return;
        }
        listeningToServers = true;
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            SandboxSession inUse = SandboxSession.current();
            if (crashTheNextBeside && inUse != null && inUse.inCharge() && inUse.server() != server) {
                crashedBeside = server;
                throw new IllegalStateException("Self-test: this installation does not take two servers at once");
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> toldOfTheEnd(server)[0].incrementAndGet());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> toldOfTheEnd(server)[1].incrementAndGet());
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (server == serverToCrash) {
                serverToCrash = null;
                throw new IllegalStateException("Self-test: a crash of the sandbox's server on purpose");
            }
        });
    }

    private AtomicInteger[] toldOfTheEnd(MinecraftServer server) {
        return toldOfTheEnd.computeIfAbsent(server, key -> new AtomicInteger[] { new AtomicInteger(), new AtomicInteger() });
    }

    /** Says whether the mods were told once that {@code server} is stopping and once that it is stopped; for the self-test's checks. */
    private String theEndTold(MinecraftServer server) {
        AtomicInteger[] told = toldOfTheEnd.get(server);
        return told == null ? "never" : "stopping " + told[0].get() + " time(s), stopped " + told[1].get() + " time(s)";
    }

    /**
     * The part SERVER_CRASH, one tick. The server of the sandbox in charge crashes: a mod's handler throws
     * at the start of one of its ticks. Vanilla would hand the report to the client, which would crash too,
     * and write it into the game's crash-reports folder. Here the player is to go back to the real world by
     * themselves, with the connection to the real server as it was and nothing left behind: the server's
     * thread ended, its world gone, no report in the game's folder. What the mods made for that server is
     * unmade: they are told that it is stopping and that it is stopped, as for any server. Then the
     * sandbox is to work as before.
     */
    private Stage serverCrash(Minecraft mc, SelfTestRun run) {
        crashTicks++;
        switch (crash) {
            case ENTERING -> {
                if (crashTicks == 1) {
                    listenToServers();
                    crashReportsBefore = filesInCrashReports();
                }
                SandboxSession ready = SandboxSession.parked();
                if (ready == null || !ready.isReady()) {
                    if (crashTicks < READY_WAIT_TICKS) {
                        return this;
                    }
                    run.check("crash-enters", false, "no sandbox was made ready in " + crashTicks + " ticks: "
                            + (ready == null ? "none is being made" : "one is, and its server is "
                            + (ready.server() == null ? "not started yet" : "started")));
                }
                whereCrashed = mc.player.position();
                yawCrashed = mc.player.getYRot();
                pitchCrashed = mc.player.getXRot();
                SandboxManager.enter();
                crash = Crash.IN;
                crashTicks = 0;
            }
            case IN -> {
                SandboxSession session = SandboxSession.current();
                if (session == null || !session.entryReady()) {
                    if (crashTicks < COLLISION_WAIT_TICKS) {
                        return this;
                    }
                    run.check("crash-enters", false, "nothing is in charge " + crashTicks + " ticks after the key: " + SandboxSession.lastFailure());
                }
                requireInSandbox(mc, run);
                if (crashTicks < CRASH_AFTER_TICKS) {
                    return this;
                }
                run.check("crash-enters", true, "the sandbox is in charge " + session.inChargeAfterMillis() + " ms after the key, and is "
                        + crashTicks + " ticks later, " + sandboxServersRunning() + " sandbox server(s) running");
                crashedServer = session.server();
                run.expectedError(CRASH_WHILE_IN_IT);
                // From the next tick of that server on, its tick loop ends on an exception, as on a mod's.
                serverToCrash = crashedServer;
                crash = Crash.AFTER;
                crashTicks = 0;
            }
            case AFTER -> {
                if (SandboxManager.state() != SandboxManager.State.IDLE || mc.screen != null) {
                    if (crashTicks < CRASH_BACK_TICKS) {
                        return this;
                    }
                    run.check("back-after-the-crash", false, "the player is not back in the real world " + crashTicks
                            + " ticks after the sandbox's server crashed: state=" + SandboxManager.state() + ", screen=" + mc.screen
                            + ", failure=" + SandboxSession.lastFailure());
                }
                run.check("back-after-the-crash", true, "back in the real world " + crashTicks
                        + " ticks after the sandbox's server crashed; the failure noted: " + SandboxSession.lastFailure());
                List<GuiMessage> chat = ((ChatComponentAccessor) (Object) mc.gui.getChat()).oleland$allMessages();
                // The chat keeps its newest line first.
                String newest = chat.isEmpty() ? "" : chat.get(0).content().getString();
                String told = Component.translatable("oleland.message.local_connection_lost",
                        Component.translatable("oleland.message.sandbox_server_crashed")).getString();
                run.check("crash-told-to-the-player", newest.equals(told), "the newest line of the chat is '" + newest + "'");
                run.check("real-world-after-the-crash", mc.level == realLevel && mc.player == realPlayer && mc.getConnection() == realListener
                        && realListener.getConnection().isConnected(), "level is the real one=" + (mc.level == realLevel) + ", player="
                        + (mc.player == realPlayer) + ", listener is the real one=" + (mc.getConnection() == realListener) + ", connected="
                        + realListener.getConnection().isConnected());
                boolean there = mc.player.position().distanceTo(whereCrashed) < 1.0e-6 && Math.abs(mc.player.getYRot() - yawCrashed) < 1.0e-6
                        && Math.abs(mc.player.getXRot() - pitchCrashed) < 1.0e-6;
                run.check("back-at-the-body-after-the-crash", there, "the player was at " + whereCrashed + " looking " + yawCrashed + "° / "
                        + pitchCrashed + "° as the key came, and is at " + mc.player.position() + " looking " + mc.player.getYRot() + "° / "
                        + mc.player.getXRot() + "°");
                BlockState gold = mc.level.getBlockState(markers.get(0).pos());
                BlockState diamond = mc.level.getBlockState(markers.get(1).pos());
                BlockState above = mc.level.getBlockState(markers.get(2).pos().above());
                run.check("world-unchanged-by-the-crash", gold.is(Blocks.GOLD_BLOCK) && diamond.is(Blocks.DIAMOND_BLOCK) && above.isAir(),
                        "gold marker: " + gold + ", diamond marker: " + diamond + ", above the emerald marker: " + above);
                crash = Crash.AFTER_GONE;
                crashTicks = 0;
            }
            case AFTER_GONE -> {
                boolean ended = crashedServer.isShutdown();
                if (!ended && crashTicks < CRASH_GONE_TICKS) {
                    return this;
                }
                run.check("crashed-server-ended", ended, ended ? "the crashed server's thread has ended " + crashTicks
                        + " ticks after the crash" : "the crashed server's thread is alive " + crashTicks + " ticks after the crash");
                Path directory = crashedServer.directory();
                boolean gone = !Files.exists(directory);
                if (!gone && crashTicks < CRASH_GONE_TICKS) {
                    return this;
                }
                run.check("crashed-world-removed", gone, gone ? "the crashed server's world is gone " + crashTicks + " ticks after the crash"
                        : "the crashed server's world is still at " + directory + " " + crashTicks + " ticks after the crash");
                run.check("mods-told-of-the-end", "stopping 1 time(s), stopped 1 time(s)".equals(theEndTold(crashedServer)),
                        "for the crashed server the mods were told " + theEndTold(crashedServer));
                int reports = filesInCrashReports();
                run.check("no-crash-report-in-the-game", reports == crashReportsBefore, "the game's crash-reports folder holds " + reports
                        + " file(s), as it did before: " + crashReportsBefore);
                // The launcher leaves the line out of the log's errors as expected, see SelfTestRun.expectedError: that it is
                // there at all is looked for here.
                String log;
                try {
                    log = Files.readString(mc.gameDirectory.toPath().resolve("logs").resolve("latest.log"));
                } catch (IOException failure) {
                    log = "";
                }
                boolean said = log.contains(CRASH_WHILE_IN_IT);
                run.check("crash-said-in-the-log", said, "the client's log " + (said ? "has" : "has not") + " what Oleland says of a crash of the sandbox's"
                        + " server with the player in it");
                crash = Crash.AGAIN;
                crashTicks = 0;
            }
            case AGAIN -> {
                SandboxSession ready = SandboxSession.parked();
                if (!SandboxManager.isActive() && SandboxSession.current() == null && (ready == null || !ready.isReady())) {
                    if (crashTicks < TURNS_READY_TICKS) {
                        return this;
                    }
                    run.check("made-ready-after-the-crash", false, "no sandbox was made ready " + crashTicks
                            + " ticks after the crashed server's world was gone: " + (ready == null ? "none is being made" : "one is being made"));
                }
                if (!SandboxManager.isActive() && SandboxSession.current() == null) {
                    run.check("made-ready-after-the-crash", true, "another sandbox is made ready " + crashTicks
                            + " ticks after the crashed server's world was gone");
                    againInChargeSaid = false;
                    SandboxManager.enter();
                    return this;
                }
                SandboxSession session = SandboxSession.current();
                if (session == null || !session.entryReady()) {
                    if (crashTicks < COLLISION_WAIT_TICKS) {
                        return this;
                    }
                    run.check("enters-again-after-the-crash", false, "nothing is in charge " + crashTicks + " ticks after the key: "
                            + SandboxSession.lastFailure());
                }
                requireInSandbox(mc, run);
                if (!againInChargeSaid) {
                    againInChargeSaid = true;
                    run.check("enters-again-after-the-crash", true, "in charge " + session.inChargeAfterMillis()
                            + " ms after the key, in the sandbox made ready after the crash");
                }
                if (crashTicks < CRASH_AFTER_TICKS) {
                    return this;
                }
                SandboxManager.requestReturn();
                crash = Crash.AGAIN_LEFT;
                crashTicks = 0;
            }
            case AGAIN_LEFT -> {
                if (SandboxManager.state() != SandboxManager.State.IDLE && crashTicks < COLLISION_WAIT_TICKS) {
                    return this;
                }
                run.check("leaves-again-after-the-crash", SandboxManager.state() == SandboxManager.State.IDLE && mc.screen == null,
                        "state=" + SandboxManager.state() + ", screen=" + mc.screen + ", " + crashTicks + " ticks after leaving was asked for");
                return advance(Part.ONE_AT_A_TIME);
            }
        }
        return this;
    }

    /**
     * Looks, once a tick of the part ONE_AT_A_TIME from the first leaving on, whether two servers of
     * sandboxes are running at once, and whether the server of the sandbox made ready after a leaving was
     * started before the one before it had ended. What is seen is kept for the checks.
     */
    private void lookForTwoBeside() {
        int running = sandboxServersRunning();
        SandboxSession next = SandboxSession.parked();
        if (running > 1) {
            twoSeen = true;
            twoSeenDetail = running + " sandbox servers are running after the first leaving in this part, the next one's server "
                    + (next == null ? "?" : next.server() == null ? "not started" : "started");
        }
        if (!turnsServer.isShutdown() && next != null && next.server() != null) {
            startedBeforeTheEnd = true;
        }
        if (turnsServer.isShutdown() && readyAfterTheEndTicks < 0) {
            readyAfterTheEndTicks = Math.max(1, turnsTicks);
        }
    }

    /**
     * The part ONE_AT_A_TIME, one tick. With ninety-three mods, among them Xaero's minimap and world map,
     * no sandbox made ready beside one in charge ever came to anything: a second server starting made
     * Xaero's library throw "Multiple servers running at once is not supported!" (run 327), three came to
     * nothing, and none was made ready again for that server. A sandbox is entered, and the next one's
     * server is made not to start beside it in the same way. That is to be found out at once, from then on
     * no server is to be started beside another's, and the next one is still made ready soon after
     * leaving: its world's data is loaded meanwhile, and only its server waits for the one in charge to end.
     */
    private Stage oneAtATime(Minecraft mc, SelfTestRun run) {
        turnsTicks++;
        switch (turns) {
            case ENTERING -> {
                if (turnsTicks == 1) {
                    listenToServers();
                    crashReportsBefore = filesInCrashReports();
                    failureBeforeTurns = SandboxSession.lastFailure();
                    turnsAlreadyEnforced = SandboxSession.oneServerAtATime();
                    run.check("two-servers-taken-so-far", true, "the servers of sandboxes are "
                            + (turnsAlreadyEnforced ? "already started only one beside the other (one server at a time is the default)"
                                    : "not yet started only one beside the other; the next server is made not to start"));
                }
                SandboxSession ready = SandboxSession.parked();
                if (ready == null || !ready.isReady()) {
                    if (turnsTicks < READY_WAIT_TICKS) {
                        return this;
                    }
                    run.check("turns-enters", false, "no sandbox was made ready in " + turnsTicks + " ticks");
                }
                if (!turnsAlreadyEnforced) {
                    crashTheNextBeside = true;
                }
                SandboxManager.enter();
                turns = Turns.BESIDE;
                turnsTicks = 0;
            }
            case BESIDE -> {
                SandboxSession session = SandboxSession.current();
                if (session == null || !session.entryReady()) {
                    if (turnsTicks < COLLISION_WAIT_TICKS) {
                        return this;
                    }
                    run.check("turns-enters", false, "nothing is in charge " + turnsTicks + " ticks after the key: " + SandboxSession.lastFailure());
                }
                requireInSandbox(mc, run);
                if (!turnsInChargeSaid) {
                    turnsInChargeSaid = true;
                    run.check("turns-enters", true, "the sandbox is in charge " + session.inChargeAfterMillis() + " ms after the key");
                }
                MinecraftServer beside = crashedBeside;
                if (turnsAlreadyEnforced) {
                    run.check("one-at-a-time-found", SandboxSession.oneServerAtATime() && beside == null
                                    && sandboxServersRunning() == 1,
                            "one server at a time was in force before the sandbox was entered, so none was started beside the one in charge; "
                                    + sandboxServersRunning() + " sandbox server(s) running; the failure noted: "
                                    + SandboxSession.lastParkingFailure());
                } else {
                    if (!SandboxSession.oneServerAtATime()) {
                        if (turnsTicks < TURNS_FOUND_TICKS) {
                            return this;
                        }
                        run.check("one-at-a-time-found", false, "a server " + (beside == null ? "was never started" : "was started and made not to start")
                                + " beside the sandbox in charge, and " + turnsTicks + " ticks after the key the servers are still started one beside the other; the failure noted: "
                                + SandboxSession.lastParkingFailure());
                    }
                    run.check("one-at-a-time-found", true, "a server was started beside the sandbox in charge and made not to start; "
                            + turnsTicks + " ticks after the key it is said that from now on no server of a sandbox is started beside another's; the failure noted: "
                            + SandboxSession.lastParkingFailure());
                    crashTheNextBeside = false;
                }
                run.check("undisturbed-by-the-next", SandboxManager.state() == SandboxManager.State.ACTIVE && mc.screen == null
                        && SandboxSession.lastFailure() == failureBeforeTurns, "state=" + SandboxManager.state() + ", screen=" + mc.screen
                        + ", the failure noted: " + SandboxSession.lastFailure());
                if (beside != null) {
                    if (!beside.isShutdown() && turnsTicks < TURNS_FOUND_TICKS) {
                        return this;
                    }
                    run.check("server-beside-ended", beside.isShutdown(), "the server made not to start has " + (beside.isShutdown() ? "ended" : "its thread alive")
                            + " " + turnsTicks + " ticks after the key");
                } else {
                    run.check("server-beside-ended", true, "no server was started beside the one in charge");
                }
                int reports = filesInCrashReports();
                run.check("no-crash-report-in-the-game", reports == crashReportsBefore, "the game's crash-reports folder holds " + reports
                        + " file(s), as it did before: " + crashReportsBefore);
                run.check("mods-told-of-the-end", beside == null || "stopping 1 time(s), stopped 1 time(s)".equals(theEndTold(beside)),
                        beside == null ? "no server was started beside the one in charge to be told of its end"
                                : "for the server made not to start the mods were told " + theEndTold(beside));
                SandboxSession nextReady = SandboxSession.parked();
                startedBeside = nextReady != null && nextReady.server() != null;
                turnsServer = session.server();
                SandboxManager.requestReturn();
                turns = Turns.LEFT;
                turnsTicks = 0;
                readyAfterLeavingTicks = -1;
                readyAfterTheEndTicks = -1;
                startedBeforeTheEnd = false;
            }
            case LEFT -> {
                lookForTwoBeside();
                SandboxSession next = SandboxSession.parked();
                boolean ready = next != null && next.isReady();
                if (ready && readyAfterLeavingTicks < 0) {
                    readyAfterLeavingTicks = turnsTicks;
                }
                if (!ready && turnsTicks < TURNS_READY_TICKS) {
                    return this;
                }
                run.check("next-ready-after-leaving", ready, ready ? "the next sandbox is ready " + turnsTicks + " ticks after leaving was asked for; the one before had ended by tick "
                        + readyAfterTheEndTicks
                        : "no sandbox is ready " + turnsTicks + " ticks after leaving was asked for: "
                        + (next == null ? "none is being made" : "the one being made is " + (next.server() == null ? "waiting for the way to be clear" : "logging in")));
                run.check("the-nexts-server-waited", !startedBeside && !startedBeforeTheEnd, startedBeside
                        ? "the server of the next sandbox was started before the leaving"
                        : startedBeforeTheEnd ? "the server of the next sandbox was started before the one before it had ended"
                                : "the next sandbox's server was not started before the leaving, nor before the one before it had ended");
                SandboxManager.enter();
                turns = Turns.IN_AGAIN;
                turnsTicks = 0;
            }
            case IN_AGAIN -> {
                SandboxSession session = SandboxSession.current();
                if (session == null || !session.entryReady()) {
                    if (turnsTicks < COLLISION_WAIT_TICKS) {
                        return this;
                    }
                    run.check("comes-straight-back", false, "nothing is in charge " + turnsTicks + " ticks after the key: " + SandboxSession.lastFailure());
                }
                requireInSandbox(mc, run);
                if (turnsTicks == 1) {
                    run.check("comes-straight-back", session.inChargeAfterMillis() <= 300, "in charge " + session.inChargeAfterMillis()
                            + " ms after the key, with the sandbox made ready after the leaving");
                }
                lookForTwoBeside();
                if (turnsTicks < TURNS_LONG_TICKS) {
                    // Stayed in for much longer still, and meanwhile the next one's server is not started, however long the player stays.
                    if (turnsTicks == TURNS_BESIDE_TICKS) {
                        SandboxSession next = SandboxSession.parked();
                        int running = sandboxServersRunning();
                        run.check("one-being-made-beside", next != null, next == null ? "no sandbox is being made ready " + turnsTicks
                                + " ticks after the sandbox took charge" : "a sandbox is being made ready beside the one in charge, its server "
                                + (next.server() == null ? "not started" : "started"));
                        run.check("one-server-at-a-time", !twoSeen && running == 1 && next != null && next.server() == null, twoSeen ? twoSeenDetail
                                : running + " sandbox server(s) running " + turnsTicks + " ticks after the key, and the next one's server "
                                + (next == null ? "?" : next.server() == null ? "not started: it waits for this one to end" : "started beside it"));
                    }
                    return this;
                }
                SandboxSession next = SandboxSession.parked();
                run.check("still-one-server-later", !twoSeen && sandboxServersRunning() == 1 && next != null && next.server() == null, twoSeen ? twoSeenDetail
                        : "the sandbox is in charge " + turnsTicks + " ticks after the key, " + sandboxServersRunning() + " sandbox server(s) running, and the next one's server "
                        + (next == null ? "?" : next.server() == null ? "not started: it waits for this one to end" : "started beside it"));
                turnsServer = session.server();
                SandboxManager.requestReturn();
                turns = Turns.LAST;
                turnsTicks = 0;
                readyAfterLeavingTicks = -1;
                readyAfterTheEndTicks = -1;
            }
            case LAST -> {
                lookForTwoBeside();
                SandboxSession next = SandboxSession.parked();
                boolean ready = next != null && next.isReady();
                if (ready && readyAfterLeavingTicks < 0) {
                    readyAfterLeavingTicks = turnsTicks;
                }
                if (!ready && turnsTicks < TURNS_READY_TICKS) {
                    return this;
                }
                run.check("ready-after-leaving-again", ready, ready ? "the next sandbox is ready " + turnsTicks + " ticks after leaving was asked for; the one before had ended by tick "
                        + readyAfterTheEndTicks : "no sandbox is ready " + turnsTicks + " ticks after leaving was asked for");
                run.check("never-two-servers", !twoSeen, twoSeen ? twoSeenDetail : "from the first leaving in this part on, never two servers of sandboxes at once");
                thirdInChargeSaid = false;
                SandboxManager.enter();
                turns = Turns.LAST_IN;
                turnsTicks = 0;
            }
            case LAST_IN -> {
                SandboxSession session = SandboxSession.current();
                if (session == null || !session.entryReady()) {
                    if (turnsTicks < COLLISION_WAIT_TICKS) {
                        return this;
                    }
                    run.check("in-a-third-time", false, "nothing is in charge " + turnsTicks + " ticks after the key: " + SandboxSession.lastFailure());
                }
                requireInSandbox(mc, run);
                if (!thirdInChargeSaid) {
                    thirdInChargeSaid = true;
                    run.check("in-a-third-time", session.inChargeAfterMillis() <= 300, "in charge " + session.inChargeAfterMillis()
                            + " ms after the key, with the sandbox made ready after the second leaving");
                }
                if (turnsTicks < CRASH_AFTER_TICKS) {
                    return this;
                }
                SandboxManager.requestReturn();
                turns = Turns.LAST_LEFT;
                turnsTicks = 0;
            }
            case LAST_LEFT -> {
                if (SandboxManager.state() != SandboxManager.State.IDLE && turnsTicks < COLLISION_WAIT_TICKS) {
                    return this;
                }
                run.check("leaves-a-third-time", SandboxManager.state() == SandboxManager.State.IDLE && mc.screen == null,
                        "state=" + SandboxManager.state() + ", screen=" + mc.screen + ", " + turnsTicks + " ticks after leaving was asked for");
                return sandboxesDone(run);
            }
        }
        return this;
    }

    private Stage advance(Part next) {
        part = next;
        partTicks = 0;
        if (next == Part.TURN) {
            jumpTicks = 0;
            flyingRefusalChecked = false;
        }
        return this;
    }

    /** The player's horizontal angle for an iteration: turned further each time, and not wrapped. */
    private static float yawFor(int iteration) {
        return -150.0f + iteration * 75.0f;
    }

    /** The player's vertical angle for an iteration, looking down and up in turn. */
    private static float pitchFor(int iteration) {
        return (iteration % 5 - 2) * 30.0f;
    }

    private long frameLimit() {
        return iteration == 1 ? FIRST_FRAME_LIMIT_MILLIS : FRAME_LIMIT_MILLIS;
    }

    private String tag() {
        return "#" + iteration;
    }

    private void takeBaseline(Minecraft mc, SelfTestRun run) {
        realLevel = mc.level;
        realPlayer = mc.player;
        realMode = mc.gameMode;
        realModeType = mc.gameMode.getPlayerMode();
        realListener = mc.getConnection();
        tagBefore = BuiltInRegistries.BLOCK.getOrThrow(BlockTags.MINEABLE_WITH_PICKAXE);
        dimensionTypeBefore = mc.level.dimensionType();
        registriesBefore = mc.level.registryAccess();
        threadsBefore = threadNames();
        for(Thread thread:Thread.getAllStackTraces().keySet()){
            if(thread instanceof java.util.concurrent.ForkJoinWorkerThread worker
                    &&worker.getPool()!=java.util.concurrent.ForkJoinPool.commonPool()
                    &&!worker.getPool().isShutdown())preexistingJoinPools.add(worker.getPool());
        }
        run.note("actual pre-entry ForkJoin pools: "+preexistingJoinPools.stream()
                .map(pool->System.identityHashCode(pool)+": parallelism "+pool.getParallelism()).toList());
        run.note("baseline: position " + mc.player.position() + " in " + mc.player.blockPosition() + ", " + count(threadsBefore) + " threads, game mode "
                + realModeType);
        checkInputOut(mc, run, "at the start");
        JoinWorld.requireAlone(mc, run, "alone-in-the-world" + tag());
        SelfTest.strikeForwardKeyLater("keys-kept-out" + tag());
        // Read from where the game's classes are loaded from: that takes a moment, and the take-over is
        // not the time for it.
        checkRoutes(mc, run);
    }

    /** Whoever is at the computer must have no hold on the player, see SelfTest.keepInputOut. */
    private static void checkInputOut(Minecraft mc, SelfTestRun run, String when) {
        boolean out = !mc.isWindowActive() && !mc.mouseHandler.isMouseGrabbed();
        run.check("input-kept-out-" + when, out, "window counted as in front=" + mc.isWindowActive()
                + ", mouse grabbed=" + mc.mouseHandler.isMouseGrabbed());
    }

    /** What the player has, slot by slot, as copies. */
    private static List<ItemStack> inventoryOf(LocalPlayer player) {
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            items.add(player.getInventory().getItem(i).copy());
        }
        return items;
    }

    /** Which slots of the inventory are not what they were, and the selected slot if it is not; empty when all is as it was. */
    private String whatChangedInTheInventory(LocalPlayer player) {
        String said = "";
        for (int i = 0; i < inventoryBefore.size(); i++) {
            ItemStack now = player.getInventory().getItem(i);
            if (!ItemStack.isSameItemSameComponents(now, inventoryBefore.get(i)) || now.getCount() != inventoryBefore.get(i).getCount()) {
                said += "; slot " + i + " holds " + now + ", before " + inventoryBefore.get(i);
            }
        }
        if (player.getInventory().getSelectedSlot() != selectedBefore) {
            said += "; the selected slot is " + player.getInventory().getSelectedSlot() + ", before " + selectedBefore;
        }
        return said;
    }

    private static boolean sameInventory(LocalPlayer player, List<ItemStack> before) {
        for (int i = 0; i < before.size(); i++) {
            if (!ItemStack.isSameItemSameComponents(player.getInventory().getItem(i), before.get(i))
                    || player.getInventory().getItem(i).getCount() != before.get(i).getCount()) {
                return false;
            }
        }
        return true;
    }

    /** Where the server of the sandbox has its one player; it has none, or is gone, when this throws. */
    private static Vec3 thePlayersPosition(SandboxServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.size() != 1) {
            throw new IllegalStateException("the sandbox's server has " + players.size() + " player(s)");
        }
        return players.get(0).position();
    }

    /**
     * A reading of the sandbox's server, taken on its own thread. The client's thread asks and goes on:
     * it never waits, for the server may be busy for a moment, and the test is to measure the game and
     * not its own waiting.
     */
    private static final class ServerReading<T> {
        /** Ticks after asking at which the server's thread is looked at when it has not answered yet. */
        private static final int[] LOOK_AFTER = {3, 10, 30};

        private CompletableFuture<T> pending;
        private SandboxServer asked;
        private int askedAt;
        private int waits;

        /** Asks, unless an answer is already on its way. */
        void ask(SandboxServer server, Supplier<T> read) {
            if (pending != null) {
                return;
            }
            // The server's thread completes this very future, and not whatever the field holds by then.
            CompletableFuture<T> answer = new CompletableFuture<>();
            pending = answer;
            asked = server;
            askedAt = server.getTickCount();
            waits = 0;
            server.execute(() -> {
                try {
                    answer.complete(read.get());
                } catch (Throwable failure) {
                    answer.completeExceptionally(failure);
                }
            });
        }

        /**
         * The answer if it has come by now, else {@code null}. It stays until it is {@link #take taken},
         * so that two readings asked together are looked at until both have come. A server that goes on
         * ticking answers within a tick or two; one that does not is looked at, and what its thread
         * does is written to the log.
         */
        T peek() {
            CompletableFuture<T> answer = pending;
            if (answer == null) {
                return null;
            }
            if (!answer.isDone()) {
                waits++;
                for (int after : LOOK_AFTER) {
                    if (waits == after) {
                        OlelandClient.LOGGER.warn("A reading asked at tick " + askedAt + " of the sandbox's server has not been answered "
                                + waits + " ticks later; the server is at tick " + asked.getTickCount() + ", its thread:\n"
                                + whereItsThreadIs(asked));
                    }
                }
                return null;
            }
            if (answer.isCompletedExceptionally()) {
                throw new IllegalStateException("the sandbox's server did not answer: " + answer.exceptionNow());
            }
            return answer.getNow(null);
        }

        /** The answer, see {@link #peek}. Taking it ends the reading, be the answer {@code null} or not: the next is asked for anew. */
        T take() {
            CompletableFuture<T> answer = pending;
            T value = peek();
            if (answer != null && answer.isDone()) {
                pending = null;
            }
            return value;
        }
    }

    /** What the thread of the sandbox's server is doing, and what it waits for if it waits. */
    private static String whereItsThreadIs(SandboxServer server) {
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(server.getRunningThread().threadId(), 40);
        return info == null ? "gone" : info.toString();
    }

    /** What the renderer has drawn, by chunk section: the mesh objects themselves. */
    private static Map<Long, SectionMesh> meshesOf(Minecraft mc) {
        Map<Long, SectionMesh> meshes = new HashMap<>();
        for (RenderSection section : ((LevelRendererAccessor) mc.levelRenderer).oleland$viewArea().sections) {
            if (section != null && section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED) {
                meshes.put(section.getSectionNode(), section.getSectionMesh());
            }
        }
        return meshes;
    }

    /** The first of the sections that were drawn in {@code before} and are drawn from another mesh now, as text. */
    private static String redrawnWhich(Map<Long, SectionMesh> before, Minecraft mc) {
        List<String> which = new ArrayList<>();
        for (RenderSection section : ((LevelRendererAccessor) mc.levelRenderer).oleland$viewArea().sections) {
            if (section != null && which.size() < 12 && section.getSectionMesh() != CompiledSectionMesh.UNCOMPILED
                    && before.get(section.getSectionNode()) != section.getSectionMesh()) {
                long node = section.getSectionNode();
                which.add(SectionPos.x(node) + " " + SectionPos.y(node) + " " + SectionPos.z(node));
            }
        }
        return which.toString();
    }

    /** How many sections that were drawn in {@code before} are drawn from another mesh now, or are not drawn at all. */
    private static int redrawnSince(Map<Long, SectionMesh> before, Minecraft mc) {
        int redrawn = 0;
        for (RenderSection section : ((LevelRendererAccessor) mc.levelRenderer).oleland$viewArea().sections) {
            if (section == null) {
                continue;
            }
            SectionMesh mesh = section.getSectionMesh();
            if (mesh == CompiledSectionMesh.UNCOMPILED ? before.containsKey(section.getSectionNode())
                    : before.get(section.getSectionNode()) != mesh) {
                redrawn++;
            }
        }
        return redrawn;
    }

    /** The sections the renderer draws: those in its list of what to draw whose mesh has something to draw. */
    private static Set<Long> drawnSections(Minecraft mc) {
        Set<Long> drawn = new HashSet<>();
        for (RenderSection section : mc.levelRenderer.getVisibleSections()) {
            if (section.getSectionMesh().hasRenderableLayers()) {
                drawn.add(section.getSectionNode());
            }
        }
        return drawn;
    }

    /** Sections by coordinates, the first dozen of them, as text. */
    private static String sections(Set<Long> sections) {
        StringBuilder text = new StringBuilder("[");
        for (long node : sections) {
            if (text.length() > 200) {
                text.append("...");
                break;
            }
            if (text.length() > 1) {
                text.append(", ");
            }
            text.append(SectionPos.x(node)).append(' ').append(SectionPos.y(node)).append(' ').append(SectionPos.z(node));
        }
        return text.append(']').toString();
    }

    /** What counts as a few sections drawn again: a handful, or a twentieth, whichever is more. */
    private int fewRedrawn() {
        return Math.max(FEW_REDRAWN, meshesBefore.size() / TWENTIETH);
    }

    /** Whether nothing in the world is being drawn again and no light of it is waiting to be applied. */
    private static boolean worldIsStill(Minecraft mc) {
        return mc.levelRenderer.getSectionRenderDispatcher().isQueueEmpty()
                && ((ClientLevelAccessor) mc.level).oleland$lightUpdates().isEmpty()
                && !mc.level.getChunkSource().getLightEngine().hasLightWork()
                // Nor while the server is still sending what lies within view: a person does not build on
                // ground that is not there yet, and the snapshot can only have what the client has.
                && notShownYet(mc, ((OptionsAccessor) mc.options).oleland$serverRenderDistance(), null) == 0;
    }

    /**
     * How many chunks the server shows the player. What it shows is a circle in 1.21.11,
     * {@code ChunkTrackingView.isWithinDistance}: a chunk a good way off the centre counts as one closer on
     * each axis.
     */
    private static int chunksTheServerShows(int sees) {
        int shown = 0;
        for (int dx = -sees; dx <= sees; dx++) {
            for (int dz = -sees; dz <= sees; dz++) {
                if (ChunkTrackingView.isWithinDistance(dx, dz, 0, 0, sees, false)) {
                    shown++;
                }
            }
        }
        return shown;
    }

    /**
     * How many of the chunks the server shows the player the client does not have yet, and, into
     * {@code where}, where the first ones of those are, as "east/south" from the player's chunk.
     */
    private static int notShownYet(Minecraft mc, int sees, List<String> where) {
        ClientChunkCache cache = mc.level.getChunkSource();
        int centreX = mc.player.getBlockX() >> 4;
        int centreZ = mc.player.getBlockZ() >> 4;
        int without = 0;
        for (int dx = -sees; dx <= sees; dx++) {
            for (int dz = -sees; dz <= sees; dz++) {
                if (!ChunkTrackingView.isWithinDistance(centreX + dx, centreZ + dz, centreX, centreZ, sees, false)) {
                    continue;
                }
                LevelChunk chunk = cache.getChunk(centreX + dx, centreZ + dz, ChunkStatus.FULL, false);
                if (chunk == null || chunk.isEmpty()) {
                    without++;
                    if (where != null && where.size() < 12) {
                        where.add(dx + "/" + dz);
                    }
                }
            }
        }
        return without;
    }

    private static long elapsedMillis(long fromNanos) {
        return (System.nanoTime() - fromNanos) / 1_000_000L;
    }

    /** How many threads there are per name. */
    private static Map<String, Integer> threadNames() {
        Map<String, Integer> names = new TreeMap<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            names.merge(thread.getName(), 1, Integer::sum);
        }
        return names;
    }

    private static int count(Map<String, Integer> threads) {
        int count = 0;
        for (int number : threads.values()) {
            count += number;
        }
        return count;
    }

    /** How many of the threads have a name that starts with one of {@code prefixes}. */
    private static int countNamed(Map<String, Integer> threads, List<String> prefixes) {
        int count = 0;
        for (Map.Entry<String, Integer> entry : threads.entrySet()) {
            if (prefixes.stream().anyMatch(entry.getKey()::startsWith)) {
                count += entry.getValue();
            }
        }
        return count;
    }

    /** The threads {@code names} has on top of {@code base}, and those {@code base} has on top of it. */
    private static String difference(Map<String, Integer> names, Map<String, Integer> base) {
        Map<String, Integer> difference = new TreeMap<>(names);
        base.forEach((name, number) -> difference.merge(name, -number, Integer::sum));
        List<String> parts = new ArrayList<>();
        difference.forEach((name, number) -> {
            if (number != 0) {
                parts.add(name + (number > 0 ? " +" : " ") + number);
            }
        });
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    /** Ends the scenario if the sandbox was left early, for example because its server crashed. */
    private void requireInSandbox(Minecraft mc, SelfTestRun run) {
        if (!SandboxManager.isActive() || SandboxSession.current() == null || !SandboxSession.current().inCharge()) {
            run.check("stays-in-sandbox" + tag(), false, "left the sandbox on its own: level=" + mc.level + ", screen=" + mc.screen
                    + ", failure=" + SandboxSession.lastFailure());
        }
    }

    private void requestTime(Minecraft mc, SelfTestRun run) {
        // At least 5000 ticks away from the current time, so the check cannot pass on the old value.
        long current = mc.level.getDayTime();
        timeTarget = ((current / TIME_TOLERANCE_TICKS + 60L) * TIME_TOLERANCE_TICKS) % DAY_LENGTH_TICKS;
        run.note("requesting day time " + timeTarget + " from the real server (currently " + current + ")");
        mc.player.connection.sendCommand("time set " + timeTarget);
    }
}
