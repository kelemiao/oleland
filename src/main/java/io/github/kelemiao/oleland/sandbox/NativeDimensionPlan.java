package io.github.kelemiao.oleland.sandbox;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.kernel.NativeRegistryPool;
import io.github.kelemiao.oleland.snapshot.SnapshotChunkGenerator;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import java.lang.ref.WeakReference;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.WorldStem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import java.io.*;
import java.nio.file.Path;
import java.util.List;

/** The three standard worlds still exist; a custom native source gets its own real LevelStem.
 * Do not normalize an unknown dimension name to overworld or assume equal heights mean equal types.
 * We can certify only what Minecraft's source NETWORK_CODEC actually exposes, not hidden server state. */
final class NativeDimensionPlan {
    final ResourceKey<LevelStem> source, waiting;
    final ResourceKey<DimensionType> sourceType;
    final List<ResourceKey<LevelStem>> stems;
    private final RegistryAccess registries;
    private final DimensionType actual;
    /** The explicitly requested operation is loaded/visible terrain only. No generator, plugins,
     * hidden server state or remote datapack behavior is claimed from a client connection. */
    record Grant(WeakReference<ClientLevel> level,WeakReference<ClientPacketListener> listener) {
        boolean owns(Minecraft mc) {return mc.level!=null && level.get()==mc.level && mc.getConnection()!=null && listener.get()==mc.getConnection();}
    }
    static boolean requiresChoice(ClientLevel level) {
        if(level==null)return false;
        var dimension=level.dimension();
        if(!dimension.equals(Level.OVERWORLD)&&!dimension.equals(Level.NETHER)&&!dimension.equals(Level.END))return true;
        var expected=dimension.equals(Level.NETHER)?BuiltinDimensionTypes.NETHER:dimension.equals(Level.END)?BuiltinDimensionTypes.END:BuiltinDimensionTypes.OVERWORLD;
        return level.dimensionTypeRegistration().unwrapKey().map(key->!key.equals(expected)).orElse(true);
    }
    static Grant request(Minecraft mc) {
        if(mc.level==null||mc.getConnection()==null)return null;
        return new Grant(new WeakReference<>(mc.level),new WeakReference<>(mc.getConnection()));
    }
    static void checkRequest(Minecraft mc,Grant grant) {
        if(grant!=null&&!grant.owns(mc) || requiresChoice(mc.level)&&grant==null)
            throw new IllegalStateException(net.minecraft.network.chat.Component.translatable("oleland.message.dimension_choice").getString());
    }

    NativeDimensionPlan(ClientLevel level) {
        registries=level.registryAccess();actual=level.dimensionType();
        source=ResourceKey.create(Registries.LEVEL_STEM,level.dimension().identifier());
        NativeRegistryPool.requireResourceKey(source.identifier().getNamespace(),source.identifier().getPath());
        waiting=source.equals(LevelStem.NETHER)?LevelStem.OVERWORLD:LevelStem.NETHER;
        stems=source.equals(LevelStem.OVERWORLD)||source.equals(LevelStem.NETHER)||source.equals(LevelStem.END)
                ?List.of(LevelStem.OVERWORLD,LevelStem.NETHER,LevelStem.END)
                :List.of(LevelStem.OVERWORLD,LevelStem.NETHER,LevelStem.END,source);
        sourceType=level.dimensionTypeRegistration().unwrapKey().orElseGet(()->{
            var home=defaultType(source);
            var builtin=registries.lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(home).value();
            if(wireForm(registries,builtin).equals(wireForm(registries,actual)))return home;
            throw new IllegalStateException("Source dimension type has no native registry key or exact standard match");
        });
        NativeRegistryPool.requireResourceKey(sourceType.identifier().getNamespace(),sourceType.identifier().getPath());
    }
    private static ResourceKey<DimensionType> defaultType(ResourceKey<LevelStem> key) {
        if(key.equals(LevelStem.NETHER))return BuiltinDimensionTypes.NETHER;
        return key.equals(LevelStem.END)?BuiltinDimensionTypes.END:BuiltinDimensionTypes.OVERWORLD;
    }
    ResourceKey<DimensionType> typeOf(ResourceKey<LevelStem> key) {
        return key.equals(source)?sourceType:defaultType(key);
    }
    private static JsonElement wireForm(RegistryAccess access,DimensionType t) {
        return DimensionType.NETWORK_CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE,access),t).getOrThrow();
    }
    void prepareOwnedOverlay(Path ownedWorld) {
        boolean overworld=sourceType.equals(BuiltinDimensionTypes.OVERWORLD)||sourceType.equals(BuiltinDimensionTypes.OVERWORLD_CAVES);
        boolean standard=overworld||sourceType.equals(BuiltinDimensionTypes.NETHER)||sourceType.equals(BuiltinDimensionTypes.END);
        if(standard&&actual.minY()==(overworld?-64:0)&&actual.height()==(overworld?384:256))return;
        var encoded=DimensionType.DIRECT_CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE,registries),actual);
        if(encoded.result().isEmpty()) {
            // The mandatory comparison after the real load is still decisive. An existing original
            // source pack can supply a type even if the client cannot export its complete direct codec.
            OlelandClient.LOGGER.warn("Sandbox: cannot export direct type {}; native reload must prove its network form",sourceType.identifier());
            return;
        }
        Path pack=ownedWorld.resolve("datapacks").resolve("oleland-dimension-type");
        var id=sourceType.identifier();
        Path target=NativeRegistryPool.jsonFile(pack,id.getNamespace(),"dimension_type",id.getPath(),false);
        try {
            NativeRegistryPool.writeUtf8(ownedWorld,target,encoded.result().orElseThrow().toString());
            NativeRegistryPool.writeUtf8(ownedWorld,pack.resolve("pack.mcmeta"),
                    "{\"pack\":{\"description\":\"Oleland native source dimension type\",\"min_format\":94,\"max_format\":94}}");
        } catch(IOException e){throw new UncheckedIOException("Cannot write owned source dimension overlay",e);}
    }
    void verifyLive(net.minecraft.server.level.ServerLevel target,net.minecraft.world.level.chunk.ChunkGenerator expected) {
        if(target==null || !target.dimension().identifier().equals(source.identifier())) throw new IllegalStateException("Native source dimension key mismatch");
        if(target.getChunkSource().getGenerator()!=expected || !(expected instanceof SnapshotChunkGenerator)) throw new IllegalStateException("Native source generator ownership mismatch");
        if(!target.dimensionTypeRegistration().is(sourceType) || !wireForm(registries,actual).equals(wireForm(target.registryAccess(),target.dimensionType())))
            throw new IllegalStateException("Native source dimension type mismatch");
    }
    void verify(WorldStem loaded, SnapshotChunkGenerator generator) {
        RegistryAccess target=loaded.registries().compositeAccess();
        var dimensions=target.lookupOrThrow(Registries.LEVEL_STEM);
        var result=dimensions.getOrThrow(source).value();
        var staging=dimensions.getOrThrow(waiting).value();
        if(generator==null || result.generator()!=generator || staging.generator()==generator
                || !result.type().is(sourceType) || !wireForm(registries,actual).equals(wireForm(target,result.type().value())))
            throw new IllegalStateException("Native dimension layout did not match source "+source.identifier()
                    +" ("+sourceType.identifier()+"); refusing takeover");
    }
}
