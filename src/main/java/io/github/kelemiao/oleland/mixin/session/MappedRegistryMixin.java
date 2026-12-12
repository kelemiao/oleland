package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SessionMetadata;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.stream.Stream;

/**
 * Questions about tags that are asked while working for the real server are answered by the copy with
 * the real server's tags, and the tags the real server sends go to that copy instead of into the game's
 * own registry.
 */
@Mixin(MappedRegistry.class)
public abstract class MappedRegistryMixin<T> implements SessionMetadata.StaticClone {
    @Unique
    private boolean oleland$staticClone;

    @Override
    public boolean oleland$isStaticClone() {
        return oleland$staticClone;
    }

    @Override
    public void oleland$staticClone(boolean clone) {
        oleland$staticClone = clone;
    }

    @SuppressWarnings("unchecked")
    private Registry<T> oleland$remote() {
        return SessionMetadata.registry((Registry<T>) (Object) this);
    }

    @Inject(method = "get(Lnet/minecraft/tags/TagKey;)Ljava/util/Optional;", at = @At("HEAD"), cancellable = true)
    private void oleland$getTag(TagKey<T> tag, CallbackInfoReturnable<Optional<HolderSet.Named<T>>> cir) {
        Registry<T> remote = oleland$remote();
        if (remote != null) {
            cir.setReturnValue(remote.get(tag));
        }
    }

    @Inject(method = "getTags", at = @At("HEAD"), cancellable = true)
    private void oleland$listTags(CallbackInfoReturnable<Stream<HolderSet.Named<T>>> cir) {
        Registry<T> remote = oleland$remote();
        if (remote != null) {
            cir.setReturnValue(remote.getTags());
        }
    }

    @Inject(method = "prepareTagReload", at = @At("HEAD"), cancellable = true)
    private void oleland$prepareTags(TagLoader.LoadResult<T> tags, CallbackInfoReturnable<Registry.PendingTags<T>> cir) {
        Registry<T> remote = oleland$remote();
        if (remote != null) {
            cir.setReturnValue(remote.prepareTagReload(SessionMetadata.retargetTags(remote, tags)));
        }
    }

    @Inject(method = "prepareTagReload", at = @At("RETURN"), cancellable = true)
    @SuppressWarnings("unchecked")
    private void oleland$mirrorToGame(TagLoader.LoadResult<T> tags, CallbackInfoReturnable<Registry.PendingTags<T>> cir) {
        cir.setReturnValue(SessionMetadata.mirrorForegroundTags((Registry<T>) (Object) this, tags, cir.getReturnValue()));
    }
}
