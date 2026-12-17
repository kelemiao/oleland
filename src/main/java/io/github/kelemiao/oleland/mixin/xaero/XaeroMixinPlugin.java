package io.github.kelemiao.oleland.mixin.xaero;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Applies the optional XAero mixins only when their own mod is installed. */
public final class XaeroMixinPlugin implements IMixinConfigPlugin {
    private boolean xaeroWorldMap;
    private boolean xaeroMinimap;

    @Override
    public void onLoad(String mixinPackage) {
        FabricLoader loader = FabricLoader.getInstance();
        xaeroWorldMap = loader.isModLoaded("xaeroworldmap");
        xaeroMinimap = loader.isModLoaded("xaerominimap");
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains("WorldMap")) {
            return xaeroWorldMap;
        }
        if (mixinClassName.contains("Minimap")) {
            return xaeroMinimap;
        }
        return xaeroWorldMap || xaeroMinimap;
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
