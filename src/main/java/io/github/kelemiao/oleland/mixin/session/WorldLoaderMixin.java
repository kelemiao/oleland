package io.github.kelemiao.oleland.mixin.session;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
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
 * Loading a world's data begins with the tags of the game's static registries, which are read there
 * and written into the registries once everything is loaded: the right thing for a world the client is
 * about to be in, and the wrong thing for a sandbox's. The client is in the real server's world
 * throughout, and those registries hold that server's tags, which vanilla would take the place of.
 *
 * <p>So a sandbox's load reads none: its server then works with the tags that are bound already, the
 * real server's, which is what the client goes by too. It has to be done here and not by leaving out
 * the writing at the end, for the server's recipes and the like are read against the tags this step
 * collects, and would find none bound.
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
        if (factory == SandboxServer.stemFactory()) {
            return List.of();
        }
        return original.call(manager, access);
    }
}
