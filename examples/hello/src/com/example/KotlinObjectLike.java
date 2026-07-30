package com.example;

public final class KotlinObjectLike {
    public static final KotlinObjectLike INSTANCE = new KotlinObjectLike();

    private final String name = "singleton";

    private KotlinObjectLike() {
    }

    public String name() {
        return name;
    }
}
