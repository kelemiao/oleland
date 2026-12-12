package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.renderer.ViewArea;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The world a view area's sections are in, see {@link LevelHandover}. */
@Mixin(ViewArea.class)
public interface ViewAreaAccessor {
    @Mutable
    @Accessor("level")
    void oleland$level(Level level);
}
