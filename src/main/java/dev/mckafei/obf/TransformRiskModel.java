package dev.mckafei.obf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Type;
import org.objectweb.asm.Opcodes;

final class TransformRiskModel {
    private final Map<String, ClassInfo> classes;
    private final ObfuscatorConfig config;
    private final ProtectionSet protections;
    private final Set<String> mixinTargetClasses;
    private final Set<MemberKey> mixinSelectorMethods;

    TransformRiskModel(
            Map<String, ClassInfo> classes,
            List<ClassInfo> mixinAnalysisClasses,
            ObfuscatorConfig config,
            ProtectionSet protections) {
        this.classes = Map.copyOf(classes);
        this.config = config;
        this.protections = protections;
        this.mixinTargetClasses = findMixinTargetClasses(mixinAnalysisClasses);
        this.mixinSelectorMethods = findMixinSelectorMethods(mixinAnalysisClasses);
    }

    ClassRisk classRisk(String owner) {
        ClassInfo info = classes.get(owner);
        List<String> reasons = new ArrayList<>();
        if (info == null) {
            reasons.add("unknown-class");
            return new ClassRisk(RiskLevel.RED, reasons);
        }
        if (protections.protectsClass(owner)) {
            reasons.add("contract-protected");
        }
        if (info.kotlinMetadata) {
            reasons.add("kotlin-metadata");
            return new ClassRisk(RiskLevel.RED, reasons);
        }
        if ((info.access & Opcodes.ACC_RECORD) != 0) {
            reasons.add("record-metadata");
        }
        if (owner.equals("module-info") || owner.endsWith("/module-info") || owner.endsWith("/package-info")) {
            reasons.add("metadata-class");
            return new ClassRisk(RiskLevel.RED, reasons);
        }

        if (!info.mixinTargets.isEmpty()) {
            reasons.add("mixin-class");
        }
        if (mixinTargetClasses.contains(owner)) {
            reasons.add("mixin-target");
        }
        if (info.usesReflection || !info.reflectiveClassReferences.isEmpty()) {
            reasons.add("reflection");
        }
        if (info.externalServiceProvider || info.externalServiceReachable) {
            reasons.add("service-loader");
        }
        if (info.nestedJarClass) {
            reasons.add("nested-jar");
        }
        if (info.externalDependencyAncestor || hasExternalAncestor(info)) {
            reasons.add("external-abi");
        }

        return reasons.isEmpty()
                ? new ClassRisk(RiskLevel.GREEN, List.of("ordinary-internal"))
                : new ClassRisk(RiskLevel.YELLOW, reasons);
    }

    MethodTransformPlan planForClass(String owner, PlanRemapper remapper, MappingPlan plan) {
        ClassInfo info = classes.get(owner);
        MethodTransformPlan transformPlan = new MethodTransformPlan();
        if (info == null) {
            return transformPlan;
        }

        ClassRisk classRisk = classRisk(owner);
        String mappedOwner = remapper.map(owner);
        for (MemberInfo method : info.methods.values()) {
            MethodRisk methodRisk = methodRisk(info, method, classRisk);
            boolean constants = allowsConstants(methodRisk);
            boolean opaque = allowsOpaque(methodRisk);
            boolean flatten = allowsFlattening(methodRisk);
            String mappedName = plan.mapMethodName(owner, method.name(), method.desc());
            String mappedDesc = remapper.mapMethodDesc(method.desc());
            transformPlan.add(new MethodTransformDecision(
                    mappedOwner,
                    mappedName,
                    mappedDesc,
                    methodRisk.level(),
                    methodRisk.reasons(),
                    constants,
                    opaque,
                    flatten));
        }
        return transformPlan;
    }

    private MethodRisk methodRisk(ClassInfo owner, MemberInfo method, ClassRisk classRisk) {
        List<String> redReasons = new ArrayList<>();
        List<String> yellowReasons = new ArrayList<>();
        if (method.name().equals("<init>") || method.name().equals("<clinit>")) {
            yellowReasons.add("constructor");
        }
        if (protections.protectsTransform(new MemberKey(owner.name, method.name(), method.desc()))) {
            redReasons.add("contract-protected");
        }
        if (method.isBridge()) {
            redReasons.add("bridge");
        }
        if (method.isNative() || method.isAbstract()) {
            redReasons.add("abstract-or-native");
        }
        if (owner.hasComplexTryCatchMethod(method.name(), method.desc())) {
            redReasons.add("complex-try-catch");
        } else if (owner.hasTryCatchMethod(method.name(), method.desc())) {
            yellowReasons.add("try-catch");
        }
        if (owner.isMixinAnnotatedMethod(method.name(), method.desc())
                && !owner.isMixinShadowMethod(method.name(), method.desc())
                && !owner.isBridgeTargetMethod(method.name(), method.desc())) {
            yellowReasons.add("mixin-handler");
        }
        if (classRisk.level() == RiskLevel.RED) {
            redReasons.addAll(classRisk.reasons());
        } else if (classRisk.level() == RiskLevel.YELLOW) {
            yellowReasons.addAll(classRisk.reasons());
        }
        if (owner.isMixinShadowMethod(method.name(), method.desc())
                || owner.isBridgeTargetMethod(method.name(), method.desc())) {
            redReasons.add("mixin-critical-method");
        }
        if (mixinSelectorMethods.contains(new MemberKey(owner.name, method.name(), method.desc()))) {
            redReasons.add("mixin-selector-target");
        }
        if (isExternalAbiMethod(owner, method)) {
            redReasons.add("external-abi-method");
        }

        if (!redReasons.isEmpty()) {
            return new MethodRisk(RiskLevel.RED, redReasons);
        }
        if (!yellowReasons.isEmpty()) {
            return new MethodRisk(RiskLevel.YELLOW, yellowReasons);
        }
        return new MethodRisk(RiskLevel.GREEN, List.of("ordinary-internal"));
    }

    private boolean allowsConstants(MethodRisk risk) {
        if (!config.encryptStrings()) {
            return false;
        }
        if (risk.level() == RiskLevel.GREEN) {
            return true;
        }
        return risk.level() == RiskLevel.YELLOW
                && config.profile() == ObfuscationProfile.AGGRESSIVE
                && !hasStructuralGuardReason(risk);
    }

    private boolean allowsOpaque(MethodRisk risk) {
        if (!config.encryptStrings() || config.profile() != ObfuscationProfile.AGGRESSIVE) {
            return false;
        }
        if (hasStructuralGuardReason(risk)) {
            return false;
        }
        return risk.level() == RiskLevel.GREEN
                || (risk.level() == RiskLevel.YELLOW && config.profile() == ObfuscationProfile.AGGRESSIVE);
    }

    private boolean allowsFlattening(MethodRisk risk) {
        if (!config.encryptStrings() || config.profile() != ObfuscationProfile.AGGRESSIVE) {
            return false;
        }
        if (hasStructuralGuardReason(risk)) {
            return false;
        }
        return risk.level() == RiskLevel.GREEN
                || (risk.level() == RiskLevel.YELLOW && config.profile() == ObfuscationProfile.AGGRESSIVE);
    }

    private static boolean hasStructuralGuardReason(MethodRisk risk) {
        return risk.reasons().contains("constructor")
                || risk.reasons().contains("try-catch")
                || risk.reasons().contains("mixin-class")
                || risk.reasons().contains("mixin-handler")
                || risk.reasons().contains("reflection")
                || risk.reasons().contains("service-loader")
                || risk.reasons().contains("nested-jar")
                || risk.reasons().contains("external-abi");
    }

    private boolean isExternalAbiMethod(ClassInfo owner, MemberInfo method) {
        if (!isVirtual(method)) {
            return false;
        }
        if (owner.externalDependencyAncestor && !method.isPrivate()) {
            return true;
        }
        if ((owner.externalServiceProvider || owner.externalServiceReachable) && isExternallyVisible(method)) {
            return true;
        }
        if (!hasExternalAncestor(owner)) {
            return false;
        }
        if (isExternallyVisible(method)) {
            return true;
        }
        return config.conservativeExternalRules() && !method.isPrivate();
    }

    private Set<String> findMixinTargetClasses(List<ClassInfo> mixinAnalysisClasses) {
        Set<String> names = new HashSet<>();
        for (ClassInfo info : mixinAnalysisClasses) {
            names.addAll(info.mixinTargets);
        }
        names.retainAll(classes.keySet());
        return names;
    }

    private Set<MemberKey> findMixinSelectorMethods(List<ClassInfo> mixinAnalysisClasses) {
        Set<MemberKey> keys = new HashSet<>();
        for (ClassInfo info : mixinAnalysisClasses) {
            for (String selector : info.mixinMethodSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String selector : info.mixinInvokerSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String selector : info.mixinNoRemapMethodSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String selector : info.mixinNoRemapInvokerSelectors) {
                addMixinMethodSelector(keys, info.mixinTargets, selector);
            }
            for (String reference : info.mixinMemberReferences) {
                addMixinMethodReference(keys, reference);
            }
            for (String reference : info.mixinNoRemapMemberReferences) {
                addMixinMethodReference(keys, reference);
            }
        }
        return keys;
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

    private static void addDeclaredMethodKey(Set<MemberKey> keys, ClassInfo info, String name, String desc) {
        if (info.methods.containsKey(name + "\u0000" + desc)) {
            keys.add(new MemberKey(info.name, name, desc));
        }
    }

    private static void addDeclaredMethodKeysByName(Set<MemberKey> keys, ClassInfo info, String name) {
        for (MemberInfo method : info.methods.values()) {
            if (method.name().equals(name)) {
                keys.add(new MemberKey(info.name, method.name(), method.desc()));
            }
        }
    }

    private boolean hasExternalAncestor(ClassInfo info) {
        return hasExternalAncestor(info, new HashSet<>());
    }

    private boolean hasExternalAncestor(ClassInfo info, Set<String> visited) {
        if (info == null || !visited.add(info.name)) {
            return false;
        }
        if (info.superName != null && !info.superName.equals("java/lang/Object")) {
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

    private static boolean isVirtual(MemberInfo method) {
        return !method.isPrivate() && !method.isStatic();
    }

    private static boolean isExternallyVisible(MemberInfo method) {
        return method.isPublic() || method.isProtected();
    }

    private record MethodRisk(RiskLevel level, List<String> reasons) {
        MethodRisk {
            reasons = List.copyOf(reasons);
        }
    }
}
