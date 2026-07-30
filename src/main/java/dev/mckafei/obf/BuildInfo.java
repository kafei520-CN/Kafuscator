package dev.mckafei.obf;

final class BuildInfo {
    static final String VERSION = "1.2.0";

    private BuildInfo() {
    }

    static String displayVersion() {
        return VERSION;
    }

    static String displayName() {
        return "Kafuscator " + displayVersion();
    }
}
