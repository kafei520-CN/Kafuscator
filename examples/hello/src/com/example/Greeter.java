package com.example;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;

final class Greeter {
    private final String profile;

    Greeter(String profile) {
        this.profile = profile;
    }

    String frameProbe(String input) {
        try {
            if (input.length() < 0) {
                Files.readString(Path.of(input));
            } else {
                new java.net.URI("file", input, null);
            }
            return input;
        } catch (URISyntaxException | IOException ex) {
            throw new IllegalStateException("probe failed: " + input, ex);
        }
    }

    String guarded(String name) {
        try {
            String cleaned = name.trim();
            if (cleaned.isEmpty()) {
                return "Hello, nobody from " + profile;
            }
            return greet(cleaned);
        } catch (RuntimeException ex) {
            return "Hello, broken input from " + profile + ": " + ex.getMessage();
        }
    }

    String greet(String name) {
        return "Hello, " + name + " from " + profile;
    }
}
