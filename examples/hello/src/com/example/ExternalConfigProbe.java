package com.example;

import com.example.external.ExternalConfigBuilder;
import com.example.external.ExternalConfigEntryPoint;

final class ExternalConfigProbe implements ExternalConfigEntryPoint {
    private ExternalConfigProbe() {
    }

    static String touch() {
        ExternalConfigBuilder builder = new ExternalConfigBuilder();
        ExternalConfigEntryPoint entryPoint = new ExternalConfigProbe();
        entryPoint.registerConfigLate(builder);
        return builder.value();
    }

    @Override
    public void registerConfigLate(ExternalConfigBuilder builder) {
        builder.option("late");
    }
}
