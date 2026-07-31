package dev.mckafei.obf;

import java.util.Locale;

enum ObfuscationProfile {
    CUSTOM("custom"),
    COMPAT_STRONG("compat-strong"),
    AGGRESSIVE("aggressive");

    private final String cliName;

    ObfuscationProfile(String cliName) {
        this.cliName = cliName;
    }

    String cliName() {
        return cliName;
    }

    static ObfuscationProfile parse(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replace('_', '-');
        for (ObfuscationProfile profile : values()) {
            if (profile.cliName.equals(normalized)) {
                return profile;
            }
        }
        throw new IllegalArgumentException("Unknown profile: " + value);
    }

    @Override
    public String toString() {
        return cliName;
    }
}
