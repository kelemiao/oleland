package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The last input the player sent to a server, so that entering the sandbox can reset it. */
@Mixin(LocalPlayer.class)
public interface LocalPlayerInputAccessor {
    @Accessor("lastSentInput")
    void oleland$lastInput(Input input);

    @Accessor("wasSprinting")
    void oleland$wasSprinting(boolean sprinting);
}
