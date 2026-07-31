package dev.mckafei.obf;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.Handle;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;

final class ClassInfo {
    final String name;
    int access;
    String superName;
    final List<String> interfaces = new ArrayList<>();
    final Map<String, MemberInfo> fields = new LinkedHashMap<>();
    final Map<String, MemberInfo> methods = new LinkedHashMap<>();
    final List<String> catchTypes = new ArrayList<>();
    final List<String> mixinTargets = new ArrayList<>();
    final List<String> mixinMethodSelectors = new ArrayList<>();
    final List<String> mixinAccessorSelectors = new ArrayList<>();
    final List<String> mixinInvokerSelectors = new ArrayList<>();
    final List<String> mixinMemberReferences = new ArrayList<>();
    final List<String> mixinAnnotatedFields = new ArrayList<>();
    final List<String> mixinAnnotatedMethods = new ArrayList<>();
    final List<String> mixinShadowFields = new ArrayList<>();
    final List<String> mixinShadowMethods = new ArrayList<>();
    final List<String> bridgeTargetMethods = new ArrayList<>();
    final List<String> mixinNoRemapMethodSelectors = new ArrayList<>();
    final List<String> mixinNoRemapAccessorSelectors = new ArrayList<>();
    final List<String> mixinNoRemapInvokerSelectors = new ArrayList<>();
    final List<String> mixinNoRemapMemberReferences = new ArrayList<>();
    final List<String> reflectiveClassReferences = new ArrayList<>();
    final List<String> classReferences = new ArrayList<>();
    final List<String> callerPackageGuardPrefixes = new ArrayList<>();
    final List<String> methodsWithTryCatch = new ArrayList<>();
    final List<String> methodsWithComplexTryCatch = new ArrayList<>();
    final List<LambdaCallSite> lambdaCallSites = new ArrayList<>();
    boolean externalServiceProvider;
    boolean externalServiceReachable;
    boolean externalDependencyAncestor;
    boolean nestedJarClass;
    boolean kotlinMetadata;
    boolean usesReflection;
    boolean mixinUsesLocalSugar;
    boolean mixinUsesNamedLocalSugar;

    private ClassInfo(String name) {
        this.name = name;
    }

    static ClassInfo read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

        ClassInfo info = new ClassInfo(node.name);
        info.access = node.access;
        info.superName = node.superName;
        info.addClassReference(node.superName);
        info.interfaces.addAll(node.interfaces);
        for (String iface : node.interfaces) {
            info.addClassReference(iface);
        }
        for (FieldNode field : node.fields) {
            info.fields.putIfAbsent(field.name + "\u0000" + field.desc, new MemberInfo(field.name, field.desc, field.access));
            info.addDescriptorReferences(field.desc);
            info.readMixinMemberAnnotations(field.visibleAnnotations, field.name, field.desc, true);
            info.readMixinMemberAnnotations(field.invisibleAnnotations, field.name, field.desc, true);
        }
        for (MethodNode method : node.methods) {
            info.methods.putIfAbsent(method.name + "\u0000" + method.desc, new MemberInfo(method.name, method.desc, method.access));
            info.addMethodDescriptorReferences(method.desc);
            if (method.exceptions != null) {
                for (String exception : method.exceptions) {
                    info.addClassReference(exception);
                }
            }
            if (method.tryCatchBlocks != null && !method.tryCatchBlocks.isEmpty()) {
                addUnique(info.methodsWithTryCatch, method.name + "\u0000" + method.desc);
                if (hasComplexTryCatch(method.tryCatchBlocks)) {
                    addUnique(info.methodsWithComplexTryCatch, method.name + "\u0000" + method.desc);
                }
                for (TryCatchBlockNode block : method.tryCatchBlocks) {
                    if (block.type != null && !info.catchTypes.contains(block.type)) {
                        info.catchTypes.add(block.type);
                        info.addClassReference(block.type);
                    }
                }
            }
            info.readMixinSelectorStrings(method.visibleAnnotations);
            info.readMixinSelectorStrings(method.invisibleAnnotations);
            info.readMixinLocalSugarAnnotations(method.visibleParameterAnnotations);
            info.readMixinLocalSugarAnnotations(method.invisibleParameterAnnotations);
            info.readMixinMemberAnnotations(method.visibleAnnotations, method.name, method.desc, false);
            info.readMixinMemberAnnotations(method.invisibleAnnotations, method.name, method.desc, false);
            if ((method.access & Opcodes.ACC_BRIDGE) != 0) {
                info.readBridgeTargetMethods(method);
            }
            info.readMethodReferences(method);
        }
        info.readClassAnnotations(node.visibleAnnotations);
        info.readClassAnnotations(node.invisibleAnnotations);
        return info;
    }

    void mergeFrom(ClassInfo other) {
        if (superName == null) {
            superName = other.superName;
        }
        for (String iface : other.interfaces) {
            if (!interfaces.contains(iface)) {
                interfaces.add(iface);
            }
        }
        fields.putAll(other.fields);
        methods.putAll(other.methods);
        for (String catchType : other.catchTypes) {
            if (!catchTypes.contains(catchType)) {
                catchTypes.add(catchType);
            }
        }
        for (String mixinTarget : other.mixinTargets) {
            if (!mixinTargets.contains(mixinTarget)) {
                mixinTargets.add(mixinTarget);
            }
        }
        for (String selector : other.mixinMethodSelectors) {
            addUnique(mixinMethodSelectors, selector);
        }
        for (String selector : other.mixinAccessorSelectors) {
            addUnique(mixinAccessorSelectors, selector);
        }
        for (String selector : other.mixinInvokerSelectors) {
            addUnique(mixinInvokerSelectors, selector);
        }
        for (String reference : other.mixinMemberReferences) {
            addUnique(mixinMemberReferences, reference);
        }
        for (String key : other.mixinAnnotatedFields) {
            addUnique(mixinAnnotatedFields, key);
        }
        for (String key : other.mixinAnnotatedMethods) {
            addUnique(mixinAnnotatedMethods, key);
        }
        for (String key : other.mixinShadowFields) {
            addUnique(mixinShadowFields, key);
        }
        for (String key : other.mixinShadowMethods) {
            addUnique(mixinShadowMethods, key);
        }
        for (String key : other.bridgeTargetMethods) {
            addUnique(bridgeTargetMethods, key);
        }
        for (String selector : other.mixinNoRemapMethodSelectors) {
            addUnique(mixinNoRemapMethodSelectors, selector);
        }
        for (String selector : other.mixinNoRemapAccessorSelectors) {
            addUnique(mixinNoRemapAccessorSelectors, selector);
        }
        for (String selector : other.mixinNoRemapInvokerSelectors) {
            addUnique(mixinNoRemapInvokerSelectors, selector);
        }
        for (String reference : other.mixinNoRemapMemberReferences) {
            addUnique(mixinNoRemapMemberReferences, reference);
        }
        for (String reference : other.reflectiveClassReferences) {
            addUnique(reflectiveClassReferences, reference);
        }
        for (String reference : other.classReferences) {
            addUnique(classReferences, reference);
        }
        for (String prefix : other.callerPackageGuardPrefixes) {
            addUnique(callerPackageGuardPrefixes, prefix);
        }
        for (String key : other.methodsWithTryCatch) {
            addUnique(methodsWithTryCatch, key);
        }
        for (String key : other.methodsWithComplexTryCatch) {
            addUnique(methodsWithComplexTryCatch, key);
        }
        for (LambdaCallSite callSite : other.lambdaCallSites) {
            if (!lambdaCallSites.contains(callSite)) {
                lambdaCallSites.add(callSite);
            }
        }
        externalServiceProvider |= other.externalServiceProvider;
        externalServiceReachable |= other.externalServiceReachable;
        externalDependencyAncestor |= other.externalDependencyAncestor;
        nestedJarClass |= other.nestedJarClass;
        kotlinMetadata |= other.kotlinMetadata;
        usesReflection |= other.usesReflection;
        mixinUsesLocalSugar |= other.mixinUsesLocalSugar;
        mixinUsesNamedLocalSugar |= other.mixinUsesNamedLocalSugar;
    }

    boolean isInterface() {
        return (access & Opcodes.ACC_INTERFACE) != 0;
    }

    boolean isEnum() {
        return (access & Opcodes.ACC_ENUM) != 0;
    }

    private void readClassAnnotations(List<AnnotationNode> annotations) {
        if (annotations == null) {
            return;
        }
        for (AnnotationNode annotation : annotations) {
            if ("Lkotlin/Metadata;".equals(annotation.desc)) {
                kotlinMetadata = true;
            }
            if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(annotation.desc)) {
                readMixinTargetValues(annotation.values);
            }
        }
    }

    private void readMethodReferences(MethodNode method) {
        boolean checksCallerPackage = false;
        boolean readsCallerClass = false;
        List<String> guardedPackagePrefixes = new ArrayList<>();
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof TypeInsnNode typeInsn) {
                addClassReference(typeInsn.desc);
            } else if (insn instanceof FieldInsnNode fieldInsn) {
                addClassReference(fieldInsn.owner);
                addDescriptorReferences(fieldInsn.desc);
            } else if (insn instanceof MethodInsnNode methodInsn) {
                addClassReference(methodInsn.owner);
                addMethodDescriptorReferences(methodInsn.desc);
                if (isStackWalkerCallerClassLookup(methodInsn)) {
                    readsCallerClass = true;
                } else if (isClassPackageNameLookup(methodInsn)) {
                    checksCallerPackage = true;
                }
                if (isReflectiveCall(methodInsn)) {
                    usesReflection = true;
                }
            } else if (insn instanceof InvokeDynamicInsnNode dynamicInsn) {
                addMethodDescriptorReferences(dynamicInsn.desc);
                addHandleReferences(dynamicInsn.bsm);
                for (Object argument : dynamicInsn.bsmArgs) {
                    if (argument instanceof Handle handle) {
                        addHandleReferences(handle);
                    } else if (argument instanceof Type type) {
                        addTypeReference(type);
                    }
                }
                if (isLambdaMetafactory(dynamicInsn.bsm)
                        && dynamicInsn.bsmArgs.length > 0
                        && dynamicInsn.bsmArgs[0] instanceof Type type
                        && type.getSort() == Type.METHOD) {
                    LambdaCallSite callSite = new LambdaCallSite(
                            method.name,
                            method.desc,
                            dynamicInsn.name,
                            dynamicInsn.desc,
                            dynamicInsn.bsm,
                            List.of(dynamicInsn.bsmArgs));
                    if (!lambdaCallSites.contains(callSite)) {
                        lambdaCallSites.add(callSite);
                    }
                }
            } else if (insn instanceof MultiANewArrayInsnNode arrayInsn) {
                addDescriptorReferences(arrayInsn.desc);
            } else if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type type) {
                addTypeReference(type);
            }

            if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String text) {
                MethodInsnNode call = nextMethodCall(insn.getNext(), 5);
                if (call != null && isReflectiveClassLookup(call)) {
                    String className = normalizeReflectiveClassName(text);
                    if (className != null) {
                        addUnique(reflectiveClassReferences, className);
                    }
                }
                if (call != null && isStringStartsWith(call)) {
                    String prefix = normalizePackagePrefix(text);
                    if (prefix != null) {
                        addUnique(guardedPackagePrefixes, prefix);
                    }
                }
            }
        }
        if (readsCallerClass && checksCallerPackage) {
            for (String prefix : guardedPackagePrefixes) {
                addUnique(callerPackageGuardPrefixes, prefix);
            }
        }
    }

    private void readBridgeTargetMethods(MethodNode method) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode methodInsn
                    && name.equals(methodInsn.owner)
                    && !methodInsn.name.equals("<init>")) {
                addUnique(bridgeTargetMethods, methodInsn.name + "\u0000" + methodInsn.desc);
            }
        }
    }

    private static MethodInsnNode nextMethodCall(AbstractInsnNode start, int limit) {
        int seen = 0;
        for (AbstractInsnNode current = start; current != null && seen < limit; current = current.getNext()) {
            if (current instanceof MethodInsnNode method) {
                return method;
            }
            int opcode = current.getOpcode();
            if (opcode >= 0) {
                seen++;
            }
        }
        return null;
    }

    private static boolean isReflectiveClassLookup(MethodInsnNode method) {
        return ("java/lang/Class".equals(method.owner)
                && "forName".equals(method.name)
                && method.desc.startsWith("(Ljava/lang/String;"))
                || ("java/lang/ClassLoader".equals(method.owner)
                && "loadClass".equals(method.name)
                && method.desc.startsWith("(Ljava/lang/String;"));
    }

    private static boolean isStackWalkerCallerClassLookup(MethodInsnNode method) {
        return "java/lang/StackWalker".equals(method.owner)
                && "getCallerClass".equals(method.name)
                && "()Ljava/lang/Class;".equals(method.desc);
    }

    private static boolean isClassPackageNameLookup(MethodInsnNode method) {
        return "java/lang/Class".equals(method.owner)
                && "getPackageName".equals(method.name)
                && "()Ljava/lang/String;".equals(method.desc);
    }

    private static boolean isStringStartsWith(MethodInsnNode method) {
        return "java/lang/String".equals(method.owner)
                && "startsWith".equals(method.name)
                && "(Ljava/lang/String;)Z".equals(method.desc);
    }

    private static boolean isReflectiveCall(MethodInsnNode method) {
        return method.owner != null
                && (method.owner.startsWith("java/lang/reflect/")
                || method.owner.startsWith("java/lang/invoke/MethodHandles")
                || ("java/lang/Class".equals(method.owner)
                && (method.name.equals("forName")
                || method.name.equals("getField")
                || method.name.equals("getDeclaredField")
                || method.name.equals("getMethod")
                || method.name.equals("getDeclaredMethod")
                || method.name.equals("getConstructor")
                || method.name.equals("getDeclaredConstructor")))
                || ("java/lang/ClassLoader".equals(method.owner) && method.name.equals("loadClass")));
    }

    private static boolean isLambdaMetafactory(Handle bootstrapMethod) {
        return bootstrapMethod != null
                && bootstrapMethod.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                && (bootstrapMethod.getName().equals("metafactory")
                || bootstrapMethod.getName().equals("altMetafactory"));
    }

    private static String normalizeReflectiveClassName(String value) {
        String text = value.trim();
        if (text.isEmpty() || text.startsWith("[")) {
            return null;
        }
        if (text.startsWith("L") && text.endsWith(";")) {
            try {
                Type type = Type.getType(text);
                return type.getSort() == Type.OBJECT ? type.getInternalName() : null;
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        if (text.indexOf('/') >= 0 || text.indexOf('.') >= 0) {
            return text.replace('.', '/');
        }
        return null;
    }

    private static String normalizePackagePrefix(String value) {
        String text = value.trim();
        if (text.isEmpty()) {
            return null;
        }

        String normalized = text.replace('.', '/');
        if (normalized.startsWith("/") || normalized.endsWith("/") || normalized.contains("//")) {
            return null;
        }
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == ';' || c == '[' || c == '(' || c == ')' || Character.isWhitespace(c)) {
                return null;
            }
        }
        return normalized;
    }

    private void addHandleReferences(Handle handle) {
        if (handle == null) {
            return;
        }
        addClassReference(handle.getOwner());
        addMethodDescriptorReferences(handle.getDesc());
    }

    private void addDescriptorReferences(String descriptor) {
        if (descriptor == null || descriptor.isEmpty()) {
            return;
        }
        try {
            addTypeReference(Type.getType(descriptor));
        } catch (RuntimeException ignored) {
            // Some annotation selectors look descriptor-like without being JVM descriptors.
        }
    }

    private void addMethodDescriptorReferences(String descriptor) {
        if (descriptor == null || descriptor.isEmpty()) {
            return;
        }
        try {
            addTypeReference(Type.getReturnType(descriptor));
            for (Type argument : Type.getArgumentTypes(descriptor)) {
                addTypeReference(argument);
            }
        } catch (RuntimeException ignored) {
            // Non-method strings are intentionally ignored here.
        }
    }

    private void addTypeReference(Type type) {
        if (type == null) {
            return;
        }
        if (type.getSort() == Type.ARRAY) {
            addTypeReference(type.getElementType());
        } else if (type.getSort() == Type.OBJECT) {
            addClassReference(type.getInternalName());
        } else if (type.getSort() == Type.METHOD) {
            addMethodDescriptorReferences(type.getDescriptor());
        }
    }

    private void addClassReference(String internalName) {
        if (internalName != null && !internalName.isEmpty() && internalName.charAt(0) != '[') {
            addUnique(classReferences, internalName);
        }
    }

    private void readMixinTargetValues(List<Object> values) {
        if (values == null) {
            return;
        }
        for (int i = 0; i + 1 < values.size(); i += 2) {
            Object name = values.get(i);
            Object value = values.get(i + 1);
            if ("value".equals(name) || "targets".equals(name)) {
                readMixinTargetValue(value);
            }
        }
    }

    private void readMixinTargetValue(Object value) {
        if (value instanceof Type type) {
            addMixinTarget(type);
        } else if (value instanceof String target) {
            addMixinTarget(target);
        } else if (value instanceof List<?> values) {
            for (Object item : values) {
                readMixinTargetValue(item);
            }
        }
    }

    private void addMixinTarget(Type type) {
        Type target = type.getSort() == Type.ARRAY ? type.getElementType() : type;
        if (target.getSort() == Type.OBJECT) {
            addMixinTarget(target.getInternalName());
        }
    }

    private void addMixinTarget(String target) {
        String internalName = normalizeMixinTarget(target);
        if (internalName != null && !mixinTargets.contains(internalName)) {
            mixinTargets.add(internalName);
        }
    }

    private static String normalizeMixinTarget(String target) {
        String value = target.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.startsWith("L") && value.endsWith(";")) {
            return Type.getType(value).getInternalName();
        }
        return value.replace('.', '/');
    }

    private void readMixinSelectorStrings(List<AnnotationNode> annotations) {
        if (annotations == null) {
            return;
        }
        for (AnnotationNode annotation : annotations) {
            readMixinSelectorValues(annotation.desc, annotation.values, false);
        }
    }

    private void readMixinMemberAnnotations(
            List<AnnotationNode> annotations,
            String name,
            String desc,
            boolean field) {
        if (annotations == null) {
            return;
        }
        for (AnnotationNode annotation : annotations) {
            if (isMixinDescriptor(annotation.desc)) {
                addUnique(field ? mixinAnnotatedFields : mixinAnnotatedMethods, name + "\u0000" + desc);
            }
            if ("Lorg/spongepowered/asm/mixin/Shadow;".equals(annotation.desc)) {
                addUnique(field ? mixinShadowFields : mixinShadowMethods, name + "\u0000" + desc);
            }
        }
    }

    private void readMixinSelectorValues(String descriptor, List<Object> values, boolean inheritedRemapDisabled) {
        if (values == null) {
            return;
        }
        boolean remapDisabled = inheritedRemapDisabled || hasRemapFalse(values);
        for (int i = 0; i + 1 < values.size(); i += 2) {
            Object name = values.get(i);
            if (name instanceof String elementName) {
                readMixinSelectorValue(descriptor, elementName, values.get(i + 1), remapDisabled);
            }
        }
    }

    private void readMixinSelectorValue(String descriptor, String elementName, Object value, boolean remapDisabled) {
        if (value instanceof String text) {
            addMixinSelectorString(descriptor, elementName, text, remapDisabled);
        } else if (value instanceof List<?> values) {
            for (Object item : values) {
                readMixinSelectorValue(descriptor, elementName, item, remapDisabled);
            }
        } else if (value instanceof AnnotationNode annotation) {
            readMixinSelectorValues(annotation.desc, annotation.values, remapDisabled);
        }
    }

    private void addMixinSelectorString(String descriptor, String elementName, String text, boolean remapDisabled) {
        if (!isMixinDescriptor(descriptor)) {
            return;
        }

        String value = text.trim();
        if (value.isEmpty()) {
            return;
        }

        if ("Lorg/spongepowered/asm/mixin/gen/Accessor;".equals(descriptor) && "value".equals(elementName)) {
            addUnique(remapDisabled ? mixinNoRemapAccessorSelectors : mixinAccessorSelectors, value);
        } else if ("Lorg/spongepowered/asm/mixin/gen/Invoker;".equals(descriptor) && "value".equals(elementName)) {
            addUnique(remapDisabled ? mixinNoRemapInvokerSelectors : mixinInvokerSelectors, value);
        } else if ("method".equals(elementName)) {
            addUnique(remapDisabled ? mixinNoRemapMethodSelectors : mixinMethodSelectors, value);
        } else if ("target".equals(elementName) && isMixinMemberReference(value)) {
            addUnique(remapDisabled ? mixinNoRemapMemberReferences : mixinMemberReferences, value);
        }
    }

    private void readMixinLocalSugarAnnotations(List<AnnotationNode>[] parameterAnnotations) {
        if (parameterAnnotations == null) {
            return;
        }
        for (List<AnnotationNode> annotations : parameterAnnotations) {
            if (annotations == null) {
                continue;
            }
            for (AnnotationNode annotation : annotations) {
                if ("Lcom/llamalad7/mixinextras/sugar/Local;".equals(annotation.desc)) {
                    mixinUsesLocalSugar = true;
                    if (hasNonEmptyAnnotationStringValue(annotation.values, "name")) {
                        mixinUsesNamedLocalSugar = true;
                    }
                }
            }
        }
    }

    private static boolean hasNonEmptyAnnotationStringValue(List<Object> values, String key) {
        if (values == null) {
            return false;
        }
        for (int i = 0; i + 1 < values.size(); i += 2) {
            if (key.equals(values.get(i)) && hasNonEmptyString(values.get(i + 1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNonEmptyString(Object value) {
        if (value instanceof String text) {
            return !text.isBlank();
        }
        if (value instanceof List<?> values) {
            for (Object item : values) {
                if (hasNonEmptyString(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isMixinMemberReference(String value) {
        return value.startsWith("L")
                && value.indexOf(';') > 1
                && (value.indexOf('(') > value.indexOf(';') || value.indexOf(':') > value.indexOf(';'));
    }

    private static boolean isMixinDescriptor(String descriptor) {
        return descriptor != null
                && (descriptor.startsWith("Lorg/spongepowered/asm/mixin/")
                || descriptor.startsWith("Lcom/llamalad7/mixinextras/"));
    }

    boolean isMixinShadowField(String name, String desc) {
        return mixinShadowFields.contains(name + "\u0000" + desc);
    }

    boolean isMixinShadowMethod(String name, String desc) {
        return mixinShadowMethods.contains(name + "\u0000" + desc);
    }

    boolean isMixinAnnotatedField(String name, String desc) {
        return mixinAnnotatedFields.contains(name + "\u0000" + desc);
    }

    boolean isMixinAnnotatedMethod(String name, String desc) {
        return mixinAnnotatedMethods.contains(name + "\u0000" + desc);
    }

    boolean isBridgeTargetMethod(String name, String desc) {
        return bridgeTargetMethods.contains(name + "\u0000" + desc);
    }

    boolean hasTryCatchMethod(String name, String desc) {
        return methodsWithTryCatch.contains(name + "\u0000" + desc);
    }

    boolean hasComplexTryCatchMethod(String name, String desc) {
        return methodsWithComplexTryCatch.contains(name + "\u0000" + desc);
    }

    private static boolean hasComplexTryCatch(List<TryCatchBlockNode> blocks) {
        List<String> catchTypes = new ArrayList<>();
        List<LabelKey> handlers = new ArrayList<>();
        for (TryCatchBlockNode block : blocks) {
            if (block.type == null) {
                return true;
            }
            addUnique(catchTypes, block.type);
            addUniqueLabel(handlers, new LabelKey(block.handler));
        }
        return catchTypes.size() > 1 || handlers.size() > 1;
    }

    private static void addUniqueLabel(List<LabelKey> values, LabelKey value) {
        if (!values.contains(value)) {
            values.add(value);
        }
    }

    private static boolean hasRemapFalse(List<Object> values) {
        for (int i = 0; i + 1 < values.size(); i += 2) {
            if ("remap".equals(values.get(i)) && Boolean.FALSE.equals(values.get(i + 1))) {
                return true;
            }
        }
        return false;
    }

    private static void addUnique(List<String> values, String value) {
        if (!values.contains(value)) {
            values.add(value);
        }
    }

    private record LabelKey(Object label) {
    }
}
