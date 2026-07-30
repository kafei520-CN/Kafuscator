package com.example.mixin;

import com.example.MixinDependency;
import com.example.TargetRenderer;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(TargetRenderer.class)
public final class DemoMixin {
    @SuppressWarnings("unused")
    private static final Runnable DUMMY = new Runnable() {
        @Override
        public void run() {
        }
    };

    @Unique
    private final String initializerMarker = "mixin-constructor-secret";

    private DemoMixin() {
    }

    @Inject(method = { "renderShadows" }, at = {
            @At(value = "INVOKE", target = "Lcom/example/TargetRenderer;readyUp()V"),
            @At(value = "INVOKE", target = "Lcom/example/TargetRenderer;relay(Lcom/example/MixinDependency;)Lcom/example/MixinDependency;"),
            @At(value = "FIELD", target = "Lcom/example/TargetRenderer;frameCount:I")
    })
    private void render(CallbackInfo ci) {
        String marker = "mixin-body-secret";
        if (marker.length() < 0) {
            throw new AssertionError(marker);
        }
        MixinDependency.touch();
        DUMMY.run();
    }

    @Inject(method = { "localSugarTarget" }, at = {
            @At(value = "INVOKE", target = "Lcom/example/TargetRenderer;readyUp()V")
    })
    private void captureNamedLocal(CallbackInfo ci, @Local(name = { "trackedLocal" }) String trackedLocal) {
        if (trackedLocal == null) {
            throw new AssertionError();
        }
    }

    @Accessor("frameCount")
    private int kafuscator$getCounter() {
        throw new AssertionError();
    }

    @Accessor
    private int getFrameCount() {
        throw new AssertionError();
    }

    @Invoker("invokeOnly")
    private void kafuscator$callTarget() {
        throw new AssertionError();
    }
}
