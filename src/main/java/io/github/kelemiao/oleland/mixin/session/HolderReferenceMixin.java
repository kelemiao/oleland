package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SessionMetadata;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.Registry;
import net.minecraft.tags.TagKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * A holder answers with the tags the real server gave its value while working for the real server.
 * Blocks, items and so on keep the holder they were created with, which is the one of the game's own
 * registry whatever registry was asked, so this is where a tag check on a block ends up.
 */
@Mixin(Holder.Reference.class)
public abstract class HolderReferenceMixin<T> {
    @SuppressWarnings("unchecked")
    private Holder.Reference<T> oleland$remote() {
        return SessionMetadata.holder((Holder.Reference<T>) (Object) this);
    }

    @Inject(method = "boundTags", at = @At("HEAD"), cancellable = true)
    private void oleland$tags(CallbackInfoReturnable<Set<TagKey<T>>> cir) {
        Holder.Reference<T> remote = oleland$remote();
        if (remote != null) {
            cir.setReturnValue(remote.tags().collect(Collectors.toUnmodifiableSet()));
        }
    }

    @Inject(method = "canSerializeIn", at = @At("HEAD"), cancellable = true)
    @SuppressWarnings("unchecked")
    private void oleland$serialize(HolderOwner<T> context, CallbackInfoReturnable<Boolean> cir) {
        Holder.Reference<T> reference = (Holder.Reference<T>) (Object) this;
        // A registry access that was built while a sandbox was open is made of copies. The holders the
        // game started with must be allowed in it, or nothing could be written into it.
        if (context instanceof Registry<?> registry
                && registry instanceof SessionMetadata.StaticClone clone && clone.oleland$isStaticClone()
                && reference.isBound() && registry.key().equals(reference.key().registryKey())) {
            Holder.Reference<T> target = ((Registry<T>) registry).get(reference.key()).orElse(null);
            if (target != null && target.isBound() && target.value() == reference.value()) {
                cir.setReturnValue(true);
                return;
            }
        }
        Holder.Reference<T> remote = oleland$remote();
        HolderOwner<T> owner = context;
        if (context instanceof Registry<?> registry) {
            Registry<T> remoteRegistry = SessionMetadata.registry((Registry<T>) registry);
            if (remoteRegistry != null) {
                owner = remoteRegistry;
            }
        }
        if (remote != null || owner != context) {
            Holder.Reference<T> holder = remote != null ? remote : reference;
            cir.setReturnValue(holder.canSerializeIn(owner));
        }
    }
}
