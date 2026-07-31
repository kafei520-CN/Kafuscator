package dev.mckafei.obf;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodNode;

final class OutputContractVerifier {
    private static final String SERVICES = "META-INF/services/";

    private OutputContractVerifier() {
    }

    static OutputValidationSummary verifyContracts(
            List<Path> outputJars,
            List<ServiceContract> sourceContracts,
            MappingPlan plan,
            Set<String> inputClasses) throws IOException {
        ArchiveContents contents = new ArchiveContents();
        for (Path outputJar : outputJars) {
            try (InputStream input = Files.newInputStream(outputJar)) {
                readArchive(input, contents);
            }
        }

        int verifiedServices = 0;
        for (ServiceContract contract : sourceContracts) {
            ServiceContract mapped = new ServiceContract(
                    plan.mapClass(contract.serviceName()),
                    plan.mapClass(contract.providerName()));
            if (!contents.serviceContracts.contains(mapped)) {
                throw new IOException("Output ServiceLoader contract missing: "
                        + mapped.serviceName().replace('/', '.')
                        + " -> "
                        + mapped.providerName().replace('/', '.'));
            }
            if (inputClasses.contains(contract.providerName())
                    && !contents.classNames.contains(mapped.providerName())) {
                throw new IOException("Output ServiceLoader provider class missing: "
                        + mapped.providerName().replace('/', '.'));
            }
            verifiedServices++;
        }
        return new OutputValidationSummary(
                verifiedServices,
                verifyLambdaContracts(contents),
                verifyVirtualDispatchContracts(contents));
    }

    private static void readArchive(InputStream input, ArchiveContents contents) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                byte[] bytes = zip.readAllBytes();
                String name = entry.getName();
                if (name.endsWith(".class")) {
                    ClassNode node = new ClassNode();
                    new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    contents.classNames.add(node.name);
                    contents.classNodes.put(node.name, node);
                } else if (name.startsWith(SERVICES)) {
                    readServiceFile(name, bytes, contents.serviceContracts);
                } else if (name.endsWith(".jar")) {
                    readArchive(new ByteArrayInputStream(bytes), contents);
                }
            }
        }
    }

    private static void readServiceFile(String name, byte[] bytes, Set<ServiceContract> contracts) {
        String serviceName = name.substring(SERVICES.length()).trim();
        if (serviceName.isEmpty()) {
            return;
        }
        String serviceInternalName = serviceName.replace('.', '/');
        String text = new String(bytes, StandardCharsets.UTF_8);
        for (String line : text.split("\\R")) {
            int comment = line.indexOf('#');
            String providerName = (comment >= 0 ? line.substring(0, comment) : line).trim();
            if (!providerName.isEmpty()) {
                contracts.add(new ServiceContract(serviceInternalName, providerName.replace('.', '/')));
            }
        }
    }

    private static int verifyLambdaContracts(ArchiveContents contents) throws IOException {
        int verified = 0;
        for (ClassNode owner : contents.classNodes.values()) {
            for (MethodNode method : owner.methods) {
                for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
                    if (!(instruction instanceof InvokeDynamicInsnNode callSite)
                            || !isLambdaMetafactory(callSite.bsm)
                            || callSite.bsmArgs.length == 0
                            || !(callSite.bsmArgs[0] instanceof Type samType)
                            || samType.getSort() != Type.METHOD) {
                        continue;
                    }
                    String functionalInterface = returnObjectType(callSite.desc);
                    if (functionalInterface == null || !contents.classNodes.containsKey(functionalInterface)) {
                        continue;
                    }
                    SamStatus status = findSamMethod(
                            contents.classNodes,
                            functionalInterface,
                            callSite.name,
                            samType.getDescriptor());
                    if (status == SamStatus.MISMATCH) {
                        throw new IOException("Output lambda contract failed: "
                                + owner.name
                                + "."
                                + method.name
                                + method.desc
                                + " -> "
                                + functionalInterface
                                + "."
                                + callSite.name
                                + samType.getDescriptor());
                    }
                    if (status == SamStatus.VERIFIED) {
                        verified++;
                    }
                }
            }
        }
        return verified;
    }

    private static int verifyVirtualDispatchContracts(ArchiveContents contents) throws IOException {
        int verified = 0;
        for (ClassNode implementation : contents.classNodes.values()) {
            if ((implementation.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT)) != 0) {
                continue;
            }
            for (ClassNode iface : implementedInterfaces(contents.classNodes, implementation)) {
                for (MethodNode contract : iface.methods) {
                    if (!isAbstractInterfaceMethod(contract)) {
                        continue;
                    }
                    Resolution resolution = resolveImplementation(
                            contents.classNodes,
                            implementation,
                            contract.name,
                            contract.desc);
                    if (resolution == Resolution.IMPLEMENTED) {
                        verified++;
                    } else if (resolution == Resolution.MISSING) {
                        throw new IOException("Output virtual dispatch contract failed: "
                                + implementation.name
                                + " does not implement "
                                + iface.name
                                + "."
                                + contract.name
                                + contract.desc);
                    }
                }
            }
        }
        return verified;
    }

    private static Set<ClassNode> implementedInterfaces(Map<String, ClassNode> classes, ClassNode start) {
        Set<ClassNode> interfaces = new LinkedHashSet<>();
        ArrayDeque<String> classQueue = new ArrayDeque<>();
        ArrayDeque<String> interfaceQueue = new ArrayDeque<>();
        Set<String> seenClasses = new LinkedHashSet<>();
        Set<String> seenInterfaces = new LinkedHashSet<>();
        classQueue.add(start.name);
        while (!classQueue.isEmpty()) {
            ClassNode current = classes.get(classQueue.removeFirst());
            if (current == null || !seenClasses.add(current.name)) {
                continue;
            }
            interfaceQueue.addAll(current.interfaces);
            if (current.superName != null && !current.superName.equals("java/lang/Object")) {
                classQueue.addLast(current.superName);
            }
        }
        while (!interfaceQueue.isEmpty()) {
            ClassNode current = classes.get(interfaceQueue.removeFirst());
            if (current == null || !seenInterfaces.add(current.name)) {
                continue;
            }
            interfaces.add(current);
            interfaceQueue.addAll(current.interfaces);
        }
        return interfaces;
    }

    private static Resolution resolveImplementation(
            Map<String, ClassNode> classes,
            ClassNode start,
            String name,
            String descriptor) {
        ClassNode current = start;
        Set<String> seen = new LinkedHashSet<>();
        while (current != null && seen.add(current.name)) {
            if (declaresVirtualMethod(current, name, descriptor)) {
                return Resolution.IMPLEMENTED;
            }
            if (current.superName == null || current.superName.equals("java/lang/Object")) {
                break;
            }
            current = classes.get(current.superName);
            if (current == null) {
                return Resolution.UNKNOWN;
            }
        }
        return hasDefaultInterfaceImplementation(classes, start, name, descriptor)
                ? Resolution.IMPLEMENTED
                : Resolution.MISSING;
    }

    private static boolean hasDefaultInterfaceImplementation(
            Map<String, ClassNode> classes,
            ClassNode implementation,
            String name,
            String descriptor) {
        for (ClassNode iface : implementedInterfaces(classes, implementation)) {
            for (MethodNode candidate : iface.methods) {
                if (candidate.name.equals(name)
                        && candidate.desc.equals(descriptor)
                        && isVirtual(candidate)
                        && (candidate.access & Opcodes.ACC_ABSTRACT) == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean declaresVirtualMethod(ClassNode owner, String name, String descriptor) {
        for (MethodNode method : owner.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor) && isVirtual(method)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAbstractInterfaceMethod(MethodNode method) {
        return (method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE))
                == Opcodes.ACC_ABSTRACT;
    }

    private static boolean isVirtual(MethodNode method) {
        return (method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == 0;
    }

    private static SamStatus findSamMethod(
            Map<String, ClassNode> classes,
            String functionalInterface,
            String name,
            String descriptor) {
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(functionalInterface);
        Set<String> seen = new LinkedHashSet<>();
        boolean hasMatchingDescriptor = false;
        boolean hasMissingParent = false;
        while (!queue.isEmpty()) {
            String currentName = queue.removeFirst();
            ClassNode current = classes.get(currentName);
            if (current == null) {
                hasMissingParent = true;
                continue;
            }
            if (!seen.add(current.name)) {
                continue;
            }
            for (MethodNode method : current.methods) {
                if (method.desc.equals(descriptor)
                        && (method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == Opcodes.ACC_ABSTRACT) {
                    hasMatchingDescriptor = true;
                    if (method.name.equals(name)) {
                        return SamStatus.VERIFIED;
                    }
                }
            }
            if (current.superName != null) {
                queue.addLast(current.superName);
            }
            queue.addAll(current.interfaces);
        }
        return hasMatchingDescriptor || !hasMissingParent ? SamStatus.MISMATCH : SamStatus.UNKNOWN;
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

    private static final class ArchiveContents {
        private final Set<String> classNames = new LinkedHashSet<>();
        private final Map<String, ClassNode> classNodes = new java.util.LinkedHashMap<>();
        private final Set<ServiceContract> serviceContracts = new LinkedHashSet<>();
    }

    record OutputValidationSummary(int serviceContracts, int lambdaContracts, int virtualDispatchContracts) {
    }

    private enum SamStatus {
        VERIFIED,
        MISMATCH,
        UNKNOWN
    }

    private enum Resolution {
        IMPLEMENTED,
        MISSING,
        UNKNOWN
    }
}
