package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Every value the synced data of an entity holds, the default ones among them.
 * {@code getNonDefaultValues} shows only what differs from the default, and {@code assignValues} sets
 * only what it is given: with the two alone a value that was the default and has been changed cannot
 * be put back, see {@code EntityMirrors}.
 */
@Mixin(SynchedEntityData.class)
public interface SynchedEntityDataAccessor {
    @Accessor("itemsById")
    SynchedEntityData.DataItem<?>[] oleland$items();
}
