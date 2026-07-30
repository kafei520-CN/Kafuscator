package com.example;

import java.util.Map;

final class LambdaProbe {
    private LambdaProbe() {
    }

    static String touch() {
        FrameSupplier supplier = () -> Map.of("Kafuscator", "Kafuscator");
        return supplier.snapshots().get("Kafuscator");
    }
}
