package io.github.kelemiao.oleland.sandbox;

import net.minecraft.client.Minecraft;
import net.minecraft.core.DefaultedMappedRegistry;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * What the real server put into the registries the client shares with the sandbox.
 *
 * <p>Built-in registries such as blocks and items exist once per game, so the tags the real server sent
 * and the tags of the sandbox's data packs live in the same place. From the moment the sandbox's world is
 * loaded, they are the sandbox's. This keeps a copy of every registry that carries the real server's tags:
 * while the sandbox is open it answers lookups made on behalf of the real server, and when the sandbox is
 * closed the real server's tags are put back.
 *
 * <p>Derived from Simulatica's {@code WorkshopMetadata} (MIT, Copyright (c) 2026 Ryan100C). The parts about
 * data components and server resource packs are left out: the first does not exist on 1.21.11, and the
 * second is handled by keeping what the real server asks for until the player is back.
 */
public final class SessionMetadata {
    /** Marked onto every registry by a mixin; a copy of this class answers {@code true}. */
    public interface StaticClone {
        boolean oleland$isStaticClone();

        void oleland$staticClone(boolean clone);
    }

    private static volatile RegistryAccess.Frozen remoteStatic;
    /**
     * Tag objects of the game's registries whose contents are no longer what their registry says. Binding
     * tags makes a new object for every tag and leaves the old ones as they were. These were current
     * before the sandbox's tags were bound, or before the real server's were put back, so whatever still
     * holds one would read the other world's tags from it. Weak, because whatever held one may be gone.
     */
    private static final Set<HolderSet.Named<?>> displacedTags =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private SessionMetadata() {
    }

    /**
     * Takes a copy of the registries with the tags as they are now. Must run before the sandbox's world is
     * loaded, because that is what replaces the tags.
     */
    public static void capture() {
        BuiltInRegistries.REGISTRY.forEach(SessionMetadata::noteDisplaced);
        remoteStatic = new RegistryAccess.ImmutableRegistryAccess(
                BuiltInRegistries.REGISTRY.stream().map(SessionMetadata::copy).toList()).freeze();
    }

    /** Whether the tag object is one whose registry has bound its tag again since, see {@link #displacedTags}. */
    public static boolean isDisplaced(HolderSet.Named<?> tag) {
        return !displacedTags.isEmpty() && displacedTags.contains(tag);
    }

    /** What the game's registry holds for a displaced tag: the tag object it has now, or none. */
    @SuppressWarnings("unchecked")
    public static <T> HolderSet.Named<T> currentTag(HolderSet.Named<T> tag) {
        Registry<T> builtin = (Registry<T>) BuiltInRegistries.REGISTRY.getValue(tag.key().registry().identifier());
        return builtin == null ? null : builtin.get(tag.key()).orElse(null);
    }

    private static void noteDisplaced(Registry<?> registry) {
        registry.getTags().forEach(tag -> displacedTags.add(tag));
    }

    private static <T> Registry<T> copy(Registry<T> source) {
        MappedRegistry<T> copy = source instanceof DefaultedRegistry<T> defaulted
                ? new DefaultedMappedRegistry<>(defaulted.getDefaultKey().toString(), source.key(), source.registryLifecycle(), false)
                : new MappedRegistry<>(source.key(), source.registryLifecycle());
        ((StaticClone) copy).oleland$staticClone(true);
        // Registries are iterated in the order of their ids, and a registry takes its ids in the order of
        // registration: the copy's ids have to be the same, because the network refers to them.
        source.forEach(value -> {
            ResourceKey<T> key = source.getResourceKey(value).orElseThrow();
            copy.register(key, value, source.registrationInfo(key).orElseThrow());
        });
        // On 1.21.11 a registry is frozen without tags; they are bound afterwards.
        copy.freeze();
        Map<TagKey<T>, List<Holder<T>>> tags = new HashMap<>();
        source.getTags().forEach(tag -> tags.put(tag.key(), tag.stream()
                .map(holder -> (Holder<T>) copy.getOrThrow(holder.unwrapKey().orElseThrow())).toList()));
        copy.prepareTagReload(new TagLoader.LoadResult<>(copy.key(), tags)).apply();
        return copy;
    }

    /** The registries of the static layer: the copies while working for the real server. */
    public static RegistryAccess.Frozen staticAccess(RegistryAccess.Frozen original) {
        return SandboxSession.inRemoteScope() && remoteStatic != null ? remoteStatic : original;
    }

    /** The copy of a built-in registry while working for the real server, or {@code null}. */
    public static <T> Registry<T> registry(Registry<T> original) {
        if (!SandboxSession.inRemoteScope() || remoteStatic == null) {
            return null;
        }
        Registry<T> remote = remoteStatic.lookup(original.key()).orElse(null);
        return remote == original ? null : remote;
    }

    /** The same holder in the copy of its registry while working for the real server, or {@code null}. */
    @SuppressWarnings("unchecked")
    public static <T> Holder.Reference<T> holder(Holder.Reference<T> original) {
        if (!SandboxSession.inRemoteScope() || remoteStatic == null || !original.isBound()) {
            return null;
        }
        Registry<T> registry = remoteStatic.<T>lookup(original.key().registryKey()).orElse(null);
        if (registry == null) {
            return null;
        }
        Holder.Reference<T> remote = registry.get(original.key()).orElse(null);
        return remote == original ? null : remote;
    }

    /**
     * Holders that come out of a copy when a packet is decoded are replaced by the ones of the game's own
     * registry, because tables filled when the game started are keyed by those.
     */
    @SuppressWarnings("unchecked")
    public static <T> Holder<T> canonicalWireHolder(Holder<T> holder) {
        if (!(holder instanceof Holder.Reference<T> reference)) {
            return holder;
        }
        Registry<T> builtin = (Registry<T>) BuiltInRegistries.REGISTRY.getValue(reference.key().registryKey().identifier());
        if (builtin == null) {
            return holder;
        }
        Holder.Reference<T> canonical = builtin.get(reference.key()).orElse(null);
        return canonical != null && canonical.value() == reference.value() ? canonical : holder;
    }

    /** The same tag in the copy of its registry while working for the real server, or {@code null}. */
    public static <T> HolderSet.Named<T> tag(HolderSet.Named<T> original) {
        if (!SandboxSession.inRemoteScope() || remoteStatic == null) {
            return null;
        }
        Registry<T> registry = remoteStatic.lookup(original.key().registry()).orElse(null);
        if (registry == null) {
            return null;
        }
        HolderSet.Named<T> remote = registry.get(original.key()).orElse(null);
        return remote == original ? null : remote;
    }

    /** The same tags with their holders taken from {@code registry}. */
    public static <T> TagLoader.LoadResult<T> retargetTags(Registry<T> registry, TagLoader.LoadResult<T> tags) {
        Map<TagKey<T>, List<Holder<T>>> contents = new HashMap<>();
        tags.tags().forEach((key, values) -> contents.put(key, values.stream()
                .map(holder -> (Holder<T>) registry.getOrThrow(holder.unwrapKey().orElseThrow())).toList()));
        return new TagLoader.LoadResult<>(registry.key(), contents);
    }

    /**
     * Tags the real server sends while it is what the client shows must end up in the game's own
     * registries. They would only reach a copy when the real server's registry access was built while a
     * sandbox was open, which is made of copies.
     */
    @SuppressWarnings("unchecked")
    public static <T> Registry.PendingTags<T> mirrorForegroundTags(Registry<T> clone, TagLoader.LoadResult<T> tags,
                                                                   Registry.PendingTags<T> pending) {
        if (SandboxSession.current() != null || !(clone instanceof StaticClone owned) || !owned.oleland$isStaticClone()
                || !foregroundOwns(clone)) {
            return pending;
        }
        Registry<T> builtin = (Registry<T>) BuiltInRegistries.REGISTRY.getValue(clone.key().identifier());
        if (builtin == null || tags.tags().values().stream().flatMap(List::stream).anyMatch(holder ->
                holder.unwrapKey().map(key -> builtin.get(key)
                        .filter(original -> original.value() == holder.value()).isEmpty()).orElse(true))) {
            return pending;
        }
        return new Registry.PendingTags<>() {
            @Override
            public ResourceKey<? extends Registry<? extends T>> key() {
                return pending.key();
            }

            @Override
            public HolderLookup.RegistryLookup<T> lookup() {
                return pending.lookup();
            }

            @Override
            public int size() {
                return pending.size();
            }

            @Override
            public void apply() {
                pending.apply();
                if (SandboxSession.current() == null && foregroundOwns(clone)) {
                    builtin.prepareTagReload(retargetTags(builtin, tags)).apply();
                }
            }
        };
    }

    /** Whether the client shows the real server and its registry access is made of {@code registry}. */
    private static boolean foregroundOwns(Registry<?> registry) {
        var foreground = Minecraft.getInstance().getConnection();
        return foreground != null && foreground.getConnection().isConnected()
                && foreground.registryAccess().lookup(registry.key()).orElse(null) == registry;
    }

    /** Puts the real server's tags back, before its world is shown again. */
    public static void restore() {
        if (remoteStatic != null) {
            // The sandbox's tag objects are displaced by what follows.
            BuiltInRegistries.REGISTRY.forEach(SessionMetadata::noteDisplaced);
            BuiltInRegistries.REGISTRY.forEach(SessionMetadata::restoreRegistry);
        }
    }

    private static <T> void restoreRegistry(Registry<T> original) {
        Registry<T> remote = remoteStatic.lookup(original.key()).orElseThrow();
        Map<TagKey<T>, List<Holder<T>>> tags = new HashMap<>();
        remote.getTags().forEach(tag -> tags.put(tag.key(), tag.stream()
                .map(holder -> (Holder<T>) original.getOrThrow(holder.unwrapKey().orElseThrow())).toList()));
        original.prepareTagReload(new TagLoader.LoadResult<>(original.key(), tags)).apply();
    }

    /** Forgets the copies; they are of no use once the real server's tags are back. */
    public static void clear() {
        remoteStatic = null;
    }
}
