package io.github.kelemiao.oleland.mixin.litematica;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Applies the optional Litematica mixins only when Litematica and its malilib are installed. */
public final class LitematicaMixinPlugin implements IMixinConfigPlugin {
    private boolean litematica;
    private boolean malilib;

    @Override
    public void onLoad(String mixinPackage) {
        FabricLoader loader = FabricLoader.getInstance();
        litematica = loader.isModLoaded("litematica");
        malilib = loader.isModLoaded("malilib");
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains("WorldUtils")) {
            return malilib;
        }
        if (mixinClassName.contains("TaskScheduler")) {
            return litematica;
        }
        return litematica || malilib;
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
