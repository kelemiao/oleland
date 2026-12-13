package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.TagsApart;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * Loading a world's data begins with the tags of the game's static registries, which are read from
 * the world's packs there and written into the registries once everything is loaded. The right thing
 * for a world the client is about to be in, and the wrong thing for a sandbox's: the client is in the
 * real server's world throughout, and those registries are to keep that server's tags.
 *
 * <p>So for a sandbox's load what was read is handed on wrapped, with the writing left out, and nothing
 * else about it is changed. Why it cannot be left out altogether is told by {@link TagsApart}.
 *
 * <p>The sandbox's load is told by the factory it hands in, see {@link SandboxServer#stemFactory()}.
 */
@Mixin(WorldLoader.class)
public abstract class WorldLoaderMixin {
    @WrapOperation(method = "load", at = @At(value = "INVOKE", target = "Lnet/minecraft/tags/TagLoader;loadTagsForExistingRegistries(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/core/RegistryAccess;)Ljava/util/List;"))
    private static List<Registry.PendingTags<?>> oleland$theTagsAreTheRealServers(ResourceManager manager, RegistryAccess access,
                                                                                 Operation<List<Registry.PendingTags<?>>> original,
                                                                                 WorldLoader.InitConfig config,
                                                                                 WorldLoader.WorldDataSupplier<?> supplier,
                                                                                 WorldLoader.ResultFactory<?, ?> factory,
                                                                                 Executor background, Executor game) {
        List<Registry.PendingTags<?>> tags = original.call(manager, access);
        if (factory != SandboxServer.stemFactory()) {
            return tags;
        }
        return TagsApart.ofASandbox(tags);
    }
}
