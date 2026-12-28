package io.github.kelemiao.oleland.mixin.session;

import io.github.kelemiao.oleland.kernel.nativeplay.NativeWeatherAccess;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Level.class)
public interface WorldWeatherAccessor extends NativeWeatherAccess {
    @Override @Accessor("rainLevel") float oleland$rain();
    @Override @Accessor("oRainLevel") float oleland$oldRain();
    @Override @Accessor("thunderLevel") float oleland$thunder();
    @Override @Accessor("oThunderLevel") float oleland$oldThunder();
    @Override @Accessor("oRainLevel") void oleland$oldRain(float value);
    @Override @Accessor("oThunderLevel") void oleland$oldThunder(float value);
}
