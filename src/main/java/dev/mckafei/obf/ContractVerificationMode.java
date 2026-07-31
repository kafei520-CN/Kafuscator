package dev.mckafei.obf;

import java.util.Locale;

enum ContractVerificationMode {
    OFF("off"),
    REPORT("report"),
    ENFORCE("enforce");

    private final String cliName;

    ContractVerificationMode(String cliName) {
        this.cliName = cliName;
    }

    String cliName() {
        return cliName;
    }

    static ContractVerificationMode defaultFor(ObfuscationProfile profile) {
        return profile == ObfuscationProfile.CUSTOM ? REPORT : ENFORCE;
    }

    static ContractVerificationMode parse(String value) {
        String normalized = value.toLowerCase(Locale.ROOT);
        for (ContractVerificationMode mode : values()) {
            if (mode.cliName.equals(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("Unknown contract verification mode: " + value);
    }

    @Override
    public String toString() {
        return cliName;
    }
}
