package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.HolderSetNamedAccessor;
import io.github.kelemiao.oleland.mixin.session.PendingTagsAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;

/**
 * The tags a sandbox's world is read against, and what becomes of them.
 *
 * <p>As for any world they are read from that world's own packs at the start of loading it, one
 * {@link Registry.PendingTags} for each registry that has tags there. For any other world the loading
 * ends with their {@code apply()}: the registries take those tags and nothing else. For a sandbox's
 * that must not come to pass, for the client is in the real server's world throughout, and the game's
 * registries are to keep that server's tags. So the pending tags are handed on as they are, for the
 * world's data is read against their lookups, and handed on wrapped: their {@code apply()} does nothing.
 *
 * <p>They cannot be left out altogether, as they were until 0.1.1: the world would then be read against
 * the tags that are bound, which are the real server's, and a server that has not got a tag the vanilla
 * world needs ({@code minecraft:overworld_carver_replaceables} among them) could never have a sandbox.
 *
 * <p>What is done is vanilla's first step of {@code apply()}, on the sets that are new: each is given
 * contents. The world's data refers to these sets, and one that was never given contents throws when
 * asked what it holds, as the planks of a recipe or the blocks a carver may take away are asked. What
 * they are given is what the game's registry holds in that tag, so that the sandbox goes by the same
 * as the real world; only a tag the real server has not got is given what the sandbox's own packs
 * read. A set that has contents already is left alone: it is one the registry has kept, and the real
 * world goes by what it holds.
 *
 * <p>What the sandbox's server then says of a tag the real server has not got is said by what the tag
 * holds, not by its name: the client goes by the real server's tags and has not got the name, see
 * {@link #asTheClientCanRead}.
 */
public final class TagsApart {
    /**
     * Every tag set the loading of a sandbox's world handed out, kept while anything refers to them.
     * Written on the thread that loads such a world, read wherever a packet is written.
     */
    private static final Set<HolderSet.Named<?>> HANDED_OUT = Collections.newSetFromMap(new WeakHashMap<>());

    private TagsApart() {
    }

    /**
     * The pending tags as read, their new sets given their contents, and each wrapped so that it is never
     * applied. Call on the thread that read them: nothing of the world refers to the sets until then.
     *
     * @throws IllegalStateException if the pending tags are not kept as vanilla's registry keeps them, in
     *                               which case no sandbox can keep its tags apart from the real server's
     */
    @SuppressWarnings("unchecked")
    public static List<Registry.PendingTags<?>> ofASandbox(List<Registry.PendingTags<?>> read) {
        List<Registry.PendingTags<?>> apart = new ArrayList<>(read.size());
        for (Registry.PendingTags<?> pending : read) {
            if (!(pending instanceof PendingTagsAccessor vanilla)) {
                throw new IllegalStateException("The tags read for " + pending.key() + " are kept in " + pending.getClass().getName()
                        + ", which is not how vanilla keeps them; they cannot be kept apart from the real server's");
            }
            Map<TagKey<?>, HolderSet.Named<?>> sets = vanilla.oleland$sets();
            Map<TagKey<?>, List<Holder<?>>> contents = vanilla.oleland$contents();
            for (Map.Entry<TagKey<?>, HolderSet.Named<?>> entry : sets.entrySet()) {
                HolderSet.Named<?> set = entry.getValue();
                if (!set.isBound()) {
                    ((HolderSetNamedAccessor) set).oleland$bind(asBound(entry.getKey()).orElse(contents.getOrDefault(entry.getKey(), List.of())));
                }
            }
            synchronized (HANDED_OUT) {
                HANDED_OUT.addAll(sets.values());
            }
            apart.add(new NotWritten<>(pending));
        }
        return List.copyOf(apart);
    }

    /**
     * The name a holder set is written into a packet under, if any: vanilla writes a tag's set under
     * the tag's name, for a server has told the client its tags before anything else crosses to it.
     * The sandbox's server has not: the client keeps the real server's tags, and would fail to read a
     * name among those the server has not got. So a set that came out of a sandbox's loading, under a
     * name the client has not got, is written by what it holds.
     *
     * @param set the set about to be written
     * @param name its tag's name if it is a tag's, as vanilla would write it
     * @return what it is to be written under: the name, or nothing for what the set holds
     */
    public static Optional<TagKey<?>> asTheClientCanRead(HolderSet<?> set, Optional<TagKey<?>> name) {
        if (name.isEmpty() || !wasHandedOut(set)) {
            return name;
        }
        return asBound(name.get()).isPresent() ? name : Optional.empty();
    }

    private static boolean wasHandedOut(HolderSet<?> set) {
        synchronized (HANDED_OUT) {
            return HANDED_OUT.contains(set);
        }
    }

    /**
     * What the game's registry holds in the tag, if it has the tag: for a registry the server tells of,
     * what that server said; for any other, the client's own. Nothing if the server has not got the tag,
     * or if the registry is not one of the game's.
     */
    private static Optional<List<Holder<?>>> asBound(TagKey<?> tag) {
        List<Holder<?>> holders = new ArrayList<>();
        boolean[] has = {false};
        withTheRegistry(tag, (registry, key) -> {
            Optional<HolderSet.Named<?>> set = registry.get(key).map(named -> named);
            if (set.isPresent()) {
                has[0] = true;
                set.get().forEach(holder -> holders.add(holder));
            }
        });
        return has[0] ? Optional.of(List.copyOf(holders)) : Optional.empty();
    }

    /** The game's registry of the tag's kind, with the tag, given to {@code with}; nothing if there is no such registry. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T> void withTheRegistry(TagKey<T> tag, BiConsumer<Registry<T>, TagKey<T>> with) {
        Optional<? extends Holder<? extends Registry<?>>> found = BuiltInRegistries.REGISTRY.get((ResourceKey) tag.registry());
        Holder<? extends Registry<?>> registry = found.orElse(null);
        if (registry != null) {
            with.accept((Registry) registry.value(), tag);
        }
    }

    /** Pending tags whose {@code apply()} does nothing; everything else about them is as read. */
    private record NotWritten<T>(Registry.PendingTags<T> read) implements Registry.PendingTags<T> {
        @Override
        public ResourceKey<? extends Registry<? extends T>> key() {
            return read.key();
        }

        @Override
        public HolderLookup.RegistryLookup<T> lookup() {
            return read.lookup();
        }

        @Override
        public void apply() {
            // Never: the game's registries keep the real server's tags, see TagsApart.
        }

        @Override
        public int size() {
            return read.size();
        }
    }
}
