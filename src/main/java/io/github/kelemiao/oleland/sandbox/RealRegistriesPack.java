package io.github.kelemiao.oleland.sandbox;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.mixin.session.RegistryIdsAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Copies the real server's data-driven registries into a data pack for a sandbox world.
 *
 * <p>The client's world registries contain what the real server sent at login: custom enchantments,
 * trim materials, damage types, and every other synchronized registry. A sandbox world, started
 * from the client's own vanilla packs, would otherwise have only the vanilla entries. Objects that
 * name a real-server entry (an enchanted item, a trial spawner, an entity variant) would then fail
 * to decode or quietly lose the entry when they crossed into the sandbox.
 *
 * <p>This writes both the entries and their tags. Tags matter for enchantments in particular:
 * supported items and exclusive sets are usually tags, so writing an enchantment alone can leave
 * it unusable even when its registry entry is present. Entries are serialized one at a time so one
 * pack that uses a future codec does not prevent all the others from being copied.
 */
final class RealRegistriesPack {
    private static final String PACK_NAME = "oleland-real-registries";
    private record Cached(RegistryAccess source, Path root, Path directory) {}
    private static final Map<net.minecraft.client.multiplayer.ClientPacketListener, Cached> CACHED =
            new com.google.common.collect.MapMaker().weakKeys().makeMap();
    private static boolean staleCacheCleaned;
    private static final String PACK_META =
            "{\"pack\": {\"description\": \"The real server's data-driven registries, for the sandbox\", "
                    + "\"min_format\": 94, \"max_format\": 94}}";
    private static final Pattern MISSING_TAG = Pattern.compile("Missing tag: '([^']+)' in '([^']+)'");
    private static final int TAGS_FILLED_AT_MOST = 16;

    // The local connection decodes against the live client's numeric IDs. Data packs preserve
    // names, but loading their files again does not preserve the remote registration order.
    // Only reorder private world registries, before publishing the sandbox world to any reader.
    static void alignIds(RegistryAccess source, HolderLookup.Provider world) {
        if (source == null) return;
        for (var data : RegistryDataLoader.SYNCHRONIZED_REGISTRIES) {
            alignRegistry(source, world, data.key());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void alignRegistry(RegistryAccess source, HolderLookup.Provider world,
                                           ResourceKey<? extends Registry<T>> key) {
        Registry<T> remote = source.lookup(key).orElse(null);
        var local = world.lookup(key).orElse(null);
        if (remote == null || local == null || local == remote) return;
        if (!(local instanceof RegistryIdsAccessor<?> access)) {
            OlelandClient.LOGGER.warn("Sandbox: cannot align registry {}", key.identifier());
            return;
        }
        var ids = (RegistryIdsAccessor<T>) access;
        var entries = ids.oleland$byId();
        Map<ResourceKey<T>, Integer> order = new HashMap<>();
        for (int i = 0; i < remote.size(); i++) {
            var name = remote.get(i).orElseThrow().key();
            if (local.get(name).isPresent()) order.put(name, i);
        }
        if (order.size() != remote.size()) {
            OlelandClient.LOGGER.warn("Sandbox: incomplete {} registry ({}/{}), cannot align all IDs",
                    key.identifier(), order.size(), remote.size());
            return;
        }
        int changed = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (order.getOrDefault(entries.get(i).key(), i) != i) changed++;
        }
        if (changed == 0) return;
        entries.sort(java.util.Comparator.comparingInt(h -> order.getOrDefault(h.key(), Integer.MAX_VALUE)));
        var reverse = ids.oleland$toId();
        for (int i = 0; i < entries.size(); i++) reverse.put(entries.get(i).value(), i);
        OlelandClient.LOGGER.info("Sandbox: aligned {} network IDs in {}", changed, key.identifier());
    }

    private RealRegistriesPack() {
    }

    /**
     * Makes the pack for one real server's registries, once, and returns the directory that holds
     * the pack for a sandbox pack repository. Reusing the pack outside the disposable world keeps
     * later sandboxes from rewriting hundreds of files while the player is already in the world.
     */
    static synchronized Path prepare(NativeWorldHandle owner, Path sandboxRoot) {
        RegistryAccess source = owner.registries;
        if (source == null) {
            return null;
        }
        Cached known = CACHED.get(owner.listener);
        if (known != null && known.source()==source && known.root().equals(sandboxRoot)
                && Files.isRegularFile(known.directory().resolve(PACK_NAME).resolve("pack.mcmeta"))) {
            return known.directory();
        }
        Path cacheRoot = sandboxRoot.resolve("real-registries-cache");
        try {
            Files.createDirectories(cacheRoot);
            if (!staleCacheCleaned) {
                staleCacheCleaned = true;
                try (Stream<Path> old = Files.list(cacheRoot)) {
                    for (Path path : old.toList()) {
                        deleteTree(path);
                    }
                }
            }
            Path result = Files.createTempDirectory(cacheRoot, "real-registries-");
            write(source, result);
            CACHED.put(owner.listener, new Cached(source,sandboxRoot,result));
            return result;
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Sandbox: the real server's registry pack could not be prepared", failure);
            return null;
        }
    }

    /**
     * Writes the entries and tags of every data-driven registry the client has into a pack under
     * {@code worldDirectory}. A broken entry is left out and reported, never allowed to stop the
     * sandbox world from loading.
     */
    private static void write(RegistryAccess source, Path worldDirectory) {
        if (source == null) {
            return;
        }
        Map<ResourceKey<? extends Registry<?>>, RegistryDataLoader.RegistryData<?>> kinds = registryKinds();
        Path pack = worldDirectory.resolve(PACK_NAME);
        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, source);
        int entries = 0;
        int tags = 0;
        int failedEntries = 0;
        int failedTags = 0;
        int filledTags = 0;
        for (RegistryAccess.RegistryEntry<?> real : source.registries().toList()) {
            RegistryDataLoader.RegistryData<?> data = kinds.get(real.key());
            if (data == null) {
                continue;
            }
            try {
                Recording recorded = writeRegistry(source, real, data, ops, pack);
                entries += recorded.entries();
                tags += recorded.tags();
                failedEntries += recorded.failedEntries();
                failedTags += recorded.failedTags();
                filledTags += recorded.filledTags();
            } catch (RuntimeException failure) {
                // A registry whose shape changed should not prevent the other registries from crossing.
                failedEntries++;
                OlelandClient.LOGGER.warn("Sandbox: the real server's {} registry could not be copied", real.key().identifier(), failure);
            }
        }
        // Static registries cannot be recreated by a data pack, but their tags can. In particular an
        // enchantment may name a server-only item tag (supported_items) or block tag. Without that
        // tag in the sandbox's packs, the enchantment itself fails to parse even though it was copied.
        tags += writeStaticTags(pack, source);
        try {
            Files.createDirectories(pack);
            Files.writeString(pack.resolve("pack.mcmeta"), PACK_META, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Sandbox: the real server's registry pack could not be completed", failure);
            return;
        }
        if (failedEntries != 0 || failedTags != 0) {
            OlelandClient.LOGGER.warn("Sandbox: copied {} registries entries and {} tags from the real server; "
                            + "{} entries and {} tags could not be written; {} tags the server never sent were left empty",
                    entries, tags, failedEntries, failedTags, filledTags);
        } else {
            OlelandClient.LOGGER.info("Sandbox: copied {} registries entries and {} tags from the real server; "
                            + "{} tags the server never sent were left empty",
                    entries, tags, filledTags);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Recording writeRegistry(RegistryAccess source,
                                           RegistryAccess.RegistryEntry<?> real,
                                           RegistryDataLoader.RegistryData<?> data,
                                           RegistryOps<JsonElement> ops,
                                           Path pack) {
        Registry registry = real.value();
        ResourceKey<? extends Registry<?>> registryKey = real.key();
        Identifier registryName = registryKey.identifier();
        Codec elementCodec = data.elementCodec();
        int entries = 0;
        int tags = 0;
        int failedEntries = 0;
        int failedTags = 0;
        int filledTags = 0;
        for (Object raw : registry.entrySet()) {
            Map.Entry<ResourceKey<?>, Object> entry = (Map.Entry<ResourceKey<?>, Object>) raw;
            ResourceKey<?> key = entry.getKey();
            try {
                JsonElement json = (JsonElement) elementCodec.encodeStart(ops, entry.getValue()).result().orElse(null);
                if (json == null) {
                    throw new IllegalStateException("its codec did not encode it");
                }
                writeJson(pack, registryName, key.identifier(), json, false);
                entries++;
                filledTags += fillInTagsTheServerNeverSent(source, elementCodec, json, pack);
            } catch (RuntimeException failure) {
                failedEntries++;
                OlelandClient.LOGGER.debug("Sandbox: could not copy real-server registry entry {} / {}",
                        registryName, key.identifier(), failure);
            }
        }
        for (Object raw : registry.getTags().toList()) {
            TagWritten written = writeTag(pack, registryName, (HolderSet.Named<?>) raw);
            if (written == TagWritten.WRITTEN) {
                tags++;
            } else if (written == TagWritten.FAILED) {
                failedTags++;
            }
        }
        return new Recording(entries, tags, failedEntries, failedTags, filledTags);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int writeStaticTags(Path pack, RegistryAccess source) {
        int written = 0;
        for (Object raw : BuiltInRegistries.REGISTRY.entrySet()) {
            Map.Entry<ResourceKey<?>, Registry<?>> entry = (Map.Entry<ResourceKey<?>, Registry<?>>) raw;
            Identifier registryName = entry.getKey().identifier();
            Registry registry = (Registry) source.lookup((ResourceKey)entry.getKey()).orElse(null);
            if (registry==null) continue;
            try {
                for (Object tagRaw : registry.getTags().toList()) {
                    if (writeTag(pack, registryName, (HolderSet.Named<?>) tagRaw) == TagWritten.WRITTEN) {
                        written++;
                    }
                }
            } catch (RuntimeException failure) {
                OlelandClient.LOGGER.debug("Sandbox: could not copy real-server tags of {}", registryName, failure);
            }
        }
        return written;
    }

    /**
     * A server can send an entry that names a tag the client has never heard of: a tag that only
     * exists in the server's own data packs, such as an item tag an enchantment lists as its
     * supported items. The client holds the entry already decoded and never reads its JSON again,
     * but a sandbox world decodes every entry from the pack, and one missing tag fails the whole
     * registry. The tag's contents cannot be known here, so an empty tag is written in its place:
     * the entry then crosses, with nothing selected for that tag.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int fillInTagsTheServerNeverSent(RegistryAccess source, Codec elementCodec,
                                                    JsonElement json, Path pack) {
        // The client's own lookups never hear about the tag files written here. Every round reads
        // through a provider that answers the tags filled so far, or it would keep reporting the
        // same missing tag and stop after the first one.
        Map<ResourceKey<? extends Registry<?>>, Map<Identifier, HolderSet.Named<?>>> answered = new HashMap<>();
        int filled = 0;
        for (int round = 0; round < TAGS_FILLED_AT_MOST; round++) {
            RegistryOps<JsonElement> readOps = answered.isEmpty()
                    ? RegistryOps.create(JsonOps.INSTANCE, source)
                    : RegistryOps.create(JsonOps.INSTANCE, new ProviderWithFilledTags(source, answered));
            DataResult<?> read = elementCodec.parse(readOps, json);
            if (read.error().isEmpty()) {
                return filled;
            }
            Matcher missing = MISSING_TAG.matcher(read.error().get().message());
            if (!missing.find()) {
                return filled;
            }
            Identifier tag = Identifier.tryParse(missing.group(1));
            Identifier registryName = Identifier.tryParse(missing.group(2));
            if (tag == null || registryName == null) {
                return filled;
            }
            if (!Files.exists(tagFile(pack, registryName, tag))) {
                JsonObject empty = new JsonObject();
                empty.addProperty("replace", true);
                empty.add("values", new JsonArray());
                try {
                    writeJson(pack, registryName, tag, empty, true);
                } catch (RuntimeException failure) {
                    return filled;
                }
                filled++;
            }
            ResourceKey<? extends Registry<?>> registryKey = ResourceKey.createRegistryKey(registryName);
            Registry registry = (Registry) source.lookup((ResourceKey) registryKey).orElse(null);
            if (registry == null) {
                return filled;
            }
            Map<Identifier, HolderSet.Named<?>> known =
                    answered.computeIfAbsent(registryKey, ignored -> new HashMap<>());
            if (known.containsKey(tag)) {
                return filled;
            }
            TagKey tagKey = TagKey.create((ResourceKey) registryKey, tag);
            known.put(tag, HolderSet.emptyNamed(registry, tagKey));
        }
        return filled;
    }

    /** The real lookups together with the empty tags filled in while an entry is read back. */
    private static final class ProviderWithFilledTags implements HolderLookup.Provider {
        private final HolderLookup.Provider real;
        private final Map<ResourceKey<? extends Registry<?>>, Map<Identifier, HolderSet.Named<?>>> filled;

        ProviderWithFilledTags(HolderLookup.Provider real,
                               Map<ResourceKey<? extends Registry<?>>, Map<Identifier, HolderSet.Named<?>>> filled) {
            this.real = real;
            this.filled = filled;
        }

        @Override
        public Stream<ResourceKey<? extends Registry<?>>> listRegistryKeys() {
            return real.listRegistryKeys();
        }

        @Override
        @SuppressWarnings({"rawtypes", "unchecked"})
        public <T> Optional<? extends HolderLookup.RegistryLookup<T>> lookup(
                ResourceKey<? extends Registry<? extends T>> key) {
            return real.lookup(key).map(lookup ->
                    (HolderLookup.RegistryLookup<T>) new LookupWithFilledTags(lookup, filled.get(key)));
        }
    }

    private static final class LookupWithFilledTags<T> implements HolderLookup.RegistryLookup<T> {
        private final HolderLookup.RegistryLookup<T> real;
        private final Map<Identifier, HolderSet.Named<?>> filled;

        LookupWithFilledTags(HolderLookup.RegistryLookup<T> real, Map<Identifier, HolderSet.Named<?>> filled) {
            this.real = real;
            this.filled = filled;
        }

        @Override
        public ResourceKey<? extends Registry<? extends T>> key() {
            return real.key();
        }

        @Override
        public Lifecycle registryLifecycle() {
            return real.registryLifecycle();
        }

        @Override
        public Stream<Holder.Reference<T>> listElements() {
            return real.listElements();
        }

        @Override
        public Stream<HolderSet.Named<T>> listTags() {
            return real.listTags();
        }

        @Override
        public Optional<Holder.Reference<T>> get(ResourceKey<T> key) {
            return real.get(key);
        }

        @Override
        @SuppressWarnings("unchecked")
        public Optional<HolderSet.Named<T>> get(TagKey<T> tag) {
            if (filled != null) {
                HolderSet.Named<?> answered = filled.get(tag.location());
                if (answered != null) {
                    return Optional.of((HolderSet.Named<T>) answered);
                }
            }
            return real.get(tag);
        }
    }

    private static Path tagFile(Path pack, Identifier registry, Identifier tag) {
        return pack.resolve("data").resolve(tag.getNamespace()).resolve("tags")
                .resolve(registry.getPath()).resolve(tag.getPath() + ".json");
    }

    private static TagWritten writeTag(Path pack, Identifier registry, HolderSet.Named<?> set) {
        if (!set.isBound()) {
            return TagWritten.SKIPPED;
        }
        JsonObject json = new JsonObject();
        json.addProperty("replace", true);
        JsonArray values = new JsonArray();
        for (Object holderRaw : set) {
            @SuppressWarnings("unchecked")
            Optional<? extends ResourceKey<?>> holderKey = ((Holder<?>) holderRaw).unwrapKey();
            if (holderKey.isEmpty()) {
                return TagWritten.FAILED;
            }
            values.add(holderKey.get().identifier().toString());
        }
        json.add("values", values);
        try {
            writeJson(pack, registry, set.key().location(), json, true);
            return TagWritten.WRITTEN;
        } catch (RuntimeException failure) {
            OlelandClient.LOGGER.debug("Sandbox: could not copy real-server tag {} / {}",
                    registry, set.key().location(), failure);
            return TagWritten.FAILED;
        }
    }

    private static void writeJson(Path pack, Identifier registry, Identifier entry, JsonElement json, boolean tag)
            {
        Path file = pack.resolve("data").resolve(entry.getNamespace());
        if (tag) {
            file = file.resolve("tags");
        }
        file = file.resolve(registry.getPath()).resolve(entry.getPath() + ".json");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, json.toString(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * Every registry the sandbox world loader reads from data packs. Synchronized and worldgen
     * registries overlap heavily in 1.21.11; keeping both covers registries that are sent to the
     * client without being part of chunk generation.
     */
    private static Map<ResourceKey<? extends Registry<?>>, RegistryDataLoader.RegistryData<?>> registryKinds() {
        Map<ResourceKey<? extends Registry<?>>, RegistryDataLoader.RegistryData<?>> kinds = new LinkedHashMap<>();
        addKinds(kinds, RegistryDataLoader.WORLDGEN_REGISTRIES);
        addKinds(kinds, RegistryDataLoader.SYNCHRONIZED_REGISTRIES);
        return kinds;
    }

    private static void addKinds(Map<ResourceKey<? extends Registry<?>>, RegistryDataLoader.RegistryData<?>> kinds,
                                 List<RegistryDataLoader.RegistryData<?>> list) {
        for (RegistryDataLoader.RegistryData<?> data : list) {
            kinds.putIfAbsent(data.key(), data);
        }
    }

    /** How many entries and tags were written, and how many could not be read from the real registry. */
    private record Recording(int entries, int tags, int failedEntries, int failedTags, int filledTags) {
    }

    private enum TagWritten {
        WRITTEN,
        SKIPPED,
        FAILED
    }

    private static void deleteTree(Path directory) {
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // A stale cache is harmless; it is cleaned again at the next client start.
                }
            });
        } catch (IOException ignored) {
            // The cache is disposable, so cleaning it is best effort.
        }
    }
}
