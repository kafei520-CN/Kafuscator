package com.example;

public final class BareLocalTarget {
    public String captureBareLocal() {
        String localValue = "bare";
        if (localValue.isEmpty()) {
            throw new IllegalStateException(localValue);
        }
        return localValue;
    }
}
