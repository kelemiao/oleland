package io.github.kelemiao.oleland.mixin.session;

import java.util.Set;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PlayerAdvancements.class)
public interface PlayerAdvancementsAccessor {
    @Invoker("unregisterListeners")
    void oleland$unregister(AdvancementHolder holder);

    @Invoker("markForVisibilityUpdate")
    void oleland$visibility(AdvancementHolder holder);

    @Accessor("progressChanged")
    Set<AdvancementHolder> oleland$changed();
}
