package com.example;

import com.example.external.ExternalEntry;

final class ExternalOverrideProbe {
    private ExternalOverrideProbe() {
    }

    static String touch() {
        StringBuilder out = new StringBuilder();
        ExternalEntry entry = new InternalEntry("entry");
        entry.render(out, 2, 3);
        return out.toString();
    }
}
