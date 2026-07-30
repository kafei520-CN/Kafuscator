package com.example.mixin;

import com.example.TargetRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(TargetRenderer.class)
public abstract class ShadowProbeMixin {
    @Shadow
    private int frameCount;

    @Shadow
    public abstract void keepMeToo();
}
