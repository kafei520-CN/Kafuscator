package com.example;

import net.neoforged.example.HiddenApi;

final class HiddenCallProbe {
    private HiddenCallProbe() {
    }

    static String touch() {
        HiddenApi api = new HiddenApi();
        Object object = api;
        return HiddenApi.staticName() + ":" + api.value() + ":" + api.value + ":" + (object instanceof HiddenApi);
    }
}
