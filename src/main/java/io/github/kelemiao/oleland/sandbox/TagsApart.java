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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.lang.ref.WeakReference;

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
    /** Identity and members of a newly bound private native tag, not a mutable source set. */
    private record PrivateTag(TagKey<?> key,List<Holder<?>> values) {}

    static final class Names {
        private final WeakReference<net.minecraft.core.RegistryAccess> source;
        private final BooleanSupplier current;
        private final Map<HolderSet.Named<?>,PrivateTag> privateSets=new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private volatile boolean retired;

        Names(net.minecraft.core.RegistryAccess source,BooleanSupplier current) {
            this.source=new WeakReference<>(Objects.requireNonNull(source));
            this.current=Objects.requireNonNull(current);
        }

        void remember(HolderSet.Named<?> set,TagKey<?> key,List<Holder<?>> values) {
            if(retired || !set.isBound() || !set.key().equals(key))
                throw new IllegalStateException("Invalid private native tag publication: "+key);
            var previous=privateSets.putIfAbsent(set,new PrivateTag(key,List.copyOf(values)));
            if(previous!=null) throw new IllegalStateException("Private native tag already registered: "+key);
        }

        net.minecraft.core.RegistryAccess requireSource() {
            var access=source.get();
            if(retired || access==null || !current.getAsBoolean())
                throw new IllegalStateException("Native tag encoder source generation is retired or stale");
            return access;
        }

        void retire() {
            retired=true;
            privateSets.clear();
        }
    }
    // The real decorated packet buffer supplies the private server registry, not the current GUI
    // world. Reuse of a HolderSet by a mod across loads cannot grant or remove another world's name.
    private static final java.util.concurrent.ConcurrentMap<net.minecraft.core.RegistryAccess,Names> TARGETS =
            new com.google.common.collect.MapMaker().weakKeys().makeMap();
    static void publish(net.minecraft.core.RegistryAccess target,Names names) {
        var previous=TARGETS.putIfAbsent(target,names);
        if(previous!=null && previous!=names) throw new IllegalStateException("Native registry generation already assigned");
    }
    public static boolean ownsEncoder(net.minecraft.core.RegistryAccess target) { return TARGETS.containsKey(target); }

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
    static List<Registry.PendingTags<?>> ofASandbox(List<Registry.PendingTags<?>> read, net.minecraft.core.RegistryAccess source, Names names) {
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
                Optional<HolderSet.Named<?>> known = named(source,entry.getKey());
                if (!set.isBound()) {
                    List<? extends Holder<?>> values = known.isPresent() ? known.get().stream().toList()
                            : contents.getOrDefault(entry.getKey(),List.of());
                    HolderLookup.RegistryLookup<?> origin = known.isPresent()
                            ? (HolderLookup.RegistryLookup<?>) source.lookup((ResourceKey) entry.getKey().registry()).orElseThrow()
                            : pending.lookup();
                    var canonical=NativeTagValues.canonical(entry.getKey(), origin, values);
                    ((HolderSetNamedAccessor)set).oleland$bind(canonical);
                    names.remember(set,entry.getKey(),canonical);
                }
            }
            apart.add(new NotWritten<>(pending));
        }
        return List.copyOf(apart);
    }

    /**
     * The name a holder set is written into a packet under, if any: vanilla writes a tag's set under
     * the tag's name, for a server has told the client its tags before anything else crosses to it.
     * The sandbox's server has not: the client keeps the real server's tags, and would fail to read a
     * name among those the server has not got. So a private set whose current captured source no longer knows its name is written by
     * its captured, verified native holder IDs.
     *
     * @param set the set about to be written
     * @param name its tag's name if it is a tag's, as vanilla would write it
     * @return what it is to be written under: the name, or nothing for what the set holds
     */
    @SuppressWarnings({"unchecked","rawtypes"})
    public static Optional<TagKey<?>> asTheClientCanRead(net.minecraft.core.RegistryAccess target, HolderSet<?> set, Optional<TagKey<?>> name) {
        var owner=TARGETS.get(target);
        if(owner==null) return name; // Unmanaged vanilla connections keep their native encoding.
        var source=owner.requireSource();
        if(name.isEmpty()) return name;
        TagKey<?> key=name.orElseThrow();
        Registry<?> receiver=registry(source,key);
        // A warm world may be loaded before the real listener removes this tag. Do not
        // reuse a load-time decision to write a name the current real registry cannot read.
        var named=((Registry)receiver).get((TagKey)key);
        if(named.isPresent() && ((HolderSet.Named<?>)named.get()).isBound()) {
            owner.requireSource();
            return name;
        }
        PrivateTag captured=set instanceof HolderSet.Named<?> nativeSet?owner.privateSets.get(nativeSet):null;
        if(captured==null || !captured.key().equals(key))
            throw new IllegalStateException("Unowned native tag cannot be written as private holder IDs: "+key);
        List<? extends Holder<?>> actual=set.stream().toList();
        if(actual.size()!=captured.values().size())
            throw new IllegalStateException("Private native tag size changed: "+key);
        Registry<?> sender=registry(target,key);
        for(int i=0;i<actual.size();i++) {
            Holder<?> holder=actual.get(i);
            if(holder!=captured.values().get(i) || !holder.isBound())
                throw new IllegalStateException("Private native tag membership changed: "+key);
            var member=holder.unwrapKey().orElseThrow(()->new IllegalStateException("Unkeyed private tag holder"));
            if(!member.isFor(key.registry())) throw new IllegalStateException("Foreign private tag registry: "+member);
            Holder<?> local=(Holder<?>)((Registry)sender).get((ResourceKey)member).orElse(null);
            Holder<?> remote=(Holder<?>)((Registry)receiver).get((ResourceKey)member).orElse(null);
            if(local==null || remote==null)
                throw new IllegalStateException("Unknown sender or receiver tag member: "+member);
            int id=((Registry)sender).asHolderIdMap().getId(holder);
            if(id<0 || sender.get(id).orElse(null)!=local || receiver.get(id).orElse(null)!=remote)
                throw new IllegalStateException("Native tag member IDs differ between sender and receiver: "+member);
        }
        owner.requireSource(); // A concurrent native apply or retirement invalidates this decision.
        return Optional.empty();
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static Registry<?> registry(net.minecraft.core.RegistryAccess access,TagKey<?> key) {
        Registry<?> registry=(Registry<?>)access.lookup((ResourceKey)key.registry()).orElse(null);
        if(registry==null) throw new IllegalStateException("Native tag registry unavailable: "+key.registry());
        return registry;
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static Optional<HolderSet.Named<?>> named(net.minecraft.core.RegistryAccess source, TagKey<?> tag) {
        Registry registry=(Registry)source.lookup((ResourceKey)tag.registry()).orElse(null);
        return registry==null ? Optional.empty() : (Optional)registry.get(tag);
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
