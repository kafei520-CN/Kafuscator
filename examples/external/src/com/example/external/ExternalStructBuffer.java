package com.example.external;

public final class ExternalStructBuffer {
    private final ExternalStruct element;

    public ExternalStructBuffer(ExternalStruct element) {
        this.element = element;
    }

    public int getSize() {
        return element.sizeof();
    }
}
