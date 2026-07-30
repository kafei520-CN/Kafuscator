package com.example.mixin;

public final class DummyMixinPlugin {
    private static final String SODIUM_PREFIX = "com.example.mixin.impl.sodium";
    private static final String VANILLA_PREFIX = "com.example.mixin.impl.vanilla";

    private DummyMixinPlugin() {
    }

    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return mixinClassName.startsWith(SODIUM_PREFIX)
                || mixinClassName.startsWith(VANILLA_PREFIX);
    }
}
