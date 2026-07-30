package net.minecraft.client.gui.screens;

public class MockScreen {
    public final String open() {
        StringBuilder out = new StringBuilder();
        init(out);
        render(out);
        tick(out);
        return out.toString();
    }

    protected void init(StringBuilder out) {
        out.append("base-init");
    }

    public void render(StringBuilder out) {
        out.append(":base-render");
    }

    public void tick(StringBuilder out) {
        out.append(":base-tick");
    }
}
