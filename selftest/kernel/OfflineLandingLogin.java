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
            case ClientboundLoginPacket login -> { playing = true; System.out.println("NATIVE_PLAY_LOGIN"); }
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

    private void awaitLogin(int expectedX,int expectedY,int expectedZ) throws InterruptedException {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
        boolean loaded=false;
        while(System.nanoTime()<deadline){
            if(failure!=null||denied!=null||!connection.isConnected())throw new AssertionError("Connection ended: "+denied,failure);
            connection.tick();
            if(playing&&acknowledged&&!loaded){connection.send(new ServerboundPlayerLoadedPacket());loaded=true;}
            if(loaded&&chunks>0&&inventory.size()>0&&selected>=0){
                Vec3 actual=pose.position();
                if(actual.x()!=expectedX+0.5||actual.y()!=expectedY||actual.z()!=expectedZ+0.5)
                    throw new AssertionError("Unexpected fresh spawn "+actual);
                if(selected!=0||inventory.stream().anyMatch(stack->!stack.isEmpty()))throw new AssertionError("Unexpected migrated inventory");
                System.out.println("PASS native fresh landing "+actual+" inventory empty");
                System.out.println("PASS native offline loopback login / teleport ack / chunks "+chunks+" / inventory "+inventory.size()+" / selected "+selected+" / UUID "+loginId);
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                while(System.nanoTime()<until){connection.tick();Thread.sleep(25);}
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Login stalled play="+playing+" ack="+acknowledged+" chunks="+chunks+" inventory="+inventory.size()+" selected="+selected);
    }
    @Override public void close() { connection.disconnect(Component.literal("test finished")); }

    public static void main(String[] args)throws Exception{
        if(args.length!=4)throw new IllegalArgumentException("loopback port x y z");
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        try(var c=new OfflineLandingLogin(new InetSocketAddress("127.0.0.1",Integer.parseInt(args[0])),NAME)){c.awaitLogin(Integer.parseInt(args[1]),Integer.parseInt(args[2]),Integer.parseInt(args[3]));}
        System.out.println("PASS disconnected");
        System.exit(0);
    }
}