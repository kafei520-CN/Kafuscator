package dev.mckafei.obf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

final class MappingBuilder {
    private final Map<String, ClassInfo> classes;
    private final ObfuscatorConfig config;
    private final ProtectionSet protections;
    private final GlobMatcher keepMatcher;
    private final NameGenerator names;
    private final NameGenerator mixinNames;
    private final Random random;
    private final Set<String> mixinNoRemapClasses;
    private final Set<String> mixinSelectorClasses;
    private final Set<MemberKey> mixinSelectorMethods;
    private final Set<MemberKey> mixinSelectorFields;
    private final Set<String> mixinKeepPackages;
    private final Set<String> externalServiceReachableAbiClasses;
    private final Set<String> reflectionNameKeepClasses;
    private final Set<String> reflectionPackageKeepClasses;
    private final Set<String> reflectionKeepPackages;

    private final Map<String, String> classMap = new LinkedHashMap<>();
    private final Map<String, String> packageMap = new LinkedHashMap<>();
    private final Map<String, String> packageComponentMap = new LinkedHashMap<>();
    private final Map<MemberKey, String> fieldMap = new LinkedHashMap<>();
    private final Map<MemberKey, String> methodMap = new LinkedHashMap<>();

    private MappingBuilder(Map<String, ClassInfo> classes, ObfuscatorConfig config, ProtectionSet protections) {
        this.classes = classes;
        this.config = config;
        this.protections = protections;
        this.keepMatcher = new GlobMatcher(config.keepPatterns());
        this.names = new NameGenerator(config.nameMode());
        this.mixinNames = new NameGenerator(NameMode.ASCII);
        this.random = new Random(config.seed() ^ 0x13f00d5eedL);
        this.mixinNoRemapClasses = findMixinNoRemapClasses();
        this.mixinSelectorClasses = findMixinSelectorClasses();
        this.mixinSelectorMethods = findMixinSelectorMethods();
        this.mixinSelectorFields = findMixinSelectorFields();
        this.mixinKeepPackages = findMixinKeepPackages();
        this.externalServiceReachableAbiClasses = findExternalServiceReachableAbiClasses();
        this.reflectionNameKeepClasses = findReflectionNameKeepClasses();
        this.reflectionPackageKeepClasses = findReflectionPackageKeepClasses();
        this.reflectionKeepPackages = findReflectionKeepPackages();
    }

    static MappingPlan build(Map<String, ClassInfo> classes, ObfuscatorConfig config) {
        return build(classes, config, new ProtectionSet());
    }

    static MappingPlan build(Map<String, ClassInfo> classes, ObfuscatorConfig config, ProtectionSet protections) {
        MappingBuilder builder = new MappingBuilder(classes, config, protections);
        builder.buildClassMap();
        builder.buildFieldMap();
        builder.buildMethodMap();

        Set<String> used = new HashSet<>(classes.keySet());
        used.addAll(builder.classMap.values());
        String runtimePackage = builder.names.nextPackageName()
                + "/"
                + builder.names.nextPackageName()
                + "/"
                + builder.names.nextPackageName();
        String runtimeClass = builder.uniqueInternalName(runtimePackage, used);
        List<String> runtimeStringMethods = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            runtimeStringMethods.add(builder.names.nextMemberName());
        }
        String runtimeIntMethod = builder.names.nextMemberName();
        String runtimeBootstrapMethod = builder.names.nextMemberName();

        return new MappingPlan(
                classes,
                builder.classMap,
                builder.packageMap,
                builder.fieldMap,
                builder.methodMap,
                runtimeClass,
                runtimeStringMethods,
                runtimeIntMethod,
                runtimeBootstrapMethod);
    }

    private void buildClassMap() {
        if (!config.renameClasses()) {
            return;
        }

        List<String> classNames = shuffledClassNames();
        Set<String> used = new HashSet<>(classes.keySet());
        for (String oldName : classNames) {
            if (isPackageInfoClass(oldName)) {
                if (shouldKeepClass(oldName)) {
                    continue;
                }
                String packageName = packageName(oldName);
                String targetPackage = config.renamePackages()
                        ? mapPackage(oldName, packageName, false)
                        : packageName;
                if (!targetPackage.equals(packageName)) {
                    classMap.put(oldName, targetPackage + "/package-info");
                }
                continue;
            }
            mapClassName(oldName, used);
        }
    }

    private void buildFieldMap() {
        if (!config.renameMembers()) {
            return;
        }

        for (String className : shuffledClassNames()) {
            ClassInfo info = classes.get(className);
            if (info == null || shouldKeepClass(className)) {
                continue;
            }

            List<MemberInfo> fields = new ArrayList<>(info.fields.values());
            Collections.shuffle(fields, random);
            Set<String> usedNames = new HashSet<>();
            for (MemberInfo field : fields) {
                if (!isRenamableField(info, field)) {
                    continue;
                }
                MemberKey key = new MemberKey(info.name, field.name(), field.desc());
                String newName;
                do {
                    newName = nextFieldName(mixinSelectorFields.contains(key));
                } while (!usedNames.add(newName));
                fieldMap.put(key, newName);
            }
        }
    }

    private void buildMethodMap() {
        if (!config.renameMembers()) {
            return;
        }

        MethodGroups groups = buildVirtualMethodGroups();
        List<List<MemberKey>> roots = new ArrayList<>(groups.groups().values());
        Collections.shuffle(roots, random);

        for (List<MemberKey> group : roots) {
            if (!isRenamableVirtualGroup(group)) {
                continue;
            }
            String newName = nextMethodName(isMixinSelectorMethodGroup(group));
            for (MemberKey key : group) {
                methodMap.put(key, newName);
            }
        }

        for (String className : shuffledClassNames()) {
            ClassInfo info = classes.get(className);
            if (info == null || shouldKeepClass(className)) {
                continue;
            }
            List<MemberInfo> methods = new ArrayList<>(info.methods.values());
            Collections.shuffle(methods, random);
            for (MemberInfo method : methods) {
                if (isVirtual(method) || !isRenamableMethodDeclaration(info, method)) {
                    continue;
                }
                MemberKey key = new MemberKey(info.name, method.name(), method.desc());
                methodMap.put(key, nextMethodName(mixinSelectorMethods.contains(key)));
            }
        }
    }

    private MethodGroups buildVirtualMethodGroups() {
        MethodGroups groups = new MethodGroups();
        for (ClassInfo info : classes.values()) {
            for (MemberInfo method : info.methods.values()) {
                if (!isVirtual(method) || isConstructor(method)) {
                    continue;
                }
                groups.add(new MemberKey(info.name, method.name(), method.desc()));
            }
        }

        for (ClassInfo info : classes.values()) {
            for (MemberInfo method : info.methods.values()) {
                if (!isVirtual(method) || isConstructor(method)) {
                    continue;
                }
                MemberKey current = new MemberKey(info.name, method.name(), method.desc());
                for (ClassInfo parent : parentsOf(info)) {
                    if (parent.methods.containsKey(method.name() + "\u0000" + method.desc())) {
                        groups.union(current, new MemberKey(parent.name, method.name(), method.desc()));
                    }
                }
            }
        }

        linkInheritedInterfaceImplementations(groups);

        return groups;
    }

    private void linkInheritedInterfaceImplementations(MethodGroups groups) {
        for (ClassInfo implementation : classes.values()) {
            if (implementation.isInterface()) {
                continue;
            }
            for (ClassInfo iface : implementedInterfacesOf(implementation)) {
                for (MemberInfo contract : iface.methods.values()) {
                    if (!isVirtual(contract) || isConstructor(contract)) {
                        continue;
                    }
                    MemberKey implementationMethod = findInheritedClassMethod(
                            implementation,
                            contract.name(),
                            contract.desc());
                    if (implementationMethod != null) {
                        groups.union(
                                new MemberKey(iface.name, contract.name(), contract.desc()),
                                implementationMethod);
                    }
                }
            }
        }
    }

    private MemberKey findInheritedClassMethod(ClassInfo start, String name, String desc) {
        ClassInfo current = start;
        Set<String> seen = new HashSet<>();
        while (current != null && seen.add(current.name)) {
            MemberInfo method = method(current, name, desc);
            if (method != null && isVirtual(method) && !isConstructor(method)) {
                return new MemberKey(current.name, method.name(), method.desc());
            }
            current = classes.get(current.superName);
        }
        return null;
    }

    private List<ClassInfo> implementedInterfacesOf(ClassInfo start) {
        List<ClassInfo> interfaces = new ArrayList<>();
        for (ClassInfo parent : parentsOf(start)) {
            if (parent.isInterface()) {
                interfaces.add(parent);
            }
        }
        return interfaces;
    }

    private boolean isRenamableVirtualGroup(List<MemberKey> group) {
        for (MemberKey key : group) {
            ClassInfo info = classes.get(key.owner());
            MemberInfo method = method(info, key.name(), key.desc());
            if (info == null || method == null || !isRenamableMethodDeclaration(info, method)) {
                return false;
            }
        }
        return true;
    }

    private boolean isMixinSelectorMethodGroup(List<MemberKey> group) {
        for (MemberKey key : group) {
            if (mixinSelectorMethods.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private String nextMethodName(boolean mixinSelectorName) {
        if (mixinSelectorName && config.nameMode() != NameMode.ASCII) {
            return mixinNames.nextMemberName();
        }
        return names.nextMemberName();
    }

    private String nextFieldName(boolean mixinSelectorName) {
        if (mixinSelectorName && config.nameMode() != NameMode.ASCII) {
            return mixinNames.nextMemberName();
        }
        return names.nextMemberName();
    }

    private boolean isRenamableField(ClassInfo owner, MemberInfo field) {
        if (shouldKeepClass(owner.name) || (owner.access & Opcodes.ACC_RECORD) != 0) {
            return false;
        }
        MemberKey key = new MemberKey(owner.name, field.name(), field.desc());
        if (protections.protectsField(key)) {
            return false;
        }
        if (mixinSelectorFields.contains(key) || owner.isMixinAnnotatedField(field.name(), field.desc())) {
            return false;
        }
        if (owner.isMixinShadowField(field.name(), field.desc())) {
            return false;
        }
        if (isKotlinObjectInstanceField(owner, field)) {
            return false;
        }
        if (field.name().equals("serialVersionUID") || field.name().equals("serialPersistentFields")) {
            return false;
        }
        if (owner.externalDependencyAncestor && !field.isPrivate()) {
            return false;
        }
        return !(owner.isEnum() && field.isEnumConstant());
    }

    private static boolean isKotlinObjectInstanceField(ClassInfo owner, MemberInfo field) {
        int required = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL;
        return field.name().equals("INSTANCE")
                && field.desc().equals("L" + owner.name + ";")
                && (field.access() & required) == required;
    }

    private boolean isRenamableMethodDeclaration(ClassInfo owner, MemberInfo method) {
        if (shouldKeepClass(owner.name) || (owner.access & Opcodes.ACC_RECORD) != 0 || isConstructor(method)) {
            return false;
        }
        MemberKey key = new MemberKey(owner.name, method.name(), method.desc());
        if (protections.protectsMethod(key)) {
            return false;
        }
        if (mixinSelectorMethods.contains(key) || owner.isMixinAnnotatedMethod(method.name(), method.desc())) {
            return false;
        }
        if (owner.isMixinShadowMethod(method.name(), method.desc())) {
            return false;
        }
        if (!owner.mixinTargets.isEmpty() && owner.isBridgeTargetMethod(method.name(), method.desc())) {
            return false;
        }
        if (isMain(method) || method.isNative() || method.isBridge()) {
            return false;
        }
        if (owner.isEnum() && (method.name().equals("values") || method.name().equals("valueOf"))) {
            return false;
        }
        if (isObjectMethod(method)) {
            return false;
        }
        if (isSerializationHook(method)) {
            return false;
        }
        if (isVirtual(method) && isExternallyVisible(method) && hasExternalAncestor(owner)) {
            return false;
        }
        if (isVirtual(method) && externalServiceReachableAbiClasses.contains(owner.name)) {
            return false;
        }
        if (owner.externalDependencyAncestor && !method.isPrivate()) {
            return false;
        }
        return !(config.conservativeExternalRules() && isVirtual(method) && hasExternalAncestor(owner));
    }

    private Set<String> findExternalServiceReachableAbiClasses() {
        Set<String> names = new HashSet<>();
        for (ClassInfo info : classes.values()) {
            if (info.externalServiceReachable && hasExternalAncestor(info)) {
                addExternalServiceProviderAbiClass(names, info);
            }
        }
        return names;
    }

    private Set<String> findReflectionNameKeepClasses() {
        Set<String> names = new HashSet<>();
        for (ClassInfo info : classes.values()) {
            for (String reference : info.reflectiveClassReferences) {
                if (classes.containsKey(reference)) {
                    names.add(reference);
                }
            }
        }
        return names;
    }

    private Set<String> findReflectionPackageKeepClasses() {
        Set<String> names = new HashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        for (ClassInfo info : classes.values()) {
            if (info.usesReflection && names.add(info.name)) {
                queue.add(info.name);
            }
            for (String reference : info.reflectiveClassReferences) {
                if (classes.containsKey(reference) && names.add(reference)) {
                    queue.add(reference);
                }
            }
        }

        while (!queue.isEmpty()) {
            ClassInfo current = classes.get(queue.removeFirst());
            if (current == null) {
                continue;
            }
            String currentPackage = packageName(current.name);
            for (String reference : current.classReferences) {
                if (classes.containsKey(reference)
                        && currentPackage.equals(packageName(reference))
                        && names.add(reference)) {
                    queue.add(reference);
                }
            }
            for (ClassInfo candidate : classes.values()) {
                if (!currentPackage.equals(packageName(candidate.name))) {
                    continue;
                }
                if (candidate.classReferences.contains(current.name) && names.add(candidate.name)) {
                    queue.add(candidate.name);
                }
            }
        }
        return names;
    }

    private Set<String> findReflectionKeepPackages() {
        Set<String> packages = new HashSet<>();
        for (String className : reflectionPackageKeepClasses) {
            String packageName = packageName(className);
            if (!packageName.isEmpty()) {
                packages.add(packageName);
            }
        }
        return packages;
    }

    private void addExternalServiceProviderAbiClass(Set<String> names, ClassInfo info) {
        if (info == null || !names.add(info.name)) {
            return;
        }
        if (info.superName != null) {
            addExternalServiceProviderAbiClass(names, classes.get(info.superName));
        }
        for (String iface : info.interfaces) {
            addExternalServiceProviderAbiClass(names, classes.get(iface));
        }
    }

    private boolean hasExternalAncestor(ClassInfo info) {
        return hasExternalAncestor(info, new HashSet<>());
    }

    private boolean hasExternalAncestor(ClassInfo info, Set<String> visited) {
        if (info == null || !visited.add(info.name)) {
            return false;
        }
        if (info.superName != null
                && !info.superName.equals("java/lang/Object")) {
            ClassInfo parent = classes.get(info.superName);
            if (parent == null || hasExternalAncestor(parent, visited)) {
                return true;
            }
        }
        for (String iface : info.interfaces) {
            ClassInfo parent = classes.get(iface);
            if (parent == null || hasExternalAncestor(parent, visited)) {
                return true;
            }
        }
        return false;
    }

    private boolean shouldKeepClass(String internalName) {
        return internalName.equals("module-info")
                || internalName.endsWith("/module-info")
                || internalName.endsWith("/package-info")
                || internalName.startsWith("java/")
                || internalName.startsWith("javax/")
                || internalName.startsWith("jdk/")
                || internalName.startsWith("sun/")
                || protections.protectsClass(internalName)
                || mixinNoRemapClasses.contains(internalName)
                || mixinSelectorClasses.contains(internalName)
                || (reflectionNameKeepClasses.contains(internalName)
                && !isCoveredByExplicitPackagePrefixRule(packageName(internalName)))
                || isKotlinMetadataClass(internalName)
                || isNestedJarClass(internalName)
                || keepMatcher.matches(internalName);
    }

    private boolean isKotlinMetadataClass(String internalName) {
        ClassInfo info = classes.get(internalName);
        return info != null && info.kotlinMetadata;
    }

    private boolean isNestedJarClass(String internalName) {
        ClassInfo info = classes.get(internalName);
        return info != null && info.nestedJarClass;
    }

    private List<String> shuffledClassNames() {
        List<String> names = new ArrayList<>(classes.keySet());
        Collections.sort(names);
        Collections.shuffle(names, random);
        return names;
    }

    private String mapPackage(String ownerClassName, String packageName, boolean mixinSafeName) {
        // Mixin annotations stay verbatim, so classes they name must not be split across packages.
        if (mixinKeepPackages.contains(packageName)) {
            return packageName;
        }
        if (reflectionKeepPackages.contains(packageName) && !isCoveredByExplicitPackagePrefixRule(packageName)) {
            return packageName;
        }
        String automaticPrefix = config.automaticPackagePrefixByClass().get(ownerClassName);
        if (automaticPrefix != null && !isCoveredByExplicitPackagePrefixRule(packageName)) {
            String suffix = packageName.isEmpty() ? "" : mapPackageParts("", packageName, mixinSafeName);
            String mapped = suffix.isEmpty() ? automaticPrefix : automaticPrefix + "/" + suffix;
            packageMap.putIfAbsent(packageName, mapped);
            return mapped;
        }
        return mapPackage(packageName, mixinSafeName);
    }

    private String mapPackage(String packageName, boolean mixinSafeName) {
        if (packageName.isEmpty()) {
            return "";
        }
        String cached = packageMap.get(packageName);
        if (cached != null) {
            return cached;
        }

        PackagePrefixRule rule = packagePrefixRule(packageName);
        String mapped;
        if (rule != null) {
            if (rule.keepsPrefix()) {
                packageMap.put(packageName, packageName);
                return packageName;
            }
            packageMap.putIfAbsent(rule.sourcePrefix(), rule.targetPrefix());
            String suffix = packageName.equals(rule.sourcePrefix())
                    ? ""
                    : packageName.substring(rule.sourcePrefix().length() + 1);
            if (suffix.isEmpty()) {
                mapped = rule.targetPrefix();
            } else {
                mapped = rule.targetPrefix() + "/" + mapPackageParts(rule.sourcePrefix(), suffix, mixinSafeName);
            }
        } else {
            mapped = mapPackageParts("", packageName, mixinSafeName);
        }
        packageMap.put(packageName, mapped);
        return mapped;
    }

    private boolean isCoveredByExplicitPackagePrefixRule(String packageName) {
        if (packageName.isEmpty()) {
            return false;
        }
        for (PackagePrefixRule rule : config.packagePrefixRules()) {
            if (rule.matches(packageName)) {
                return true;
            }
        }
        return false;
    }

    private String mapPackageParts(String basePrefix, String packageName, boolean mixinSafeName) {
        String[] parts = packageName.split("/");
        List<String> mappedParts = new ArrayList<>();
        NameGenerator generator = nameGenerator(mixinSafeName);
        StringBuilder prefix = new StringBuilder(basePrefix);
        for (String part : parts) {
            if (prefix.length() > 0) {
                prefix.append('/');
            }
            prefix.append(part);
            mappedParts.add(packageComponentMap.computeIfAbsent(prefix.toString(), ignored -> generator.nextPackageName()));
        }
        return String.join("/", mappedParts);
    }

    private Set<String> findMixinKeepPackages() {
        Set<String> packages = new HashSet<>();
        addPackageNames(packages, mixinSelectorClasses);
        addPackageNames(packages, mixinNoRemapClasses);
        return packages;
    }

    private static void addPackageNames(Set<String> packages, Set<String> classNames) {
        for (String className : classNames) {
            String packageName = packageName(className);
            if (!packageName.isEmpty()) {
                packages.add(packageName);
            }
        }
    }

    private PackagePrefixRule packagePrefixRule(String packageName) {
        PackagePrefixRule best = null;
        for (PackagePrefixRule rule : config.packagePrefixRules()) {
            if (rule.matches(packageName)
                    && (best == null || rule.sourcePrefix().length() > best.sourcePrefix().length())) {
                best = rule;
            }
        }
        return best;
    }

    private boolean isUnderKeptPackagePrefixRule(String packageName) {
        for (PackagePrefixRule rule : config.packagePrefixRules()) {
            if (rule.keepsPrefix() && rule.matches(packageName)) {
                return true;
            }
        }
        return false;
    }

    private String uniqueInternalName(String packageName, Set<String> used) {
        return uniqueInternalName(packageName, used, false);
    }

    private String uniqueInternalName(String packageName, Set<String> used, boolean mixinSafeName) {
        NameGenerator generator = nameGenerator(mixinSafeName);
        String candidate;
        do {
            String simple = generator.nextClassName();
            candidate = packageName.isEmpty() ? simple : packageName + "/" + simple;
        } while (used.contains(candidate));
        return candidate;
    }

    private String uniqueNestedInternalName(String ownerName, Set<String> used, boolean mixinSafeName) {
        NameGenerator generator = nameGenerator(mixinSafeName);
        String candidate;
        do {
            candidate = ownerName + "$" + generator.nextClassName();
        } while (used.contains(candidate));
        return candidate;
    }

    private NameGenerator nameGenerator(boolean mixinSafeName) {
        return mixinSafeName && config.nameMode() != NameMode.ASCII ? mixinNames : names;
    }

    private String mapClassName(String oldName, Set<String> used) {
        String mapped = classMap.get(oldName);
        if (mapped != null) {
            return mapped;
        }
        if (shouldKeepClass(oldName)) {
            return oldName;
        }

        String outerName = outerClassName(oldName);
        if (outerName != null && classes.containsKey(outerName)) {
            String mappedOuter = mapClassName(outerName, used);
            boolean mixinSafeName = isMixinNestedClass(oldName)
                    || mixinSelectorClasses.contains(oldName)
                    || isUnderKeptPackagePrefixRule(packageName(oldName));
            String newName = uniqueNestedInternalName(mappedOuter, used, mixinSafeName);
            classMap.put(oldName, newName);
            used.add(newName);
            return newName;
        }

        String packageName = packageName(oldName);
        boolean mixinSafeName = mixinSelectorClasses.contains(oldName)
                || isUnderKeptPackagePrefixRule(packageName);
        String targetPackage = config.renamePackages()
                ? mapPackage(oldName, packageName, mixinSafeName)
                : packageName;
        String newName = uniqueInternalName(targetPackage, used, mixinSafeName);
        classMap.put(oldName, newName);
        used.add(newName);
        return newName;
    }

    private static String packageName(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? "" : internalName.substring(0, slash);
    }

    private static String outerClassName(String internalName) {
        int dollar = internalName.lastIndexOf('$');
        return dollar < 0 ? null : internalName.substring(0, dollar);
    }

    private boolean isMixinNestedClass(String internalName) {
        String outerName = outerClassName(internalName);
        Set<String> seen = new HashSet<>();
        while (outerName != null && seen.add(outerName)) {
            ClassInfo outer = classes.get(outerName);
            if (outer != null && !outer.mixinTargets.isEmpty()) {
                return true;
            }
            outerName = outerClassName(outerName);
        }
        return false;
    }

    private static boolean isPackageInfoClass(String internalName) {
        return internalName.endsWith("/package-info");
    }

    private Set<MemberKey> findMixinSelectorMethods() {
        Set<MemberKey> keys = new HashSet<>();
        for (ClassInfo info : classes.values()) {
            if (info.mixinTargets.isEmpty()) {
                continue;
            }

            for (String selector : info.mixinMethodSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String selector : info.mixinInvokerSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String reference : info.mixinMemberReferences) {
                addMixinMethodReference(keys, reference);
            }
            for (String selector : info.mixinNoRemapMethodSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String selector : info.mixinNoRemapInvokerSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String reference : info.mixinNoRemapMemberReferences) {
                addMixinMethodReference(keys, reference);
            }
        }
        return keys;
    }

    private Set<MemberKey> findMixinSelectorFields() {
        Set<MemberKey> keys = new HashSet<>();
        for (ClassInfo info : classes.values()) {
            if (info.mixinTargets.isEmpty()) {
                continue;
            }

            for (String selector : info.mixinAccessorSelectors) {
                addMixinFieldSelector(keys, info.mixinTargets, selector);
            }
            for (String reference : info.mixinMemberReferences) {
                addMixinFieldReference(keys, reference);
            }
            for (String selector : info.mixinNoRemapAccessorSelectors) {
                addMixinFieldSelector(keys, info.mixinTargets, selector);
            }
            for (String reference : info.mixinNoRemapMemberReferences) {
                addMixinFieldReference(keys, reference);
            }
        }
        return keys;
    }

    private Set<String> findMixinSelectorClasses() {
        Set<String> names = new HashSet<>();
        for (ClassInfo info : classes.values()) {
            if (info.mixinTargets.isEmpty()) {
                continue;
            }

            for (String target : info.mixinTargets) {
                addMixinSafeClass(names, target);
            }
            for (String selector : info.mixinMethodSelectors) {
                addMixinMethodSelectorClasses(names, info.mixinTargets, selector);
            }
            for (String selector : info.mixinInvokerSelectors) {
                addMixinMethodSelectorClasses(names, info.mixinTargets, selector);
            }
            for (String selector : info.mixinAccessorSelectors) {
                addMixinFieldSelectorClasses(names, info.mixinTargets, selector);
            }
            for (String reference : info.mixinMemberReferences) {
                addMixinMemberReferenceClasses(names, reference);
            }
        }
        names.removeAll(mixinNoRemapClasses);
        return names;
    }

    private Set<String> findMixinNoRemapClasses() {
        Set<String> names = new HashSet<>();
        for (ClassInfo info : classes.values()) {
            for (String selector : info.mixinNoRemapMethodSelectors) {
                addMixinMethodSelectorClasses(names, info.mixinTargets, selector);
            }
            for (String selector : info.mixinNoRemapAccessorSelectors) {
                addMixinFieldSelectorClasses(names, info.mixinTargets, selector);
            }
            for (String selector : info.mixinNoRemapInvokerSelectors) {
                addMixinMethodSelectorClasses(names, info.mixinTargets, selector);
            }
            for (String reference : info.mixinNoRemapMemberReferences) {
                addMixinMemberReferenceClasses(names, reference);
            }
        }
        return names;
    }

    private void addMixinMethodSelector(Set<MemberKey> keys, List<String> targets, String selector) {
        MemberKey reference = parseMethodReference(selector);
        if (reference != null) {
            addMethodKeys(keys, reference.owner(), reference.name(), reference.desc());
            return;
        }

        int descStart = selector.indexOf('(');
        if (descStart > 0) {
            String name = selector.substring(0, descStart);
            String desc = selector.substring(descStart);
            if (isMethodDescriptor(desc)) {
                for (String target : targets) {
                    addMethodKeys(keys, target, name, desc);
                }
            }
            return;
        }

        if (isBareMethodName(selector)) {
            for (String target : targets) {
                addMethodKeysByName(keys, target, selector);
            }
        }
    }

    private void addMixinMethodReference(Set<MemberKey> keys, String reference) {
        MemberKey method = parseMethodReference(reference);
        if (method != null) {
            addMethodKeys(keys, method.owner(), method.name(), method.desc());
        }
    }

    private void addMixinFieldSelector(Set<MemberKey> keys, List<String> targets, String selector) {
        MemberKey reference = parseFieldReference(selector);
        if (reference != null) {
            addFieldKeys(keys, reference.owner(), reference.name(), reference.desc());
            return;
        }

        if (isBareMethodName(selector)) {
            for (String target : targets) {
                addFieldKeysByName(keys, target, selector);
            }
        }
    }

    private void addMixinFieldReference(Set<MemberKey> keys, String reference) {
        MemberKey field = parseFieldReference(reference);
        if (field != null) {
            addFieldKeys(keys, field.owner(), field.name(), field.desc());
        }
    }

    private void addMixinMethodSelectorClasses(Set<String> names, List<String> targets, String selector) {
        MemberKey reference = parseMethodReference(selector);
        if (reference != null) {
            addMixinSafeClass(names, reference.owner());
            addMethodDescriptorClasses(names, reference.desc());
            return;
        }

        int descStart = selector.indexOf('(');
        if (descStart > 0) {
            String desc = selector.substring(descStart);
            if (isMethodDescriptor(desc)) {
                for (String target : targets) {
                    addMixinSafeClass(names, target);
                }
                addMethodDescriptorClasses(names, desc);
            }
        } else if (isBareMethodName(selector)) {
            for (String target : targets) {
                addMixinSafeClass(names, target);
            }
        }
    }

    private void addMixinFieldSelectorClasses(Set<String> names, List<String> targets, String selector) {
        MemberKey reference = parseFieldReference(selector);
        if (reference != null) {
            addMixinSafeClass(names, reference.owner());
            addFieldDescriptorClasses(names, reference.desc());
        } else if (isBareMethodName(selector)) {
            for (String target : targets) {
                addMixinSafeClass(names, target);
            }
        }
    }

    private void addMixinMemberReferenceClasses(Set<String> names, String reference) {
        MemberKey method = parseMethodReference(reference);
        if (method != null) {
            addMixinSafeClass(names, method.owner());
            addMethodDescriptorClasses(names, method.desc());
            return;
        }

        MemberKey field = parseFieldReference(reference);
        if (field != null) {
            addMixinSafeClass(names, field.owner());
            addFieldDescriptorClasses(names, field.desc());
        }
    }

    private void addMethodDescriptorClasses(Set<String> names, String descriptor) {
        if (!isMethodDescriptor(descriptor)) {
            return;
        }
        addTypeClasses(names, Type.getReturnType(descriptor));
        for (Type argument : Type.getArgumentTypes(descriptor)) {
            addTypeClasses(names, argument);
        }
    }

    private void addFieldDescriptorClasses(Set<String> names, String descriptor) {
        if (!isFieldDescriptor(descriptor)) {
            return;
        }
        addTypeClasses(names, Type.getType(descriptor));
    }

    private void addTypeClasses(Set<String> names, Type type) {
        if (type.getSort() == Type.ARRAY) {
            addTypeClasses(names, type.getElementType());
        } else if (type.getSort() == Type.OBJECT) {
            addMixinSafeClass(names, type.getInternalName());
        } else if (type.getSort() == Type.METHOD) {
            addMethodDescriptorClasses(names, type.getDescriptor());
        }
    }

    private void addMixinSafeClass(Set<String> names, String internalName) {
        if (classes.containsKey(internalName)) {
            names.add(internalName);
        }
    }

    private void addMethodKeys(Set<MemberKey> keys, String owner, String name, String desc) {
        ClassInfo info = classes.get(owner);
        if (info == null) {
            return;
        }

        addDeclaredMethodKey(keys, info, name, desc);
        for (ClassInfo parent : parentsOf(info)) {
            addDeclaredMethodKey(keys, parent, name, desc);
        }
    }

    private void addDeclaredMethodKey(Set<MemberKey> keys, ClassInfo info, String name, String desc) {
        if (method(info, name, desc) != null) {
            keys.add(new MemberKey(info.name, name, desc));
        }
    }

    private void addMethodKeysByName(Set<MemberKey> keys, String owner, String name) {
        ClassInfo info = classes.get(owner);
        if (info == null) {
            return;
        }

        addDeclaredMethodKeysByName(keys, info, name);
        for (ClassInfo parent : parentsOf(info)) {
            addDeclaredMethodKeysByName(keys, parent, name);
        }
    }

    private static void addDeclaredMethodKeysByName(Set<MemberKey> keys, ClassInfo info, String name) {
        for (MemberInfo method : info.methods.values()) {
            if (method.name().equals(name)) {
                keys.add(new MemberKey(info.name, method.name(), method.desc()));
            }
        }
    }

    private void addFieldKeys(Set<MemberKey> keys, String owner, String name, String desc) {
        ClassInfo info = classes.get(owner);
        if (info == null) {
            return;
        }

        addDeclaredFieldKey(keys, info, name, desc);
        for (ClassInfo parent : parentsOf(info)) {
            addDeclaredFieldKey(keys, parent, name, desc);
        }
    }

    private void addDeclaredFieldKey(Set<MemberKey> keys, ClassInfo info, String name, String desc) {
        if (field(info, name, desc) != null) {
            keys.add(new MemberKey(info.name, name, desc));
        }
    }

    private void addFieldKeysByName(Set<MemberKey> keys, String owner, String name) {
        ClassInfo info = classes.get(owner);
        if (info == null) {
            return;
        }

        addDeclaredFieldKeysByName(keys, info, name);
        for (ClassInfo parent : parentsOf(info)) {
            addDeclaredFieldKeysByName(keys, parent, name);
        }
    }

    private static void addDeclaredFieldKeysByName(Set<MemberKey> keys, ClassInfo info, String name) {
        for (MemberInfo field : info.fields.values()) {
            if (field.name().equals(name)) {
                keys.add(new MemberKey(info.name, field.name(), field.desc()));
            }
        }
    }

    private static MemberKey parseMethodReference(String value) {
        if (!value.startsWith("L")) {
            return null;
        }

        int ownerEnd = value.indexOf(';');
        if (ownerEnd <= 1 || ownerEnd + 1 >= value.length()) {
            return null;
        }

        String owner = value.substring(1, ownerEnd);
        String member = value.substring(ownerEnd + 1);
        int descStart = member.indexOf('(');
        if (descStart <= 0) {
            return null;
        }

        String name = member.substring(0, descStart);
        String desc = member.substring(descStart);
        return isMethodDescriptor(desc) ? new MemberKey(owner, name, desc) : null;
    }

    private static MemberKey parseFieldReference(String value) {
        if (!value.startsWith("L")) {
            return null;
        }

        int ownerEnd = value.indexOf(';');
        if (ownerEnd <= 1 || ownerEnd + 1 >= value.length()) {
            return null;
        }

        String owner = value.substring(1, ownerEnd);
        String member = value.substring(ownerEnd + 1);
        int descStart = member.indexOf(':');
        if (descStart <= 0 || descStart + 1 >= member.length()) {
            return null;
        }

        String name = member.substring(0, descStart);
        String desc = member.substring(descStart + 1);
        return isFieldDescriptor(desc) ? new MemberKey(owner, name, desc) : null;
    }

    private static boolean isBareMethodName(String value) {
        if (value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '.' || c == ';' || c == '[' || c == ':' || c == '(' || c == ')') {
                return false;
            }
        }
        return true;
    }

    private static boolean isMethodDescriptor(String value) {
        try {
            Type.getArgumentTypes(value);
            Type.getReturnType(value);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean isFieldDescriptor(String value) {
        try {
            Type type = Type.getType(value);
            return type.getSort() != Type.METHOD;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private List<ClassInfo> parentsOf(ClassInfo start) {
        List<ClassInfo> parents = new ArrayList<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        if (start.superName != null) {
            queue.add(start.superName);
        }
        queue.addAll(start.interfaces);
        Set<String> seen = new HashSet<>();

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

    private static boolean isConstructor(MemberInfo method) {
        return method.name().equals("<init>") || method.name().equals("<clinit>");
    }

    private static boolean isVirtual(MemberInfo method) {
        return !method.isPrivate() && !method.isStatic();
    }

    private static boolean isExternallyVisible(MemberInfo method) {
        return method.isPublic() || method.isProtected();
    }

    private static boolean isMain(MemberInfo method) {
        return method.name().equals("main")
                && method.desc().equals("([Ljava/lang/String;)V")
                && method.isStatic()
                && (method.access() & Opcodes.ACC_PUBLIC) != 0;
    }

    private static boolean isObjectMethod(MemberInfo method) {
        return (method.name().equals("toString") && method.desc().equals("()Ljava/lang/String;"))
                || (method.name().equals("hashCode") && method.desc().equals("()I"))
                || (method.name().equals("equals") && method.desc().equals("(Ljava/lang/Object;)Z"))
                || (method.name().equals("clone") && method.desc().equals("()Ljava/lang/Object;"))
                || (method.name().equals("finalize") && method.desc().equals("()V"));
    }

    private static boolean isSerializationHook(MemberInfo method) {
        return (method.name().equals("writeObject") && method.desc().equals("(Ljava/io/ObjectOutputStream;)V"))
                || (method.name().equals("readObject") && method.desc().equals("(Ljava/io/ObjectInputStream;)V"))
                || (method.name().equals("readObjectNoData") && method.desc().equals("()V"))
                || (method.name().equals("writeReplace") && method.desc().equals("()Ljava/lang/Object;"))
                || (method.name().equals("readResolve") && method.desc().equals("()Ljava/lang/Object;"));
    }

    private static MemberInfo method(ClassInfo info, String name, String desc) {
        return info == null ? null : info.methods.get(name + "\u0000" + desc);
    }

    private static MemberInfo field(ClassInfo info, String name, String desc) {
        return info == null ? null : info.fields.get(name + "\u0000" + desc);
    }

    private static final class MethodGroups {
        private final Map<MemberKey, MemberKey> parent = new HashMap<>();

        void add(MemberKey key) {
            parent.putIfAbsent(key, key);
        }

        void union(MemberKey a, MemberKey b) {
            add(a);
            add(b);
            MemberKey rootA = find(a);
            MemberKey rootB = find(b);
            if (!rootA.equals(rootB)) {
                parent.put(rootB, rootA);
            }
        }

        Map<MemberKey, List<MemberKey>> groups() {
            Map<MemberKey, List<MemberKey>> groups = new LinkedHashMap<>();
            for (MemberKey key : parent.keySet()) {
                groups.computeIfAbsent(find(key), ignored -> new ArrayList<>()).add(key);
            }
            for (List<MemberKey> group : groups.values()) {
                group.sort(java.util.Comparator
                        .comparing(MemberKey::owner)
                        .thenComparing(MemberKey::name)
                        .thenComparing(MemberKey::desc));
            }
            return groups;
        }

        private MemberKey find(MemberKey key) {
            MemberKey current = parent.get(key);
            if (current == null || current.equals(key)) {
                return key;
            }
            MemberKey root = find(current);
            parent.put(key, root);
            return root;
        }
    }
}
