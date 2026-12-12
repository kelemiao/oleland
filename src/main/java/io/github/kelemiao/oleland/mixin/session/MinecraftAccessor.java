package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The text vanilla puts over the window, {@code Minecraft.createTitle}. It is private. */
@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Invoker("createTitle")
    String oleland$title();
}
