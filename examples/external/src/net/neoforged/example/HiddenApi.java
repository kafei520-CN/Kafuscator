package net.neoforged.example;

public final class HiddenApi {
    public static final String STATIC_VALUE = "static";
    public final String value;

    public HiddenApi() {
        this.value = "field";
    }

    public String value() {
        return "hidden";
    }

    public static String staticName() {
        return STATIC_VALUE;
    }
}
