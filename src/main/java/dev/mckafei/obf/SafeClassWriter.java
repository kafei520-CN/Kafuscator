package dev.mckafei.obf;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassWriter;

final class SafeClassWriter extends ClassWriter {
    private final Map<String, ClassInfo> classes;
    private final MappingPlan plan;
    private final Map<String, String> originalByMappedName = new HashMap<>();
    private final Set<String> knownCatchTypes = new HashSet<>();

    SafeClassWriter(int flags, Map<String, ClassInfo> classes, MappingPlan plan) {
        super(flags);
        this.classes = classes;
        this.plan = plan;
        for (Map.Entry<String, String> entry : plan.classMap().entrySet()) {
            originalByMappedName.put(entry.getValue(), entry.getKey());
        }
        knownCatchTypes.add("java/lang/Throwable");
        knownCatchTypes.add("java/lang/Exception");
        knownCatchTypes.add("java/lang/RuntimeException");
        knownCatchTypes.add("java/io/IOException");
        knownCatchTypes.add("java/lang/ReflectiveOperationException");
        knownCatchTypes.add("java/lang/Error");
        for (ClassInfo info : classes.values()) {
            knownCatchTypes.addAll(info.catchTypes);
        }
    }

    @Override
    protected String getCommonSuperClass(String type1, String type2) {
        if (type1.equals(type2)) {
            return type1;
        }
        if (isArray(type1) || isArray(type2)) {
            return "java/lang/Object";
        }

        String original1 = originalName(type1);
        String original2 = originalName(type2);
        if (original1.equals("java/lang/Object") || original2.equals("java/lang/Object")) {
            return "java/lang/Object";
        }

        if (isAssignableFrom(original1, original2)) {
            return type1;
        }
        if (isAssignableFrom(original2, original1)) {
            return type2;
        }

        String throwableCommon = commonThrowableAncestor(original1, original2);
        if (throwableCommon != null) {
            return throwableCommon;
        }

        String parent = superNameOf(original1);
        while (parent != null) {
            if (isAssignableFrom(parent, original2)) {
                return plan.mapClass(parent);
            }
            parent = superNameOf(parent);
        }
        return "java/lang/Object";
    }

    private String originalName(String maybeMappedName) {
        return originalByMappedName.getOrDefault(maybeMappedName, maybeMappedName);
    }

    private boolean isAssignableFrom(String target, String source) {
        if (target.equals(source) || target.equals("java/lang/Object")) {
            return true;
        }

        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(source);
        Set<String> seen = new java.util.HashSet<>();
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!seen.add(current)) {
                continue;
            }
            if (target.equals(current)) {
                return true;
            }

            ClassInfo info = classes.get(current);
            if (info == null) {
                Class<?> resolved = resolveClass(current);
                if (resolved == null) {
                    continue;
                }
                Class<?> superclass = resolved.getSuperclass();
                if (superclass != null) {
                    queue.addLast(internalName(superclass));
                }
                for (Class<?> iface : resolved.getInterfaces()) {
                    queue.addLast(internalName(iface));
                }
                continue;
            }
            if (info.superName != null) {
                queue.addLast(info.superName);
            }
            queue.addAll(info.interfaces);
        }
        return false;
    }

    private String commonThrowableAncestor(String type1, String type2) {
        if (!isLikelyThrowableSubtype(type1) || !isLikelyThrowableSubtype(type2)) {
            return null;
        }
        if (isLikelyErrorSubtype(type1) || isLikelyErrorSubtype(type2)) {
            return "java/lang/Throwable";
        }
        return "java/lang/Exception";
    }

    private boolean isLikelyThrowableSubtype(String type) {
        if (type == null || type.startsWith("[")) {
            return false;
        }
        if (knownCatchTypes.contains(type)) {
            return true;
        }
        Class<?> resolved = resolveClass(type);
        if (resolved == null) {
            return looksThrowableLike(type);
        }
        return Throwable.class.isAssignableFrom(resolved);
    }

    private boolean isLikelyErrorSubtype(String type) {
        if (type == null) {
            return false;
        }
        if ("java/lang/Error".equals(type) || "java/lang/Throwable".equals(type)) {
            return true;
        }
        Class<?> resolved = resolveClass(type);
        if (resolved != null) {
            return Error.class.isAssignableFrom(resolved) || Throwable.class.equals(resolved);
        }
        return type.endsWith("Error") || type.endsWith("Throwable");
    }

    private static boolean looksThrowableLike(String type) {
        return type.endsWith("Exception")
                || type.endsWith("RuntimeException")
                || type.endsWith("Error")
                || type.endsWith("Throwable");
    }

    private String superNameOf(String type) {
        ClassInfo info = classes.get(type);
        if (info != null) {
            return info.superName;
        }

        Class<?> resolved = resolveClass(type);
        if (resolved == null) {
            return null;
        }
        Class<?> superclass = resolved.getSuperclass();
        return superclass == null ? null : internalName(superclass);
    }

    private static Class<?> resolveClass(String internalName) {
        String binaryName = internalName.replace('/', '.');
        ClassLoader contextLoader = Thread.currentThread().getContextClassLoader();
        if (contextLoader != null) {
            try {
                return Class.forName(binaryName, false, contextLoader);
            } catch (ClassNotFoundException ignored) {
                // Try the loader that loaded the obfuscator next.
            }
        }

        try {
            return Class.forName(binaryName, false, SafeClassWriter.class.getClassLoader());
        } catch (ClassNotFoundException ignored) {
            // Finally try bootstrap classes such as java.lang and java.io.
        }

        try {
            return Class.forName(binaryName, false, null);
        } catch (ClassNotFoundException ignored) {
            return null;
        }
    }

    private static String internalName(Class<?> type) {
        return type.getName().replace('.', '/');
    }

    private static boolean isArray(String type) {
        return type.startsWith("[");
    }
}
