package com.example;

import java.lang.reflect.RecordComponent;

record RecordReflectionProbe(String label, int count) {
    static String touch() throws ReflectiveOperationException {
        RecordReflectionProbe value = new RecordReflectionProbe("record", 7);
        RecordComponent[] components = RecordReflectionProbe.class.getRecordComponents();
        return components[0].getAccessor().invoke(value)
                + ":"
                + components[1].getAccessor().invoke(value);
    }
}
