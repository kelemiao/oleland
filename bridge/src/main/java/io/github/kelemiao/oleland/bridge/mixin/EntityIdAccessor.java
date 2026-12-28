package io.github.kelemiao.oleland.bridge.mixin;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Used only before registration in a fresh, private dedicated JVM. */
@Mixin(Entity.class)
public interface EntityIdAccessor {
    @Accessor("ENTITY_COUNTER")
    static AtomicInteger olelandBridge$idCounter() {
        throw new AssertionError();
    }
}
