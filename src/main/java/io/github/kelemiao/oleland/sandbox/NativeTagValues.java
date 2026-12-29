package io.github.kelemiao.oleland.sandbox;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Canonical membership of a newly bound private sandbox tag. Protocol translation can
 * collapse several source IDs onto the same actual native holder. A tag models membership,
 * not multiplicity: preserve the first occurrence in native order, never synthesize keys.
 * This does not modify already-bound source sets or the source registry.
 */
public final class NativeTagValues {
    private NativeTagValues() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static List<Holder<?>> canonical(TagKey<?> tag, HolderLookup.RegistryLookup<?> owner,
                                             List<? extends Holder<?>> input) {
        if (!owner.key().equals(tag.registry())) {
            throw new IllegalStateException("Private tag registry authority mismatch: " + tag.location());
        }
        Map<ResourceKey<?>, Holder<?>> first = new LinkedHashMap<>();
        for (Holder<?> value : input) {
            if (value == null || !value.isBound()) {
                throw new IllegalStateException("Unbound private tag holder: " + tag.location());
            }
            ResourceKey<?> key = value.unwrapKey().orElseThrow(() ->
                    new IllegalStateException("Private tag holder has no native key: " + tag.location()));
            if (!key.isFor(tag.registry())) {
                throw new IllegalStateException("Private tag holder belongs to another registry: " + key);
            }
            if (owner.get((ResourceKey) key).orElse(null) != value) {
                throw new IllegalStateException("Unknown or foreign native tag holder identity: " + key);
            }
            Holder<?> previous = first.putIfAbsent(key, value);
            if (previous != null && previous != value) {
                // Same spelling does not establish ownership of two distinct native holders.
                throw new IllegalStateException("Conflicting native tag holder identity: " + key);
            }
        }
        return List.copyOf(first.values());
    }
}
