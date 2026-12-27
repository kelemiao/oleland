package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.BitSet;

/** Read only. Minecraft still owns the lifetime and rendering of all notifications. */
@Mixin(ToastManager.class)
public interface ToastManagerAccessor {
    @Accessor("occupiedSlots") BitSet oleland$occupiedSlots();
}
