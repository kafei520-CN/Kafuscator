package com.example;

import com.example.external.ExternalA;
import com.example.external.ExternalB;

final class VerifierProbe {
    private VerifierProbe() {
    }

    static void touch() {
        try {
            risky(false);
        } catch (IllegalStateException ignored) {
            // The test only needs the class to verify, not the branch to run.
        }
    }

    private static void risky(boolean enabled) {
        try {
            if (enabled) {
                throwA();
            } else {
                throwB();
            }
        } catch (ExternalA | ExternalB ex) {
            throw new IllegalStateException("external catch: " + ex.getMessage(), ex);
        }
    }

    private static void throwA() throws ExternalA {
        throw new ExternalA("a");
    }

    private static void throwB() throws ExternalB {
        throw new ExternalB("b");
    }
}
