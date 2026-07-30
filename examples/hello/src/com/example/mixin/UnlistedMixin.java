package com.example.mixin;

import com.example.TargetRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TargetRenderer.class)
public final class UnlistedMixin {
    private boolean initialized = true;

    private UnlistedMixin() {
    }

    @Inject(method = "readyUp", at = { @At(value = "HEAD") })
    private void beforeReadyUp(CallbackInfo ci) {
        if (!initialized) {
            initialized = true;
        }
    }
}
