package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
import io.github.kelemiao.oleland.kernel.NativeHostAdmission;
import net.minecraft.network.Connection;
import io.github.kelemiao.oleland.mixin.session.OptionsAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.WorldData;

/** Per-source world load request and native result factory. A loader never finds its source
 * by asking which world happens to be displayed. Ordinary vanilla factories remain untouched. */
public final class NativeWorldHandle implements WorldLoader.ResultFactory<WorldData,WorldStem> {
    private static final java.util.concurrent.ConcurrentMap<ClientPacketListener,io.github.kelemiao.oleland.kernel.NativeRegistryPool.Epoch> EPOCHS=
            new com.google.common.collect.MapMaker().weakKeys().makeMap();
    private final io.github.kelemiao.oleland.kernel.NativeRegistryPool.Epoch epoch;
    final Object generation;
    private volatile io.github.kelemiao.oleland.kernel.NativeRegistryPool.Use pack;
    private volatile java.util.function.BooleanSupplier activeDisplay;
    private final TagsApart.Names names;
    final ClientPacketListener listener;
    final ClientLevel level;
    final RegistryAccess registries;
    final ResourceKey<Level> dimension;
    final NativeDimensionPlan layout;
    final NativeHostAdmission<Connection> admission;
    final com.mojang.authlib.GameProfile localGameProfile;
    final int viewDistance, simulationDistance;
    private NativeWorldHandle(ClientPacketListener listener, ClientLevel level, int view, int simulation, NativeHostAdmission.Profile profile, com.mojang.authlib.GameProfile localGameProfile) {
        this.listener=listener; this.level=level; registries=level.registryAccess();
        epoch=EPOCHS.computeIfAbsent(listener,unused->new io.github.kelemiao.oleland.kernel.NativeRegistryPool.Epoch());
        generation=epoch.capture();
        var weakOwner=new java.lang.ref.WeakReference<>(this);
        names=new TagsApart.Names(registries,()->{
            var owner=weakOwner.get();
            return owner!=null && owner.current() && owner.sourceIdentity();
        });
        admission=new NativeHostAdmission<>(profile);
        this.localGameProfile=localGameProfile;
        dimension=level.dimension(); layout=new NativeDimensionPlan(level); viewDistance=view; simulationDistance=simulation;
    }
    static NativeWorldHandle capture(Minecraft mc, ClientPacketListener source, ClientLevel level) {
        if (!mc.isSameThread() || source==null || level==null || mc.level!=level || mc.getConnection()!=source
                || SandboxSession.physicalListener(source.getConnection())!=source)
            throw new IllegalStateException("Source generation changed before native world capture");
        var user=mc.getUser();
        var profile=new NativeHostAdmission.Profile(user.getProfileId(),user.getName());
        var nativeProfile=mc.getGameProfile();
        if(nativeProfile==null||!profile.id().equals(nativeProfile.id())||!profile.name().equals(nativeProfile.name()))
            throw new IllegalStateException("Local native game profile differs from captured HELLO identity");
        int view=((OptionsAccessor)mc.options).oleland$serverRenderDistance();
        int simulation=((ClientPacketListenerAccessor)source).oleland$serverSimulationDistance();
        return new NativeWorldHandle(source,level,view>0?view:mc.options.renderDistance().get(),
                simulation>0?simulation:mc.options.simulationDistance().get(),profile,nativeProfile);
    }
    synchronized java.nio.file.Path acquirePack(java.nio.file.Path root) {
        requireCurrent();
        if(pack!=null)throw new IllegalStateException("Native world already has a registry pack");
        pack=RealRegistriesPack.acquire(this,root);
        requireCurrent(); // caller's backend disposal owns this lease even if publication is refused
        return pack.path();
    }
    synchronized void releasePack(boolean nativeClosed)throws java.io.IOException {
        names.retire();
        var previous=pack;pack=null;
        if(previous!=null){if(nativeClosed)previous.close();else previous.uncertain();}
    }
    boolean holdsPack(){return pack!=null;}
    boolean current() {return epoch.current(generation);}
    boolean sourceIdentity(){return listener.getLevel()==level
            &&SandboxSession.physicalListener(listener.getConnection())==listener;}
    boolean sourceCurrent(){return sourceIdentity()&&listener.getConnection().isConnected();}
    boolean sourceLost(){return sourceIdentity()&&!listener.getConnection().isConnected();}

    /** The actual already-admitted native host still lives on the same memory-channel pair.
     * Native server listener identity and profile (not just UUID) survive ordinary respawn. */
    boolean nativeHostPeer(){
        var client=admission.admittedClient();var accepted=admission.admittedServer();
        if(!SandboxSession.nativeMemoryPeers(client,accepted)
                ||!(SandboxSession.physicalListener(accepted) instanceof net.minecraft.server.network.ServerGamePacketListenerImpl play)
                ||play.player==null||play.player.connection!=play)return false;
        var identity=play.player.getGameProfile();
        return admission.matches(identity.id(),identity.name());
    }
    /** Bound once by the owning session, using its captured native client objects. */
    synchronized void bindActiveDisplay(java.util.function.BooleanSupplier lease){
        if(activeDisplay!=null)throw new IllegalStateException("Native display lease already bound");
        activeDisplay=java.util.Objects.requireNonNull(lease);
    }
    boolean activeDisplayCurrent(){var lease=activeDisplay;return lease!=null&&lease.getAsBoolean();}
    boolean nativeAuthorityCurrent(){
        return admission.permissionsAllowed(admission.admittedClient(),admission.admittedServer(),
                nativeHostPeer(),sourceCurrent(),sourceLost(),activeDisplayCurrent());
    }
    void requireCurrent(){if(!current())throw new IllegalStateException("Source native registry/tag generation changed");}
    /** Wrap the real native apply, not network arrival: a deferred tag packet has not changed
     * the source's registries. A local/retired listener must not invalidate somebody else's cache. */
    public static void applyTags(ClientPacketListener origin,Runnable vanilla) {
        Minecraft mc=Minecraft.getInstance();
        if(mc.isSameThread() && mc.getConnection()==origin && origin.getConnection().isConnected()
                && SandboxSession.installedNativePlay(origin.getConnection())==origin)
            EPOCHS.computeIfAbsent(origin,unused->new io.github.kelemiao.oleland.kernel.NativeRegistryPool.Epoch()).update(vanilla);
        else vanilla.run();
    }
    public WorldStem create(CloseableResourceManager manager, ReloadableServerResources data,
                            LayeredRegistryAccess<RegistryLayer> registries, WorldData world) {
        var target=registries.compositeAccess();
        if (target==this.registries) throw new IllegalStateException("Native world must not reuse the active source registry");
        TagsApart.publish(target,names);
        return new WorldStem(manager,data,registries,world);
    }
    public java.util.List<net.minecraft.core.Registry.PendingTags<?>> tags(
            java.util.List<net.minecraft.core.Registry.PendingTags<?>> pending) {
        return TagsApart.ofASandbox(pending,registries,names);
    }
}
