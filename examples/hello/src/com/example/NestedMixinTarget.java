package com.example;

public final class NestedMixinTarget {
    public void tick() {
        call(new NestedMixinDependency());
    }

    public void call(NestedMixinDependency dependency) {
    }
}
