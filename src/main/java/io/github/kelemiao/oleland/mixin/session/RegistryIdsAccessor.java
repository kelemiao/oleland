package io.github.kelemiao.oleland.mixin.session;

import it.unimi.dsi.fastutil.objects.ObjectList;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MappedRegistry.class)
public interface RegistryIdsAccessor<T> {
    @Accessor("byId")
    ObjectList<Holder.Reference<T>> oleland$byId();

    @Accessor("toId")
    Reference2IntMap<T> oleland$toId();
}
