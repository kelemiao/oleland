import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import net.minecraft.world.level.GameType;
import net.minecraft.nbt.*;
import java.io.*;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.multiplayer.RegistryDataCollector;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.configuration.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.login.*;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** A headless loopback client using the mapped game's real connection, registries and packet codecs. */
public final class PlayerProcessTest implements AutoCloseable {
    private static final String NAME = "OlelandProbe";
    private static final UUID ID = UUIDUtil.createOfflinePlayerUUID(NAME);
    private final RegistryDataCollector data = new RegistryDataCollector();
    private final Connection connection;
    private volatile Throwable failure;
    private volatile RegistryAccess.Frozen registries;
    private volatile PositionMoveRotation pose = new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, 0, 0);
    private volatile List<ItemStack> inventory = List.of();
    private volatile int selected = -1;
    private volatile int delayedTeleport = -1;
    private volatile boolean playing;
    private volatile int entityId=-1;
    private volatile GameType gameMode;
    private volatile ClientboundSetHealthPacket nativeHealth;
    private volatile ClientboundSetExperiencePacket nativeXp;
    private volatile ClientboundPlayerAbilitiesPacket nativeAbilities;
    private final Map<String,ClientboundUpdateMobEffectPacket> nativeEffects=new ConcurrentHashMap<>();
    private volatile String denied;
    private final UUID loginId;
    private static Vec3 destination = new Vec3(-12.25, -60, 8.75);

    private PlayerProcessTest(InetSocketAddress address, String name) {
        loginId = UUIDUtil.createOfflinePlayerUUID(name);
        if (!address.getAddress().isLoopbackAddress()) throw new AssertionError("test requires loopback");
        connection = Connection.connectToServer(address, EventLoopGroupHolder.remote(false), null);
        connection.initiateServerboundPlayConnection("127.0.0.1", address.getPort(), listener(ClientLoginPacketListener.class));
        connection.send(new ServerboundHelloPacket(name, loginId));
    }

    // Dispatch by native packet type. No custom wire format, credentials or external server discovery.
    private <T extends PacketListener> T listener(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
            return switch (method.getName()) {
                case "isAcceptingMessages" -> connection.isConnected();
                case "onDisconnect" -> null;
                case "toString" -> type.getSimpleName();
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> args[0] == proxy;
                default -> {
                    try { receive(args[0]); }
                    catch (Throwable problem) { failure = problem; throw problem; }
                    yield null;
                }
            };
        }));
    }

    private void receive(Object message) {
        switch (message) {
            case ClientboundHelloPacket challenge -> throw new AssertionError("test server requested online login");
            case ClientboundLoginDisconnectPacket denied -> throw new AssertionError(denied.reason().getString());
            case ClientboundDisconnectPacket disconnect -> denied = disconnect.reason().getString();
            case ClientboundLoginCompressionPacket packet -> connection.setupCompression(packet.getCompressionThreshold(), false);
            case ClientboundCustomQueryPacket query ->
                connection.send(new ServerboundCustomQueryAnswerPacket(query.transactionId(), null));
            case ClientboundLoginFinishedPacket login -> {
                if (!login.gameProfile().id().equals(loginId)) throw new AssertionError("wrong profile");
                connection.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, listener(ClientConfigurationPacketListener.class));
                connection.send(ServerboundLoginAcknowledgedPacket.INSTANCE);
                connection.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
            }
            case ClientboundSelectKnownPacks packs -> connection.send(new ServerboundSelectKnownPacks(List.of()));
            case ClientboundRegistryDataPacket registry -> data.appendContents(registry.registry(), registry.entries());
            case ClientboundUpdateTagsPacket tags -> data.appendTags(tags.getTags());
            case ClientboundFinishConfigurationPacket finish -> {
                registries = data.collectGameRegistries(ResourceProvider.EMPTY,
                        ClientRegistryLayer.createRegistryAccess().compositeAccess(), false);
                var factory = RegistryFriendlyByteBuf.decorator(registries);
                connection.setupInboundProtocol(GameProtocols.CLIENTBOUND_TEMPLATE.bind(factory), listener(ClientGamePacketListener.class));
                connection.send(ServerboundFinishConfigurationPacket.INSTANCE);
                connection.setupOutboundProtocol(GameProtocols.SERVERBOUND_TEMPLATE.bind(factory, () -> false));
            }
            case ClientboundLoginPacket login -> {
                entityId=login.playerId();gameMode=login.commonPlayerSpawnInfo().gameType();playing=true;
            }
            case ClientboundGameEventPacket event -> {
                if(event.getEvent()==ClientboundGameEventPacket.CHANGE_GAME_MODE)gameMode=GameType.byId((int)event.getParam());
            }
            case ClientboundSetHealthPacket health -> nativeHealth=health;
            case ClientboundSetExperiencePacket xp -> nativeXp=xp;
            case ClientboundPlayerAbilitiesPacket abilities -> nativeAbilities=abilities;
            case ClientboundUpdateMobEffectPacket effect -> {
                if(effect.getEntityId()==entityId)
                    nativeEffects.put(effect.getEffect().unwrapKey().orElseThrow().identifier().toString(),effect);
            }
            case ClientboundPlayerPositionPacket position -> {
                pose = PositionMoveRotation.calculateAbsolute(pose, position.change(), position.relatives());
                if (pose.position().equals(destination)) delayedTeleport = position.id();
                else acknowledge(position.id());
            }
            case ClientboundContainerSetContentPacket content -> {
                if (content.containerId() == 0) inventory = List.copyOf(content.items());
            }
            case ClientboundSetHeldSlotPacket held -> selected = held.slot();
            case ClientboundKeepAlivePacket ping -> connection.send(new ServerboundKeepAlivePacket(ping.getId()));
            case ClientboundPingPacket ping -> connection.send(new ServerboundPongPacket(ping.getId()));
            case ClientboundChunkBatchFinishedPacket end -> connection.send(new ServerboundChunkBatchReceivedPacket(8));
            default -> { }
        }
    }

    private static void refused(InetSocketAddress address, String name) throws Exception {
        try (var client = new PlayerProcessTest(address, name)) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (client.denied == null && client.connection.isConnected() && System.nanoTime() < deadline) {
                client.connection.tick();
                Thread.sleep(25);
            }
            if (client.playing || !"Player probe not available".equals(client.denied))
                throw new AssertionError("unexpected login outcome " + client.denied, client.failure);
        }
    }

    private void acknowledge(int teleport) {
        connection.send(new ServerboundAcceptTeleportationPacket(teleport));
        connection.send(new ServerboundMovePlayerPacket.PosRot(pose.position(), pose.yRot(), pose.xRot(), false, false));
    }

    private void awaitLogin() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        while (System.nanoTime() < deadline) {
            if (failure != null || !connection.isConnected()) throw new AssertionError("connection ended", failure);
            connection.tick();
            var contents = inventory;
            if (playing && delayedTeleport >= 0 && selected == 6 && contents.size() == 46 && contents.get(42).is(Items.REPEATER)
                    && contents.get(45).getCount() == 43 && pose.position().equals(destination)
                    && pose.yRot() == 112.5F && pose.xRot() == -23.25F) {
                System.out.println("PASS native login, teleport, selected slot and inventory packets");
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("login stalled " + playing + " / " + pose + " / " + inventory + " / " + selected);
    }

    @Override public void close() { connection.disconnect(Component.literal("test finished")); }

    private static <T> T get(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(8, TimeUnit.SECONDS);
    }

    private void compare(PlayerSnapshot frame, long time) throws IOException {
        if (frame.gameTime() != time || !frame.id().equals(ID) || frame.selected() != selected
                || frame.x() != pose.position().x || frame.y() != pose.position().y || frame.z() != pose.position().z
                || frame.yaw() != pose.yRot() || frame.pitch() != pose.xRot())
            throw new AssertionError("player frame and native teleport differ");
        var raw = new DataInputStream(new ByteArrayInputStream(frame.inventory()));
        var tag = net.minecraft.nbt.NbtIo.read(raw, net.minecraft.nbt.NbtAccounter.create(4194304));
        var problems = new net.minecraft.util.ProblemReporter.Collector();
        var input = net.minecraft.world.level.storage.TagValueInput.create(problems, registries, tag);
        var slots = new HashMap<Integer, ItemStack>();
        for (var entry : input.listOrEmpty("Inventory", net.minecraft.world.ItemStackWithSlot.CODEC))
            if (slots.putIfAbsent(entry.slot(), entry.stack()) != null) throw new AssertionError("duplicate slot");
        if (raw.read() != -1 || !problems.isEmpty() || slots.size() != 5
                || !slots.get(0).is(Items.QUARTZ) || slots.get(0).getCount() != 9
                || !slots.get(6).is(Items.REPEATER) || slots.get(6).getCount() != 27
                || !"GT probe".equals(slots.get(6).getHoverName().getString())
                || !slots.get(23).is(Items.OBSERVER) || slots.get(23).getCount() != 11
                || !slots.get(39).is(Items.IRON_HELMET) || !slots.get(40).is(Items.REDSTONE))
            throw new AssertionError("lost inventory contents");
        // Native inventory indices differ from the window's hotbar, helmet and offhand indices.
        Map.of(0, 36, 6, 42, 23, 23, 39, 5, 40, 45).forEach((slot, window) -> {
            if (!ItemStack.matches(slots.get(slot), inventory.get(window)))
                throw new AssertionError("client/server inventory disagreement at " + slot);
        });
    }

    /** Independent native packet observation + authoritative frozen bridge state. Ender and
     * exhaustion are server-only here; packet state is not fabricated to represent those fields. */
    private void checkGameplay(PlayerSnapshot frame,PlayerSnapshot initial)throws IOException{
        var decoded=NativePlayerData.decode(frame.inventory(),registries);
        var state=decoded.state();
        if(state==null)throw new AssertionError("New native capture lacks state tag");
        boolean legacy=false;
        if(initial!=null){
            var expected=NativePlayerData.decode(initial.inventory(),registries);
            legacy=expected.state()==null;
            if(!NativePlayerData.matches(expected,decoded.canonical()))throw new AssertionError("Authoritative gameplay restore mismatch");
        }
        var food=state.food();
        var hp=nativeHealth;var xp=nativeXp;var abilities=nativeAbilities;
        if(hp==null||xp==null||abilities==null||hp.getHealth()!=state.health()
                ||hp.getFood()!=food.getIntOr("foodLevel",-1)||hp.getSaturation()!=food.getFloatOr("foodSaturationLevel",Float.NaN)
                ||xp.getExperienceLevel()!=state.xpLevel()||xp.getExperienceProgress()!=state.xpProgress()||xp.getTotalExperience()!=state.xpTotal()
                ||gameMode!=state.mode()||abilities.isFlying()!=state.flying()
                ||abilities.getFlyingSpeed()!=state.flyingSpeed()||abilities.getWalkingSpeed()!=state.walkingSpeed())
            throw new AssertionError("Native gameplay packets disagree with source/receiver state: "+decoded.canonical());
        var standard=new net.minecraft.world.entity.player.Abilities();state.mode().updatePlayerAbilities(standard);
        if(abilities.isInvulnerable()!=standard.invulnerable||abilities.canFly()!=standard.mayfly
                ||abilities.canInstabuild()!=standard.instabuild)throw new AssertionError("Unexpected native ability flags");
        for(var effect:state.effects()){
            var key=effect.getEffect().unwrapKey().orElseThrow().identifier().toString();
            var packet=nativeEffects.get(key);
            if(packet==null||packet.getEffectAmplifier()!=effect.getAmplifier()
                    ||packet.isEffectAmbient()!=effect.isAmbient()||packet.isEffectVisible()!=effect.isVisible()
                    ||packet.effectShowsIcon()!=effect.showIcon()
                    ||packet.getEffectDurationTicks()!=effect.getDuration())
                throw new AssertionError("Native effect packet disagrees: "+key+" packet="+packet+" state="+effect.getDuration());
        }
        if(legacy){
            if(state.mode()!=GameType.SURVIVAL||!state.effects().isEmpty()||!state.enderItems().isEmpty()
                    ||state.xpLevel()!=0||state.xpTotal()!=0)
                throw new AssertionError("Legacy inventory-only input invented gameplay state");
            System.out.println("PASS older inventory-only payload restored while native gameplay remains target defaults");
            return;
        }
        if(state.health()!=12.5F||state.absorption()!=2.5F||food.getIntOr("foodLevel",-1)!=13
                ||food.getFloatOr("foodSaturationLevel",-1)!=3.75F||food.getFloatOr("foodExhaustionLevel",-1)!=2.25F
                ||(initial==null&&food.getIntOr("foodTickTimer",-1)!=7)||state.xpLevel()!=7||state.xpProgress()!=0.375F||state.xpTotal()!=133
                ||state.mode()!=GameType.CREATIVE||!state.flying()||state.flyingSpeed()!=0.0625F||state.walkingSpeed()!=0.125F
                ||state.effects().size()!=2||state.enderItems().size()!=2)
            throw new AssertionError("Fixture's actual native nondefault gameplay data not captured: "+decoded.canonical());
        var first=state.enderItems().get(0);var last=state.enderItems().get(1);
        if(first.slot()!=2||!first.stack().is(Items.LAPIS_LAZULI)||first.stack().getCount()!=17
                ||last.slot()!=26||!last.stack().is(Items.ENDER_PEARL)||last.stack().getCount()!=3
                ||!"Native ender probe".equals(last.stack().getHoverName().getString()))
            throw new AssertionError("Native ender contents lost");
        boolean hidden=false;
        for(var row:decoded.canonical().getCompoundOrEmpty(NativePlayerData.STATE).getListOrEmpty("Effects"))
            if(row instanceof CompoundTag effect&&"minecraft:night_vision".equals(effect.getStringOr("id","")))
                hidden=effect.get("hidden_effect") instanceof CompoundTag;
        if(!hidden)throw new AssertionError("Native hidden effect chain lost");
        System.out.println("PASS actual gameplay packets and authoritative frame: health="+state.health()+" absorption="+state.absorption()
                +" food="+food+" XP="+state.xpLevel()+"/"+state.xpProgress()+"/"+state.xpTotal()
                +" effects="+state.effects()+" ender="+state.enderItems()+" mode="+state.mode()+" flying="+state.flying());
        if(initial==null)checkMalformed(decoded.canonical());
    }

    private void checkMalformed(CompoundTag captured)throws IOException{
        var old=captured.copy();old.remove(NativePlayerData.STATE);
        if(NativePlayerData.decode(NativePlayerData.bytes(old),registries).state()!=null)
            throw new AssertionError("Inventory-only payload misidentified");
        var invalid=new ArrayList<CompoundTag>();
        var permission=captured.copy();permission.getCompoundOrEmpty(NativePlayerData.STATE).putInt("permissionLevel",4);invalid.add(permission);
        var health=captured.copy();health.getCompoundOrEmpty(NativePlayerData.STATE).putFloat("Health",Float.NaN);invalid.add(health);
        var slots=captured.copy();
        var ender=slots.getCompoundOrEmpty(NativePlayerData.STATE).getListOrEmpty("EnderItems");
        ender.add(ender.getLast().copy());invalid.add(slots);
        var effects=captured.copy();
        effects.getCompoundOrEmpty(NativePlayerData.STATE).getListOrEmpty("Effects").getCompoundOrEmpty(0).putInt("amplifier",999);invalid.add(effects);
        var authority=captured.copy();authority.getCompoundOrEmpty(NativePlayerData.STATE).putBoolean("Invulnerable",true);invalid.add(authority);
        for(var tag:invalid){
            try{NativePlayerData.decode(NativePlayerData.bytes(tag),registries);throw new AssertionError("Malformed state accepted: "+tag);}
            catch(IOException expected){}
        }
        System.out.println("PASS inventory-only legacy decode; rejected injected permission/ability, NaN health, duplicate ender slot, malformed effect");
    }

    private static PlayerSnapshot waitFor(FabricProcessBackend.Link link, PlayerSnapshot.Status expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        while (true) {
            var observation = get(link.observePlayer());
            if (observation.status() == expected) return observation.snapshot();
            if (System.nanoTime() >= deadline || observation.status() == PlayerSnapshot.Status.REJECTED)
                throw new AssertionError("expected " + expected + " but got " + observation.status());
            Thread.sleep(30);
        }
    }

    private static PlayerSnapshot run(Path java, Path dir, int port, Executor executor, PlayerSnapshot initial,
                                      SessionTrace trace) throws Exception {
        var backend = trace == null ? FabricProcessBackend.playerProbe(java, dir, System.out::println, ID, initial)
                : FabricProcessBackend.sessionProbe(java, dir, System.out::println, ID, trace.initial());
        var run = BackendRun.start(backend, executor, trace == null ? ExecutionBackend.Capability.PLAYER_SNAPSHOT
                : ExecutionBackend.Capability.FROZEN_SESSION);
        FabricProcessBackend.Link link;
        PlayerSnapshot result;
        try (run) {
            link = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            while (!link.readyForLogin()) {
                if (run.isRetired() || link.failure() != null || System.nanoTime() > deadline)
                    throw new AssertionError("player handshake failed", link.failure());
                Thread.sleep(40);
            }
            var clock = get(link.readClock());
            if (link.playerPort() != port || !clock.frozen() || clock.stepping()
                    || get(link.observePlayer()).status() != PlayerSnapshot.Status.WAITING)
                throw new AssertionError("invalid pre-login state");
            if (get(link.apply(TickCommand.RESUME)).accepted() || get(link.apply(TickCommand.step(1))).accepted())
                throw new AssertionError("advanced before player login");
            var address = new InetSocketAddress("127.0.0.1", link.playerPort());
            refused(address, "OtherProbe");
            if (get(link.observePlayer()).status() != PlayerSnapshot.Status.WAITING)
                throw new AssertionError("wrong identity consumed the handoff");
            try (var client = new PlayerProcessTest(address, NAME)) {
                client.awaitLogin();
                client.connection.send(new ServerboundPlayerLoadedPacket());
                if (get(link.observePlayer()).status() != PlayerSnapshot.Status.SYNCING)
                    throw new AssertionError("read before teleport confirmation");
                if (trace != null && (get(link.captureSession(SessionTrace.AREA)).isPresent()
                        || get(link.apply(TickCommand.step(1))).accepted()))
                    throw new AssertionError("released before teleport confirmation");
                client.acknowledge(client.delayedTeleport);
                result = waitFor(link, PlayerSnapshot.Status.CAPTURED);
                client.compare(result, clock.gameTime());
                var restoreFrame=trace==null?initial:trace.initial()==null?null:trace.initial().player();
                client.checkGameplay(result,restoreFrame);
                if (trace != null) trace.check(link, clock.gameTime(), client::compare);
                if (trace == null || !trace.drift) {
                    if (!get(link.apply(TickCommand.RESUME)).accepted()
                            || get(link.observePlayer()).status() != PlayerSnapshot.Status.UNAVAILABLE)
                        throw new AssertionError("captured running player");
                    if (trace != null && get(link.captureSession(SessionTrace.AREA)).isPresent())
                        throw new AssertionError("captured running session");
                    // After verification the pending-player hold must no longer suppress native gameplay.
                    Thread.sleep(300);
                    get(link.apply(TickCommand.PAUSE));
                    var before=NativePlayerData.decode(result.inventory(),client.registries).state();
                    if(before!=null&&!before.effects().isEmpty()){
                        var afterFrame=waitFor(link,PlayerSnapshot.Status.CAPTURED);
                        var after=NativePlayerData.decode(afterFrame.inventory(),client.registries).state();
                        var first=before.effects().getFirst();
                        var current=after.effects().stream().filter(e->e.getEffect().unwrapKey().equals(first.getEffect().unwrapKey())).findFirst().orElseThrow();
                        if(current.getDuration()>=first.getDuration())throw new AssertionError("Verified player gameplay tick hold did not release");
                        System.out.println("PASS verified native gameplay resumed: "+first.getDuration()+" -> "+current.getDuration());
                    }
                    System.out.println("PASS frozen " + (initial == null ? "source" : "restore")
                            + " UUID, game time, position, angles, selected slot, components, equipment and offhand");
                }
            }
            var terminal = trace != null && trace.drift ? PlayerSnapshot.Status.REJECTED : PlayerSnapshot.Status.DEPARTED;
            waitFor(link, terminal);
            if (trace != null && get(link.captureSession(SessionTrace.AREA)).isPresent())
                throw new AssertionError("captured departed player");
            refused(address, NAME);
            if (!get(link.readClock()).frozen() || get(link.apply(TickCommand.step(1))).accepted()
                    || get(link.observePlayer()).status() != terminal)
                throw new AssertionError("clock or profile reused after disconnect");
            System.out.println("PASS blocked wrong profile, early ticks and same-profile reconnect");
        } finally {
            if (!run.awaitRetired(30000)) throw new AssertionError("test server not reaped");
        }
        if (!(get(link.termination()) instanceof Process process) || process.exitValue() != 0)
            throw new AssertionError("wrong server exit");
        try {
            get(link.observePlayer());
            throw new AssertionError("retired player still readable");
        } catch (ExecutionException expected) {
            if (!(expected.getCause() instanceof RejectedExecutionException)) throw expected;
        }
        return result;
    }

    private static void rejectDuplicate(Path java, Path dir, Executor executor, PlayerSnapshot frame) throws Exception {
        var tag = net.minecraft.nbt.NbtIo.read(new DataInputStream(new ByteArrayInputStream(frame.inventory())),
                net.minecraft.nbt.NbtAccounter.create(4194304));
        var items = tag.getListOrEmpty("Inventory");
        items.add(items.getLast().copy());
        var bytes = new ByteArrayOutputStream();
        net.minecraft.nbt.NbtIo.write(tag, new DataOutputStream(bytes));
        var invalid = new PlayerSnapshot(ID, frame.gameTime(), frame.x(), frame.y(), frame.z(),
                frame.yaw(), frame.pitch(), frame.selected(), bytes.toByteArray());
        var backend = FabricProcessBackend.playerProbe(java, dir, System.out::println, ID, invalid);
        var run = BackendRun.start(backend, executor, ExecutionBackend.Capability.PLAYER_SNAPSHOT);
        try (run) {
            var link = run.host();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(135);
            while (!link.readyForLogin() && link.failure() == null && System.nanoTime() < deadline) Thread.sleep(30);
            if (link.readyForLogin() || !(link.failure() instanceof ClockBridge.StartupRejected error)
                    || error.reason() != ClockBridge.Rejection.INSTALL)
                throw new AssertionError("duplicate stack not refused at bootstrap", link.failure());
        } finally {
            if (!run.awaitRetired(30000)) throw new AssertionError("invalid player server not reaped");
        }
        System.out.println("PASS duplicate stack refused before login");
    }

    private static void rejectOldBridge(Path java,Path dir,int port,Executor executor,PlayerSnapshot frame)throws Exception{
        var backend=FabricProcessBackend.playerProbe(java,dir,System.out::println,ID,frame);
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.PLAYER_SNAPSHOT);
        try(run){
            var link=run.host();
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!link.readyForLogin()&&link.failure()==null&&System.nanoTime()<until)Thread.sleep(30);
            if(link.readyForLogin()||!(link.failure() instanceof ClockBridge.StartupRejected problem)
                    ||problem.reason()!=ClockBridge.Rejection.INSTALL)
                throw new AssertionError("Older bridge did not refuse tagged state before native login",link.failure());
        }finally{
            if(!run.awaitRetired(30000))throw new AssertionError("Old bridge not reaped");
        }
        System.out.println("PASS actual old inventory-only bridge refused new tagged gameplay state before login");
    }

    static PlayerSnapshot legacy(PlayerSnapshot frame)throws IOException{
        var in=new DataInputStream(new ByteArrayInputStream(frame.inventory()));
        var tag=NbtIo.read(in,NbtAccounter.create(4L*PlayerSnapshot.MAX_BYTES));
        tag.remove(NativePlayerData.STATE);
        return new PlayerSnapshot(frame.id(),frame.gameTime(),frame.x(),frame.y(),frame.z(),
                frame.yaw(),frame.pitch(),frame.selected(),NativePlayerData.bytes(tag));
    }

    private static void rejectContextPeer(Path java,Path dir,Executor executor,FrozenSession frame)throws Exception{
        var backend=FabricProcessBackend.sessionInstrumented(java,dir,System.out::println,ID,frame);
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.WORLD_CONTEXT);
        try(run){
            var link=run.host();
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!link.readyForLogin()&&link.failure()==null&&System.nanoTime()<until)Thread.sleep(30);
            if(link.readyForLogin()||link.failure()==null)throw new AssertionError("Older contextless bridge admitted context");
            System.out.println("PASS actual prior contextless bridge refused context-aware negotiation before native login: "+link.failure());
        }finally{if(!run.awaitRetired(30000))throw new AssertionError("Old context peer not reaped");}
    }

    private static void legacyContext(Path java,Path dir,int port,Executor executor,FrozenSession frame)throws Exception{
        if(frame.context()!=null)throw new AssertionError("Expected legacy frame");
        var backend=FabricProcessBackend.sessionInstrumented(java,dir,System.out::println,ID,frame);
        if(backend.profile().capabilities().contains(ExecutionBackend.Capability.WORLD_CONTEXT))
            throw new AssertionError("Legacy context invented");
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.FROZEN_SESSION);
        FabricProcessBackend.Link link;
        try(run){
            link=run.host();
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!link.readyForLogin()){
                if(link.failure()!=null||run.isRetired()||System.nanoTime()>until)throw new AssertionError("Legacy context boot failed",link.failure());
                Thread.sleep(30);
            }
            try(var client=new PlayerProcessTest(new InetSocketAddress("127.0.0.1",port),NAME)){
                client.awaitLogin();client.acknowledge(client.delayedTeleport);
                client.connection.send(new ServerboundPlayerLoadedPacket());
                var observed=waitFor(link,PlayerSnapshot.Status.CAPTURED);
                client.checkGameplay(observed,frame.player());
                var nativeFrame=get(link.captureSession(frame.positions())).orElseThrow();
                if(nativeFrame.context()!=null)throw new AssertionError("Legacy context invented on capture");
                System.out.println("PASS actual legacy v1 contextless receiver admitted, native frame context remains absent");
            }
        }finally{if(!run.awaitRetired(30000))throw new AssertionError("Legacy context receiver not reaped");}
        if(!(get(link.termination()) instanceof Process process)||process.exitValue()!=0)throw new AssertionError("Legacy context exit");
    }

    private boolean inventoryMatches(PlayerSnapshot frame)throws IOException{
        if(registries==null||inventory.size()!=46)return false;
        var tag=net.minecraft.nbt.NbtIo.read(new DataInputStream(new ByteArrayInputStream(frame.inventory())),
                net.minecraft.nbt.NbtAccounter.create(4L<<20));
        var problems=new net.minecraft.util.ProblemReporter.Collector();
        var input=net.minecraft.world.level.storage.TagValueInput.create(problems,registries,tag);
        var slots=new HashMap<Integer,ItemStack>();
        for(var entry:input.listOrEmpty("Inventory",net.minecraft.world.ItemStackWithSlot.CODEC))
            if(slots.putIfAbsent(entry.slot(),entry.stack())!=null)throw new IOException("duplicate archive slot");
        if(!problems.isEmpty())throw new IOException("archive inventory decode");
        for(int slot=0;slot<=40;slot++){
            int menu=slot<9?36+slot:slot<36?slot:slot<40?44-slot:45;
            if(!ItemStack.matches(slots.getOrDefault(slot,ItemStack.EMPTY),inventory.get(menu)))return false;
        }
        return true;
    }

    private void awaitEmbedded(PlayerSnapshot frame)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(System.nanoTime()<until){
            if(failure!=null||!connection.isConnected())throw new IOException("Embedded archive receiver login failed",failure);
            connection.tick();
            if(playing&&delayedTeleport>=0&&selected==frame.selected()
                    &&pose.position().equals(destination)&&pose.yRot()==frame.yaw()&&pose.xRot()==frame.pitch()
                    &&inventoryMatches(frame))return;
            Thread.sleep(25);
        }
        throw new AssertionError("Native client did not receive embedded archive position and inventory");
    }

    /** The input file came from a real in-game /oleland independent export, not a source fixture. */
    private static void runEmbedded(Path java,Path dir,int port,Executor executor,Path archive,String review,boolean integrated)throws Exception{
        String name="OlelandSelfTest";
        UUID id=UUIDUtil.createOfflinePlayerUUID(name);
        var initial=SessionArchive.read(archive,review,id);
        destination=new Vec3(initial.player().x(),initial.player().y(),initial.player().z());
        var backend=FabricProcessBackend.sessionProbe(java,dir,System.out::println,id,initial);
        var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.FROZEN_SESSION);
        FabricProcessBackend.Link link;
        try(run){
            link=run.host();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
            while(!link.readyForLogin()){
                if(link.failure()!=null||run.isRetired()||System.nanoTime()>deadline)
                    throw new AssertionError("embedded archive receiver startup failed",link.failure());
                Thread.sleep(40);
            }
            var clock=get(link.readClock());
            if(!clock.frozen()||clock.stepping()||clock.gameTime()!=initial.player().gameTime()||link.playerPort()!=port)
                throw new AssertionError("wrong restored frozen clock");
            try(var client=new PlayerProcessTest(new InetSocketAddress("127.0.0.1",port),name)){
                client.awaitEmbedded(initial.player());
                client.acknowledge(client.delayedTeleport);
                client.connection.send(new ServerboundPlayerLoadedPacket());
                var observed=waitFor(link,PlayerSnapshot.Status.CAPTURED);
                if(!NativePlayerData.matches(NativePlayerData.decode(initial.player().inventory(),client.registries),
                        NativePlayerData.decode(observed.inventory(),client.registries).canonical()))throw new AssertionError("archived player data changed");
                var restored=get(link.captureSession(initial.positions())).orElseThrow();
                if(!restored.positions().equals(initial.positions())||restored.player().gameTime()!=clock.gameTime()||!Objects.equals(initial.context(),restored.context()))
                    throw new AssertionError("embedded archive batch did not verify");
                verifyRealArchiveContents(restored,integrated);
                if(!get(link.apply(TickCommand.step(10))).accepted())throw new AssertionError("embedded frame step refused");
                long target=clock.gameTime()+10;
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while(true){
                    var after=get(link.readClock());
                    if(after.frozen()&&!after.stepping()&&after.gameTime()==target)break;
                    if(after.gameTime()>target||System.nanoTime()>until)throw new AssertionError("native step not exact");
                    Thread.sleep(40);
                }
                var after=get(link.captureSession(initial.positions())).orElseThrow();
                if(after.player().gameTime()!=target)throw new AssertionError("wrong subsequent time");
                verifyRealArchiveContents(after,integrated);
                if(integrated&&initial.context()!=null){
                    var context=after.context();
                    if(context==null||context.gameTime()!=target||context.dayTime()!=initial.context().dayTime()
                            ||!context.rules().equals(initial.context().rules())||!context.border().equals(initial.context().border())
                            ||context.difficulty()!=initial.context().difficulty()||context.difficultyLocked()!=initial.context().difficultyLocked())
                        throw new AssertionError("original integrated native world context changed unexpectedly");
                    System.out.println("PASS direct actual context preserved across native 10 ticks, day "+context.dayTime()+", rules "+context.rules().size());
                }
                System.out.println("PASS actual "+(integrated?"original integrated":"embedded")+" game archive: native login and player state, "+initial.positions().size()
                        +" chunks, "+(integrated?"nine-copper barrel and actual pending glass tick":"five-diamond chest")
                        +", independently advanced native GT "+clock.gameTime()+" -> "+target);
            }
        }finally{
            if(!run.awaitRetired(30000))throw new AssertionError("embedded receiver did not retire");
        }
        if(!(get(link.termination()) instanceof Process child)||child.exitValue()!=0)throw new AssertionError("embedded receiver exit");
    }

    private static void verifyRealArchiveContents(FrozenSession frame,boolean integrated)throws Exception{
        boolean storage=false,scheduled=false;
        for(var chunk:frame.chunks().frames()){
            var nbt=net.minecraft.nbt.NbtIo.read(new DataInputStream(new ByteArrayInputStream(chunk.nbt())),
                    net.minecraft.nbt.NbtAccounter.create(16L<<20));
            for(var value:nbt.getListOrEmpty("block_entities")){
                var tag=(net.minecraft.nbt.CompoundTag)value;
                if(!(integrated?"minecraft:barrel":"minecraft:chest").equals(tag.getStringOr("id","")))continue;
                for(var item:tag.getListOrEmpty("Items")){
                    var data=(net.minecraft.nbt.CompoundTag)item;
                    if((integrated?"minecraft:copper_ingot":"minecraft:diamond").equals(data.getStringOr("id",""))
                            &&data.getIntOr("count",0)==(integrated?9:5))storage=true;
                }
            }
            if(integrated)for(var value:nbt.getListOrEmpty("block_ticks")){
                var tick=(net.minecraft.nbt.CompoundTag)value;
                if("minecraft:glass".equals(tick.getStringOr("i",""))&&tick.getIntOr("t",0)>0)scheduled=true;
            }
        }
        if(!storage||integrated&&!scheduled)throw new AssertionError("actual source container or native pending tick lost");
    }

    record CapturedStatic(FrozenSession frame,RegistryAccess.Frozen registries){}

    /** Actual native source login and two distant static chunks. No synthetic terrain postprocessing. */
    record CapturedPaper(java.util.List<FrozenSession> frames,net.minecraft.core.RegistryAccess registries){}
    static CapturedPaper paperActive(Path java,Path directory,int port)throws Exception{
        destination=new Vec3(-517.25,-60,673.75);
        var backend=FabricProcessBackend.sessionProbe(java,directory,System.out::println,ID,null);
        var area=List.of(new ChunkBatch.Position(-33,42));
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.WORLD_CONTEXT);
            var frames=new java.util.ArrayList<FrozenSession>();net.minecraft.core.RegistryAccess registries;
            FabricProcessBackend.Link link;
            try(run){
                link=run.host();long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
                while(!link.readyForLogin()){
                    if(link.failure()!=null||run.isRetired()||System.nanoTime()>until)throw new AssertionError("Active source boot failed",link.failure());
                    Thread.sleep(30);
                }
                if(link.playerPort()!=port)throw new AssertionError("Wrong active source port");
                var clock=get(link.readClock());if(!clock.frozen())throw new AssertionError("Source not frozen");
                try(var client=new PlayerProcessTest(new InetSocketAddress("127.0.0.1",port),NAME)){
                    client.awaitLogin();client.acknowledge(client.delayedTeleport);client.connection.send(new ServerboundPlayerLoadedPacket());
                    var player=waitFor(link,PlayerSnapshot.Status.CAPTURED);client.checkGameplay(player,null);
                    registries=client.registries;
                    for(int step=0;step<=12;step++){
                        if(step!=0){
                            long expected=clock.gameTime()+step;
                            if(!get(link.apply(TickCommand.step(1))).accepted())throw new AssertionError("Actual source step refused");
                            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                            while(true){
                                var now=get(link.readClock());
                                if(now.frozen()&&!now.stepping()&&now.gameTime()==expected)break;
                                if(now.gameTime()>expected||System.nanoTime()>deadline)throw new AssertionError("Actual source tick diverged "+now);
                                Thread.sleep(15);
                            }
                        }
                        var frame=get(link.captureSession(area)).orElseThrow(()->new AssertionError("Missing actual source active frame"));
                        if(frame.context()==null||frame.player().gameTime()!=clock.gameTime()+step)throw new AssertionError("Mixed source phase time");
                        frames.add(frame);
                    }
                }
            }finally{if(!run.awaitRetired(30000))throw new AssertionError("Active source not retired");}
            if(!(get(link.termination()) instanceof Process child)||child.exitValue()!=0)throw new AssertionError("Active source exit");
            System.out.println("PASS actual frozen Fabric source per-tick native active frames and retirement "+frames.size());
            return new CapturedPaper(List.copyOf(frames),registries);
        }
    }

    static CapturedStatic staticTerrain(Path java,Path directory,int port)throws Exception{
        destination=new Vec3(-517.25,-60,673.75);
        var backend=FabricProcessBackend.sessionProbe(java,directory,System.out::println,ID,null);
        var area=List.of(new ChunkBatch.Position(-33,42),new ChunkBatch.Position(31,42));
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(backend,executor,ExecutionBackend.Capability.WORLD_CONTEXT);
            FabricProcessBackend.Link link;CapturedStatic result;
            try(run){
                link=run.host();long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(135);
                while(!link.readyForLogin()){
                    if(link.failure()!=null||run.isRetired()||System.nanoTime()>until)throw new AssertionError("Static source boot failed",link.failure());
                    Thread.sleep(30);
                }
                if(link.playerPort()!=port)throw new AssertionError("Wrong static source port");
                var clock=get(link.readClock());if(!clock.frozen())throw new AssertionError("Source not frozen");
                try(var client=new PlayerProcessTest(new InetSocketAddress("127.0.0.1",port),NAME)){
                    client.awaitLogin();client.acknowledge(client.delayedTeleport);
                    client.connection.send(new ServerboundPlayerLoadedPacket());
                    var frame=waitFor(link,PlayerSnapshot.Status.CAPTURED);
                    client.checkGameplay(frame,null);
                    var session=get(link.captureSession(area)).orElseThrow(()->new AssertionError("Missing actual static source frame"));
                    if(session.context()==null||!session.positions().equals(area))throw new AssertionError("Incomplete actual static source archive");
                    result=new CapturedStatic(session,client.registries);
                }
            }finally{if(!run.awaitRetired(30000))throw new AssertionError("Static source not retired");}
            if(!(get(link.termination()) instanceof Process child)||child.exitValue()!=0)throw new AssertionError("Static source exit");
            System.out.println("PASS actual native Fabric static source capture and retirement "+area);
            return result;
        }
    }

    public static void main(String[] args) throws Exception {
        if (System.getenv("CLASSPATH") == null) throw new AssertionError("run via dedicated.ps1 -PlayerTest");
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var source = Path.of(args[1]);
        var java = Path.of(args[0]);
        int port = Integer.parseInt(args[2]);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            if(args.length==6&&(args[3].equals("embedded")||args[3].equals("integrated"))){
                runEmbedded(java,source,port,executor,Path.of(args[4]),args[5],args[3].equals("integrated"));return;
            }
            boolean combined = args.length == 4 && args[3].equals("combined");
            if (combined) destination = new Vec3(-517.25, -60, 673.75);
            var trace = combined ? new SessionTrace() : null;
            var frame = run(java, source, port, executor, null, trace);
            if (!combined) {
                rejectDuplicate(java, source.resolveSibling("player-invalid"), executor, frame);
                if(Files.isDirectory(source.resolveSibling("player-old")))
                    rejectOldBridge(java,source.resolveSibling("player-old"),port,executor,frame);
                if(Files.isDirectory(source.resolveSibling("player-legacy")))
                    run(java,source.resolveSibling("player-legacy"),port,executor,legacy(frame),null);
            }
            if (combined) {
                // Fixture review marker derives from the exact local bridge bytes.
                // Production commands use the complete ServerInstallation digest instead.
                String review=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(Files.readAllBytes(source.resolve("mods/oleland-fabric-bridge.jar"))));
                trace=trace.archived(source.resolveSibling("native-session.oleland"),review);
                System.out.println("Fixture archive review="+review);
                run(java, source.resolveSibling("player-drift"), port, executor, frame, trace.replay(0, true));
                if(Files.isDirectory(source.resolveSibling("player-context-drift")))
                    run(java,source.resolveSibling("player-context-drift"),port,executor,frame,trace.replay(0,true));
                if(Files.isDirectory(source.resolveSibling("player-context-old")))
                    rejectContextPeer(java,source.resolveSibling("player-context-old"),executor,trace.initial());
                if(Files.isDirectory(source.resolveSibling("player-context-legacy"))){
                    var path=source.resolveSibling("legacy-context-session.oleland");
                    SessionArchive.writeNew(path,review,trace.withoutContext());
                    legacyContext(java,source.resolveSibling("player-context-legacy"),port,executor,SessionArchive.read(path,review,ID));
                }
                run(java, source.resolveSibling("player-motion"), port, executor, frame, trace.replay(1, false));
            }
            run(java, source.resolveSibling("player-target"), port, executor, frame, trace);
        }
        System.out.println("PASS independent source and clean receiver, native login, delayed ack, disconnect and reaping");
    }
}
