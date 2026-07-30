package com.example;

import com.example.external.ExternalService;
import com.example.external.ExternalStructBuffer;

public final class ExternalServiceProvider implements ExternalService {
    @Override
    public String name() {
        if (new ExternalStructBuffer(new ExternalStructImpl()).getSize() != 16) {
            throw new IllegalStateException("external struct probe failed");
        }
        return "service";
    }
}
