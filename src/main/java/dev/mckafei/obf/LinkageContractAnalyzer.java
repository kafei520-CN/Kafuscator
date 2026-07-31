package dev.mckafei.obf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

final class LinkageContractAnalyzer {
    private final Map<String, ClassInfo> classes;
    private final List<ClassInfo> mixinAnalysisClasses;
    private final List<ServiceContract> serviceContracts;

    LinkageContractAnalyzer(
            Map<String, ClassInfo> classes,
            List<ClassInfo> mixinAnalysisClasses,
            List<ServiceContract> serviceContracts) {
        this.classes = Map.copyOf(classes);
        this.mixinAnalysisClasses = List.copyOf(mixinAnalysisClasses);
        this.serviceContracts = List.copyOf(serviceContracts);
    }

    ContractValidationResult validate(MappingPlan plan) {
        ContractValidationResult result = new ContractValidationResult();
        validateLambdaContracts(plan, result);
        validateVirtualDispatchContracts(plan, result);
        validateInheritedInterfaceContracts(plan, result);
        validateMixinContracts(plan, result);
        validateServiceContracts(plan, result);
        validateReflectionContracts(plan, result);
        return result;
    }

    private void validateLambdaContracts(MappingPlan plan, ContractValidationResult result) {
        for (ClassInfo owner : classes.values()) {
            for (LambdaCallSite callSite : owner.lambdaCallSites) {
                Type samType = samMethodType(callSite);
                String functionalInterface = returnObjectType(callSite.invokedDesc());
                if (samType == null || functionalInterface == null) {
                    if (isUnresolvedLambdaInterfaceProtected(plan, functionalInterface)) {
                        result.unproven("lambda", owner.name, callSite.enclosingMethodName(), "missing-sam-type-protected");
                    } else if (!protectUnresolvedLambdaInterface(result, functionalInterface, "missing-sam-type")) {
                        result.unproven("lambda", owner.name, callSite.enclosingMethodName(), "missing-sam-type");
                    }
                    continue;
                }

                Set<MemberKey> targets = functionalMethods(functionalInterface, callSite.invokedName(), samType.getDescriptor());
                if (targets.isEmpty()) {
                    if (isUnresolvedLambdaInterfaceProtected(plan, functionalInterface)) {
                        result.unproven(
                                "lambda",
                                owner.name,
                                callSite.enclosingMethodName(),
                                "unresolved-functional-interface-protected");
                    } else if (!protectUnresolvedLambdaInterface(
                            result,
                            functionalInterface,
                            "unresolved-functional-interface")) {
                        result.unproven(
                                "lambda",
                                owner.name,
                                callSite.enclosingMethodName(),
                                "unresolved-functional-interface");
                    }
                    continue;
                }

                Set<String> mappedNames = new LinkedHashSet<>();
                for (MemberKey target : targets) {
                    mappedNames.add(plan.mapMethodName(target.owner(), target.name(), target.desc()));
                }
                String actual = plan.mapInvokeDynamicMethodName(
                        callSite.invokedName(),
                        callSite.invokedDesc(),
                        callSite.bootstrapMethod(),
                        callSite.bootstrapArguments().toArray());
                if (mappedNames.size() == 1 && mappedNames.contains(actual)) {
                    result.verified("lambda", owner.name, callSite.enclosingMethodName() + callSite.enclosingMethodDesc());
                    continue;
                }

                for (MemberKey target : targets) {
                    result.protectedMethod("lambda", target, "sam-name-mismatch");
                }
            }
        }
    }

    private boolean protectUnresolvedLambdaInterface(
            ContractValidationResult result,
            String functionalInterface,
            String detail) {
        ClassInfo info = functionalInterface == null ? null : classes.get(functionalInterface);
        if (info == null || !info.isInterface()) {
            return false;
        }

        result.protectedClass("lambda", info.name, detail);
        for (ClassInfo candidate : interfacesOf(info)) {
            for (MemberInfo method : candidate.methods.values()) {
                if (isVirtual(method) && !isConstructor(method.name())) {
                    result.protectedMethod(
                            "lambda",
                            new MemberKey(candidate.name, method.name(), method.desc()),
                            detail);
                }
            }
        }
        return true;
    }

    private boolean isUnresolvedLambdaInterfaceProtected(MappingPlan plan, String functionalInterface) {
        ClassInfo info = functionalInterface == null ? null : classes.get(functionalInterface);
        if (info == null || !info.isInterface() || !plan.mapClass(info.name).equals(info.name)) {
            return false;
        }
        for (ClassInfo candidate : interfacesOf(info)) {
            for (MemberInfo method : candidate.methods.values()) {
                if (isVirtual(method)
                        && !isConstructor(method.name())
                        && !plan.mapMethodName(candidate.name, method.name(), method.desc()).equals(method.name())) {
                    return false;
                }
            }
        }
        return true;
    }

    private void validateVirtualDispatchContracts(MappingPlan plan, ContractValidationResult result) {
        for (ClassInfo info : classes.values()) {
            for (MemberInfo method : info.methods.values()) {
                if (!isVirtual(method) || isConstructor(method.name())) {
                    continue;
                }
                MemberKey child = new MemberKey(info.name, method.name(), method.desc());
                String mappedChild = plan.mapMethodName(child.owner(), child.name(), child.desc());
                for (ClassInfo parent : parentsOf(info)) {
                    if (!parent.methods.containsKey(method.name() + "\u0000" + method.desc())) {
                        continue;
                    }
                    String mappedParent = plan.mapMethodName(parent.name, method.name(), method.desc());
                    if (mappedChild.equals(mappedParent)) {
                        result.verified("virtual-dispatch", info.name, method.name() + method.desc());
                    } else {
                        result.protectedMethod("virtual-dispatch", child, "inconsistent-override-group");
                        result.protectedMethod(
                                "virtual-dispatch",
                                new MemberKey(parent.name, method.name(), method.desc()),
                                "inconsistent-override-group");
                    }
                }
            }
        }
    }

    private void validateInheritedInterfaceContracts(MappingPlan plan, ContractValidationResult result) {
        for (ClassInfo implementation : classes.values()) {
            if (implementation.isInterface() || (implementation.access & Opcodes.ACC_ABSTRACT) != 0) {
                continue;
            }
            for (ClassInfo iface : interfacesOf(implementation)) {
                for (MemberInfo contract : iface.methods.values()) {
                    if (!isAbstractInterfaceMethod(contract)) {
                        continue;
                    }
                    MemberKey contractMethod = new MemberKey(iface.name, contract.name(), contract.desc());
                    MemberKey implementationMethod = findInheritedClassMethod(
                            implementation,
                            contract.name(),
                            contract.desc());
                    if (implementationMethod == null) {
                        if (hasDefaultInterfaceImplementation(implementation, contract)) {
                            result.verified(
                                    "interface-dispatch",
                                    implementation.name,
                                    contract.name() + contract.desc());
                        } else if (plan.mapMethodName(
                                contractMethod.owner(),
                                contractMethod.name(),
                                contractMethod.desc()).equals(contractMethod.name())) {
                            result.unproven(
                                    "interface-dispatch",
                                    implementation.name,
                                    contract.name() + contract.desc(),
                                    "unresolved-inherited-implementation-protected");
                        } else {
                            result.protectedMethod(
                                    "interface-dispatch",
                                    contractMethod,
                                    "unresolved-inherited-implementation");
                        }
                        continue;
                    }

                    String mappedContract = plan.mapMethodName(
                            contractMethod.owner(),
                            contractMethod.name(),
                            contractMethod.desc());
                    String mappedImplementation = plan.mapMethodName(
                            implementationMethod.owner(),
                            implementationMethod.name(),
                            implementationMethod.desc());
                    if (mappedContract.equals(mappedImplementation)) {
                        result.verified(
                                "interface-dispatch",
                                implementation.name,
                                contract.name() + contract.desc());
                    } else {
                        result.protectedMethod(
                                "interface-dispatch",
                                contractMethod,
                                "inherited-interface-implementation-mismatch");
                        result.protectedMethod(
                                "interface-dispatch",
                                implementationMethod,
                                "inherited-interface-implementation-mismatch");
                    }
                }
            }
        }
    }

    private MemberKey findInheritedClassMethod(ClassInfo start, String name, String desc) {
        ClassInfo current = start;
        Set<String> seen = new LinkedHashSet<>();
        while (current != null && seen.add(current.name)) {
            MemberInfo method = current.methods.get(name + "\u0000" + desc);
            if (method != null && isVirtual(method) && !isConstructor(method.name())) {
                return new MemberKey(current.name, method.name(), method.desc());
            }
            current = classes.get(current.superName);
        }
        return null;
    }

    private boolean hasDefaultInterfaceImplementation(ClassInfo implementation, MemberInfo contract) {
        for (ClassInfo iface : interfacesOf(implementation)) {
            MemberInfo candidate = iface.methods.get(contract.name() + "\u0000" + contract.desc());
            if (candidate != null && isVirtual(candidate) && !candidate.isAbstract()) {
                return true;
            }
        }
        return false;
    }

    private void validateMixinContracts(MappingPlan plan, ContractValidationResult result) {
        for (ClassInfo mixin : mixinAnalysisClasses) {
            for (String target : mixin.mixinTargets) {
                if (!classes.containsKey(target)) {
                    continue;
                }
                if (plan.mapClass(target).equals(target)) {
                    result.verified("mixin-target", mixin.name, target);
                } else {
                    result.protectedClass("mixin-target", target, "annotation-literal-target");
                }
            }
        }
    }

    private void validateReflectionContracts(MappingPlan plan, ContractValidationResult result) {
        for (ClassInfo info : classes.values()) {
            if (!info.usesReflection || !info.reflectiveClassReferences.isEmpty()) {
                continue;
            }
            if (plan.mapClass(info.name).equals(info.name)) {
                result.unproven("reflection", info.name, "", "input-derived-reflection-protected");
            } else {
                result.protectedClass("reflection", info.name, "input-derived-reflection");
            }
        }
    }

    private void validateServiceContracts(MappingPlan plan, ContractValidationResult result) {
        for (ServiceContract contract : serviceContracts) {
            ClassInfo provider = classes.get(contract.providerName());
            if (provider == null) {
                result.unproven(
                        "service-loader",
                        contract.providerName(),
                        contract.serviceName(),
                        "external-provider");
                continue;
            }

            ClassInfo service = classes.get(contract.serviceName());
            if (service != null && !isAssignableTo(provider, service.name)) {
                result.unproven(
                        "service-loader",
                        provider.name,
                        contract.serviceName(),
                        "provider-method-or-unresolved-service");
                continue;
            }

            if (provider.externalServiceProvider && service == null) {
                for (MemberInfo method : provider.methods.values()) {
                    if (!isExternallyVisible(method) || !isVirtual(method)) {
                        continue;
                    }
                    MemberKey key = new MemberKey(provider.name, method.name(), method.desc());
                    if (!plan.mapMethodName(key.owner(), key.name(), key.desc()).equals(key.name())) {
                        result.protectedMethod("service-loader", key, "external-provider-abi");
                    }
                }
            }

            result.verified("service-loader", provider.name, contract.serviceName());
        }
    }

    private boolean isAssignableTo(ClassInfo start, String target) {
        ArrayDeque<String> queue = new ArrayDeque<>();
        if (start.superName != null) {
            queue.add(start.superName);
        }
        queue.addAll(start.interfaces);
        Set<String> seen = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!seen.add(current)) {
                continue;
            }
            if (current.equals(target)) {
                return true;
            }
            ClassInfo info = classes.get(current);
            if (info == null) {
                continue;
            }
            if (info.superName != null) {
                queue.addLast(info.superName);
            }
            queue.addAll(info.interfaces);
        }
        return false;
    }

    private static boolean isExternallyVisible(MemberInfo method) {
        return method.isPublic() || method.isProtected();
    }

    private Set<MemberKey> functionalMethods(String owner, String name, String desc) {
        Set<MemberKey> matches = new LinkedHashSet<>();
        for (ClassInfo iface : interfacesOf(classes.get(owner))) {
            MemberInfo method = iface.methods.get(name + "\u0000" + desc);
            if (method != null && isAbstractFunctionalMethod(method)) {
                matches.add(new MemberKey(iface.name, method.name(), method.desc()));
            }
        }
        return matches;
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
        Set<String> seen = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            ClassInfo current = classes.get(queue.removeFirst());
            if (current == null || !seen.add(current.name) || !current.isInterface()) {
                continue;
            }
            interfaces.add(current);
            queue.addAll(current.interfaces);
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
        Set<String> seen = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            ClassInfo current = classes.get(queue.removeFirst());
            if (current == null || !seen.add(current.name)) {
                continue;
            }
            parents.add(current);
            if (current.superName != null) {
                queue.add(current.superName);
            }
            queue.addAll(current.interfaces);
        }
        return parents;
    }

    private static Type samMethodType(LambdaCallSite callSite) {
        if (!isLambdaMetafactory(callSite.bootstrapMethod()) || callSite.bootstrapArguments().isEmpty()) {
            return null;
        }
        Object value = callSite.bootstrapArguments().get(0);
        return value instanceof Type type && type.getSort() == Type.METHOD ? type : null;
    }

    private static boolean isLambdaMetafactory(Handle bootstrapMethod) {
        return bootstrapMethod != null
                && bootstrapMethod.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                && (bootstrapMethod.getName().equals("metafactory")
                || bootstrapMethod.getName().equals("altMetafactory"));
    }

    private static String returnObjectType(String descriptor) {
        try {
            Type returnType = Type.getReturnType(descriptor);
            return returnType.getSort() == Type.OBJECT ? returnType.getInternalName() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isVirtual(MemberInfo method) {
        return !method.isStatic() && !method.isPrivate();
    }

    private static boolean isAbstractFunctionalMethod(MemberInfo method) {
        return isAbstractInterfaceMethod(method)
                && !method.isBridge()
                && !isConstructor(method.name());
    }

    private static boolean isAbstractInterfaceMethod(MemberInfo method) {
        return method.isAbstract()
                && !method.isStatic()
                && !method.isPrivate()
                && !isConstructor(method.name());
    }

    private static boolean isConstructor(String name) {
        return name.equals("<init>") || name.equals("<clinit>");
    }
}
