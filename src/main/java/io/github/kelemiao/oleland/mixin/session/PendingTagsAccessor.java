package io.github.kelemiao.oleland.mixin.session;

import com.google.common.collect.ImmutableMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/**
 * What a registry's pending tags are made of, as vanilla's {@code MappedRegistry} makes them: the tag
 * sets they would install, and the contents they would give them. Read by {@code TagsApart}, which
 * gives the new sets their contents without installing any. The types are as the fields declare them,
 * for an accessor is found by its name and its type together.
 */
@Mixin(targets = "net.minecraft.core.MappedRegistry$3")
public interface PendingTagsAccessor {
    @Accessor("val$pendingTags")
    ImmutableMap oleland$sets();

    @Accessor("val$pendingContents")
    Map oleland$contents();
}
