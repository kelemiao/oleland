import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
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
import net.minecraft.world.phys.Vec3;

/** A headless loopback client using the mapped game's real connection, registries and packet codecs. */
public final class OfflineLandingLogin implements AutoCloseable {
    private static final String NAME = "PlatformProbe";
    private final RegistryDataCollector data = new RegistryDataCollector();
    private final Connection connection;
    private volatile Throwable failure;
    private volatile RegistryAccess.Frozen registries;
    private volatile PositionMoveRotation pose = new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, 0, 0);
    private volatile List<ItemStack> inventory = List.of();
    private volatile int selected = -1;
    private static int absorptionAccessor;
    private volatile int entityId=-1;
    private volatile float absorbed=-1;
    private static void resolveAbsorption()throws Exception{
        var field=net.minecraft.world.entity.player.Player.class.getDeclaredField("DATA_PLAYER_ABSORPTION_ID");field.setAccessible(true);
        absorptionAccessor=((net.minecraft.network.syncher.EntityDataAccessor<?>)field.get(null)).id();
    }
    private volatile net.minecraft.world.level.GameType gameMode;
    private volatile ClientboundSetHealthPacket nativeHealth;
    private volatile ClientboundSetExperiencePacket nativeXp;
    private volatile ClientboundPlayerAbilitiesPacket nativeAbilities;
    private final Map<String,ClientboundUpdateMobEffectPacket> nativeEffects=new ConcurrentHashMap<>();
    private volatile boolean playing, acknowledged; private volatile int chunks;
    private volatile String denied;
    private final UUID loginId;

    private OfflineLandingLogin(InetSocketAddress address, String name) {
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
            case ClientboundLoginDisconnectPacket rejected -> denied=rejected.reason().getString();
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
                playing=true;entityId=login.playerId();gameMode=login.commonPlayerSpawnInfo().gameType();System.out.println("NATIVE_PLAY_LOGIN");
            }
            case ClientboundSetEntityDataPacket packet -> {
                if(packet.id()==entityId)for(var row:packet.packedItems())
                    if(row.id()==absorptionAccessor&&row.value() instanceof Float value)absorbed=value;
            }
            case ClientboundSetHealthPacket packet -> nativeHealth=packet;
            case ClientboundSetExperiencePacket packet -> nativeXp=packet;
            case ClientboundPlayerAbilitiesPacket packet -> nativeAbilities=packet;
            case ClientboundGameEventPacket packet -> {
                if(packet.getEvent()==ClientboundGameEventPacket.CHANGE_GAME_MODE)gameMode=net.minecraft.world.level.GameType.byId((int)packet.getParam());
            }
            case ClientboundUpdateMobEffectPacket packet -> {
                if(packet.getEntityId()==entityId)nativeEffects.put(packet.getEffect().unwrapKey().orElseThrow().identifier().toString(),packet);
            }
            case ClientboundPlayerPositionPacket position -> {
                pose = PositionMoveRotation.calculateAbsolute(pose, position.change(), position.relatives());
                acknowledge(position.id()); acknowledged=true; System.out.println("NATIVE_TELEPORT_ACK "+pose.position());
            }
            case ClientboundLevelChunkWithLightPacket chunk -> chunks++;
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

    private void acknowledge(int teleport) {
        connection.send(new ServerboundAcceptTeleportationPacket(teleport));
        connection.send(new ServerboundMovePlayerPacket.PosRot(pose.position(), pose.yRot(), pose.xRot(), false, false));
    }

    private void awaitLogin(int expectedX,int expectedY,int expectedZ,boolean bag,boolean state,boolean fresh) throws InterruptedException {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
        boolean loaded=false;
        while(System.nanoTime()<deadline){
            if(failure!=null||denied!=null||!connection.isConnected())throw new AssertionError("Connection ended: "+denied,failure);
            connection.tick();
            if(playing&&acknowledged&&!loaded){connection.send(new ServerboundPlayerLoadedPacket());loaded=true;}
            if(loaded&&chunks>0&&inventory.size()>0&&selected>=0){
                Vec3 actual=pose.position();
                if(!fresh&&(actual.x()!=expectedX+0.5||actual.y()!=expectedY||actual.z()!=expectedZ+0.5))
                    throw new AssertionError("Unexpected fresh spawn "+actual);
                if(bag){
                    var slots=inventory;var want=Map.of(36,net.minecraft.world.item.Items.QUARTZ,42,net.minecraft.world.item.Items.REPEATER,
                            23,net.minecraft.world.item.Items.OBSERVER,5,net.minecraft.world.item.Items.IRON_HELMET,45,net.minecraft.world.item.Items.REDSTONE);
                    var qty=Map.of(36,9,42,27,23,11,5,1,45,43);
                    boolean exact=slots.size()==46&&selected==6;
                    for(int i=0;exact&&i<slots.size();i++){
                        var s=slots.get(i);exact=want.containsKey(i)?s.is(want.get(i))&&s.getCount()==qty.get(i):s.isEmpty();
                        if(exact&&!s.isEmpty()){
                            var expected=new ItemStack(want.get(i),qty.get(i));
                            if(i==42)expected.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,Component.literal("GT probe"));
                            exact=ItemStack.matches(s,expected);
                        }
                    }
                    if(!exact){Thread.sleep(25);continue;}
                    if(state&&!fullGameplay()){Thread.sleep(25);continue;}
                    System.out.println("PASS all 46 native window slots, exact label, armor, offhand and selected hotbar");
                    if(state)System.out.println("PASS actual gameplay packets: health=12.5 absorption=2.5 food=13 saturation=3.75 XP=7/0.375/133 mode=CREATIVE flight speeds=0.0625/0.125 + two exact vanilla effects");
                }else if(selected!=0||inventory.stream().anyMatch(stack->!stack.isEmpty()))throw new AssertionError("Unexpected migrated inventory");
                System.out.println("PASS native fresh landing "+actual+(bag?" archive backpack":" inventory empty"));
                System.out.println("PASS native offline loopback login / teleport ack / chunks "+chunks+" / inventory "+inventory.size()+" / selected "+selected+" / UUID "+loginId);
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                while(System.nanoTime()<until){connection.tick();Thread.sleep(25);}
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Login stalled play="+playing+" ack="+acknowledged+" chunks="+chunks+" inventory="+inventory.size()+" selected="+selected);
    }
    private boolean fullGameplay(){
        var hp=nativeHealth;var xp=nativeXp;var abilities=nativeAbilities;
        var vision=nativeEffects.get("minecraft:night_vision");var absorption=nativeEffects.get("minecraft:absorption");
        return absorbed==2.5F&&hp!=null&&hp.getHealth()==12.5F&&hp.getFood()==13&&hp.getSaturation()==3.75F&&xp!=null
                &&xp.getExperienceLevel()==7&&xp.getExperienceProgress()==0.375F&&xp.getTotalExperience()==133
                &&gameMode==net.minecraft.world.level.GameType.CREATIVE&&abilities!=null&&abilities.isFlying()
                &&abilities.canFly()&&abilities.canInstabuild()&&abilities.isInvulnerable()
                &&abilities.getFlyingSpeed()==0.0625F&&abilities.getWalkingSpeed()==0.125F
                &&vision!=null&&vision.getEffectAmplifier()==1&&vision.getEffectDurationTicks()==1100
                &&!vision.isEffectAmbient()&&vision.isEffectVisible()&&vision.effectShowsIcon()
                &&absorption!=null&&absorption.getEffectAmplifier()==0&&absorption.getEffectDurationTicks()==900
                &&absorption.isEffectAmbient()&&!absorption.isEffectVisible()&&absorption.effectShowsIcon();
    }
    private static void verifyRefusal(InetSocketAddress addr,String profile,boolean fresh)throws Exception{
        try(var c=new OfflineLandingLogin(addr,profile)){
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(c.denied==null&&c.connection.isConnected()&&System.nanoTime()<until){c.connection.tick();Thread.sleep(20);}
            if(c.playing||c.acknowledged||c.denied==null||!(fresh?c.denied.toLowerCase(Locale.ROOT).contains("white"):c.denied.contains("No pending transfer for this identity")))
                throw new AssertionError("Expected explicit pre-login refusal for "+profile+" not "+c.denied);
            System.out.println("PASS rejected before PLAY: "+profile);
        }
    }
    @Override public void close() { connection.disconnect(Component.literal("test finished")); }

    public static void main(String[] args)throws Exception{
        boolean fresh=args.length==5&&args[4].equals("fresh");
        boolean state=args.length==5&&args[4].equals("gameplay");
        boolean bag=state||args.length==5&&args[4].equals("backpack");
        if(args.length!=4&&!bag&&!fresh)throw new IllegalArgumentException("loopback port x y z");
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();resolveAbsorption();
        var address=new InetSocketAddress("127.0.0.1",Integer.parseInt(args[0]));
        if(bag||fresh)verifyRefusal(address,"WrongProbe",fresh);
        try(var c=new OfflineLandingLogin(address,bag?"OlelandProbe":NAME)){c.awaitLogin(Integer.parseInt(args[1]),Integer.parseInt(args[2]),Integer.parseInt(args[3]),bag,state,fresh);}
        if(bag)verifyRefusal(address,"OlelandProbe",false);
        System.out.println("PASS disconnected");
        System.exit(0);
    }
}