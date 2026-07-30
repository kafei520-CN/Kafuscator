package com.example.mixin;

import com.example.NoRemapTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NoRemapTarget.class)
public final class NoRemapMixin {
    private NoRemapMixin() {
    }

    @Inject(
            method = "keepName",
            at = {
                    @At(
                            value = "INVOKE",
                            target = "Lcom/example/NoRemapTarget;hook(Lcom/example/NoRemapDependency;)Lcom/example/NoRemapDependency;",
                            remap = false)
            },
            remap = false)
    private void keepOriginalSelectors(CallbackInfo ci) {
    }
}
