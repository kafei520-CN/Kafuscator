package com.example.mixin.impl.vanilla;

import com.example.TargetRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TargetRenderer.class)
public final class PluginFilteredVanillaMixin {
    private PluginFilteredVanillaMixin() {
    }

    @Inject(method = { "renderShadows" }, at = {
            @At(value = "INVOKE", target = "Lcom/example/TargetRenderer;readyUp()V")
    })
    private void renderWithVanilla(CallbackInfo ci) {
    }
}
