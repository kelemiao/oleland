package io.github.kelemiao.oleland.mixin.litematica;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Applies the optional Litematica mixins only when Litematica and its malilib are installed. */
public final class LitematicaMixinPlugin implements IMixinConfigPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger("Oleland");
    private boolean litematica;
    private boolean malilib;

    @Override
    public void onLoad(String mixinPackage) {
        FabricLoader loader = FabricLoader.getInstance();
        litematica = loader.isModLoaded("litematica");
        malilib = loader.isModLoaded("malilib");
        LOGGER.info("Litematica mixins are loaded: litematica={} malilib={}", litematica, malilib);
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        boolean apply;
        if (mixinClassName.contains("WorldUtils")) {
            apply = malilib;
        } else if (mixinClassName.contains("TaskScheduler")) {
            apply = litematica;
        } else {
            apply = litematica || malilib;
        }
        LOGGER.info("Litematica mixin {} for {}: {}", mixinClassName, targetClassName, apply ? "applied" : "left out");
        return apply;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
