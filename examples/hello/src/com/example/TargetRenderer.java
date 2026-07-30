package com.example;

public final class TargetRenderer {
    public int frameCount = 1;

    public void renderShadows() {
        readyUp();
        invokeOnly();
        relay(null);
        frameCount++;
    }

    public void readyUp() {
    }

    public void keepMeToo() {
    }

    public void invokeOnly() {
    }

    public MixinDependency relay(MixinDependency dependency) {
        return dependency;
    }

    public void localSugarTarget() {
        String trackedLocal = "tracked";
        readyUp();
        if (trackedLocal.isEmpty()) {
            throw new IllegalStateException(trackedLocal);
        }
    }
}
