package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** How far the server the client is connected to lets it see. */
@Mixin(Options.class)
public interface OptionsAccessor {
    @Accessor("serverRenderDistance")
    int oleland$serverRenderDistance();
}
