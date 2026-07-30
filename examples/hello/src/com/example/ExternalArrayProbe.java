package com.example;

import net.minecraft.client.MockEnum;

final class ExternalArrayProbe {
    private ExternalArrayProbe() {
    }

    static String touch() {
        MockEnum[] values = MockEnum.values();
        String marker = "count:" + values.length;
        if (!marker.startsWith("count:")) {
            throw new IllegalStateException(marker);
        }
        return values[0].name();
    }
}
