package dev.mckafei.obf;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;

final class MappingPlan {
    private final Map<String, ClassInfo> classes;
    private final Map<String, String> classMap;
    private final Map<String, String> packageMap;
    private final Map<MemberKey, String> fieldMap;
    private final Map<MemberKey, String> methodMap;
    private final String runtimeStringClass;
    private final List<String> runtimeStringMethods;
    private final String runtimeIntMethod;
    private final String runtimeBootstrapMethod;

    MappingPlan(
            Map<String, ClassInfo> classes,
            Map<String, String> classMap,
            Map<String, String> packageMap,
            Map<MemberKey, String> fieldMap,
            Map<MemberKey, String> methodMap,
            String runtimeStringClass,
            List<String> runtimeStringMethods,
            String runtimeIntMethod,
            String runtimeBootstrapMethod) {
        this.classes = Map.copyOf(classes);
        this.classMap = Map.copyOf(classMap);
        this.packageMap = Map.copyOf(packageMap);
        this.fieldMap = Map.copyOf(fieldMap);
        this.methodMap = Map.copyOf(methodMap);
        this.runtimeStringClass = runtimeStringClass;
        this.runtimeStringMethods = List.copyOf(runtimeStringMethods);
        this.runtimeIntMethod = runtimeIntMethod;
        this.runtimeBootstrapMethod = runtimeBootstrapMethod;
    }

    String runtimeStringClass() {
        return runtimeStringClass;
    }

    List<String> runtimeStringMethods() {
        return runtimeStringMethods;
    }

    String runtimeIntMethod() {
        return runtimeIntMethod;
    }

    String runtimeBootstrapMethod() {
        return runtimeBootstrapMethod;
    }

    Map<String, String> classMap() {
        return classMap;
    }

    Map<MemberKey, String> fieldMap() {
        return fieldMap;
    }

    Map<MemberKey, String> methodMap() {
        return methodMap;
    }

    int renamedClasses() {
        return classMap.size();
    }

    int renamedFields() {
        return fieldMap.size();
    }

    int renamedMethods() {
        return methodMap.size();
    }

    String mapClass(String internalName) {
        return classMap.getOrDefault(internalName, internalName);
    }

    String mapPackage(String internalPackageName) {
        return packageMap.getOrDefault(internalPackageName, internalPackageName);
    }

    String mapBinaryClassName(String binaryName) {
        String mapped = classMap.get(binaryName.replace('.', '/'));
        return mapped == null ? binaryName : mapped.replace('/', '.');
    }

    String mapFieldName(String owner, String name, String desc) {
        String direct = fieldMap.get(new MemberKey(owner, name, desc));
        if (direct != null) {
            return direct;
        }

        ClassInfo info = classes.get(owner);
        if (declaresField(info, name, desc)) {
            return name;
        }

        String inherited = findInheritedFieldName(info, name, desc);
        return inherited == null ? name : inherited;
    }

    String mapMethodName(String owner, String name, String desc) {
        String direct = methodMap.get(new MemberKey(owner, name, desc));
        if (direct != null) {
            return direct;
        }

        ClassInfo info = classes.get(owner);
        if (declaresMethod(info, name, desc)) {
            return name;
        }

        String inherited = findInheritedMethodName(info, name, desc);
        return inherited == null ? name : inherited;
    }

    String mapInvokeDynamicMethodName(String name, String desc) {
        String owner = invokedynamicReturnInterface(desc);
        if (owner == null) {
            return name;
        }

        ClassInfo info = classes.get(owner);
        if (info == null || !info.isInterface()) {
            return name;
        }

        Set<String> mappedNames = new LinkedHashSet<>();
        boolean matched = false;
        for (ClassInfo iface : interfacesOf(info)) {
            for (MemberInfo method : iface.methods.values()) {
                if (!method.name().equals(name) || !isAbstractInterfaceMethod(method)) {
                    continue;
                }
                matched = true;
                mappedNames.add(mapMethodName(iface.name, method.name(), method.desc()));
            }
        }

        String mapped = uniqueChangedName(mappedNames, name, matched);
        return mapped == null ? name : mapped;
    }

    String mapInvokeDynamicMethodName(
            String name,
            String desc,
            Handle bootstrapMethodHandle,
            Object... bootstrapMethodArguments) {
        String lambdaName = mapLambdaMethodName(name, desc, bootstrapMethodHandle, bootstrapMethodArguments);
        return lambdaName == null ? mapInvokeDynamicMethodName(name, desc) : lambdaName;
    }

    private String mapLambdaMethodName(
            String name,
            String desc,
            Handle bootstrapMethodHandle,
            Object[] bootstrapMethodArguments) {
        if (!isLambdaMetafactory(bootstrapMethodHandle)
                || bootstrapMethodArguments.length == 0
                || !(bootstrapMethodArguments[0] instanceof Type samMethodType)
                || samMethodType.getSort() != Type.METHOD) {
            return null;
        }

        String owner = invokedynamicReturnInterface(desc);
        ClassInfo info = owner == null ? null : classes.get(owner);
        if (info == null || !info.isInterface()) {
            return null;
        }

        String samDescriptor = samMethodType.getDescriptor();
        Set<String> mappedNames = new LinkedHashSet<>();
        boolean matched = false;
        for (ClassInfo iface : interfacesOf(info)) {
            for (MemberInfo method : iface.methods.values()) {
                if (!method.name().equals(name)
                        || !method.desc().equals(samDescriptor)
                        || !isAbstractInterfaceMethod(method)) {
                    continue;
                }
                matched = true;
                mappedNames.add(mapMethodName(iface.name, method.name(), method.desc()));
            }
        }

        return uniqueChangedName(mappedNames, name, matched);
    }

    private static boolean isLambdaMetafactory(Handle bootstrapMethodHandle) {
        return bootstrapMethodHandle != null
                && bootstrapMethodHandle.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                && (bootstrapMethodHandle.getName().equals("metafactory")
                || bootstrapMethodHandle.getName().equals("altMetafactory"));
    }

    String mapMixinMethodName(List<String> owners, String name, String desc) {
        if (isConstructorName(name)) {
            return null;
        }

        Set<String> mappedNames = new LinkedHashSet<>();
        boolean matched = false;
        for (String owner : owners) {
            ClassInfo info = classes.get(owner);
            if (!hasMethod(info, name, desc)) {
                continue;
            }
            matched = true;
            mappedNames.add(mapMethodName(owner, name, desc));
        }
        return uniqueChangedName(mappedNames, name, matched);
    }

    String mapBareMixinMethodName(List<String> owners, String name) {
        if (isConstructorName(name)) {
            return null;
        }

        Set<String> mappedNames = new LinkedHashSet<>();
        boolean matched = false;
        for (String owner : owners) {
            ClassInfo info = classes.get(owner);
            if (info == null) {
                continue;
            }

            Set<String> descs = methodDescsByName(info, name);
            for (ClassInfo parent : parentsOf(info)) {
                descs.addAll(methodDescsByName(parent, name));
            }
            for (String desc : descs) {
                matched = true;
                mappedNames.add(mapMethodName(owner, name, desc));
            }
        }
        return uniqueChangedName(mappedNames, name, matched);
    }

    String mapBareMixinFieldName(List<String> owners, String name) {
        Set<String> mappedNames = new LinkedHashSet<>();
        boolean matched = false;
        for (String owner : owners) {
            ClassInfo info = classes.get(owner);
            if (info == null) {
                continue;
            }

            Set<String> descs = fieldDescsByName(info, name);
            for (ClassInfo parent : parentsOf(info)) {
                descs.addAll(fieldDescsByName(parent, name));
            }
            for (String desc : descs) {
                matched = true;
                mappedNames.add(mapFieldName(owner, name, desc));
            }
        }
        return uniqueChangedName(mappedNames, name, matched);
    }

    void write(Path path, ObfuscatorConfig config) throws IOException {
        write(path, config, Map.of());
    }

    void write(
            Path path,
            ObfuscatorConfig config,
            Map<Path, String> runtimeStringClasses) throws IOException {
        write(path, config, runtimeStringClasses, null);
    }

    void write(
            Path path,
            ObfuscatorConfig config,
            Map<Path, String> runtimeStringClasses,
            TransformAudit audit) throws IOException {
        write(path, config, runtimeStringClasses, audit, null);
    }

    void write(
            Path path,
            ObfuscatorConfig config,
            Map<Path, String> runtimeStringClasses,
            TransformAudit audit,
            ContractValidationReport contractReport) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            out.write("# Kafuscator mapping");
            out.newLine();
            out.write("# version: " + BuildInfo.displayVersion());
            out.newLine();
            out.write("# input: " + config.inputJar());
            out.newLine();
            for (Path auxiliaryInput : config.auxiliaryInputJars()) {
                out.write("# auxiliaryInput: " + auxiliaryInput);
                out.newLine();
            }
            for (Path compatibilityInput : config.compatibilityInputJars()) {
                out.write("# compatibilityInput: " + compatibilityInput);
                out.newLine();
            }
            out.write("# output: " + config.outputJar());
            out.newLine();
            for (Path auxiliaryInput : config.auxiliaryInputJars()) {
                out.write("# auxiliaryOutput: " + Main.defaultOutputPath(auxiliaryInput));
                out.newLine();
            }
            out.write("# seed: " + config.seed());
            out.newLine();
            out.write("# nameMode: " + config.nameMode());
            out.newLine();
            out.write("# profile: " + config.profile().cliName());
            out.newLine();
            out.write("# contractVerification: " + config.contractVerification().cliName());
            out.newLine();
            out.write("# conservativeMixinRules: " + config.conservativeMixinRules());
            out.newLine();
            out.write("# conservativeExternalRules: " + config.conservativeExternalRules());
            out.newLine();
            for (PackagePrefixRule rule : config.packagePrefixRules()) {
                out.write("# packagePrefix: " + rule.sourcePrefix() + " -> " + rule.targetPrefix());
                out.newLine();
            }
            for (Map.Entry<Path, String> entry : new TreeMap<>(config.automaticPackagePrefixes()).entrySet()) {
                out.write("# automaticPackagePrefix: " + entry.getKey() + " -> " + entry.getValue());
                out.newLine();
            }
            out.write("# runtimeStringClass: " + runtimeStringClass);
            out.newLine();
            out.write("# runtimeStringHelperClasses: " + String.join(", ", runtimeStringHelperClasses(runtimeStringClass)));
            out.newLine();
            for (Map.Entry<Path, String> entry : new TreeMap<>(runtimeStringClasses).entrySet()) {
                out.write("# runtimeStringClassForInput: " + entry.getKey() + " -> " + entry.getValue());
                out.newLine();
                out.write("# runtimeStringHelperClassesForInput: "
                        + entry.getKey()
                        + " -> "
                        + String.join(", ", runtimeStringHelperClasses(entry.getValue())));
                out.newLine();
            }
            out.write("# runtimeStringMethods: " + String.join(", ", runtimeStringMethods));
            out.newLine();
            out.write("# runtimeIntMethod: " + runtimeIntMethod);
            out.newLine();
            out.write("# runtimeBootstrapMethod: " + runtimeBootstrapMethod);
            out.newLine();
            out.newLine();

            if (config.nameMode() == NameMode.MOJIBAKE) {
                out.write("[name-dictionary]");
                out.newLine();
                int index = 0;
                for (String token : NameGenerator.mojibakeTokens()) {
                    out.write(index++ + " -> " + token);
                    out.newLine();
                }
                out.newLine();
            }

            out.write("[packages]");
            out.newLine();
            for (Map.Entry<String, String> entry : new TreeMap<>(packageMap).entrySet()) {
                out.write(entry.getKey() + " -> " + entry.getValue());
                out.newLine();
            }
            out.newLine();

            out.write("[classes]");
            out.newLine();
            for (Map.Entry<String, String> entry : new TreeMap<>(classMap).entrySet()) {
                out.write(entry.getKey() + " -> " + entry.getValue());
                out.newLine();
            }
            out.newLine();

            out.write("[fields]");
            out.newLine();
            for (Map.Entry<MemberKey, String> entry : sortedMembers(fieldMap)) {
                MemberKey key = entry.getKey();
                out.write(key.owner() + "." + key.name() + " " + key.desc() + " -> " + entry.getValue());
                out.newLine();
            }
            out.newLine();

            out.write("[methods]");
            out.newLine();
            for (Map.Entry<MemberKey, String> entry : sortedMembers(methodMap)) {
                MemberKey key = entry.getKey();
                out.write(key.owner() + "." + key.name() + key.desc() + " -> " + entry.getValue());
                out.newLine();
            }
            out.newLine();

            if (audit != null) {
                audit.write(out);
            }
            if (contractReport != null) {
                contractReport.write(out);
            }
        }
    }

    private static List<Map.Entry<MemberKey, String>> sortedMembers(Map<MemberKey, String> members) {
        List<Map.Entry<MemberKey, String>> entries = new ArrayList<>(members.entrySet());
        entries.sort(Comparator
                .comparing((Map.Entry<MemberKey, String> e) -> e.getKey().owner())
                .thenComparing(e -> e.getKey().name())
                .thenComparing(e -> e.getKey().desc()));
        return entries;
    }

    private List<String> runtimeStringHelperClasses(String runtimeClass) {
        List<String> helpers = new ArrayList<>(runtimeStringMethods.size());
        for (int i = 0; i < runtimeStringMethods.size(); i++) {
            helpers.add(i == 0 ? runtimeClass : runtimeClass + "$" + runtimeStringMethods.get(i));
        }
        return helpers;
    }

    private String findInheritedFieldName(ClassInfo start, String name, String desc) {
        for (ClassInfo parent : parentsOf(start)) {
            MemberKey key = new MemberKey(parent.name, name, desc);
            String mapped = fieldMap.get(key);
            if (mapped != null) {
                return mapped;
            }
            if (declaresField(parent, name, desc)) {
                return null;
            }
        }
        return null;
    }

    private String findInheritedMethodName(ClassInfo start, String name, String desc) {
        for (ClassInfo parent : parentsOf(start)) {
            MemberKey key = new MemberKey(parent.name, name, desc);
            String mapped = methodMap.get(key);
            if (mapped != null) {
                return mapped;
            }
            if (declaresMethod(parent, name, desc)) {
                return null;
            }
        }
        return null;
    }

    private List<ClassInfo> interfacesOf(ClassInfo start) {
        List<ClassInfo> interfaces = new ArrayList<>();
        if (start == null) {
            return interfaces;
        }

        ArrayDeque<String> queue = new ArrayDeque<>();
        if (start.isInterface()) {
            queue.add(start.name);
        }
        queue.addAll(start.interfaces);
        Set<String> seen = new java.util.HashSet<>();

        while (!queue.isEmpty()) {
            String name = queue.removeFirst();
            if (!seen.add(name)) {
                continue;
            }

            ClassInfo info = classes.get(name);
            if (info == null || !info.isInterface()) {
                continue;
            }
            interfaces.add(info);
            queue.addAll(info.interfaces);
        }
        return interfaces;
    }

    private List<ClassInfo> parentsOf(ClassInfo start) {
        List<ClassInfo> parents = new ArrayList<>();
        if (start == null) {
            return parents;
        }

        ArrayDeque<String> queue = new ArrayDeque<>();
        if (start.superName != null) {
            queue.add(start.superName);
        }
        queue.addAll(start.interfaces);
        Set<String> seen = new java.util.HashSet<>();

        while (!queue.isEmpty()) {
            String name = queue.removeFirst();
            if (!seen.add(name)) {
                continue;
            }

            ClassInfo info = classes.get(name);
            if (info == null) {
                continue;
            }
            parents.add(info);
            if (info.superName != null) {
                queue.addLast(info.superName);
            }
            queue.addAll(info.interfaces);
        }

        return parents;
    }

    private boolean hasMethod(ClassInfo info, String name, String desc) {
        if (declaresMethod(info, name, desc)) {
            return true;
        }
        for (ClassInfo parent : parentsOf(info)) {
            if (declaresMethod(parent, name, desc)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> methodDescsByName(ClassInfo info, String name) {
        Set<String> descs = new LinkedHashSet<>();
        for (MemberInfo method : info.methods.values()) {
            if (method.name().equals(name)) {
                descs.add(method.desc());
            }
        }
        return descs;
    }

    private static Set<String> fieldDescsByName(ClassInfo info, String name) {
        Set<String> descs = new LinkedHashSet<>();
        for (MemberInfo field : info.fields.values()) {
            if (field.name().equals(name)) {
                descs.add(field.desc());
            }
        }
        return descs;
    }

    private static String uniqueChangedName(Set<String> mappedNames, String originalName, boolean matched) {
        if (!matched || mappedNames.size() != 1) {
            return null;
        }

        String mapped = mappedNames.iterator().next();
        return mapped.equals(originalName) ? null : mapped;
    }

    private static boolean isConstructorName(String name) {
        return name.equals("<init>") || name.equals("<clinit>");
    }

    private static String invokedynamicReturnInterface(String desc) {
        try {
            org.objectweb.asm.Type returnType = org.objectweb.asm.Type.getReturnType(desc);
            if (returnType.getSort() != org.objectweb.asm.Type.OBJECT) {
                return null;
            }
            return returnType.getInternalName();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static boolean isAbstractInterfaceMethod(MemberInfo method) {
        return method.isAbstract()
                && !method.isStatic()
                && !method.isPrivate()
                && !method.isBridge()
                && !isConstructorName(method.name())
                && !isObjectMethod(method);
    }

    private static boolean isObjectMethod(MemberInfo method) {
        return (method.name().equals("toString") && method.desc().equals("()Ljava/lang/String;"))
                || (method.name().equals("hashCode") && method.desc().equals("()I"))
                || (method.name().equals("equals") && method.desc().equals("(Ljava/lang/Object;)Z"));
    }

    private static boolean declaresField(ClassInfo info, String name, String desc) {
        return info != null && info.fields.containsKey(name + "\u0000" + desc);
    }

    private static boolean declaresMethod(ClassInfo info, String name, String desc) {
        return info != null && info.methods.containsKey(name + "\u0000" + desc);
    }
}
