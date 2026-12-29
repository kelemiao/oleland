package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.ViaCushions;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import io.netty.buffer.Unpooled;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundSetStructureBlockPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.block.state.properties.StructureMode;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * A sandbox made ready, taken, left, and the next one taken and left, on a server that has not got tags
 * the vanilla world is read against, in a game that no launcher started: for a release jar, which is to
 * be tried as a player runs it and not only in the development client. The first jar given to a player
 * could not make a sandbox on their server, and no run in the development client had shown it; and the
 * first jar that made the next sandbox ready while one was in use had it come to nothing with the
 * player's own mods (run 327: Xaero's library throws as a second server starts), which showed only once
 * the sandbox was stayed in long enough for that to begin, see {@link #FIRST_STAY_TICKS}.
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
    private final it.unimi.dsi.fastutil.longs.LongSet boundary = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    private volatile String cushionResult;
    private ItemStack viaItem;
    private final java.util.Map<Integer, DyeColor> viaSeats = new java.util.HashMap<>();
    private volatile String viaResult;
    private int proxySeat = -1;
    private static final boolean LIMITED = "limited-proxy".equals(System.getProperty("oleland.selftest.viaSeat", ""));
    private volatile String limitedCapture;
    // Only set in the explicit three-process fixture, using the source UUID independently
    // attested by the native backend. A real game's ordinary displays are never classified.
    private static final String DISPLAY_MARK = "local display isolation fixture";
    private int displayId;
    private java.util.UUID displayUuid;
    private Vec3 displayPos;
    private net.minecraft.network.chat.Component displayText;
    private byte displayOpacity, displayFlags;
    private int displayWidth, displayBackground;
    private volatile boolean displayEdited;
    private boolean activeDisplayMatched;
    private String activeDisplayDetail="no close-range native client sample";
    private int nearbyDisplaySampleCount;
    private int matchedDisplayTick=-1;
    private String displayFields(Entity e) {
        if(e==null)return "no visible entity; wanted id="+displayId+" uuid="+displayUuid;
        if(!(e instanceof net.minecraft.world.entity.Display.TextDisplay d))
            return "visible entity id="+e.getId()+" uuid="+e.getUUID()+" nativeType="+BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        // Do not log arbitrary user text: this fixture checks a single known generated marker.
        return "id="+d.getId()+" uuidMatches="+d.getUUID().equals(displayUuid)+" pos="+d.position()
                +" sourcePos="+displayPos+" textLength="+d.getText().getString().length()
                +" textOriginal="+displayText.equals(d.getText())+" textIsLocalMarker="+DISPLAY_MARK.equals(d.getText().getString())
                +" opacity="+d.getTextOpacity()+"/"+displayOpacity+" width="+d.getLineWidth()+"/"+displayWidth
                +" bg="+d.getBackgroundColor()+"/"+displayBackground+" flags="+d.getFlags()+"/"+displayFlags;
    }
    private boolean rememberSourceDisplay(Minecraft mc) {
        var wanted = java.util.UUID.fromString(System.getProperty("oleland.selftest.traceProxyUuid"));
        for (var e : mc.level.entitiesForRendering()) {
            if (!wanted.equals(e.getUUID())) continue;
            if (!(e instanceof net.minecraft.world.entity.Display.TextDisplay d)
                    || d.getType()!=EntityType.TEXT_DISPLAY || ViaCushions.seat(d)) return false;
            displayId=d.getId(); displayUuid=d.getUUID(); displayPos=d.position(); displayText=d.getText().copy();
            displayOpacity=d.getTextOpacity(); displayWidth=d.getLineWidth(); displayBackground=d.getBackgroundColor(); displayFlags=d.getFlags();
            return displayPos.distanceToSqr(2.5,-60,0.5)<0.01 && !DISPLAY_MARK.equals(displayText.getString());
        }
        return false;
    }
    private boolean matchingDisplay(Entity e, boolean edited) {
        if (!(e instanceof net.minecraft.world.entity.Display.TextDisplay d) || displayUuid==null || d.getType()!=EntityType.TEXT_DISPLAY || ViaCushions.seat(d)) return false;
        return d.getId()==displayId && d.getUUID().equals(displayUuid) && d.position().distanceToSqr(displayPos)<0.01
                && d.getTextOpacity()==displayOpacity && d.getLineWidth()==displayWidth
                && d.getBackgroundColor()==displayBackground && d.getFlags()==displayFlags
                && (edited ? DISPLAY_MARK.equals(d.getText().getString()) : displayText.equals(d.getText()));
    }
    private void inspectLimitedCapture(SandboxServer local) {
        var level = local.sandboxLevel();
        var id = java.util.UUID.fromString(System.getProperty("oleland.selftest.traceProxyUuid"));
        var byUuid = level.getEntity(id);
        var sourceBox = new AABB(2.1, -60.25, 0.1, 2.9, -59.25, 0.9);
        var nearby = level.getEntities((Entity)null, sourceBox, e -> true);
        boolean loaded = level.hasChunk(0, 0);
        boolean invented = (byUuid != null && ViaCushions.seat(byUuid)) || nearby.stream().anyMatch(ViaCushions::seat);
        if (matchingDisplay(byUuid,false)) {
            var d=(net.minecraft.world.entity.Display.TextDisplay)byUuid;
            d.setText(net.minecraft.network.chat.Component.literal(DISPLAY_MARK));
            displayEdited=matchingDisplay(d,true);
        }
        limitedCapture = "loaded=" + loaded + " fabricatedSeat=" + invented + " uuidType=" + (byUuid == null ? "absent" : BuiltInRegistries.ENTITY_TYPE.getKey(byUuid.getType()))
                + " nearbyTypes=" + nearby.stream().map(e -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString()).toList();
    }
    private final java.util.List<ItemStack> viaBlocks = new java.util.ArrayList<>();
    private volatile int viaBlocksPassed;

    private void tryViaBlocks(SandboxServer local) {
        var level = local.sandboxLevel();
        var player = local.getPlayerList().getPlayers().getFirst();
        var hand = InteractionHand.MAIN_HAND;
        var held = player.getItemInHand(hand);
        var base = player.blockPosition().offset(-2, 2, 0);
        var pos = base.above();
        if (!level.isEmptyBlock(base) || !level.isEmptyBlock(pos)) return;
        try {
            level.setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
            for (var original : viaBlocks) {
                var stack = original.copy();
                player.setItemInHand(hand, stack);
                var hit = new BlockHitResult(Vec3.atCenterOf(base),
                        Direction.UP, base, false);
                stack.useOn(new UseOnContext(player, hand, hit));
                var state = level.getBlockState(pos);
                boolean slab = state.getBlock() instanceof SlabBlock;
                if (slab) {
                    var slabHit = new BlockHitResult(Vec3.atCenterOf(pos),
                            Direction.UP, pos, false);
                    var wood = new ItemStack(Items.WARPED_SLAB);
                    player.setItemInHand(hand, wood);
                    wood.useOn(new UseOnContext(player, hand, slabHit));
                    if (level.getBlockState(pos) != state) continue;
                    player.setItemInHand(hand, stack);
                    stack.useOn(new UseOnContext(player, hand, slabHit));
                    state = level.getBlockState(pos);
                }
                var pick = state.getCloneItemStack(level, pos, false);
                level.removeBlock(pos, false);
                var drops = Block.getDrops(state, level, pos, null, player,
                        new ItemStack(Items.DIAMOND_AXE));
                if (ItemStack.isSameItemSameComponents(original, pick)
                        && drops.size() == 1 && drops.getFirst().getCount() == (slab ? 2 : 1)
                        && ItemStack.isSameItemSameComponents(original, drops.getFirst()))
                    viaBlocksPassed++;
            }
        } finally {
            player.setItemInHand(hand, held);
            level.removeBlock(pos, false);
            level.removeBlock(base, false);
        }
    }

    private void tryCushion(SandboxServer local) {
        var level = local.sandboxLevel();
        var player = local.getPlayerList().getPlayers().getFirst();
        var hand = InteractionHand.MAIN_HAND;
        var held = player.getItemInHand(hand);
        var base = player.blockPosition().offset(2, 2, 0);
        var before = level.getBlockState(base);
        if (!before.isAir()) { cushionResult = "test position occupied"; return; }
        try {
            var stack = new ItemStack(Items.WHITE_CARPET);
            if (ViaCushions.color(stack) != null) {
                cushionResult = "ordinary carpet matched";
                return;
            }
            var data = new CompoundTag();
            data.putInt("VB|Protocol26_3To26_2|id", 1184);
            stack.set(DataComponents.CUSTOM_DATA,
                    CustomData.of(data));
            if (viaItem != null) {
                stack = viaItem.copy();
                viaResult = "no tracked red seat";
                if (viaSeats.isEmpty() && proxySeat != -1) {
                    var proxy = level.getEntity(proxySeat);
                    if (ViaCushions.seat(proxy)) {
                        player.interactOn(proxy, hand);
                        if (player.getVehicle() == proxy) {
                            player.stopRiding();
                            var item = ((ViaCushions.Seat) proxy).oleland$item();
                            if (ViaCushions.color(item) == DyeColor.WHITE)
                                viaResult = "proxy-white";
                        }
                    }
                }
                for (var entry : viaSeats.entrySet()) {
                    if (entry.getValue() != DyeColor.RED) continue;
                    var original = level.getEntity(entry.getKey());
                    if (!ViaCushions.seat(original)) continue;
                    var drop = ((ViaCushions.Seat) original).oleland$item();
                    boolean same = ItemStack.isSameItemSameComponents(stack, drop);
                    player.interactOn(original, hand);
                    boolean satOnOriginal = player.getVehicle() == original;
                    if (satOnOriginal) player.stopRiding();
                    viaResult = same && satOnOriginal ? "ok" : "sat=" + satOnOriginal + " same=" + same + " " + drop.getComponentsPatch();
                }
            }
            player.setItemInHand(hand, stack);
            level.setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
            var hit = new BlockHitResult(Vec3.atCenterOf(base),
                    Direction.UP, base, false);
            var result = stack.useOn(new UseOnContext(player, hand, hit));
            var seats = level.getEntitiesOfClass(FallingBlockEntity.class,
                    new AABB(base.above()), ViaCushions::seat);
            if (seats.size() != 1) { cushionResult = "placement " + result + " seats " + seats.size(); return; }
            var seat = seats.getFirst();
            seat.tick();
            player.interactOn(seat, hand);
            boolean sat = player.getVehicle() == seat;
            if (sat) player.stopRiding();
            player.attack(seat);
            var second = ((ViaCushions.Seat) seat).oleland$item().copy();
            player.setItemInHand(hand, second);
            second.useOn(new UseOnContext(player, hand, hit));
            var supported = level.getEntitiesOfClass(FallingBlockEntity.class,
                    new AABB(base.above()), ViaCushions::seat);
            level.setBlockAndUpdate(base, before);
            supported.forEach(FallingBlockEntity::tick);
            boolean broke = supported.size() == 1 && supported.getFirst().isRemoved();
            cushionResult = sat && seat.isRemoved() && broke && seat.getBlockState().is(Blocks.RED_CARPET)
                    ? "ok" : "sat=" + sat + " removed=" + seat.isRemoved() + " broke=" + broke + " block=" + seat.getBlockState();
        } catch (RuntimeException error) {
            cushionResult = error.toString();
        } finally {
            player.setItemInHand(hand, held);
            level.setBlockAndUpdate(base, before);
        }
    }

    private final NativeEdgeProbe nativeEdge = Boolean.getBoolean("oleland.selftest.nativeEdge") ? new NativeEdgeProbe() : null;
    private BlockPos edgeProbe;
    private int missingX, missingZ;
    private boolean addedLight;

    private void probeEdge(Minecraft mc, SelfTestRun run, int tick) {
        try {
            Object tracker = mc.level.getClass().getMethod("sodium$getTracker").invoke(mc.level);
            if (tick == 45) {
                var copy = SandboxSession.current().snapshot();
                var origin = mc.player.chunkPosition();
                int x = origin.x, z = origin.z;
                while (copy.hasChunk(x + 1, z - 1)) { x++; z--; }
                missingX = x + 1;
                missingZ = z - 1;
                // Keep the floor in the section below. The dispenser is the only geometry in this section.
                int floor = (mc.player.getBlockY() + 31) & ~15;
                edgeProbe = new BlockPos(x * 16 + 8, floor + 1, z * 16 + 8);
                SandboxServer local = SandboxSession.current().server();
                local.execute(() -> {
                    var level = local.sandboxLevel();
                    var player = local.getPlayerList().getPlayers().getFirst();
                    level.setBlockAndUpdate(edgeProbe.offset(0, -2, -4),
                            Blocks.STONE.defaultBlockState());
                    player.teleportTo(level, edgeProbe.getX() + .5, edgeProbe.getY() - 1,
                            edgeProbe.getZ() - 3.5, java.util.Set.of(), 0, 0, false);
                });
            } else if (edgeProbe != null && tick == 85) {
                SandboxServer local = SandboxSession.current().server();
                local.execute(() -> local.sandboxLevel().setBlockAndUpdate(edgeProbe,
                        Blocks.DISPENSER.defaultBlockState()));
            } else if (edgeProbe != null && tick == 125) {
                inspectMesh(mc, run, "initial", Blocks.DISPENSER);
                var field = tracker.getClass().getDeclaredField("chunkStatus");
                field.setAccessible(true);
                var flags = (it.unimi.dsi.fastutil.longs.Long2IntMap) field.get(tracker);
                addedLight = (flags.get(ChunkPos.asLong(missingX, missingZ)) & 2) == 0;
                if (addedLight) tracker.getClass().getMethod("onChunkStatusAdded", int.class, int.class, int.class)
                        .invoke(tracker, missingX, missingZ, 2);
            } else if (edgeProbe != null && tick == 145) {
                inspectMesh(mc, run, "light-only", Blocks.DISPENSER);
                SandboxServer local = SandboxSession.current().server();
                local.execute(() -> local.sandboxLevel().setBlockAndUpdate(edgeProbe, Blocks.GLOWSTONE.defaultBlockState()));
            } else if (edgeProbe != null && tick == 175) {
                inspectMesh(mc, run, "relit", Blocks.GLOWSTONE);
                if (addedLight) tracker.getClass().getMethod("onChunkStatusRemoved", int.class, int.class, int.class)
                        .invoke(tracker, missingX, missingZ, 2);
            }
        } catch (NoSuchMethodException absent) {
            run.note("Sodium edge probe unavailable");
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void inspectMesh(Minecraft mc, SelfTestRun run, String stage, Block expected) throws ReflectiveOperationException {
        var type = Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
        var renderer = type.getMethod("instance").invoke(null);
        var field = type.getDeclaredField("renderSectionManager");
        field.setAccessible(true);
        var manager = field.get(renderer);
        var get = manager.getClass().getDeclaredMethod("getRenderSection", int.class, int.class, int.class);
        get.setAccessible(true);
        int x = edgeProbe.getX() >> 4, y = edgeProbe.getY() >> 4, z = edgeProbe.getZ() >> 4;
        var section = get.invoke(manager, x, y, z);
        boolean visible = (Boolean) manager.getClass().getMethod("isSectionVisible", int.class, int.class, int.class)
                .invoke(manager, x, y, z);
        int flags = section == null ? 0 : (Integer) section.getClass().getMethod("getFlags").invoke(section);
        var block = mc.level.getBlockState(edgeProbe);
        run.check("edge-mesh-" + stage, visible && (flags & 1) != 0 && block.is(expected),
                edgeProbe + " " + block + " visible=" + visible + " flags=" + flags + " section=" + section);
    }

    private void checkBoundary(Minecraft mc, SelfTestRun run, boolean inside) {
        try {
            Object tracker = mc.level.getClass().getMethod("sodium$getTracker").invoke(mc.level);
            var ready = (it.unimi.dsi.fastutil.longs.LongCollection)
                    tracker.getClass().getMethod("getReadyChunks").invoke(tracker);
            var field = tracker.getClass().getDeclaredField("chunkStatus");
            field.setAccessible(true);
            var flags = (it.unimi.dsi.fastutil.longs.Long2IntMap) field.get(tracker);
            if (inside) {
                var snapshot = SandboxSession.current().snapshot();
                snapshot.forEachChunkKey(key -> {
                    if (flags.get(key) != 3) return;
                    int x = net.minecraft.world.level.ChunkPos.getX(key), z = net.minecraft.world.level.ChunkPos.getZ(key);
                    boolean edge = false;
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                        int status = flags.get(net.minecraft.world.level.ChunkPos.asLong(x + dx, z + dz));
                        if ((status & 1) == 0 && !snapshot.hasChunk(x + dx, z + dz)) edge = true;
                        else if (status != 3) return;
                    }
                    if (edge) boundary.add(key);
                });
            }
            long count = boundary.longStream().filter(ready::contains).count();
            run.check("sodium-boundary-" + (inside ? "inside" : "returned"),
                    !boundary.isEmpty() && count == (inside ? boundary.size() : 0),
                    count + "/" + boundary.size() + " outer chunks ready");
        } catch (NoSuchMethodException absent) {
            run.note("Sodium tracker unavailable");
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Ticks before the game is asked to connect: mods open screens and reload resources of their own first. */
    private static final int GAME_READY_TICKS = 60;
    /** Ticks the first sandbox may take to be made ready: three seconds after the join it is begun, and the first one is slow. */
    private static final int READY_WAIT_TICKS = 60 * 20;
    /**
     * Ticks the first sandbox is stayed in at least. The next one is begun 0.3 s after this one took
     * charge, its world's data takes half a second to load with a few mods and over a second with two
     * hundred, and its server starts after that: stayed in for ten ticks, none of it happened (runs 293
     * and 325). Stayed in longer where {@link #stayTicks} says so.
     */
    private static final int FIRST_STAY_TICKS = 80;
    /** Ticks the chunks the client has loaded must be the same in number before the world counts as arrived, see the part SETTLE. */
    private static final int CHUNKS_QUIET_TICKS = 60;
    /** Ticks past {@link #stayTicks} at the most that the world is waited for, should its chunks never stop coming. */
    private static final int SETTLE_AT_MOST_TICKS = 20 * 20;
    /** Ticks into the first stay from which it is looked whether two servers of sandboxes run at once. */
    private static final int LOOK_FOR_TWO_FROM_TICKS = 10;
    private static final int IN_SANDBOX_TICKS = 10;
    /** Ticks into the first stay at which it is looked how many chunks the sandbox's server has made ticking, see {@link #countTickingChunks}. */
    private static final Set<Integer> LOOK_AT_CHUNKS = Set.of(1, 2, 3, 5, 10, 20, 40, 80, 160, 320, 640);
    private static final int LEAVE_WAIT_TICKS = 30 * 20;
    private static final int BACK_TICKS = 40;
    private static final long PART_TIMEOUT_MILLIS = 300_000L;

    private enum Part {
        WAIT_FOR_GAME,
        WAIT_FOR_WORLD,
        SETTLE,
        WAIT_FOR_READY,
        ENTERING,
        IN_SANDBOX,
        REMOTE_DIMENSION,
        LEAVING,
        /** Once, after the first is left: the next one is made ready, beside the first or only after it. */
        WAIT_FOR_NEXT,
        BACK
    }

    private final boolean realServux;
    private final String host;
    private final int port;
    /**
     * Ticks the world is let arrive before the sandbox is waited for, and the first sandbox is stayed in:
     * {@code stayTicks} of the properties, which is the {@code smoke} scenario's time in the world, and at
     * least {@link #FIRST_STAY_TICKS}. On real terrain and with a wide view the chunks come long after the
     * player does, and what has not come is in no snapshot.
     */
    private final int stayTicks;
    private Part part = Part.WAIT_FOR_GAME;
    private int partTicks;
    /** Which entry it is: the first with the sandbox made ready after the join, the second with the one made since. */
    private int entry = 1;
    private ClientPacketListener realListener;
    private LocalPlayer realPlayer;
    private ClientLevel realLevel;
    private long askedAt;
    /** Whether two servers of sandboxes were seen running at once while the first sandbox was in charge. */
    private boolean twoBeside;
    private long dayTimeWhenBack;
    /** How many chunks ticked in the sandbox's server at some ticks of the first stay, by ticks after the key; said once at the end of the stay. */
    private final Map<Integer, Integer> tickingChunks = new TreeMap<>();
    /** The chunks the client had loaded when it was last looked, and the tick of the part SETTLE at which their number last changed. */
    private int chunksLoaded = -1;
    private int chunksQuietSince;
    /** Ticks the part SETTLE took. */
    private int settledTicks;
    /** Ticks after the settle began at which a sandbox was first seen ready; -1 until then. */
    private int readyAfter = -1;
    /** Whether the structure-block compatibility with an installed Tweakeroo was checked already. */
    private boolean tweakerooChecked;
    private Entity mediaAgent;
    private volatile Boolean mediaAgentAbsent;
    private boolean restoreForceLoad;
    private volatile boolean originTickingWhileAway;
    private volatile boolean mediaChunkUnloaded;
    private volatile boolean mediaChunkReloaded;
    private boolean returningToMedia;
    private boolean returnedStanding;
    private boolean ironBefore;
    private boolean stoneBefore;
    private volatile boolean inheritedStone;
    private volatile boolean awardedIron;
    private volatile boolean remoteDiamond;

    private boolean completed(String id) {
        var view = realListener.getAdvancements();
        var holder = view.get(net.minecraft.resources.Identifier.withDefaultNamespace("story/" + id));
        if (holder == null) return false;
        var progress = ((io.github.kelemiao.oleland.mixin.session.ClientAdvancementsAccessor) view)
                .oleland$progress().get(holder);
        return progress != null && progress.isDone();
    }


    ReleaseTest(SelfTestProperties properties) {
        this.host = properties.host();
        realServux = properties.scenario().equals("realservux");
        if (realServux && !"127.0.0.1".equals(host)) {
            throw new IllegalArgumentException("Use a disposable loopback server for realservux");
        }
        this.port = properties.port();
        this.stayTicks = Math.max(FIRST_STAY_TICKS, properties.stayTicks());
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
                    String requireVia = System.getProperty("oleland.selftest.viaSeat", "");
                    if (!requireVia.isEmpty()) {
                        // A new synthetic world must deliver the real item kit and native tracker
                        // packets first. Do not manufacture fallback items or let an absent kit skip assertions.
                        viaItem = null;
                        viaBlocks.clear();
                        viaSeats.clear();
                        proxySeat = -1;
                    }
                    for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
                        var stack = mc.player.getInventory().getItem(i);
                        if (io.github.kelemiao.oleland.sandbox.ViaCushions.color(stack) == net.minecraft.world.item.DyeColor.RED)
                            viaItem = stack.copy();
                        if ((stack.is(net.minecraft.world.item.Items.WARPED_SLAB) || stack.is(net.minecraft.world.item.Items.WARPED_STAIRS))
                                && io.github.kelemiao.oleland.sandbox.ViaBlocks.translated(stack)) viaBlocks.add(stack.copy());
                    }
                    for (var entity : mc.level.entitiesForRendering()) {
                        var color = io.github.kelemiao.oleland.sandbox.ViaEntities.color(mc.getConnection().getConnection(), entity.getId());
                        if (color != null) viaSeats.put(entity.getId(), color);
                        else if (viaItem != null && entity instanceof net.minecraft.world.entity.item.FallingBlockEntity block
                                && block.getBlockState().is(net.minecraft.world.level.block.Blocks.WHITE_CARPET)) {
                            proxySeat = entity.getId();
                            run.note("proxy white carpet " + proxySeat + " at " + block.position()
                                    + " noGravity=" + block.isNoGravity() + " named=" + block.hasCustomName()
                                    + " classified=" + io.github.kelemiao.oleland.sandbox.ViaEntities.capturedColor(mc.level, block));
                        }
                    }
                    if (!requireVia.isEmpty()) {
                        boolean seat = switch (requireVia) {
                            case "client" -> viaSeats.containsValue(DyeColor.RED);
                            case "server" -> viaSeats.isEmpty() && proxySeat != -1;
                            case "limited-proxy" -> partTicks >= 120 && viaSeats.isEmpty() && proxySeat == -1 && rememberSourceDisplay(mc);
                            default -> throw new IllegalArgumentException("Unrecognised Via test side: " + requireVia);
                        };
                        boolean bothBlocks = viaBlocks.stream().map(ItemStack::getItem).distinct().count() == 2;
                        boolean complete = viaItem != null && bothBlocks && seat;
                        if (!complete && partTicks < 600) break;
                        run.check(LIMITED ? "via-limited-native-inputs" : "via-fixture-native-inputs", complete, "side=" + requireVia + " actual red item="
                                + (viaItem != null) + ", mapped blocks=" + bothBlocks + (LIMITED ? ", no recognized source seat=" : ", correct native seat=") + seat);
                    }
                    if (LIMITED) run.check("via-limited-real-source-display-presentation", matchingDisplay(mc.level.getEntity(displayId),false),
                            "exact native TEXT_DISPLAY uuid="+displayUuid+" textLength="+displayText.getString().length()+" opacity="+displayOpacity+" width="+displayWidth+" background="+displayBackground+" flags="+displayFlags);
                    realLevel = mc.level;
                    checkTweakerooStructureBlocks(mc, run);
                    ServerWithoutTags.make(run, true);
                    part = Part.SETTLE;
                    partTicks = 0;
                } else if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("connect", false, "disconnected: " + JoinWorld.disconnectReason(screen));
                }
            }
            case SETTLE -> {
                JoinWorld.requireInWorld(mc, run);
                if (readyAfter < 0 && SandboxSession.parked() instanceof SandboxSession made && made.isReady()) {
                    readyAfter = partTicks;
                }
                // The world is let arrive: on real terrain and with a wide view its chunks come long after the player does.
                int loaded = mc.level.getChunkSource().getLoadedChunksCount();
                if (loaded != chunksLoaded) {
                    chunksLoaded = loaded;
                    chunksQuietSince = partTicks;
                }
                boolean quiet = partTicks - chunksQuietSince >= CHUNKS_QUIET_TICKS;
                if ((partTicks >= stayTicks && quiet) || partTicks >= stayTicks + SETTLE_AT_MOST_TICKS) {
                    run.note("the client's render distance is " + mc.options.renderDistance().get() + ", the server's view distance " + ((io.github.kelemiao.oleland.mixin.session.OptionsAccessor) mc.options).oleland$serverRenderDistance() + " chunks");
                    run.note("the world was let arrive for " + partTicks + " ticks: the client has " + loaded + " chunks loaded, their number "
                            + (quiet ? "the same for " + CHUNKS_QUIET_TICKS + " ticks" : "still changing"));
                    putAnEntityThatNeedsTheRenderThread(mc, run);
                    settledTicks = partTicks;
                    part = Part.WAIT_FOR_READY;
                    partTicks = 0;
                }
            }
            case WAIT_FOR_READY -> {
                JoinWorld.requireInWorld(mc, run);
                SandboxSession ready = SandboxSession.parked();
                if (readyAfter < 0 && ready != null && ready.isReady()) {
                    readyAfter = settledTicks + partTicks;
                }
                if (ready == null || !ready.isReady()) {
                    if (partTicks > READY_WAIT_TICKS) {
                        run.check("sandbox-made-ready", false, "no sandbox was made ready in " + partTicks + " ticks: "
                                + (ready == null ? "none is being made" : "one is, and its server is "
                                + (ready.server() == null ? "not started yet" : "started with " + ready.server().getPlayerCount() + " player(s)"))
                                + "; " + SandboxSession.lastFailure());
                    }
                    break;
                }
                run.check("sandbox-made-ready", true, "one has been made ready " + readyAfter + " ticks after the join, although the server has not got "
                        + String.join(", ", "the tags the vanilla world is read against") + "; its server is up with " + ready.server().getPlayerCount()
                        + " player(s)");
                ServerWithoutTags.stillLacking(run, "tags-stay-apart-when-ready");
                ServerWithoutTags.hasWhatTheVanillaWorldNeeds(ready.server(), run, "sandbox-has-what-vanilla-needs-when-ready");
                if (realServux) return new LiveServuxTest();
                run.note("the next sandbox is " + (SandboxSession.oneServerAtATime()
                        ? "made ready with its server started only once those of the others have ended: a mod that does not take two servers at once is installed, or was found out"
                        : "made ready beside the one in charge, as with Fabric API alone"));
                part = Part.ENTERING;
                partTicks = 0;
            }
            case ENTERING -> {
                JoinWorld.requireInWorld(mc, run);
                String suffix = entry == 1 ? "" : "-again";
                if (partTicks == 1) {
                    ironBefore = completed("smelt_iron");
                    stoneBefore = completed("mine_stone");
                    boolean asked = SandboxManager.enter();
                    run.check("sandbox-asked-for" + suffix, asked || SandboxManager.isEntryWaiting(),
                            "asked for " + (asked ? "" : "and waiting for the body to stand; ") + "the failure noted: " + SandboxSession.lastFailure());
                    askedAt = System.nanoTime();
                }
                if (!SandboxManager.isActive()) {
                    run.check("sandbox-opens" + suffix, false, "nothing is on its way " + partTicks + " ticks after the key: " + SandboxSession.lastFailure());
                }
                if (SandboxManager.state() == SandboxManager.State.ACTIVE) {
                    run.check("sandbox-opens" + suffix, true, "the sandbox is in charge " + (System.nanoTime() - askedAt) / 1_000_000L + " ms after the key");
                    part = Part.IN_SANDBOX;
                    partTicks = 0;
                }
            }
            case REMOTE_DIMENSION -> {
                if (mc.level != null && mc.player != null && !SandboxManager.isActive()
                        && mc.level.dimension().equals(net.minecraft.world.level.Level.NETHER)
                        && mc.level.hasChunk(-176, -201) && mc.screen == null
                        && Math.abs(mc.player.getX() + 2803.5) < 0.1 && Math.abs(mc.player.getZ() + 3204.5) < 0.1) {
                    run.check("remote-dimension-arrived", mc.getConnection() == realListener
                            && realListener.getConnection().isConnected(), "Nether terrain and position ready in " + partTicks + " ticks");
                    return null;
                }
                if (partTicks >= 180) {
                    run.check("remote-dimension-arrived", false, "level=" + mc.level + ", player=" + mc.player + ", screen=" + mc.screen);
                }
            }
            case IN_SANDBOX -> {
                // Opt-in local fixture. Its console changes dimension after seeing the marker.
                if (entry == 2 && Boolean.getBoolean("oleland.test.remoteDimension")) {
                    run.note("ready for remote dimension change");
                    part = Part.REMOTE_DIMENSION;
                    partTicks = 0;
                    break;
                }
                if (entry == 1 && partTicks == 3) {
                    realListener.sendCommand("advancement grant @s only minecraft:story/smelt_iron");
                }
                if (entry == 1 && partTicks == Math.min(80, stayTicks - 2)) {
                    var server = SandboxSession.current().server();
                    server.execute(() -> {
                        var player = server.getPlayerList().getPlayers().getFirst();
                        var ledger = player.getAdvancements();
                        var manager = server.getAdvancements();
                        var stone = manager.get(net.minecraft.resources.Identifier.withDefaultNamespace("story/mine_stone"));
                        var iron = manager.get(net.minecraft.resources.Identifier.withDefaultNamespace("story/smelt_iron"));
                        inheritedStone = ledger.getOrStartProgress(stone).isDone();
                        awardedIron = ledger.getOrStartProgress(iron).isDone();
                        remoteDiamond = ledger.getOrStartProgress(manager.get(Identifier.withDefaultNamespace("story/mine_diamond"))).isDone();
                    });
                }
                if (entry == 2 && mediaAgent != null) {
                    SandboxServer local = SandboxSession.current().server();
                    BlockPos origin = mediaAgent.blockPosition();
                    int id = mediaAgent.getId();
                    boolean away = partTicks == 1;
                    if (away) {
                        restoreForceLoad = io.github.kelemiao.oleland.OlelandConfig.forceLoadSandbox();
                        io.github.kelemiao.oleland.OlelandConfig.setForceLoadSandbox(true);
                    }
                    if (partTicks == 65) {
                        io.github.kelemiao.oleland.OlelandConfig.setForceLoadSandbox(false);
                        run.check("modded-force-load", originTickingWhileAway && !mediaChunkUnloaded,
                                "origin remained ticking after moving 2048 blocks");
                    }
                    boolean probe = partTicks >= 55 && partTicks < 65;
                    boolean back = partTicks > 65 && mediaChunkUnloaded && !returningToMedia;
                    if (back) returningToMedia = true;
                    local.execute(() -> {
                        ServerLevel level = local.sandboxLevel();
                        if (away || back) {
                            var player = local.getPlayerList().getPlayers().getFirst();
                            player.teleportTo(level, origin.getX() + (away ? 2048.5 : 0.5), origin.getY(),
                                    origin.getZ() + 0.5, java.util.Set.of(), 0, 0, false);
                        }
                        boolean loaded = level.getChunkSource().getChunkNow(origin.getX() >> 4, origin.getZ() >> 4) != null;
                        if (probe && local.getPlayerList().getPlayers().getFirst().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(origin)) > 1024 * 1024
                                && level.isPositionTickingWithEntitiesLoaded(ChunkPos.asLong(origin))) {
                            originTickingWhileAway = true;
                        }
                        if (!loaded) mediaChunkUnloaded = true;
                        if (mediaChunkUnloaded && loaded && level.getEntity(id) == null) mediaChunkReloaded = true;
                    });
                    if (partTicks < IN_SANDBOX_TICKS || (!mediaChunkReloaded && partTicks < 400)) break;
                    io.github.kelemiao.oleland.OlelandConfig.setForceLoadSandbox(restoreForceLoad);
                    run.check("mcedia-return-to-chunk", mediaChunkReloaded && returningToMedia,
                            "original chunk unloaded=" + mediaChunkUnloaded + ", reloaded=" + mediaChunkReloaded);
                }
                if (entry == 1 && partTicks == 5 && mediaAgent != null) {
                    SandboxServer local = SandboxSession.current().server();
                    int id = mediaAgent.getId();
                    local.execute(() -> mediaAgentAbsent = local.sandboxLevel().getEntity(id) == null);
                }
                if (entry == 1 && partTicks == 5) {
                    checkTweakerooRelatedCorners(mc, run);
                    SandboxServer local = SandboxSession.current().server();
                    local.execute(() -> {
                        if (LIMITED) inspectLimitedCapture(local);
                        if (!viaBlocks.isEmpty()) tryViaBlocks(local);
                        tryCushion(local);
                    });
                }
                // The independent Sodium mesh case moves the actual player to the far snapshot
                // edge at tick 45. A server is allowed to untrack the ordinary text display then.
                // Sample *real displayed metadata* only while physically next to the test anchor.
                if (LIMITED && entry==1 && partTicks>=6 && partTicks<45 && matchedDisplayTick<0
                        && displayPos!=null && mc.player.position().distanceToSqr(displayPos)<=64.0
                        && mc.level.hasChunk(((int)Math.floor(displayPos.x))>>4,((int)Math.floor(displayPos.z))>>4)) {
                    var visible=mc.level.getEntity(displayId);
                    nearbyDisplaySampleCount++;
                    activeDisplayMatched=displayEdited && matchingDisplay(visible,true);
                    activeDisplayDetail="tick="+partTicks+" closeSamples="+nearbyDisplaySampleCount+" viewer="+mc.player.position()+" "+displayFields(visible);
                    if(activeDisplayMatched)matchedDisplayTick=partTicks;
                }
                if (entry == 1 && (partTicks == 45 || partTicks == 85 || partTicks == 125 || partTicks == 145 || partTicks == 175))
                    probeEdge(mc, run, partTicks);
                if (entry == 1 && LOOK_AT_CHUNKS.contains(partTicks)) {
                    tickingChunks.put(partTicks, countTickingChunks(mc));
                }
                if (entry == 1 && partTicks >= LOOK_FOR_TWO_FROM_TICKS && sandboxServersRunning() > 1) {
                    twoBeside = true;
                }
                if ((entry != 1 || nativeEdge == null) && partTicks == (entry == 1 ? stayTicks : IN_SANDBOX_TICKS) - 3) {
                    // Exercise the shared player's rotation delta cache before returning.
                    mc.player.setYRot(mc.player.getYRot() + 123.0f);
                }
                if (entry == 1 && nativeEdge != null && !nativeEdge.tick(mc, run, realLevel)) break;
                if (partTicks < (entry == 1 ? stayTicks : IN_SANDBOX_TICKS)) {
                    break;
                }
                if (entry == 1 && nativeEdge != null) mc.player.setYRot(mc.player.getYRot()+123.0f);
                SandboxServer server = SandboxSession.current().server();
                String suffix = entry == 1 ? "" : "-again";
                if (entry == 1) {
                    run.check("advancement-inherited", !stoneBefore || (inheritedStone && completed("mine_stone")),
                            "stone before=" + stoneBefore + ", server=" + inheritedStone + ", client=" + completed("mine_stone"));
                    run.check("advancement-local", awardedIron && completed("smelt_iron"),
                            "iron before=" + ironBefore + ", server=" + awardedIron + ", client=" + completed("smelt_iron")
                                    + ", remote diamond=" + completed("mine_diamond") + ", local ledger diamond=" + remoteDiamond);
                    checkBoundary(mc, run, true);
                    if (!viaBlocks.isEmpty()) run.check("via-block-pick-drops", viaBlocksPassed == viaBlocks.size(),
                            viaBlocksPassed + "/" + viaBlocks.size());
                    if (LIMITED) {
                        run.check("via-limited-sandbox-display-isolated-edit", displayEdited, "copied exact native fields; changed only the sandbox server text");
                        run.note("native display checkpoint near source before unrelated edge excursion: "+activeDisplayDetail
                                +"; observer now="+mc.player.position()+" currentEntity="+displayFields(mc.level.getEntity(displayId)));
                    }
                    if (LIMITED) run.check("via-limited-source-seat-unavailable", limitedCapture != null && limitedCapture.startsWith("loaded=true fabricatedSeat=false ") && "no tracked red seat".equals(viaResult), String.valueOf(limitedCapture));
                    else if (viaItem != null && proxySeat != -1 && viaSeats.isEmpty())
                        run.check("via-proxy-seat", "proxy-white".equals(viaResult), String.valueOf(viaResult));
                    else if (viaItem != null) run.check("via-real-seat", "ok".equals(viaResult), String.valueOf(viaResult));
                    run.check("via-cushion", "ok".equals(cushionResult), String.valueOf(cushionResult));
                }
                if (entry == 1 && mediaAgent != null) {
                    run.check("mcedia-client-only", Boolean.TRUE.equals(mediaAgentAbsent)
                                    && mc.level.getEntity(mediaAgent.getId()) == mediaAgent,
                            "original on client, absent on server: " + mediaAgentAbsent);
                }
                run.check("same-world" + suffix, mc.level == realLevel && mc.player == realPlayer && mc.getConnection() == realListener
                        && mc.getSingleplayerServer() == null && mc.screen == null, "level is the real one=" + (mc.level == realLevel)
                        + ", player=" + (mc.player == realPlayer) + ", listener=" + (mc.getConnection() == realListener) + ", screen=" + mc.screen);
                run.check("world-as-tall-as-the-real-one" + suffix, server.sandboxLevel().getMinY() == mc.level.getMinY() && server.sandboxLevel().getHeight() == mc.level.getHeight(),
                        "the sandbox's world is from y " + server.sandboxLevel().getMinY() + " with a height of " + server.sandboxLevel().getHeight() + ", the real world from y "
                                + mc.level.getMinY() + " with a height of " + mc.level.getHeight());
                ServerWithoutTags.stillLacking(run, "tags-stay-apart-in-charge" + suffix);
                ServerWithoutTags.hasWhatTheVanillaWorldNeeds(server, run, "sandbox-has-what-vanilla-needs-in-charge" + suffix);
                if (entry == 1) {
                    run.note("chunks ticking in the sandbox's server, by ticks after the key: " + tickingChunks.entrySet().stream()
                            .map(at -> at.getKey() + " -> " + at.getValue()).collect(Collectors.joining("; ")) + "; the snapshot has "
                            + SandboxSession.current().snapshot().chunkCount() + " chunks, " + SandboxSession.current().snapshot().radiusChunks()
                            + " chunks around, and the client has " + mc.level.getChunkSource().getLoadedChunksCount() + " loaded");
                    // How the next sandbox is made ready is told by the mods of this installation, see SandboxSession.oneServerAtATime.
                    SandboxSession next = SandboxSession.parked();
                    if (!SandboxSession.oneServerAtATime()) {
                        boolean ready = next != null && next.isReady();
                        run.check("next-made-ready-beside", ready, ready ? "the next sandbox was made ready while this one was in charge: its server is up with "
                                + next.server().getPlayerCount() + " player(s)"
                                : "no sandbox is ready beside the one in charge " + partTicks + " ticks after the key: "
                                + (next == null ? "none is being made" : "one is, and its server is "
                                + (next.server() == null ? "not started yet" : "started")) + "; " + SandboxSession.lastParkingFailure());
                    } else {
                        boolean waiting = next != null && next.server() == null;
                        int running = sandboxServersRunning();
                        run.check("no-server-beside", !twoBeside && waiting && running == 1, (twoBeside ? "two servers of sandboxes were seen running at once; " : "")
                                + running + " server(s) of sandboxes running " + partTicks + " ticks after the key, and the next one's server "
                                + (next == null ? "?" : next.server() == null ? "not started: it waits for this one to end" : "started beside it"));
                    }
                }
                returnedStanding = SandboxSession.current().body().onGround();
                SandboxManager.requestReturn();
                part = Part.LEAVING;
                partTicks = 0;
            }
            case LEAVING -> {
                JoinWorld.requireInWorld(mc, run);
                if (!SandboxManager.isActive()) {
                    run.check("advancement-restored-" + entry, completed("smelt_iron") == ironBefore,
                            "iron after=" + completed("smelt_iron") + ", remote diamond=" + completed("mine_diamond"));
                    var sent = (io.github.kelemiao.oleland.mixin.session.LocalPlayerInputAccessor) mc.player;
                    double distance = mc.player.distanceToSqr(sent.oleland$getXLast(), sent.oleland$getYLast(), sent.oleland$getZLast());
                    float yawDiff = net.minecraft.util.Mth.wrapDegrees(mc.player.getYRot() - sent.oleland$getYRotLast());
                    run.check("returned-movement-baseline-" + entry, distance < 0.01 && Math.abs(yawDiff) < 0.01f,
                            "last reported position delta squared=" + distance + ", yaw delta=" + yawDiff);
                    if (returnedStanding) {
                        run.check("returned-ground-contact-" + entry, mc.player.onGround() && sent.oleland$getLastOnGround(),
                                "standing=" + mc.player.onGround() + ", sent=" + sent.oleland$getLastOnGround());
                    }
                    part = entry == 1 ? Part.WAIT_FOR_NEXT : Part.BACK;
                    partTicks = 0;
                } else if (partTicks > LEAVE_WAIT_TICKS) {
                    run.check("sandbox-leaves", false, "still in the sandbox " + partTicks + " ticks after leaving was asked for: " + SandboxSession.lastFailure());
                }
            }
            case WAIT_FOR_NEXT -> {
                JoinWorld.requireInWorld(mc, run);
                SandboxSession next = SandboxSession.parked();
                boolean ready = next != null && next.isReady();
                if (!ready && partTicks <= READY_WAIT_TICKS) {
                    break;
                }
                run.check("next-ready-after-leaving", ready, ready ? "the next sandbox is ready " + partTicks + " ticks after the first was left"
                        : "no sandbox is ready " + partTicks + " ticks after the first was left: "
                        + (next == null ? "none is being made" : "one is, and its server is "
                        + (next.server() == null ? "not started yet" : "started")) + "; " + SandboxSession.lastParkingFailure());
                entry = 2;
                part = Part.ENTERING;
                partTicks = 0;
            }
            case BACK -> {
                JoinWorld.requireInWorld(mc, run);
                if (partTicks == 1) {
                    dayTimeWhenBack = mc.level.getDayTime();
                }
                if (partTicks < BACK_TICKS) {
                    break;
                }
                checkBoundary(mc, run, false);
                if (nativeEdge != null) nativeEdge.returned(mc,run);
                if (LIMITED) {
                    var returnedDisplay=mc.level.getEntity(displayId);
                    String finalDetail=displayFields(returnedDisplay);
                    boolean restored=matchingDisplay(returnedDisplay,false);
                    run.note("native display checkpoint after return: "+finalDetail);
                    // Keep both checkpoints and the independent real kit checks, even if the first view differed.
                    run.check("via-limited-native-source-display-restored",restored,finalDetail);
                    run.check("via-limited-native-client-shows-edited-display",activeDisplayMatched && nearbyDisplaySampleCount>0 && matchedDisplayTick>=6 && matchedDisplayTick<45,activeDisplayDetail);
                }
                run.check("back-in-the-real-world", mc.level == realLevel && mc.player == realPlayer && mc.getConnection() == realListener
                        && mc.getSingleplayerServer() == null && mc.screen == null && !SandboxManager.isActive(), "level is the real one="
                        + (mc.level == realLevel) + ", player=" + (mc.player == realPlayer) + ", listener=" + (mc.getConnection() == realListener)
                        + ", screen=" + mc.screen + ", state=" + SandboxManager.state());
                ServerWithoutTags.stillLacking(run, "tags-stay-apart-after");
                // The real server's words go on arriving: its clock is on the screen as it goes.
                long gone = mc.level.getDayTime() - dayTimeWhenBack;
                run.check("real-world-goes-on", gone >= BACK_TICKS / 2, "the day time on the screen went on by " + gone + " in " + partTicks
                        + " ticks after the last return; " + (realListener.getConnection().isConnected() ? "connected" : "not connected"));
                run.note("two sandboxes were made, taken and left; the failure noted: " + SandboxSession.lastFailure());
                return null;
            }
        }
        return this;
    }

    /**
     * How many chunks around the sandbox's player its server has made ticking by now: asked chunk by
     * chunk, as far around as the snapshot reaches, on the client's thread while the server goes on
     * loading, so that a chunk is a moment late in being seen. On the flat test world it is a few ticks'
     * work; on real terrain it is what takes the server its time.
     */
    private static int countTickingChunks(Minecraft mc) {
        SandboxServer server = SandboxSession.current().server();
        if (server == null || server.getPlayerList().getPlayers().isEmpty()) {
            return 0;
        }
        ServerLevel level = server.getPlayerList().getPlayers().get(0).level();
        ChunkMap chunks = level.getChunkSource().chunkMap;
        int around = SandboxSession.current().snapshot().radiusChunks();
        int centreX = mc.player.chunkPosition().x;
        int centreZ = mc.player.chunkPosition().z;
        int ticking = 0;
        for (int x = -around; x <= around; x++) {
            for (int z = -around; z <= around; z++) {
                ChunkHolder held = chunks.getUpdatingChunkIfPresent(ChunkPos.asLong(centreX + x, centreZ + z));
                if (held != null && held.getTickingChunk() != null) {
                    ticking++;
                }
            }
        }
        return ticking;
    }

    /**
     * If this game has mcedia, puts one of its media player agents on the screen, where the real server had
     * it: that entity makes an OpenGL texture in its constructor, and made on the sandbox server's thread it
     * ended the whole game ("No context is current", run 1243, a server with 315 entities around the
     * player). Check both sides once the sandbox has taken charge.
     */
    private void putAnEntityThatNeedsTheRenderThread(Minecraft mc, SelfTestRun run) {
        Identifier id = Identifier.fromNamespaceAndPath("mcedia", "player_agent");
        var types = BuiltInRegistries.ENTITY_TYPE;
        var pig = Identifier.withDefaultNamespace("pig");
        var absent = Identifier.fromNamespaceAndPath("oleland_selftest", "intentionally_not_a_registered_media_type");
        // Live native registry controls: a getValue()-only caller would mistake this pig for an absent media agent.
        run.check("media-registry-absent-does-not-resolve-to-default",
                types.getOptional(absent).isEmpty() && types.getValue(absent) == EntityType.PIG,
                "missing=" + absent + " exact=empty; defaulted getValue=" + EntityType.getKey(types.getValue(absent)));
        run.check("media-registry-known-native-exact",
                types.getOptional(pig).orElse(null) == EntityType.PIG && pig.equals(EntityType.getKey(EntityType.PIG)),
                "known=" + pig + " exact=" + types.getOptional(pig).map(EntityType::getKey).orElse(null));
        EntityType<?> type = types.getOptional(id).orElse(null);
        boolean installed = FabricLoader.getInstance().isModLoaded("mcedia");
        if (!installed) {
            run.check("media-absent-not-installed", type == null,
                    "mcedia not installed; exact media type=" + (type == null ? "absent" : EntityType.getKey(type))
                    + "; no media entity inserted; media compatibility NOT tested");
            return;
        }
        run.check("media-installed-has-exact-native-registration",
                type != null && id.equals(EntityType.getKey(type)), "expected=" + id + " actual=" + (type == null ? "absent" : EntityType.getKey(type)));
        Entity agent = type.create(mc.level, EntitySpawnReason.LOAD);
        run.check("media-created-instance-has-exact-native-type",
                agent != null && agent.getType() == type && id.equals(EntityType.getKey(agent.getType())),
                "expected=" + id + " actual=" + (agent == null ? "absent" : EntityType.getKey(agent.getType())));
        // This fixture is a client-only object. A positive auto-ID can also belong to an
        // unrelated animal that the remote server starts tracking while the test is running.
        int localId = -1000000;
        while (mc.level.getEntity(localId) != null) localId--;
        agent.setId(localId);
        agent.absSnapTo(mc.player.getX() + 2.0, mc.player.getY(), mc.player.getZ(), 0.0F, 0.0F);
        mc.level.addEntity(agent);
        mediaAgent = agent;
        run.check("an-entity-that-needs-the-render-thread", !agent.isRemoved(), "an mcedia:player_agent was put on the screen with id " + agent.getId());
    }

    /**
     * The servers of sandboxes that run at this moment. Their threads are the only ones named as a
     * server's in a game that is on a server: no integrated one is there.
     */
    private static int sandboxServersRunning() {
        int running = 0;
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals("Server thread")) {
                running++;
            }
        }
        return running;
    }

    /**
     * Without Carpet, Tweakeroo's own two structure-block mixins are active and apply its configured
     * limit to block-entity storage and packet decoding, leaving the vanilla limit when the feature
     * is off. With Carpet installed, Tweakeroo's ConditionalMixin disables them exactly as it does
     * in singleplayer and Carpet's own rules take over, which is checked by the carpet scenario.
     * The configuration is restored before leaving this method.
     */
    private void checkTweakerooStructureBlocks(Minecraft mc, SelfTestRun run) {
        if (tweakerooChecked) {
            return;
        }
        tweakerooChecked = true;
        if (!FabricLoader.getInstance().isModLoaded("tweakeroo")) {
            run.note("Tweakeroo is not installed: structure-block compatibility is inactive");
            return;
        }
        if (FabricLoader.getInstance().isModLoaded("carpet")) {
            run.note("Carpet is installed: Tweakeroo yields its structure-block mixins to Carpet as in singleplayer");
            return;
        }
        try {
            Class<?> toggles = Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle");
            Object toggle = toggles.getField("TWEAK_STRUCTURE_BLOCK_LIMIT").get(null);
            Method enabled = toggle.getClass().getMethod("getBooleanValue");
            Method setEnabled = toggle.getClass().getMethod("setBooleanValue", boolean.class);
            Class<?> configs = Class.forName("fi.dy.masa.tweakeroo.config.Configs$Generic");
            Field sizeField = configs.getField("STRUCTURE_BLOCK_MAX_SIZE");
            Object sizeConfig = sizeField.get(null);
            Method size = sizeConfig.getClass().getMethod("getIntegerValue");
            Method setSize = sizeConfig.getClass().getMethod("setIntegerValue", int.class);
            boolean oldEnabled = (Boolean) enabled.invoke(toggle);
            int oldSize = (Integer) size.invoke(sizeConfig);
            try {
                setEnabled.invoke(toggle, false);
                setSize.invoke(sizeConfig, 70);
                checkStructureBlockLoad(mc, run, 48, "disabled");
                checkStructureBlockPacket(run, 48, "disabled");
                setEnabled.invoke(toggle, true);
                checkStructureBlockLoad(mc, run, 70, "enabled");
                checkStructureBlockPacket(run, 70, "enabled");
            } finally {
                setEnabled.invoke(toggle, oldEnabled);
                setSize.invoke(sizeConfig, oldSize);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            run.check("tweakeroo-structure-block-compat", false, "reflection failed: " + failure);
        }
    }

    private static void checkStructureBlockLoad(Minecraft mc, SelfTestRun run, int expected, String state)
            throws ReflectiveOperationException {
        StructureBlockEntity entity = new StructureBlockEntity(
                BlockPos.ZERO, Blocks.STRUCTURE_BLOCK.defaultBlockState());
        CompoundTag tag = new CompoundTag();
        tag.putInt("posX", 90);
        tag.putInt("sizeX", 90);
        var input = TagValueInput.create(ProblemReporter.DISCARDING, mc.level.registryAccess(), tag);
        Method load = Arrays.stream(StructureBlockEntity.class.getDeclaredMethods())
                .filter(method -> Arrays.equals(method.getParameterTypes(), new Class<?>[]{ValueInput.class}))
                .filter(method -> method.getReturnType() == void.class)
                .findFirst()
                .orElseThrow(() -> new NoSuchMethodException("StructureBlockEntity.loadAdditional"));
        load.setAccessible(true);
        load.invoke(entity, input);
        int values = entity.getStructurePos().getX();
        int size = entity.getStructureSize().getX();
        run.check("tweakeroo-structure-block-load-" + state, values == expected && size == expected,
                "offset and size were " + values + " and " + size + " for configured maximum " + expected);
    }

    private static void checkStructureBlockPacket(SelfTestRun run, int expected, String state) {
        var packet = new ServerboundSetStructureBlockPacket(
                BlockPos.ZERO, StructureBlockEntity.UpdateType.UPDATE_DATA, StructureMode.DATA, "",
                new BlockPos(70, 0, 0), new Vec3i(70, 1, 1), Mirror.NONE, Rotation.NONE, "",
                false, false, false, false, 1.0F, 0L);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        ServerboundSetStructureBlockPacket.STREAM_CODEC.encode(buffer, packet);
        var decoded = ServerboundSetStructureBlockPacket.STREAM_CODEC.decode(buffer);
        int offset = decoded.getOffset().getX();
        int size = decoded.getSize().getX();
        run.check("tweakeroo-structure-block-packet-" + state, offset == expected && size == expected,
                "decoded offset and size were " + offset + " and " + size + " for configured maximum " + expected);
    }

    /**
     * Proves the replacement also restores Tweakeroo's wide corner search. The far corner is
     * outside vanilla's two-block scan but inside the configured maximum.
     */
    private void checkTweakerooRelatedCorners(Minecraft mc, SelfTestRun run) {
        if (!FabricLoader.getInstance().isModLoaded("tweakeroo")
                || FabricLoader.getInstance().isModLoaded("carpet")
                || SandboxSession.current().server() == null) {
            return;
        }
        SandboxServer server = SandboxSession.current().server();
        try {
            server.submit(() -> checkTweakerooRelatedCornersOnServer(run)).get(30, TimeUnit.SECONDS);
        } catch (Exception failure) {
            run.check("tweakeroo-related-corners", false, "server task failed: " + failure);
        }
    }

    private boolean checkTweakerooRelatedCornersOnServer(SelfTestRun run) {
        Object toggle = null;
        Method setEnabled = null;
        boolean oldEnabled = false;
        BlockPos host = null;
        BlockPos far = null;
        ServerLevel level = SandboxSession.current().server().sandboxLevel();
        try {
            Class<?> toggles = Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle");
            toggle = toggles.getField("TWEAK_STRUCTURE_BLOCK_LIMIT").get(null);
            Method enabled = toggle.getClass().getMethod("getBooleanValue");
            setEnabled = toggle.getClass().getMethod("setBooleanValue", boolean.class);
            oldEnabled = (Boolean) enabled.invoke(toggle);
            Class<?> configs = Class.forName("fi.dy.masa.tweakeroo.config.Configs$Generic");
            Object sizeConfig = configs.getField("STRUCTURE_BLOCK_MAX_SIZE").get(null);
            Method size = sizeConfig.getClass().getMethod("getIntegerValue");
            Method setSize = sizeConfig.getClass().getMethod("setIntegerValue", int.class);
            int oldSize = (Integer) size.invoke(sizeConfig);
            try {
                setSize.invoke(sizeConfig, 70);
                BlockPos playerPos = SandboxSession.current().server().getPlayerList().getPlayers().get(0).blockPosition();
                int y = Math.min(level.getMaxY() - 2, playerPos.getY() + 5);
                host = new BlockPos(playerPos.getX(), y, playerPos.getZ());
                far = host.offset(20, 0, 0);
                StructureBlockEntity source = placeStructureCorner(level, host);
                placeStructureCorner(level, far);
                setEnabled.invoke(toggle, false);
                boolean vanillaFound = relatedCornersContain(source, host, far);
                setEnabled.invoke(toggle, true);
                boolean tweakerooFound = relatedCornersContain(source, host, far);
                run.check("tweakeroo-related-corners", !vanillaFound && tweakerooFound,
                        "far corner visible with vanilla=" + vanillaFound + ", with Tweakeroo=" + tweakerooFound);
            } finally {
                setEnabled.invoke(toggle, oldEnabled);
                setSize.invoke(sizeConfig, oldSize);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            run.check("tweakeroo-related-corners", false, "reflection failed: " + failure);
            return false;
        } finally {
            if (host != null) {
                level.setBlock(host, Blocks.AIR.defaultBlockState(), 3);
            }
            if (far != null) {
                level.setBlock(far, Blocks.AIR.defaultBlockState(), 3);
            }
        }
        return true;
    }

    private static StructureBlockEntity placeStructureCorner(ServerLevel level, BlockPos position) {
        level.setBlock(position, Blocks.STRUCTURE_BLOCK.defaultBlockState(), 3);
        StructureBlockEntity entity = (StructureBlockEntity) level.getBlockEntity(position);
        if (entity == null) {
            throw new IllegalStateException("no structure block entity at " + position);
        }
        entity.setStructureName("minecraft:oleland_selftest");
        entity.setMode(StructureMode.CORNER);
        return entity;
    }

    private static boolean relatedCornersContain(StructureBlockEntity source, BlockPos host, BlockPos far)
            throws ReflectiveOperationException {
        Method related = Arrays.stream(StructureBlockEntity.class.getDeclaredMethods())
                .filter(method -> Arrays.equals(
                        method.getParameterTypes(), new Class<?>[]{BlockPos.class, BlockPos.class}))
                .filter(method -> method.getReturnType() == java.util.stream.Stream.class)
                .findFirst()
                .orElseThrow(() -> new NoSuchMethodException("StructureBlockEntity.getRelatedCorners"));
        related.setAccessible(true);
        try (var corners = (java.util.stream.Stream<BlockPos>) related.invoke(
                source, host.offset(-2, -2, -2), host.offset(2, 2, 2))) {
            return corners.anyMatch(far::equals);
        }
    }
}
