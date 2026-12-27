package io.github.kelemiao.oleland.mixin.session;

import java.util.Map;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.CriterionProgress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AdvancementProgress.class)
public interface AdvancementProgressAccessor {
    @Accessor("criteria")
    Map<String, CriterionProgress> oleland$criteria();
}
