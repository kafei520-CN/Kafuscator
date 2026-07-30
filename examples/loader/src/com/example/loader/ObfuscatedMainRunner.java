package com.example.loader;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

public final class ObfuscatedMainRunner {
    private ObfuscatedMainRunner() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Usage: ObfuscatedMainRunner <main-class> <jar>...");
        }

        String mainClass = args[0];
        URL[] urls = new URL[args.length - 1];
        for (int i = 1; i < args.length; i++) {
            urls[i - 1] = Path.of(args[i]).toUri().toURL();
        }

        Thread.currentThread().setContextClassLoader(ClassLoader.getPlatformClassLoader());
        try (URLClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader())) {
            Class<?> type = Class.forName(mainClass, true, loader);
            Method main = type.getMethod("main", String[].class);
            main.invoke(null, (Object) new String[0]);
        }
    }
}
