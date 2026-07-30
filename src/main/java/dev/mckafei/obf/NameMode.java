package dev.mckafei.obf;

import java.util.Locale;

enum NameMode {
    MOJIBAKE,
    ASCII;

    static NameMode parse(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "mojibake" -> MOJIBAKE;
            case "ascii" -> ASCII;
            default -> throw new UsageException("Unknown --name-mode: " + value);
        };
    }
}

