package io.github.kelemiao.oleland.bridge.mixin;

import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.RandomSequence;
import net.minecraft.world.RandomSequences;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Only used by the disposable receiver to install one previously validated native named key. */
@Mixin(RandomSequences.class)
public interface RandomSequencesAccessor {
    @Accessor("sequences")
    Map<Identifier,RandomSequence> olelandBridge$namedSequences();
}
