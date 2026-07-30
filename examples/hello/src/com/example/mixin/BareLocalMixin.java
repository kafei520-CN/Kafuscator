package com.example.mixin;

import com.example.BareLocalTarget;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BareLocalTarget.class)
public final class BareLocalMixin {
    private BareLocalMixin() {
    }

    @Inject(method = "captureBareLocal", at = {
            @At(value = "INVOKE", target = "Ljava/lang/String;isEmpty()Z")
    })
    private void captureBareLocal(CallbackInfo ci, @Local String localValue) {
        if (localValue == null) {
            throw new AssertionError();
        }
    }
}
