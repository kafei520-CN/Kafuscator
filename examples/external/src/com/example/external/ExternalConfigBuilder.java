package com.example.external;

public final class ExternalConfigBuilder {
    private String value;

    public void option(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
