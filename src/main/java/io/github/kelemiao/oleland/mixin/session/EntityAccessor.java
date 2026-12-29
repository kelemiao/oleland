package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.concurrent.atomic.AtomicInteger;

/** Where the game takes the ids of new entities from. Client and the sandbox's server share it. */
@Mixin(Entity.class)
public interface EntityAccessor {
    @Accessor("ENTITY_COUNTER")
    static AtomicInteger oleland$entityCounter() {
        throw new AssertionError("replaced by the mixin");
    }

    @Accessor("levelCallback")
    net.minecraft.world.level.entity.EntityInLevelCallback oleland$registrationCallback();

    /** An entity the sandbox did away with is one of the level's again, see {@code EntityMirrors}. */
    @Invoker("unsetRemoved")
    void oleland$unsetRemoved();
}
