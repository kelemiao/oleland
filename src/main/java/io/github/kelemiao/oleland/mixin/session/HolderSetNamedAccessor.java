package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.core.HolderSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/**
 * Gives a named tag set its contents, as a registry does when its pending tags are applied. Used only
 * on sets that nobody else holds, see {@code TagsApart}.
 */
@Mixin(HolderSet.Named.class)
public interface HolderSetNamedAccessor {
    @Invoker("bind")
    void oleland$bind(List contents);
}
