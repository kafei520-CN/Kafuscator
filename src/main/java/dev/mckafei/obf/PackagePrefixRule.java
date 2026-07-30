package dev.mckafei.obf;

record PackagePrefixRule(String sourcePrefix, String targetPrefix) {
    PackagePrefixRule {
        sourcePrefix = normalizePackagePrefix(sourcePrefix, "source package prefix");
        targetPrefix = normalizePackagePrefix(targetPrefix, "target package prefix");
    }

    static PackagePrefixRule keep(String prefix) {
        String normalized = normalizePackagePrefix(prefix, "package prefix");
        return new PackagePrefixRule(normalized, normalized);
    }

    static PackagePrefixRule redirect(String sourcePrefix, String targetPrefix) {
        return new PackagePrefixRule(sourcePrefix, targetPrefix);
    }

    boolean matches(String packageName) {
        return packageName.equals(sourcePrefix) || packageName.startsWith(sourcePrefix + "/");
    }

    boolean keepsPrefix() {
        return sourcePrefix.equals(targetPrefix);
    }

    private static String normalizePackagePrefix(String value, String label) {
        if (value == null) {
            throw new IllegalArgumentException("Missing " + label + ".");
        }

        String normalized = value.trim()
                .replace('\\', '/')
                .replace('.', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Empty " + label + ".");
        }
        if (normalized.contains("//")) {
            throw new IllegalArgumentException("Invalid " + label + ": " + value);
        }
        return normalized;
    }
}
