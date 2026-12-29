package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.ClientPacketListenerAccessor;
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
    private final TagsApart.Names names=new TagsApart.Names();
    final ClientPacketListener listener;
    final ClientLevel level;
    final RegistryAccess registries;
    final ResourceKey<Level> dimension;
    final DimensionType type;
    final int viewDistance, simulationDistance;
    private NativeWorldHandle(ClientPacketListener listener, ClientLevel level, int view, int simulation) {
        this.listener=listener; this.level=level; registries=level.registryAccess();
        dimension=level.dimension(); type=level.dimensionType(); viewDistance=view; simulationDistance=simulation;
    }
    static NativeWorldHandle capture(Minecraft mc, ClientPacketListener source, ClientLevel level) {
        if (!mc.isSameThread() || source==null || level==null || mc.level!=level || mc.getConnection()!=source
                || source.getConnection().getPacketListener()!=source)
            throw new IllegalStateException("Source generation changed before native world capture");
        int view=((OptionsAccessor)mc.options).oleland$serverRenderDistance();
        int simulation=((ClientPacketListenerAccessor)source).oleland$serverSimulationDistance();
        return new NativeWorldHandle(source,level,view>0?view:mc.options.renderDistance().get(),
                simulation>0?simulation:mc.options.simulationDistance().get());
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
