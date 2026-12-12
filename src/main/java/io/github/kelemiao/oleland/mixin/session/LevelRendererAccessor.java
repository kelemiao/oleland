package io.github.kelemiao.oleland.mixin.session;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** What the renderer has drawn and where it last noted the camera, see {@link LevelRenderer}. */
@Mixin(LevelRenderer.class)
public interface LevelRendererAccessor {
    @Accessor("viewArea")
    ViewArea oleland$viewArea();

    /** Where the camera was when the renderer last looked whether it had moved to another block. */
    @Accessor("prevCamX")
    double oleland$prevCamX();

    @Accessor("prevCamX")
    void oleland$prevCamX(double x);

    @Accessor("prevCamY")
    double oleland$prevCamY();

    @Accessor("prevCamY")
    void oleland$prevCamY(double y);

    @Accessor("prevCamZ")
    double oleland$prevCamZ();

    @Accessor("prevCamZ")
    void oleland$prevCamZ(double z);
}
