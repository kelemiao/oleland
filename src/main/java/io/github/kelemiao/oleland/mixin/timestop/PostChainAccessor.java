package io.github.kelemiao.oleland.mixin.timestop;

import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/** 后处理链里的 pass 列表，时停要改其中 TimestopConfig 的 uniform buffer。 */
@Mixin(PostChain.class)
public interface PostChainAccessor {
    @Accessor("passes")
    List<PostPass> oleland$getPasses();
}
