package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * How hard it rains and thunders in a level as it is now, of which {@code Level.getRainLevel} shows
 * the blend with what it was. The thunder matters: {@code Level.getThunderLevel} multiplies it by
 * the rain.
 */
@Mixin(Level.class)
public interface LevelAccessor {
    @Accessor("rainLevel")
    float oleland$rainLevel();

    @Accessor("thunderLevel")
    float oleland$thunderLevel();
}
