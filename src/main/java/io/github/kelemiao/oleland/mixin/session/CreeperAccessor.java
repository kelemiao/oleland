package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.world.entity.monster.Creeper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * How far a creeper's swelling has gone, and how far it goes before it bursts. Neither is told to a
 * client, though the screen counts the first along with the server; see {@code EntityMirrors}.
 */
@Mixin(Creeper.class)
public interface CreeperAccessor {
    @Accessor("swell")
    int oleland$swell();

    @Accessor("swell")
    void oleland$setSwell(int swell);

    @Accessor("oldSwell")
    void oleland$setOldSwell(int oldSwell);

    @Accessor("maxSwell")
    void oleland$setMaxSwell(int maxSwell);
}
