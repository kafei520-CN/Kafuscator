package com.example;

import net.minecraft.client.gui.screens.MockScreen;

final class ExternalScreenProbe extends MockScreen {
    static String touch() {
        MockScreen screen = new ExternalScreenProbe();
        return screen.open();
    }

    @Override
    protected void init(StringBuilder out) {
        out.append("child-init");
    }

    @Override
    public void render(StringBuilder out) {
        out.append(":child-render");
    }

    @Override
    public void tick(StringBuilder out) {
        out.append(":child-tick");
    }
}
