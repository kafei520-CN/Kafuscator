package com.example;

public final class NoRemapTarget {
    public void keepName() {
        hook(new NoRemapDependency());
    }

    public NoRemapDependency hook(NoRemapDependency dependency) {
        return dependency;
    }
}
