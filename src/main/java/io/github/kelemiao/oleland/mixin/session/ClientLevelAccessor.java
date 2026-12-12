package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Deque;

/** What arrived chunks still have to apply in the way of light, see {@code ClientLevel.pollLightUpdates}. */
@Mixin(ClientLevel.class)
public interface ClientLevelAccessor {
    @Accessor("lightUpdateQueue")
    Deque<Runnable> oleland$lightUpdates();
}
