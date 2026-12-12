package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.SessionMetadata;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * The same as {@link HolderReferenceMixin} for a tag, whose contents the real server may define otherwise.
 *
 * <p>A tag object answers with what its registry currently holds whenever the registry has bound its tag
 * again since the object was made. Binding tags makes new objects and leaves old ones with the tags of
 * another world: the real server's in the sandbox, the sandbox's after the return.
 */
@Mixin(HolderSet.Named.class)
public abstract class NamedHolderSetMixin<T> {
    @Inject(method = "contents", at = @At("HEAD"), cancellable = true)
    private void oleland$contents(CallbackInfoReturnable<List<Holder<T>>> cir) {
        HolderSet.Named<T> named = (HolderSet.Named<T>) (Object) this;
        HolderSet.Named<T> remote = SessionMetadata.tag(named);
        if (remote != null) {
            cir.setReturnValue(remote.stream().toList());
            return;
        }
        if (!SessionMetadata.isDisplaced(named)) {
            return;
        }
        if (SandboxSession.inRemoteScope()) {
            // Working for the real server: its copy has the tag, or the real server does not have it.
            cir.setReturnValue(List.of());
            return;
        }
        // The registry's object is only another one once it has bound the tag again; until then this is it.
        HolderSet.Named<T> current = SessionMetadata.currentTag(named);
        if (current != named) {
            cir.setReturnValue(current == null ? List.of() : current.stream().toList());
        }
    }

    @Inject(method = "canSerializeIn", at = @At("HEAD"), cancellable = true)
    @SuppressWarnings("unchecked")
    private void oleland$serialize(HolderOwner<T> context, CallbackInfoReturnable<Boolean> cir) {
        HolderSet.Named<T> named = (HolderSet.Named<T>) (Object) this;
        if (context instanceof Registry<?> registry
                && registry instanceof SessionMetadata.StaticClone clone && clone.oleland$isStaticClone()
                && registry.key().equals(named.key().registry())
                && ((Registry<T>) registry).get(named.key()).isPresent()) {
            cir.setReturnValue(true);
            return;
        }
        HolderSet.Named<T> remote = SessionMetadata.tag(named);
        HolderOwner<T> owner = context;
        if (context instanceof Registry<?> registry) {
            Registry<T> remoteRegistry = SessionMetadata.registry((Registry<T>) registry);
            if (remoteRegistry != null) {
                owner = remoteRegistry;
            }
        }
        if (remote != null || owner != context) {
            HolderSet.Named<T> tag = remote != null ? remote : named;
            cir.setReturnValue(tag.canSerializeIn(owner));
        }
    }
}
