package com.example;

final class InternalEntry extends InternalEntryBase {
    InternalEntry(String label) {
        super(label);
    }

    @Override
    public void render(StringBuilder out, int mouseX, int mouseY) {
        out.append(label).append(':').append(mouseX + mouseY);
    }
}
