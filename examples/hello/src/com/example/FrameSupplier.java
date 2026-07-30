package com.example;

import java.util.Map;

@FunctionalInterface
interface FrameSupplier {
    Map<String, String> snapshots();
}
