package dev.mckafei.obf;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.RecordComponentVisitor;
import org.objectweb.asm.Type;
import org.objectweb.asm.TypePath;

final class JarObfuscator {
    private static final String MANIFEST = "META-INF/MANIFEST.MF";
    private static final String SERVICES = "META-INF/services/";
    private static final List<String> CONSERVATIVE_MIXIN_BASE_KEEP_PATTERNS = List.of(
            "org/spongepowered/asm/mixin/**",
            "com/llamalad7/mixinextras/**");

    private final ObfuscatorConfig config;

    JarObfuscator(ObfuscatorConfig config) {
        this.config = config;
    }

    ObfuscationResult run() throws IOException {
        List<JarWorkItem> workItems = readWorkItems();
        List<ReadJar> compatibilityJars = readCompatibilityJars();
        ObfuscatorConfig prefixConfig = withAutomaticAuxiliaryPackagePrefixes(workItems);
        Map<String, ClassInfo> allClasses = mergeClasses(workItems);
        List<JarEntryData> allEntries = mergeEntries(workItems);
        List<ClassInfo> mixinAnalysisClasses = mergeMixinAnalysisClasses(workItems, compatibilityJars);
        List<ServiceContract> serviceContracts = findServiceContracts(allEntries);
        List<ClassInfo> nestedDependencyClasses = mergeNestedDependencyClasses(workItems);
        markNestedDependencyAncestors(allClasses, nestedDependencyClasses);
        markExternalServiceProviders(allEntries, allClasses);
        Set<String> localVariableDebugKeepClasses = findMixinLocalVariableDebugKeepClasses(mixinAnalysisClasses, allClasses);
        List<String> mixinCodePatterns = findMixinCodePatterns(allEntries, allClasses);
        List<String> noTouchPatterns = prefixConfig.conservativeMixinRules() ? mixinCodePatterns : List.of();
        ObfuscatorConfig effectiveConfig = withImplicitKeepPatterns(
                prefixConfig,
                findImplicitKeepPatterns(
                        allEntries,
                        allClasses,
                        mixinAnalysisClasses,
                        prefixConfig.conservativeMixinRules(),
                        noTouchPatterns,
                        mixinCodePatterns));
        effectiveConfig = withImplicitKeepPatterns(
                effectiveConfig,
                findCompatibilityReferenceKeepPatterns(compatibilityJars, allClasses));
        effectiveConfig = withImplicitMixinPackagePrefixRules(effectiveConfig, allEntries);
        effectiveConfig = withImplicitCallerPackageGuardPrefixRules(effectiveConfig, allClasses);
        ProtectionSet protections = new ProtectionSet();
        ContractValidationReport contractReport = new ContractValidationReport(effectiveConfig.contractVerification());
        LinkageContractAnalyzer contractAnalyzer = new LinkageContractAnalyzer(
                allClasses,
                mixinAnalysisClasses,
                serviceContracts);
        MappingPlan plan = buildVerifiedMapping(effectiveConfig, protections, contractAnalyzer, contractReport, allClasses);
        TransformRiskModel riskModel = new TransformRiskModel(
                allClasses,
                mixinAnalysisClasses,
                effectiveConfig,
                protections);
        TransformAudit audit = new TransformAudit();
        Map<Path, String> runtimeStringClasses = runtimeStringClasses(workItems, plan, effectiveConfig);
        NameTextRemapper textRemapper = new NameTextRemapper(plan.classMap());
        GlobMatcher mixinNoTouchMatcher = effectiveConfig.conservativeMixinRules()
                ? new GlobMatcher(noTouchPatterns)
                : new GlobMatcher(List.of());

        Random stringRandom = new Random(config.seed() ^ 0x57a1b00bL);
        Random flattenRandom = new Random(config.seed() ^ 0x6c8e9cf570932bd5L);
        int encryptedStrings = 0;
        int obfuscatedIntegers = 0;
        int opaqueBranches = 0;

        for (JarWorkItem workItem : workItems) {
            PlanRemapper remapper = new PlanRemapper(plan, packageOverridesForJar(workItem.jar(), plan));
            String runtimeStringClass = runtimeStringClasses.getOrDefault(workItem.inputJar(), plan.runtimeStringClass());
            List<String> runtimeStringHelperClasses = runtimeStringHelperClasses(runtimeStringClass, plan.runtimeStringMethods());
            Map<String, TransformResult> transformedClasses = new HashMap<>();
            Map<String, NestedTransformResult> transformedNestedJars = new HashMap<>();
            for (JarEntryData entry : workItem.jar().entries()) {
                if (isClassEntry(entry.name())) {
                    TransformResult transformed = transformClass(
                            entry.bytes(),
                            remapper,
                            plan,
                            allClasses,
                            stringRandom,
                            flattenRandom,
                            textRemapper,
                            runtimeStringHelperClasses,
                            mixinNoTouchMatcher,
                            localVariableDebugKeepClasses,
                            riskModel,
                            audit);
                    transformedClasses.put(entry.name(), transformed);
                    encryptedStrings += transformed.encryptedStrings();
                    obfuscatedIntegers += transformed.obfuscatedIntegers();
                    opaqueBranches += transformed.opaqueBranches();
                } else if (isJarEntry(entry.name())) {
                    NestedTransformResult transformed = transformNestedJar(
                            entry.bytes(),
                            remapper,
                            plan,
                            allClasses,
                            stringRandom,
                            flattenRandom,
                            textRemapper,
                            runtimeStringHelperClasses,
                            mixinNoTouchMatcher,
                            localVariableDebugKeepClasses,
                            riskModel,
                            audit);
                    transformedNestedJars.put(entry.name(), transformed);
                    encryptedStrings += transformed.encryptedStrings();
                    obfuscatedIntegers += transformed.obfuscatedIntegers();
                    opaqueBranches += transformed.opaqueBranches();
                }
            }
            writeOutputJar(
                    workItem.outputJar(),
                    workItem.jar(),
                    transformedClasses,
                    transformedNestedJars,
                    remapper,
                    plan,
                    textRemapper,
                    runtimeStringHelperClasses);
        }
        if (effectiveConfig.contractVerification() == ContractVerificationMode.ENFORCE) {
            OutputContractVerifier.OutputValidationSummary outputValidation = OutputContractVerifier.verifyContracts(
                    workItems.stream().map(JarWorkItem::outputJar).toList(),
                    serviceContracts,
                    plan,
                    allClasses.keySet());
            contractReport.recordOutputValidation(outputValidation);
        }

        plan.write(effectiveConfig.mappingFile(), effectiveConfig, runtimeStringClasses, audit, contractReport);
        validateNoOutputPackageIntersections(workItems);

        return new ObfuscationResult(
                plan.renamedClasses(),
                plan.renamedFields(),
                plan.renamedMethods(),
                encryptedStrings,
                obfuscatedIntegers,
                opaqueBranches,
                audit.greenClasses(),
                audit.yellowClasses(),
                audit.redClasses(),
                audit.greenMethods(),
                audit.yellowMethods(),
                audit.redMethods());
    }

    private static MappingPlan buildVerifiedMapping(
            ObfuscatorConfig config,
            ProtectionSet protections,
            LinkageContractAnalyzer analyzer,
            ContractValidationReport report,
            Map<String, ClassInfo> classes) throws IOException {
        final int maxRounds = 3;
        for (int round = 1; round <= maxRounds; round++) {
            MappingPlan plan = MappingBuilder.build(classes, config, protections);
            if (config.contractVerification() == ContractVerificationMode.OFF) {
                return plan;
            }

            ContractValidationResult result = analyzer.validate(plan);
            report.record(round, result);
            if (result.hasFailures()) {
                throw new IOException("Contract verification failed; see mapping audit for details.");
            }
            if (config.contractVerification() == ContractVerificationMode.REPORT || !result.requiresReplan()) {
                return plan;
            }
            if (!protections.merge(result.suggestedProtections())) {
                throw new IOException("Contract verification could not derive a safe protection set.");
            }
            if (round == maxRounds) {
                throw new IOException("Contract verification did not converge after " + maxRounds + " rounds.");
            }
        }
        throw new IOException("Contract verification did not produce a mapping.");
    }

    static List<String> previewImplicitKeepPatterns(Path inputJar, boolean conservativeMixinRules) throws IOException {
        return previewImplicitKeepPatterns(List.of(inputJar), conservativeMixinRules);
    }

    static List<String> previewImplicitKeepPatterns(List<Path> inputJars, boolean conservativeMixinRules) throws IOException {
        List<JarEntryData> entries = new ArrayList<>();
        Map<String, ClassInfo> classes = new LinkedHashMap<>();
        List<ClassInfo> mixinAnalysisClasses = new ArrayList<>();

        for (Path inputJar : inputJars) {
            try (JarFile jar = new JarFile(inputJar.toFile())) {
                Enumeration<JarEntry> enumeration = jar.entries();
                while (enumeration.hasMoreElements()) {
                    JarEntry entry = enumeration.nextElement();
                    if (entry.isDirectory()) {
                        continue;
                    }

                    byte[] bytes = jar.getInputStream(entry).readAllBytes();
                    String name = entry.getName();
                    entries.add(new JarEntryData(name, bytes, entry.getTime()));
                    if (isClassEntry(name)) {
                        ClassInfo info = ClassInfo.read(bytes);
                        classes.merge(info.name, info, (existing, newer) -> {
                            existing.mergeFrom(newer);
                            return existing;
                        });
                        if (!info.mixinTargets.isEmpty()) {
                            mixinAnalysisClasses.add(info);
                        }
                    } else if (isJarEntry(name)) {
                        mixinAnalysisClasses.addAll(readNestedMixinAnalysisClasses(bytes));
                    }
                }
            }
        }

        List<String> noTouchPatterns = conservativeMixinRules
                ? findConservativeMixinNoTouchPatterns(entries, classes)
                : List.of();
        List<String> mixinCodePatterns = findMixinCodePatterns(entries, classes);
        return findImplicitKeepPatterns(
                entries,
                classes,
                mixinAnalysisClasses,
                conservativeMixinRules,
                noTouchPatterns,
                mixinCodePatterns);
    }

    static List<String> conservativeMixinBaseKeepPatterns() {
        return CONSERVATIVE_MIXIN_BASE_KEEP_PATTERNS;
    }

    private List<JarWorkItem> readWorkItems() throws IOException {
        List<JarWorkItem> workItems = new ArrayList<>();
        Set<Path> inputPaths = new HashSet<>();
        for (Path inputJar : config.allInputJars()) {
            Path normalized = inputJar.toAbsolutePath().normalize();
            if (!inputPaths.add(normalized)) {
                throw new IOException("Duplicate input JAR: " + inputJar);
            }
        }

        Set<Path> outputPaths = new HashSet<>();
        addWorkItem(workItems, inputPaths, outputPaths, config.inputJar(), config.outputJar());
        for (Path auxiliaryInput : config.auxiliaryInputJars()) {
            addWorkItem(workItems, inputPaths, outputPaths, auxiliaryInput, Main.defaultOutputPath(auxiliaryInput));
        }
        return List.copyOf(workItems);
    }

    private List<ReadJar> readCompatibilityJars() throws IOException {
        List<ReadJar> compatibilityJars = new ArrayList<>();
        Set<Path> seenPaths = new HashSet<>();
        for (Path compatibilityInput : config.compatibilityInputJars()) {
            Path normalized = compatibilityInput.toAbsolutePath().normalize();
            if (!seenPaths.add(normalized)) {
                continue;
            }
            compatibilityJars.add(readJar(compatibilityInput));
        }
        return List.copyOf(compatibilityJars);
    }

    private void addWorkItem(
            List<JarWorkItem> workItems,
            Set<Path> inputPaths,
            Set<Path> outputPaths,
            Path inputJar,
            Path outputJar) throws IOException {
        if (!Files.isRegularFile(inputJar)) {
            throw new IOException("Input JAR does not exist: " + inputJar);
        }

        Path normalizedOutput = outputJar.toAbsolutePath().normalize();
        if (inputPaths.contains(normalizedOutput)) {
            throw new IOException("Output JAR cannot overwrite an input JAR: " + outputJar);
        }
        if (!outputPaths.add(normalizedOutput)) {
            throw new IOException("Output JAR path is used more than once: " + outputJar);
        }

        workItems.add(new JarWorkItem(inputJar, outputJar, readJar(inputJar)));
    }

    private static Map<String, ClassInfo> mergeClasses(List<JarWorkItem> workItems) {
        Map<String, ClassInfo> classes = new LinkedHashMap<>();
        for (JarWorkItem workItem : workItems) {
            for (ClassInfo info : workItem.jar().classes().values()) {
                classes.merge(info.name, info, (existing, newer) -> {
                    existing.mergeFrom(newer);
                    return existing;
                });
            }
        }
        return classes;
    }

    private static List<JarEntryData> mergeEntries(List<JarWorkItem> workItems) {
        List<JarEntryData> entries = new ArrayList<>();
        for (JarWorkItem workItem : workItems) {
            entries.addAll(workItem.jar().entries());
            entries.addAll(workItem.jar().nestedEntries());
        }
        return List.copyOf(entries);
    }

    private static List<ClassInfo> mergeMixinAnalysisClasses(
            List<JarWorkItem> workItems,
            List<ReadJar> compatibilityJars) {
        List<ClassInfo> classes = new ArrayList<>();
        for (JarWorkItem workItem : workItems) {
            classes.addAll(workItem.jar().mixinAnalysisClasses());
        }
        for (ReadJar compatibilityJar : compatibilityJars) {
            classes.addAll(compatibilityJar.mixinAnalysisClasses());
        }
        return List.copyOf(classes);
    }

    private static List<ClassInfo> mergeNestedDependencyClasses(List<JarWorkItem> workItems) {
        List<ClassInfo> classes = new ArrayList<>();
        for (JarWorkItem workItem : workItems) {
            classes.addAll(workItem.jar().nestedDependencyClasses());
        }
        return List.copyOf(classes);
    }

    private static void markExternalServiceProviders(List<JarEntryData> entries, Map<String, ClassInfo> classes) {
        for (JarEntryData entry : entries) {
            if (!entry.name().startsWith(SERVICES)) {
                continue;
            }

            String serviceName = entry.name().substring(SERVICES.length()).trim();
            if (serviceName.isEmpty() || classes.containsKey(serviceName.replace('.', '/'))) {
                continue;
            }

            String text = new String(entry.bytes(), StandardCharsets.UTF_8);
            for (String line : text.split("\\R")) {
                String providerName = serviceProviderClassName(line);
                if (providerName == null) {
                    continue;
                }
                ClassInfo provider = classes.get(providerName);
                if (provider != null) {
                    provider.externalServiceProvider = true;
                }
            }
        }
        markExternalServiceReachableClasses(entries, classes);
    }

    private static List<ServiceContract> findServiceContracts(List<JarEntryData> entries) {
        List<ServiceContract> contracts = new ArrayList<>();
        for (JarEntryData entry : entries) {
            if (!entry.name().startsWith(SERVICES)) {
                continue;
            }
            String serviceName = entry.name().substring(SERVICES.length()).trim();
            if (serviceName.isEmpty()) {
                continue;
            }
            String serviceInternalName = serviceName.replace('.', '/');
            String text = new String(entry.bytes(), StandardCharsets.UTF_8);
            for (String line : text.split("\\R")) {
                String providerName = serviceProviderClassName(line);
                if (providerName != null) {
                    contracts.add(new ServiceContract(serviceInternalName, providerName));
                }
            }
        }
        return List.copyOf(contracts);
    }

    private static void markNestedDependencyAncestors(
            Map<String, ClassInfo> classes,
            List<ClassInfo> nestedDependencyClasses) {
        if (nestedDependencyClasses.isEmpty()) {
            return;
        }

        Map<String, ClassInfo> nestedClasses = new HashMap<>();
        for (ClassInfo info : nestedDependencyClasses) {
            nestedClasses.putIfAbsent(info.name, info);
        }

        for (ClassInfo info : nestedDependencyClasses) {
            markDependencyAncestor(info.superName, classes, nestedClasses, new HashSet<>());
            for (String iface : info.interfaces) {
                markDependencyAncestor(iface, classes, nestedClasses, new HashSet<>());
            }
        }
    }

    private static void markDependencyAncestor(
            String internalName,
            Map<String, ClassInfo> classes,
            Map<String, ClassInfo> nestedClasses,
            Set<String> seen) {
        if (internalName == null || !seen.add(internalName)) {
            return;
        }

        ClassInfo known = classes.get(internalName);
        if (known != null) {
            markKnownDependencyAncestor(known, classes, new HashSet<>());
            return;
        }

        ClassInfo nested = nestedClasses.get(internalName);
        if (nested == null) {
            return;
        }
        markDependencyAncestor(nested.superName, classes, nestedClasses, seen);
        for (String iface : nested.interfaces) {
            markDependencyAncestor(iface, classes, nestedClasses, seen);
        }
    }

    private static void markKnownDependencyAncestor(
            ClassInfo info,
            Map<String, ClassInfo> classes,
            Set<String> seen) {
        if (info == null || !seen.add(info.name)) {
            return;
        }
        info.externalDependencyAncestor = true;
        markKnownDependencyAncestor(classes.get(info.superName), classes, seen);
        for (String iface : info.interfaces) {
            markKnownDependencyAncestor(classes.get(iface), classes, seen);
        }
    }

    private static Set<String> findMixinLocalVariableDebugKeepClasses(
            List<ClassInfo> mixinAnalysisClasses,
            Map<String, ClassInfo> classes) {
        Set<String> keep = new HashSet<>();
        for (ClassInfo info : mixinAnalysisClasses) {
            if (!info.mixinUsesLocalSugar) {
                continue;
            }
            for (String target : info.mixinTargets) {
                if (classes.containsKey(target)) {
                    keep.add(target);
                }
            }
        }
        return keep;
    }

    private static void markExternalServiceReachableClasses(List<JarEntryData> entries, Map<String, ClassInfo> classes) {
        Map<String, Set<String>> references = new HashMap<>();
        for (JarEntryData entry : entries) {
            if (!isClassEntry(entry.name())) {
                continue;
            }
            ClassReader reader = new ClassReader(entry.bytes());
            references.put(reader.getClassName(), collectClassReferences(entry.bytes()));
        }

        ArrayList<String> queue = new ArrayList<>();
        for (ClassInfo info : classes.values()) {
            if (info.externalServiceProvider) {
                info.externalServiceReachable = true;
                queue.add(info.name);
            }
        }

        for (int index = 0; index < queue.size(); index++) {
            String current = queue.get(index);
            for (String reference : references.getOrDefault(current, Set.of())) {
                ClassInfo referenced = classes.get(reference);
                if (referenced != null && !referenced.externalServiceReachable) {
                    referenced.externalServiceReachable = true;
                    queue.add(referenced.name);
                }
            }
        }
    }

    private static String serviceProviderClassName(String line) {
        int comment = line.indexOf('#');
        String value = (comment >= 0 ? line.substring(0, comment) : line).trim();
        return value.isEmpty() ? null : value.replace('.', '/');
    }

    private ReadJar readJar(Path inputJar) throws IOException {
        List<JarEntryData> entries = new ArrayList<>();
        Map<String, ClassInfo> classes = new LinkedHashMap<>();
        List<ClassInfo> mixinAnalysisClasses = new ArrayList<>();
        List<ClassInfo> nestedDependencyClasses = new ArrayList<>();
        List<JarEntryData> nestedEntries = new ArrayList<>();
        Manifest manifest = null;

        try (JarFile jar = new JarFile(inputJar.toFile())) {
            Enumeration<JarEntry> enumeration = jar.entries();
            while (enumeration.hasMoreElements()) {
                JarEntry entry = enumeration.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }

                byte[] bytes = jar.getInputStream(entry).readAllBytes();
                String name = entry.getName();
                entries.add(new JarEntryData(name, bytes, entry.getTime()));

                if (MANIFEST.equalsIgnoreCase(name)) {
                    manifest = new Manifest(new ByteArrayInputStream(bytes));
                }

                if (isClassEntry(name)) {
                    ClassInfo info = ClassInfo.read(bytes);
                    classes.merge(info.name, info, (existing, newer) -> {
                        existing.mergeFrom(newer);
                        return existing;
                    });
                    if (!info.mixinTargets.isEmpty()) {
                        mixinAnalysisClasses.add(info);
                    }
                } else if (isJarEntry(name)) {
                    nestedEntries.addAll(readNestedEntries(bytes));
                    List<ClassInfo> nestedClasses = readNestedClasses(bytes);
                    nestedDependencyClasses.addAll(nestedClasses);
                    for (ClassInfo info : nestedClasses) {
                        info.nestedJarClass = true;
                        classes.merge(info.name, info, (existing, newer) -> {
                            existing.mergeFrom(newer);
                            return existing;
                        });
                        if (!info.mixinTargets.isEmpty()) {
                            mixinAnalysisClasses.add(info);
                        }
                    }
                }
            }
        }

        return new ReadJar(
                entries,
                classes,
                List.copyOf(mixinAnalysisClasses),
                List.copyOf(nestedDependencyClasses),
                List.copyOf(nestedEntries),
                manifest);
    }

    private static List<ClassInfo> readNestedMixinAnalysisClasses(byte[] bytes) throws IOException {
        List<ClassInfo> mixinClasses = new ArrayList<>();
        for (ClassInfo info : readNestedClasses(bytes)) {
            if (!info.mixinTargets.isEmpty()) {
                mixinClasses.add(info);
            }
        }
        return mixinClasses;
    }

    private static List<ClassInfo> readNestedClasses(byte[] bytes) throws IOException {
        List<ClassInfo> classes = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }

                String name = entry.getName();
                byte[] entryBytes = in.readAllBytes();
                if (isClassEntry(name)) {
                    classes.add(ClassInfo.read(entryBytes));
                } else if (isJarEntry(name)) {
                    classes.addAll(readNestedClasses(entryBytes));
                }
            }
        }
        return classes;
    }

    private static List<JarEntryData> readNestedEntries(byte[] bytes) throws IOException {
        List<JarEntryData> entries = new ArrayList<>();
        readNestedEntries(bytes, entries);
        return List.copyOf(entries);
    }

    private static void readNestedEntries(byte[] bytes, List<JarEntryData> entries) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }

                byte[] entryBytes = in.readAllBytes();
                entries.add(new JarEntryData(entry.getName(), entryBytes, entry.getTime()));
                if (isJarEntry(entry.getName())) {
                    readNestedEntries(entryBytes, entries);
                }
            }
        }
    }

    private static ObfuscatorConfig withImplicitKeepPatterns(
            ObfuscatorConfig config,
            List<String> implicitKeepPatterns) {
        if (implicitKeepPatterns.isEmpty()) {
            return config;
        }

        List<String> keepPatterns = new ArrayList<>(config.keepPatterns());
        for (String pattern : implicitKeepPatterns) {
            if (!keepPatterns.contains(pattern)) {
                keepPatterns.add(pattern);
            }
        }

        return new ObfuscatorConfig(
                config.inputJar(),
                config.outputJar(),
                config.mappingFile(),
                config.auxiliaryInputJars(),
                config.compatibilityInputJars(),
                config.seed(),
                config.renameClasses(),
                config.renameMembers(),
                config.encryptStrings(),
                config.stripDebug(),
                config.renamePackages(),
                config.nameMode(),
                config.profile(),
                config.contractVerification(),
                config.conservativeMixinRules(),
                config.conservativeExternalRules(),
                config.packagePrefixRules(),
                config.automaticPackagePrefixes(),
                config.automaticPackagePrefixByClass(),
                List.copyOf(keepPatterns));
    }

    private static ObfuscatorConfig withImplicitMixinPackagePrefixRules(
            ObfuscatorConfig config,
            List<JarEntryData> entries) {
        if (!config.renamePackages() || config.conservativeMixinRules()) {
            return config;
        }

        List<PackagePrefixRule> rules = new ArrayList<>(config.packagePrefixRules());
        boolean changed = false;
        for (String packageName : findMixinRuntimePackagePrefixes(entries)) {
            if (isCoveredByExplicitPackagePrefixRule(packageName, rules)) {
                continue;
            }
            rules.add(PackagePrefixRule.keep(packageName));
            changed = true;
        }
        if (!changed) {
            return config;
        }

        return new ObfuscatorConfig(
                config.inputJar(),
                config.outputJar(),
                config.mappingFile(),
                config.auxiliaryInputJars(),
                config.compatibilityInputJars(),
                config.seed(),
                config.renameClasses(),
                config.renameMembers(),
                config.encryptStrings(),
                config.stripDebug(),
                config.renamePackages(),
                config.nameMode(),
                config.profile(),
                config.contractVerification(),
                config.conservativeMixinRules(),
                config.conservativeExternalRules(),
                List.copyOf(rules),
                config.automaticPackagePrefixes(),
                config.automaticPackagePrefixByClass(),
                config.keepPatterns());
    }

    private static ObfuscatorConfig withImplicitCallerPackageGuardPrefixRules(
            ObfuscatorConfig config,
            Map<String, ClassInfo> classes) {
        if (!config.renamePackages()) {
            return config;
        }

        List<PackagePrefixRule> rules = new ArrayList<>(config.packagePrefixRules());
        boolean changed = false;
        for (String packageName : findCallerPackageGuardPrefixes(classes)) {
            if (isCoveredByExplicitPackagePrefixRule(packageName, rules)) {
                continue;
            }
            rules.add(PackagePrefixRule.keep(packageName));
            changed = true;
        }
        if (!changed) {
            return config;
        }

        return new ObfuscatorConfig(
                config.inputJar(),
                config.outputJar(),
                config.mappingFile(),
                config.auxiliaryInputJars(),
                config.compatibilityInputJars(),
                config.seed(),
                config.renameClasses(),
                config.renameMembers(),
                config.encryptStrings(),
                config.stripDebug(),
                config.renamePackages(),
                config.nameMode(),
                config.profile(),
                config.contractVerification(),
                config.conservativeMixinRules(),
                config.conservativeExternalRules(),
                List.copyOf(rules),
                config.automaticPackagePrefixes(),
                config.automaticPackagePrefixByClass(),
                config.keepPatterns());
    }

    private static List<String> findCallerPackageGuardPrefixes(Map<String, ClassInfo> classes) {
        Set<String> prefixes = new LinkedHashSet<>();
        for (ClassInfo info : classes.values()) {
            for (String prefix : info.callerPackageGuardPrefixes) {
                if (containsClassInPackagePrefix(classes, prefix)) {
                    prefixes.add(prefix);
                }
            }
        }
        return List.copyOf(prefixes);
    }

    private static boolean containsClassInPackagePrefix(Map<String, ClassInfo> classes, String prefix) {
        for (String className : classes.keySet()) {
            String packageName = packageName(className);
            if (packageName.equals(prefix) || packageName.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    private static List<String> findMixinRuntimePackagePrefixes(List<JarEntryData> entries) {
        Set<String> packages = new LinkedHashSet<>();
        for (JarEntryData entry : entries) {
            if (!isMixinConfigEntry(entry.name())) {
                continue;
            }

            String text = new String(entry.bytes(), StandardCharsets.UTF_8);
            String packageName = jsonStringValue(text, "package");
            if (packageName != null && !packageName.isBlank()) {
                packages.add(packageName.trim().replace('.', '/'));
            }
            String plugin = jsonStringValue(text, "plugin");
            if (plugin != null && !plugin.isBlank()) {
                int dot = plugin.trim().lastIndexOf('.');
                if (dot > 0) {
                    packages.add(plugin.trim().substring(0, dot).replace('.', '/'));
                }
            }
        }
        return List.copyOf(packages);
    }

    private ObfuscatorConfig withAutomaticAuxiliaryPackagePrefixes(List<JarWorkItem> workItems) {
        if (!config.renamePackages()
                || (config.auxiliaryInputJars().isEmpty() && config.compatibilityInputJars().isEmpty())) {
            return config;
        }

        Map<Path, String> automaticPackagePrefixes = new LinkedHashMap<>();
        Map<String, String> automaticPackagePrefixByClass = new LinkedHashMap<>();
        Set<String> usedPrefixes = new HashSet<>();

        for (JarWorkItem workItem : workItems) {
            String targetPrefix = nextInputPackagePrefix(workItem.inputJar(), config.seed(), usedPrefixes);
            automaticPackagePrefixes.put(workItem.inputJar(), targetPrefix);
            List<String> classNames = new ArrayList<>(workItem.jar().classes().keySet());
            Collections.sort(classNames);
            for (String className : classNames) {
                String packageName = packageName(className);
                if (!isCoveredByExplicitPackagePrefixRule(packageName, config.packagePrefixRules())) {
                    automaticPackagePrefixByClass.putIfAbsent(className, targetPrefix);
                }
            }
        }

        return new ObfuscatorConfig(
                config.inputJar(),
                config.outputJar(),
                config.mappingFile(),
                config.auxiliaryInputJars(),
                config.compatibilityInputJars(),
                config.seed(),
                config.renameClasses(),
                config.renameMembers(),
                config.encryptStrings(),
                config.stripDebug(),
                config.renamePackages(),
                config.nameMode(),
                config.profile(),
                config.contractVerification(),
                config.conservativeMixinRules(),
                config.conservativeExternalRules(),
                config.packagePrefixRules(),
                automaticPackagePrefixes,
                automaticPackagePrefixByClass,
                config.keepPatterns());
    }

    private static String nextInputPackagePrefix(Path inputJar, long seed, Set<String> usedPrefixes) {
        long pathHash = inputJar.toAbsolutePath().normalize().toString().hashCode() & 0xffffffffL;
        long namespaceHash = (pathHash << 32) ^ seed ^ 0x6f62667573636174L;
        String base = "n" + Long.toUnsignedString(namespaceHash, 36);
        String candidate = base;
        int suffix = 1;
        while (!usedPrefixes.add(candidate)) {
            candidate = base + "x" + Integer.toUnsignedString(suffix++, 36);
        }
        return candidate;
    }

    private static Map<Path, String> runtimeStringClasses(
            List<JarWorkItem> workItems,
            MappingPlan plan,
            ObfuscatorConfig config) {
        if (!config.encryptStrings()) {
            return Map.of();
        }
        if (workItems.size() == 1) {
            JarWorkItem workItem = workItems.getFirst();
            String packageName = config.automaticPackagePrefixes().get(workItem.inputJar());
            if (packageName == null) {
                return Map.of(workItem.inputJar(), plan.runtimeStringClass());
            }
            Set<String> usedNames = new HashSet<>(plan.classMap().keySet());
            usedNames.addAll(plan.classMap().values());
            String runtimeClass = nextRuntimeStringClass(
                    new NameGenerator(config.nameMode()),
                    packageName,
                    usedNames);
            return Map.of(workItem.inputJar(), runtimeClass);
        }

        Map<Path, String> runtimeClasses = new LinkedHashMap<>();
        Set<String> usedNames = new HashSet<>(plan.classMap().keySet());
        usedNames.addAll(plan.classMap().values());
        Set<String> usedPrefixes = new HashSet<>(config.automaticPackagePrefixes().values());
        NameGenerator generator = new NameGenerator(config.nameMode());
        for (JarWorkItem workItem : workItems) {
            String packageName = config.automaticPackagePrefixes().get(workItem.inputJar());
            if (packageName == null) {
                packageName = nextAutomaticPackagePrefix(generator, usedPrefixes);
            }
            runtimeClasses.put(workItem.inputJar(), nextRuntimeStringClass(generator, packageName, usedNames));
        }
        return Map.copyOf(runtimeClasses);
    }

    private static String nextRuntimeStringClass(
            NameGenerator generator,
            String packageName,
            Set<String> usedNames) {
        for (int attempt = 0; attempt < 10_000; attempt++) {
            String candidate = packageName + "/" + generator.nextClassName();
            if (usedNames.add(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not create a unique runtime string helper name.");
    }

    private static List<String> runtimeStringHelperClasses(
            String runtimeStringClass,
            List<String> runtimeStringMethods) {
        List<String> helpers = new ArrayList<>(runtimeStringMethods.size());
        for (int i = 0; i < runtimeStringMethods.size(); i++) {
            helpers.add(i == 0 ? runtimeStringClass : runtimeStringClass + "$" + runtimeStringMethods.get(i));
        }
        return List.copyOf(helpers);
    }

    private static Map<String, String> packageOverridesForJar(ReadJar readJar, MappingPlan plan) throws IOException {
        Map<String, String> overrides = new LinkedHashMap<>();
        Set<String> changedPackages = new HashSet<>();
        List<String> classNames = new ArrayList<>(readJar.classes().keySet());
        Collections.sort(classNames);
        for (String className : classNames) {
            String packageName = packageName(className);
            if (packageName.isEmpty()) {
                continue;
            }

            String mappedClassName = plan.mapClass(className);
            String mappedPackageName = packageName(mappedClassName);
            boolean changed = !mappedClassName.equals(className);
            if (changed) {
                String existing = overrides.put(packageName, mappedPackageName);
                if (changedPackages.add(packageName)) {
                    continue;
                }
                if (existing != null && !existing.equals(mappedPackageName)) {
                    throw new IOException("Package " + packageName
                            + " maps to both " + existing + " and " + mappedPackageName
                            + " inside one output JAR. Use a package-prefix rule that covers the whole package.");
                }
            } else {
                overrides.putIfAbsent(packageName, mappedPackageName);
            }
        }
        return Map.copyOf(overrides);
    }

    private static void validateNoOutputPackageIntersections(List<JarWorkItem> workItems) throws IOException {
        if (workItems.size() < 2) {
            return;
        }

        Map<String, Path> firstOwner = new TreeMap<>();
        Map<String, Set<Path>> collisions = new TreeMap<>();
        for (JarWorkItem workItem : workItems) {
            for (String packageName : outputPackages(workItem.outputJar())) {
                Path existing = firstOwner.putIfAbsent(packageName, workItem.outputJar());
                if (existing != null && !existing.equals(workItem.outputJar())) {
                    Set<Path> owners = collisions.computeIfAbsent(packageName, ignored -> new TreeSet<>());
                    owners.add(existing);
                    owners.add(workItem.outputJar());
                }
            }
        }

        if (collisions.isEmpty()) {
            return;
        }

        StringBuilder message = new StringBuilder("Output JARs share packages after auxiliary obfuscation.");
        message.append(" JPMS will reject this. Collisions:");
        int shown = 0;
        for (Map.Entry<String, Set<Path>> entry : collisions.entrySet()) {
            if (shown++ >= 8) {
                message.append(" ...");
                break;
            }
            message.append(System.lineSeparator())
                    .append("  ")
                    .append(entry.getKey())
                    .append(" in ")
                    .append(entry.getValue());
        }
        throw new IOException(message.toString());
    }

    private static Set<String> outputPackages(Path jarPath) throws IOException {
        Set<String> packages = new TreeSet<>();
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String packageName = classPackageFromEntry(entry.getName());
                if (packageName != null) {
                    packages.add(packageName);
                }
            }
        }
        return packages;
    }

    private static String classPackageFromEntry(String name) {
        if (!isClassEntry(name)) {
            return null;
        }
        String prefix = classEntryPrefix(name);
        String className = name.substring(prefix.length(), name.length() - ".class".length());
        if (className.equals("module-info")) {
            return null;
        }
        int slash = className.lastIndexOf('/');
        return slash <= 0 ? null : className.substring(0, slash);
    }

    private TransformResult transformClass(
            byte[] input,
            PlanRemapper remapper,
            MappingPlan plan,
            Map<String, ClassInfo> classes,
            Random stringRandom,
            Random flattenRandom,
            NameTextRemapper textRemapper,
            List<String> runtimeStringClasses,
            GlobMatcher mixinNoTouchMatcher,
            Set<String> localVariableDebugKeepClasses,
            TransformRiskModel riskModel,
            TransformAudit audit) {
        ClassReader reader = new ClassReader(input);
        String className = reader.getClassName();
        ClassRisk classRisk = riskModel.classRisk(className);
        audit.recordClass(className, classRisk);
        if (mixinNoTouchMatcher.matches(className)) {
            return new TransformResult(input, 0, 0, 0);
        }

        ClassInfo classInfo = classes.get(className);
        MethodTransformPlan transformPlan = riskModel.planForClass(className, remapper, plan);
        for (MethodTransformDecision decision : transformPlan.decisions()) {
            audit.recordMethodPlan(decision);
        }
        boolean preserveMixinConstructors = classInfo != null && !classInfo.mixinTargets.isEmpty();
        boolean preserveLocalVariableDebug = localVariableDebugKeepClasses.contains(className);
        boolean preserveBridgeLineNumbers = classInfo != null && hasBridgeMethod(classInfo);
        boolean runConstantEncryption = transformPlan.hasAnyConstantEncryption();
        boolean runFrameComputingTransforms = (runConstantEncryption
                || transformPlan.hasAnyOpaqueBranch()
                || transformPlan.hasAnyFlattening())
                && canFlattenClass(input, classes);
        boolean runFlattening = runFrameComputingTransforms && transformPlan.hasAnyFlattening();
        int writerFlags = runFrameComputingTransforms
                ? ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS
                : ClassWriter.COMPUTE_MAXS;
        ClassWriter writer = runFrameComputingTransforms
                ? new SafeClassWriter(writerFlags, classes, plan)
                : new ClassWriter(writerFlags);
        ClassVisitor visitor = new BridgeMethodNormalizingClassVisitor(Opcodes.ASM9, writer);

        if (runFlattening) {
            visitor = new ControlFlowFlatteningClassVisitor(
                    Opcodes.ASM9,
                    visitor,
                    remapper.map(className),
                    transformPlan,
                    audit,
                    flattenRandom);
        }

        StringEncryptingClassVisitor stringVisitor = null;
        if (runConstantEncryption || transformPlan.hasAnyOpaqueBranch() || config.renameClasses()) {
            stringVisitor = new StringEncryptingClassVisitor(
                    Opcodes.ASM9,
                    visitor,
                    remapper.map(className),
                    transformPlan,
                    audit,
                    stringRandom,
                    runtimeStringClasses,
                    plan.runtimeStringMethods(),
                    plan.runtimeIntMethod(),
                    plan.runtimeBootstrapMethod(),
                    textRemapper,
                    preserveMixinConstructors,
                    runFrameComputingTransforms);
            visitor = stringVisitor;
        }

        visitor = new AnnotationKeepingClassRemapper(visitor, remapper);
        boolean customDebugStrip = config.stripDebug()
                && !preserveLocalVariableDebug
                && (preserveMixinConstructors || preserveBridgeLineNumbers);
        if (customDebugStrip) {
            visitor = new DebugStrippingClassVisitor(
                    Opcodes.ASM9,
                    visitor,
                    preserveMixinConstructors,
                    preserveBridgeLineNumbers);
        }
        int flags = config.stripDebug() && !preserveLocalVariableDebug && !customDebugStrip
                ? ClassReader.SKIP_DEBUG
                : 0;
        if (runConstantEncryption || transformPlan.hasAnyOpaqueBranch() || runFlattening) {
            flags |= ClassReader.EXPAND_FRAMES;
        }
        reader.accept(visitor, flags);
        byte[] output = writer.toByteArray();
        if (config.contractVerification() == ContractVerificationMode.ENFORCE) {
            BytecodeContractVerifier.verify(remapper.map(className), output);
        }
        return new TransformResult(
                output,
                stringVisitor == null ? 0 : stringVisitor.encryptedStrings(),
                stringVisitor == null ? 0 : stringVisitor.obfuscatedIntegers(),
                stringVisitor == null ? 0 : stringVisitor.opaqueBranches());
    }

    private static boolean hasBridgeMethod(ClassInfo info) {
        for (MemberInfo method : info.methods.values()) {
            if (method.isBridge()) {
                return true;
            }
        }
        return false;
    }

    private void writeOutputJar(
            Path outputJar,
            ReadJar readJar,
            Map<String, TransformResult> transformedClasses,
            Map<String, NestedTransformResult> transformedNestedJars,
            PlanRemapper remapper,
            MappingPlan plan,
            NameTextRemapper textRemapper,
            List<String> runtimeStringClasses) throws IOException {
        if (outputJar.getParent() != null) {
            Files.createDirectories(outputJar.getParent());
        }

        Set<String> written = new HashSet<>();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(outputJar))) {
            Manifest manifest = remapManifest(readJar.manifest(), plan);
            if (manifest != null) {
                writeEntry(out, written, MANIFEST, manifestBytes(manifest), System.currentTimeMillis());
            }

            for (JarEntryData entry : readJar.entries()) {
                String name = entry.name();
                if (MANIFEST.equalsIgnoreCase(name) || isSignatureFile(name) || isJarIndex(name)) {
                    continue;
                }

                if (isClassEntry(name)) {
                    TransformResult transformed = transformedClasses.get(name);
                    if (transformed == null) {
                        continue;
                    }
                    String outputName = classEntryPrefix(name)
                            + new ClassReader(transformed.bytes()).getClassName()
                            + ".class";
                    writeEntry(out, written, outputName, transformed.bytes(), entry.time());
                    continue;
                }

                if (name.startsWith(SERVICES)) {
                    ServiceFile service = remapServiceFile(name, entry.bytes(), plan);
                    writeEntry(out, written, service.name(), service.bytes(), entry.time());
                    continue;
                }

                if (isJarEntry(name)) {
                    NestedTransformResult transformed = transformedNestedJars.get(name);
                    if (transformed == null) {
                        throw new IOException("Missing nested JAR transformation: " + name);
                    }
                    writeEntry(out, written, name, transformed.bytes(), entry.time());
                    continue;
                }

                if (config.conservativeMixinRules() && isMixinResourceEntry(name)) {
                    writeEntry(out, written, name, entry.bytes(), entry.time());
                    continue;
                }

                writeEntry(out, written, name, remapResourceEntry(name, entry.bytes(), remapper, textRemapper), entry.time());
            }

            if (config.encryptStrings()) {
                for (int i = 0; i < runtimeStringClasses.size(); i++) {
                    String runtimeClass = runtimeStringClasses.get(i);
                    writeEntry(
                            out,
                            written,
                            runtimeClass + ".class",
                            RuntimeStringCipherFactory.create(
                                    runtimeClass,
                                    plan.runtimeStringMethods().get(i),
                                    plan.runtimeIntMethod(),
                                    plan.runtimeBootstrapMethod(),
                                    i),
                            System.currentTimeMillis());
                }
            }
        }
    }

    private Manifest remapManifest(Manifest original, MappingPlan plan) {
        if (original == null) {
            return null;
        }

        Manifest copy = new Manifest(original);
        Attributes attributes = copy.getMainAttributes();
        remapManifestClass(attributes, "Main-Class", plan);
        remapManifestClass(attributes, "Launcher-Agent-Class", plan);
        remapManifestClass(attributes, "Premain-Class", plan);
        remapManifestClass(attributes, "Agent-Class", plan);
        return copy;
    }

    private static void remapManifestClass(Attributes attributes, String key, MappingPlan plan) {
        String value = attributes.getValue(key);
        if (value != null && !value.isBlank()) {
            attributes.putValue(key, plan.mapBinaryClassName(value.trim()));
        }
    }

    private static byte[] manifestBytes(Manifest manifest) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        manifest.write(bytes);
        return bytes.toByteArray();
    }

    private static ServiceFile remapServiceFile(String name, byte[] bytes, MappingPlan plan) {
        String serviceName = name.substring(SERVICES.length());
        String mappedServiceName = plan.mapBinaryClassName(serviceName);
        String text = new String(bytes, StandardCharsets.UTF_8);
        String[] lines = text.split("\\R", -1);
        StringBuilder out = new StringBuilder(text.length());

        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append(System.lineSeparator());
            }
            out.append(remapServiceLine(lines[i], plan));
        }

        return new ServiceFile(SERVICES + mappedServiceName, out.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String remapServiceLine(String line, MappingPlan plan) {
        int comment = line.indexOf('#');
        String left = comment >= 0 ? line.substring(0, comment) : line;
        String right = comment >= 0 ? line.substring(comment) : "";
        String trimmed = left.trim();
        if (trimmed.isEmpty()) {
            return line;
        }

        int start = left.indexOf(trimmed);
        String prefix = left.substring(0, start);
        String suffix = left.substring(start + trimmed.length());
        return prefix + plan.mapBinaryClassName(trimmed) + suffix + right;
    }

    private NestedTransformResult transformNestedJar(
            byte[] bytes,
            PlanRemapper remapper,
            MappingPlan plan,
            Map<String, ClassInfo> classes,
            Random stringRandom,
            Random flattenRandom,
            NameTextRemapper textRemapper,
            List<String> runtimeStringClasses,
            GlobMatcher mixinNoTouchMatcher,
            Set<String> localVariableDebugKeepClasses,
            TransformRiskModel riskModel,
            TransformAudit audit) throws IOException {
        boolean changed = false;
        Set<String> written = new HashSet<>();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(bytes.length);
        int encryptedStrings = 0;
        int obfuscatedIntegers = 0;
        int opaqueBranches = 0;
        List<String> nestedRuntimeStringClasses = List.of();

        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes));
             ZipOutputStream out = new ZipOutputStream(buffer)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }

                String name = entry.getName();
                if (isSignatureFile(name) || isJarIndex(name)) {
                    changed = true;
                    continue;
                }

                byte[] entryBytes = in.readAllBytes();
                byte[] outputBytes = entryBytes;
                String outputName = name;

                if (isClassEntry(name)) {
                    TransformResult transformed = transformClass(
                            entryBytes,
                            remapper,
                            plan,
                            classes,
                            stringRandom,
                            flattenRandom,
                            textRemapper,
                            nestedRuntimeStringClasses,
                            mixinNoTouchMatcher,
                            localVariableDebugKeepClasses,
                            riskModel,
                            audit);
                    outputBytes = transformed.bytes();
                    outputName = classEntryPrefix(name)
                            + new ClassReader(outputBytes).getClassName()
                            + ".class";
                    encryptedStrings += transformed.encryptedStrings();
                    obfuscatedIntegers += transformed.obfuscatedIntegers();
                    opaqueBranches += transformed.opaqueBranches();
                } else if (name.startsWith(SERVICES)) {
                    ServiceFile service = remapServiceFile(name, entryBytes, plan);
                    outputName = service.name();
                    outputBytes = service.bytes();
                } else if (isJarEntry(name)) {
                    NestedTransformResult transformed = transformNestedJar(
                            entryBytes,
                            remapper,
                            plan,
                            classes,
                            stringRandom,
                            flattenRandom,
                            textRemapper,
                            runtimeStringClasses,
                            mixinNoTouchMatcher,
                            localVariableDebugKeepClasses,
                            riskModel,
                            audit);
                    outputBytes = transformed.bytes();
                    encryptedStrings += transformed.encryptedStrings();
                    obfuscatedIntegers += transformed.obfuscatedIntegers();
                    opaqueBranches += transformed.opaqueBranches();
                } else {
                    outputBytes = remapResourceEntry(name, entryBytes, remapper, textRemapper);
                }

                if (!outputName.equals(name) || outputBytes != entryBytes) {
                    changed = true;
                }
                writeZipEntry(out, written, outputName, outputBytes, entry.getTime());
            }

        }

        byte[] output = changed ? buffer.toByteArray() : bytes;
        return new NestedTransformResult(output, encryptedStrings, obfuscatedIntegers, opaqueBranches);
    }

    private static boolean canFlattenClass(byte[] bytes, Map<String, ClassInfo> classes) {
        ClassReader reader = new ClassReader(bytes);
        ClassInfo info = classes.get(reader.getClassName());
        if (info != null && info.kotlinMetadata) {
            return false;
        }

        boolean[] unsafe = {false};
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access,
                    String name,
                    String descriptor,
                    String signature,
                    String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        unsafe[0] |= isExternalApplicationOwner(type, classes);
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                        unsafe[0] |= isExternalApplicationOwner(owner, classes);
                        unsafe[0] |= hasExternalApplicationDescriptor(descriptor, classes);
                    }

                    @Override
                    public void visitMethodInsn(
                            int opcode,
                            String owner,
                            String name,
                            String descriptor,
                            boolean isInterface) {
                        unsafe[0] |= isReflectiveLookup(owner, name);
                        unsafe[0] |= isExternalApplicationOwner(owner, classes);
                        unsafe[0] |= hasExternalApplicationMethodDescriptor(descriptor, classes);
                    }

                    @Override
                    public void visitInvokeDynamicInsn(
                            String name,
                            String descriptor,
                            Handle bootstrapMethodHandle,
                            Object... bootstrapMethodArguments) {
                        unsafe[0] |= hasExternalApplicationMethodDescriptor(descriptor, classes);
                        unsafe[0] |= isExternalApplicationOwner(bootstrapMethodHandle.getOwner(), classes);
                        for (Object argument : bootstrapMethodArguments) {
                            if (argument instanceof Handle handle) {
                                unsafe[0] |= isExternalApplicationOwner(handle.getOwner(), classes);
                                unsafe[0] |= hasExternalApplicationMethodDescriptor(handle.getDesc(), classes);
                            } else if (argument instanceof Type type) {
                                unsafe[0] |= hasExternalApplicationType(type, classes);
                            }
                        }
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Type type) {
                            unsafe[0] |= hasExternalApplicationType(type, classes);
                        }
                    }

                    @Override
                    public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
                        unsafe[0] |= hasExternalApplicationDescriptor(descriptor, classes);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return !unsafe[0];
    }

    private static boolean isReflectiveLookup(String owner, String name) {
        return owner != null
                && (owner.startsWith("java/lang/reflect/")
                || ("java/lang/Class".equals(owner) && (name.equals("forName")
                || name.equals("getField")
                || name.equals("getDeclaredField")
                || name.equals("getMethod")
                || name.equals("getDeclaredMethod")
                || name.equals("getConstructor")
                || name.equals("getDeclaredConstructor")))
                || ("java/lang/ClassLoader".equals(owner) && name.equals("loadClass"))
                || owner.startsWith("java/lang/invoke/MethodHandles"));
    }

    private static boolean isExternalApplicationOwner(String owner, Map<String, ClassInfo> classes) {
        if (owner == null || owner.isEmpty() || owner.charAt(0) == '[' || classes.containsKey(owner)) {
            return false;
        }
        return !isJdkOwner(owner);
    }

    private static boolean hasExternalApplicationDescriptor(String descriptor, Map<String, ClassInfo> classes) {
        if (descriptor == null || descriptor.isEmpty()) {
            return false;
        }
        try {
            return hasExternalApplicationType(Type.getType(descriptor), classes);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean hasExternalApplicationMethodDescriptor(String descriptor, Map<String, ClassInfo> classes) {
        if (descriptor == null || descriptor.isEmpty()) {
            return false;
        }
        try {
            if (hasExternalApplicationType(Type.getReturnType(descriptor), classes)) {
                return true;
            }
            for (Type argument : Type.getArgumentTypes(descriptor)) {
                if (hasExternalApplicationType(argument, classes)) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean hasExternalApplicationType(Type type, Map<String, ClassInfo> classes) {
        if (type == null) {
            return false;
        }
        return switch (type.getSort()) {
            case Type.ARRAY -> hasExternalApplicationType(type.getElementType(), classes);
            case Type.OBJECT -> isExternalApplicationOwner(type.getInternalName(), classes);
            case Type.METHOD -> hasExternalApplicationMethodDescriptor(type.getDescriptor(), classes);
            default -> false;
        };
    }

    private static boolean isJdkOwner(String owner) {
        return owner.startsWith("java/")
                || owner.startsWith("javax/")
                || owner.startsWith("jdk/")
                || owner.startsWith("sun/");
    }

    private static byte[] remapTextResource(String name, byte[] bytes, NameTextRemapper textRemapper) {
        if (!isTextResource(name) || !textRemapper.containsOriginalName(bytes)) {
            return bytes;
        }

        String text = new String(bytes, StandardCharsets.UTF_8);
        String remapped = textRemapper.remap(text);
        if (remapped.equals(text)) {
            return bytes;
        }
        return remapped.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] remapResourceEntry(
            String name,
            byte[] bytes,
            PlanRemapper remapper,
            NameTextRemapper textRemapper) {
        if (isMixinRefmapEntry(name)) {
            return MixinRefmapRemapper.remap(bytes, remapper);
        }
        if (isMixinConfigEntry(name)) {
            return remapMixinJsonResource(bytes, remapper, textRemapper);
        }
        return remapTextResource(name, bytes, textRemapper);
    }

    private static byte[] remapMixinJsonResource(
            byte[] bytes,
            PlanRemapper remapper,
            NameTextRemapper textRemapper) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        String remapped = remapMixinJsonConfigShape(text, remapper);
        remapped = remapMixinJsonStringLiterals(remapped, remapper);
        if (textRemapper.containsOriginalName(remapped.getBytes(StandardCharsets.UTF_8))) {
            remapped = textRemapper.remap(remapped);
        }
        return remapped.equals(text) ? bytes : remapped.getBytes(StandardCharsets.UTF_8);
    }

    private static String remapMixinJsonConfigShape(String text, PlanRemapper remapper) {
        String packageName = jsonStringValue(text, "package");
        String mappedPackageName = mapMixinJsonPackageName(packageName, remapper);
        if (mappedPackageName != null && mappedPackageName.equals(packageName)) {
            String inferredPackageName = inferMappedMixinJsonPackageName(text, packageName, remapper);
            if (inferredPackageName != null) {
                mappedPackageName = inferredPackageName;
            }
        }
        String remapped = remapMixinJsonClassArray(text, "mixins", packageName, mappedPackageName, remapper);
        remapped = remapMixinJsonClassArray(remapped, "client", packageName, mappedPackageName, remapper);
        remapped = remapMixinJsonClassArray(remapped, "server", packageName, mappedPackageName, remapper);
        if (mappedPackageName != null && !mappedPackageName.equals(packageName)) {
            remapped = remapJsonStringValue(remapped, "package", mappedPackageName);
        }
        return remapped;
    }

    private static String mapMixinJsonPackageName(String packageName, PlanRemapper remapper) {
        if (packageName == null || packageName.isBlank()) {
            return packageName;
        }

        String internalPackage = packageName.trim().replace('.', '/');
        String mapped = remapper.mapPackageName(internalPackage);
        return mapped.equals(internalPackage) ? packageName : mapped.replace('/', '.');
    }

    private static String inferMappedMixinJsonPackageName(
            String text,
            String packageName,
            PlanRemapper remapper) {
        if (packageName == null || packageName.isBlank()) {
            return null;
        }

        List<String> mappedPackages = new ArrayList<>();
        for (String key : List.of("mixins", "client", "server")) {
            Matcher arrayMatcher = Pattern
                    .compile("(\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[)(.*?)(\\])", Pattern.DOTALL)
                    .matcher(text);
            while (arrayMatcher.find()) {
                Matcher valueMatcher = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"")
                        .matcher(arrayMatcher.group(2));
                while (valueMatcher.find()) {
                    String value = unescapeJsonString(valueMatcher.group(1));
                    String original = mixinJsonBinaryClassName(value, packageName);
                    if (original == null) {
                        return null;
                    }
                    String mapped = remapper.mapMixinClassString(original).replace('/', '.');
                    if (mapped.equals(original)) {
                        return null;
                    }
                    int dot = mapped.lastIndexOf('.');
                    if (dot <= 0) {
                        return null;
                    }
                    mappedPackages.add(mapped.substring(0, dot));
                }
            }
        }

        if (mappedPackages.isEmpty()) {
            return null;
        }

        String common = mappedPackages.getFirst();
        for (int i = 1; i < mappedPackages.size(); i++) {
            common = commonBinaryPackagePrefix(common, mappedPackages.get(i));
            if (common == null) {
                return null;
            }
        }
        return common;
    }

    private static String mixinJsonBinaryClassName(String value, String packageName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String candidate = value.trim().replace('/', '.');
        String packagePrefix = packageName.trim() + ".";
        return candidate.startsWith(packagePrefix) ? candidate : packagePrefix + candidate;
    }

    private static String commonBinaryPackagePrefix(String left, String right) {
        String[] leftParts = left.split("\\.");
        String[] rightParts = right.split("\\.");
        int length = Math.min(leftParts.length, rightParts.length);
        int matched = 0;
        while (matched < length && leftParts[matched].equals(rightParts[matched])) {
            matched++;
        }
        return matched == 0 ? null : String.join(".", java.util.Arrays.copyOf(leftParts, matched));
    }

    private static String remapMixinJsonClassArray(
            String text,
            String key,
            String packageName,
            String mappedPackageName,
            PlanRemapper remapper) {
        Matcher arrayMatcher = Pattern
                .compile("(\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[)(.*?)(\\])", Pattern.DOTALL)
                .matcher(text);
        StringBuffer out = new StringBuffer(text.length());
        while (arrayMatcher.find()) {
            String array = arrayMatcher.group(2);
            String mappedArray = remapMixinJsonClassArrayValues(array, packageName, mappedPackageName, remapper);
            arrayMatcher.appendReplacement(
                    out,
                    Matcher.quoteReplacement(arrayMatcher.group(1) + mappedArray + arrayMatcher.group(3)));
        }
        arrayMatcher.appendTail(out);
        return out.toString();
    }

    private static String remapMixinJsonClassArrayValues(
            String array,
            String packageName,
            String mappedPackageName,
            PlanRemapper remapper) {
        Matcher valueMatcher = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"").matcher(array);
        StringBuffer out = new StringBuffer(array.length());
        while (valueMatcher.find()) {
            String value = unescapeJsonString(valueMatcher.group(1));
            String mapped = remapMixinJsonClassName(value, packageName, mappedPackageName, remapper);
            if (mapped.equals(value)) {
                valueMatcher.appendReplacement(out, Matcher.quoteReplacement(valueMatcher.group(0)));
            } else {
                valueMatcher.appendReplacement(out, Matcher.quoteReplacement("\"" + escapeJsonString(mapped) + "\""));
            }
        }
        valueMatcher.appendTail(out);
        return out.toString();
    }

    private static String remapMixinJsonClassName(
            String value,
            String packageName,
            String mappedPackageName,
            PlanRemapper remapper) {
        if (value == null || value.isBlank()) {
            return value;
        }

        String candidate = value.trim();
        if (candidate.indexOf('/') >= 0) {
            return remapper.mapMixinClassString(candidate);
        }

        String binaryName = candidate;
        if (packageName != null && !packageName.isBlank()) {
            String packagePrefix = packageName.trim() + ".";
            if (!binaryName.startsWith(packagePrefix)) {
                binaryName = packagePrefix + binaryName;
            }
        }

        String mappedBinaryName = remapper.mapMixinClassString(binaryName);
        if (mappedBinaryName.equals(binaryName)) {
            return value;
        }

        if (mappedPackageName != null && !mappedPackageName.isBlank()) {
            String mappedPackagePrefix = mappedPackageName.trim() + ".";
            if (mappedBinaryName.startsWith(mappedPackagePrefix)) {
                return mappedBinaryName.substring(mappedPackagePrefix.length());
            }
        }
        return mappedBinaryName;
    }

    private static String remapJsonStringValue(String text, String key, String value) {
        Matcher matcher = Pattern
                .compile("(\"" + Pattern.quote(key) + "\"\\s*:\\s*)\"((?:\\\\.|[^\"\\\\])*)\"")
                .matcher(text);
        StringBuffer out = new StringBuffer(text.length());
        while (matcher.find()) {
            matcher.appendReplacement(
                    out,
                    Matcher.quoteReplacement(matcher.group(1) + "\"" + escapeJsonString(value) + "\""));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String remapMixinJsonStringLiterals(String text, PlanRemapper remapper) {
        Matcher matcher = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"").matcher(text);
        StringBuffer out = new StringBuffer(text.length());
        while (matcher.find()) {
            String value = unescapeJsonString(matcher.group(1));
            String mapped = remapper.mapMixinJsonString(value);
            if (mapped.equals(value)) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
            } else {
                matcher.appendReplacement(out, Matcher.quoteReplacement("\"" + escapeJsonString(mapped) + "\""));
            }
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static List<String> findImplicitKeepPatterns(
            List<JarEntryData> entries,
            Map<String, ClassInfo> classes,
            List<ClassInfo> mixinAnalysisClasses,
            boolean conservativeMixinRules,
        List<String> noTouchPatterns,
        List<String> mixinCodePatterns) {
        Set<String> keep = new LinkedHashSet<>(CONSERVATIVE_MIXIN_BASE_KEEP_PATTERNS);
        keep.addAll(findMixinTargetKeepPatterns(mixinAnalysisClasses, classes));
        keep.addAll(findPluginSensitiveMixinKeepPatterns(entries, classes));
        if (conservativeMixinRules) {
            keep.addAll(mixinCodePatterns);
            keep.addAll(noTouchPatterns);
            addConservativeMixinKeepPatterns(keep, entries, classes, noTouchPatterns);
        }
        return List.copyOf(keep);
    }

    private static List<String> findPluginSensitiveMixinKeepPatterns(
            List<JarEntryData> entries,
            Map<String, ClassInfo> classes) {
        Map<String, byte[]> classBytes = classBytesByInternalName(entries);
        Set<String> keep = new LinkedHashSet<>();

        for (JarEntryData entry : entries) {
            if (!isMixinConfigEntry(entry.name())) {
                continue;
            }

            String text = new String(entry.bytes(), StandardCharsets.UTF_8);
            String plugin = jsonStringValue(text, "plugin");
            if (plugin == null || plugin.isBlank()) {
                continue;
            }

            Set<String> pluginPrefixes = collectPluginMixinNamePrefixes(
                    plugin.trim().replace('.', '/'),
                    classes,
                    classBytes);
            if (pluginPrefixes.isEmpty()) {
                continue;
            }

            for (String mixinClass : parseMixinConfigClassNames(text)) {
                if (!classes.containsKey(mixinClass)) {
                    continue;
                }
                for (String prefix : pluginPrefixes) {
                    if (mixinNameMatchesPrefix(mixinClass, prefix)) {
                        addKnownInternalClass(keep, classes, mixinClass);
                        break;
                    }
                }
            }
        }

        return List.copyOf(keep);
    }

    private static Map<String, byte[]> classBytesByInternalName(List<JarEntryData> entries) {
        Map<String, byte[]> byName = new HashMap<>();
        for (JarEntryData entry : entries) {
            if (!isClassEntry(entry.name())) {
                continue;
            }
            ClassReader reader = new ClassReader(entry.bytes());
            byName.putIfAbsent(reader.getClassName(), entry.bytes());
        }
        return byName;
    }

    private static Set<String> collectPluginMixinNamePrefixes(
            String pluginClass,
            Map<String, ClassInfo> classes,
            Map<String, byte[]> classBytes) {
        Set<String> prefixes = new LinkedHashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(pluginClass);

        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!seen.add(current)) {
                continue;
            }

            byte[] bytes = classBytes.get(current);
            if (bytes != null) {
                for (String constant : collectStringConstants(bytes)) {
                    String prefix = normalizeMixinNamePrefix(constant);
                    if (prefix != null) {
                        prefixes.add(prefix);
                    }
                }
            }

            ClassInfo info = classes.get(current);
            if (info == null) {
                continue;
            }
            if (info.superName != null && classes.containsKey(info.superName)) {
                queue.addLast(info.superName);
            }
            for (String iface : info.interfaces) {
                if (classes.containsKey(iface)) {
                    queue.addLast(iface);
                }
            }
        }

        return prefixes;
    }

    private static List<String> collectStringConstants(byte[] bytes) {
        Set<String> constants = new LinkedHashSet<>();
        ClassReader reader = new ClassReader(bytes);
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public FieldVisitor visitField(
                    int access,
                    String name,
                    String descriptor,
                    String signature,
                    Object value) {
                if (value instanceof String text) {
                    constants.add(text);
                }
                return null;
            }

            @Override
            public MethodVisitor visitMethod(
                    int access,
                    String name,
                    String descriptor,
                    String signature,
                    String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof String text) {
                            constants.add(text);
                        }
                    }

                    @Override
                    public void visitInvokeDynamicInsn(
                            String name,
                            String descriptor,
                            Handle bootstrapMethodHandle,
                            Object... bootstrapMethodArguments) {
                        for (Object argument : bootstrapMethodArguments) {
                            if (argument instanceof String text) {
                                constants.add(text);
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return List.copyOf(constants);
    }

    private static String normalizeMixinNamePrefix(String value) {
        String text = value.trim();
        if (text.isEmpty()) {
            return null;
        }

        if ((text.startsWith("L") || text.startsWith("[")) && text.endsWith(";")) {
            try {
                Type type = Type.getType(text);
                while (type.getSort() == Type.ARRAY) {
                    type = type.getElementType();
                }
                if (type.getSort() != Type.OBJECT) {
                    return null;
                }
                text = type.getInternalName();
            } catch (RuntimeException ignored) {
                return null;
            }
        } else {
            text = text.replace('\\', '/').replace('.', '/');
        }

        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        if (!isValidInternalNamePrefix(text)) {
            return null;
        }

        String lower = text.toLowerCase(Locale.ROOT);
        if (!hasMixinPathSegment(lower)) {
            return null;
        }
        return text;
    }

    private static boolean isValidInternalNamePrefix(String value) {
        if (value.isEmpty()
                || value.startsWith("/")
                || value.endsWith("/")
                || value.contains("//")) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c == '/'
                    || c == '$'
                    || c == '_'
                    || Character.isLetterOrDigit(c))) {
                return false;
            }
        }
        return value.indexOf('/') >= 0;
    }

    private static boolean hasMixinPathSegment(String value) {
        for (String part : value.split("/")) {
            if (part.equals("mixin") || part.equals("mixins")) {
                return true;
            }
        }
        return false;
    }

    private static boolean mixinNameMatchesPrefix(String internalName, String prefix) {
        return internalName.equals(prefix)
                || internalName.startsWith(prefix + "/")
                || internalName.startsWith(prefix + "$");
    }

    private static List<String> parseMixinConfigClassNames(String text) {
        String packageName = jsonStringValue(text, "package");
        Set<String> names = new LinkedHashSet<>();
        for (String simpleName : jsonStringArrayValues(text, "mixins")) {
            addMixinConfigClassName(names, packageName, simpleName);
        }
        for (String simpleName : jsonStringArrayValues(text, "client")) {
            addMixinConfigClassName(names, packageName, simpleName);
        }
        for (String simpleName : jsonStringArrayValues(text, "server")) {
            addMixinConfigClassName(names, packageName, simpleName);
        }
        return List.copyOf(names);
    }

    private static void addMixinConfigClassName(Set<String> names, String packageName, String value) {
        if (value == null || value.isBlank()) {
            return;
        }

        String candidate = value.trim();
        if (candidate.indexOf('/') < 0 && packageName != null && !packageName.isBlank()) {
            String packagePrefix = packageName.trim() + ".";
            if (!candidate.startsWith(packagePrefix)) {
                candidate = packagePrefix + candidate;
            }
        }
        names.add(candidate.replace('.', '/'));
    }

    private static List<String> parseMixinKeepPatterns(byte[] bytes, Map<String, ClassInfo> classes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        String packageName = jsonStringValue(text, "package");
        Set<String> keep = new LinkedHashSet<>();

        for (String simpleName : jsonStringArrayValues(text, "mixins")) {
            addMixinTarget(keep, classes, packageName, simpleName);
        }
        for (String simpleName : jsonStringArrayValues(text, "client")) {
            addMixinTarget(keep, classes, packageName, simpleName);
        }
        for (String simpleName : jsonStringArrayValues(text, "server")) {
            addMixinTarget(keep, classes, packageName, simpleName);
        }

        String plugin = jsonStringValue(text, "plugin");
        if (plugin != null && !plugin.isBlank()) {
            addKnownClass(keep, classes, plugin.trim());
        }

        return List.copyOf(keep);
    }

    private static void addMixinTarget(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            String packageName,
            String simpleName) {
        if (simpleName == null || simpleName.isBlank()) {
            return;
        }

        String candidate = simpleName.trim();
        if (packageName != null && !packageName.isBlank()) {
            String packagePrefix = packageName.trim() + ".";
            if (!candidate.startsWith(packagePrefix)) {
                candidate = packagePrefix + candidate;
            }
        }
        if (!candidate.contains(".") && packageName != null && !packageName.isBlank()) {
            candidate = packageName + "." + candidate;
        }
        addKnownClass(keep, classes, candidate);
    }

    private static void addKnownClass(Set<String> keep, Map<String, ClassInfo> classes, String binaryName) {
        addKnownInternalClass(keep, classes, binaryName.replace('.', '/'));
    }

    private static void addKnownInternalClass(Set<String> keep, Map<String, ClassInfo> classes, String internalName) {
        if (classes.containsKey(internalName)) {
            keep.add(internalName);
            keep.add(internalName + "$*");
        }
    }

    private static List<String> findConservativeMixinNoTouchPatterns(
            List<JarEntryData> entries,
            Map<String, ClassInfo> classes) {
        Set<String> keep = new LinkedHashSet<>(findMixinCodePatterns(entries, classes));
        return List.copyOf(keep);
    }

    private static List<String> findMixinCodePatterns(
            List<JarEntryData> entries,
            Map<String, ClassInfo> classes) {
        Set<String> keep = new LinkedHashSet<>(CONSERVATIVE_MIXIN_BASE_KEEP_PATTERNS);
        for (JarEntryData entry : entries) {
            if (isMixinConfigEntry(entry.name())) {
                keep.addAll(parseMixinKeepPatterns(entry.bytes(), classes));
            }
        }
        for (ClassInfo info : classes.values()) {
            if (!info.mixinTargets.isEmpty()) {
                addKnownInternalClass(keep, classes, info.name);
            }
        }
        return List.copyOf(keep);
    }

    private static List<String> findMixinTargetKeepPatterns(
            List<ClassInfo> mixinAnalysisClasses,
            Map<String, ClassInfo> classes) {
        Set<String> keep = new LinkedHashSet<>();
        for (ClassInfo info : mixinAnalysisClasses) {
            if (info.mixinTargets.isEmpty()) {
                continue;
            }

            for (String target : info.mixinTargets) {
                addKnownInternalClass(keep, classes, target);
            }
            addMixinMethodSelectorKeepPatterns(keep, classes, info.mixinTargets, info.mixinMethodSelectors);
            addMixinMethodSelectorKeepPatterns(keep, classes, info.mixinTargets, info.mixinInvokerSelectors);
            addMixinFieldSelectorKeepPatterns(keep, classes, info.mixinTargets, info.mixinAccessorSelectors);
            addMixinMemberReferenceKeepPatterns(keep, classes, info.mixinMemberReferences);
            addMixinMethodSelectorKeepPatterns(keep, classes, info.mixinTargets, info.mixinNoRemapMethodSelectors);
            addMixinMethodSelectorKeepPatterns(keep, classes, info.mixinTargets, info.mixinNoRemapInvokerSelectors);
            addMixinFieldSelectorKeepPatterns(keep, classes, info.mixinTargets, info.mixinNoRemapAccessorSelectors);
            addMixinMemberReferenceKeepPatterns(keep, classes, info.mixinNoRemapMemberReferences);
        }
        return List.copyOf(keep);
    }

    private static List<String> findCompatibilityReferenceKeepPatterns(
            List<ReadJar> compatibilityJars,
            Map<String, ClassInfo> classes) {
        Set<String> keep = new LinkedHashSet<>();
        for (ReadJar compatibilityJar : compatibilityJars) {
            for (ClassInfo info : compatibilityJar.classes().values()) {
                addCompatibilityReferences(keep, classes, info);
            }
            for (ClassInfo info : compatibilityJar.nestedDependencyClasses()) {
                addCompatibilityReferences(keep, classes, info);
            }
        }
        return List.copyOf(keep);
    }

    private static void addCompatibilityReferences(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            ClassInfo info) {
        for (String reference : info.classReferences) {
            addKnownInternalClass(keep, classes, reference);
        }
        for (String reference : info.reflectiveClassReferences) {
            addKnownInternalClass(keep, classes, reference);
        }
    }

    private static void addMixinMethodSelectorKeepPatterns(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            List<String> targets,
            List<String> selectors) {
        for (String selector : selectors) {
            if (addMixinMemberReferenceKeepPatterns(keep, classes, selector)) {
                continue;
            }

            int descStart = selector.indexOf('(');
            if (descStart > 0) {
                for (String target : targets) {
                    addKnownInternalClass(keep, classes, target);
                }
                addMethodDescriptorKeepPatterns(keep, classes, selector.substring(descStart));
            } else if (isBareSelectorName(selector)) {
                for (String target : targets) {
                    addKnownInternalClass(keep, classes, target);
                }
            }
        }
    }

    private static void addMixinFieldSelectorKeepPatterns(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            List<String> targets,
            List<String> selectors) {
        for (String selector : selectors) {
            if (addMixinMemberReferenceKeepPatterns(keep, classes, selector)) {
                continue;
            }
            if (isBareSelectorName(selector)) {
                for (String target : targets) {
                    addKnownInternalClass(keep, classes, target);
                }
            }
        }
    }

    private static void addMixinMemberReferenceKeepPatterns(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            List<String> references) {
        for (String reference : references) {
            addMixinMemberReferenceKeepPatterns(keep, classes, reference);
        }
    }

    private static boolean addMixinMemberReferenceKeepPatterns(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            String reference) {
        if (!reference.startsWith("L")) {
            return false;
        }

        int ownerEnd = reference.indexOf(';');
        if (ownerEnd <= 1 || ownerEnd + 1 >= reference.length()) {
            return false;
        }

        addKnownInternalClass(keep, classes, reference.substring(1, ownerEnd));
        String member = reference.substring(ownerEnd + 1);
        int methodDescStart = member.indexOf('(');
        if (methodDescStart > 0) {
            addMethodDescriptorKeepPatterns(keep, classes, member.substring(methodDescStart));
            return true;
        }

        int fieldDescStart = member.indexOf(':');
        if (fieldDescStart > 0 && fieldDescStart + 1 < member.length()) {
            addFieldDescriptorKeepPatterns(keep, classes, member.substring(fieldDescStart + 1));
            return true;
        }

        return false;
    }

    private static void addMethodDescriptorKeepPatterns(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            String descriptor) {
        try {
            addTypeKeepPattern(keep, classes, Type.getReturnType(descriptor));
            for (Type argument : Type.getArgumentTypes(descriptor)) {
                addTypeKeepPattern(keep, classes, argument);
            }
        } catch (RuntimeException ignored) {
            // Annotation selectors are best-effort; malformed descriptors are ignored.
        }
    }

    private static void addFieldDescriptorKeepPatterns(
            Set<String> keep,
            Map<String, ClassInfo> classes,
            String descriptor) {
        try {
            addTypeKeepPattern(keep, classes, Type.getType(descriptor));
        } catch (RuntimeException ignored) {
            // Annotation selectors are best-effort; malformed descriptors are ignored.
        }
    }

    private static void addTypeKeepPattern(Set<String> keep, Map<String, ClassInfo> classes, Type type) {
        if (type.getSort() == Type.ARRAY) {
            addTypeKeepPattern(keep, classes, type.getElementType());
        } else if (type.getSort() == Type.OBJECT) {
            addKnownInternalClass(keep, classes, type.getInternalName());
        } else if (type.getSort() == Type.METHOD) {
            addMethodDescriptorKeepPatterns(keep, classes, type.getDescriptor());
        }
    }

    private static boolean isBareSelectorName(String value) {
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

    private static void addConservativeMixinKeepPatterns(
            Set<String> keep,
            List<JarEntryData> entries,
            Map<String, ClassInfo> classes,
            List<String> noTouchPatterns) {
        for (ClassInfo info : classes.values()) {
            if (info.mixinTargets.isEmpty()) {
                continue;
            }

            addKnownInternalClass(keep, classes, info.name);
            for (String target : info.mixinTargets) {
                addKnownInternalClass(keep, classes, target);
            }
        }

        GlobMatcher noTouchMatcher = new GlobMatcher(noTouchPatterns);
        for (JarEntryData entry : entries) {
            if (!isClassEntry(entry.name())) {
                continue;
            }
            ClassReader reader = new ClassReader(entry.bytes());
            if (!noTouchMatcher.matches(reader.getClassName())) {
                continue;
            }
            for (String reference : collectClassReferences(entry.bytes())) {
                addKnownInternalClass(keep, classes, reference);
            }
        }
    }

    private static Set<String> collectClassReferences(byte[] bytes) {
        Set<String> references = new LinkedHashSet<>();
        ClassReader reader = new ClassReader(bytes);
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version,
                    int access,
                    String name,
                    String signature,
                    String superName,
                    String[] interfaces) {
                addInternalName(references, superName);
                addInternalNames(references, interfaces);
                addSignatureReferences(references, signature);
            }

            @Override
            public void visitOuterClass(String owner, String name, String descriptor) {
                addInternalName(references, owner);
                addMethodDescriptorReferences(references, descriptor);
            }

            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public AnnotationVisitor visitTypeAnnotation(
                    int typeRef,
                    TypePath typePath,
                    String descriptor,
                    boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public void visitNestHost(String nestHost) {
                addInternalName(references, nestHost);
            }

            @Override
            public void visitNestMember(String nestMember) {
                addInternalName(references, nestMember);
            }

            @Override
            public void visitPermittedSubclass(String permittedSubclass) {
                addInternalName(references, permittedSubclass);
            }

            @Override
            public void visitInnerClass(String name, String outerName, String innerName, int access) {
                addInternalName(references, name);
                addInternalName(references, outerName);
            }

            @Override
            public RecordComponentVisitor visitRecordComponent(String name, String descriptor, String signature) {
                addDescriptorReferences(references, descriptor);
                addSignatureReferences(references, signature);
                return new RecordComponentVisitor(Opcodes.ASM9) {
                    @Override
                    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        addDescriptorReferences(references, descriptor);
                        return annotationReferenceCollector(references);
                    }

                    @Override
                    public AnnotationVisitor visitTypeAnnotation(
                            int typeRef,
                            TypePath typePath,
                            String descriptor,
                            boolean visible) {
                        addDescriptorReferences(references, descriptor);
                        return annotationReferenceCollector(references);
                    }
                };
            }

            @Override
            public FieldVisitor visitField(
                    int access,
                    String name,
                    String descriptor,
                    String signature,
                    Object value) {
                addDescriptorReferences(references, descriptor);
                addSignatureReferences(references, signature);
                addConstantReferences(references, value);
                return new FieldVisitor(Opcodes.ASM9) {
                    @Override
                    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        addDescriptorReferences(references, descriptor);
                        return annotationReferenceCollector(references);
                    }

                    @Override
                    public AnnotationVisitor visitTypeAnnotation(
                            int typeRef,
                            TypePath typePath,
                            String descriptor,
                            boolean visible) {
                        addDescriptorReferences(references, descriptor);
                        return annotationReferenceCollector(references);
                    }
                };
            }

            @Override
            public MethodVisitor visitMethod(
                    int access,
                    String name,
                    String descriptor,
                    String signature,
                    String[] exceptions) {
                addMethodDescriptorReferences(references, descriptor);
                addSignatureReferences(references, signature);
                addInternalNames(references, exceptions);
                return methodReferenceCollector(references);
            }
        }, 0);
        return references;
    }

    private static MethodVisitor methodReferenceCollector(Set<String> references) {
        return new MethodVisitor(Opcodes.ASM9) {
            @Override
            public AnnotationVisitor visitAnnotationDefault() {
                return annotationReferenceCollector(references);
            }

            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public AnnotationVisitor visitTypeAnnotation(
                    int typeRef,
                    TypePath typePath,
                    String descriptor,
                    boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public void visitTypeInsn(int opcode, String type) {
                addInternalName(references, type);
            }

            @Override
            public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                addInternalName(references, owner);
                addDescriptorReferences(references, descriptor);
            }

            @Override
            public void visitMethodInsn(
                    int opcode,
                    String owner,
                    String name,
                    String descriptor,
                    boolean isInterface) {
                addInternalName(references, owner);
                addMethodDescriptorReferences(references, descriptor);
            }

            @Override
            public void visitInvokeDynamicInsn(
                    String name,
                    String descriptor,
                    Handle bootstrapMethodHandle,
                    Object... bootstrapMethodArguments) {
                addMethodDescriptorReferences(references, descriptor);
                addHandleReferences(references, bootstrapMethodHandle);
                for (Object argument : bootstrapMethodArguments) {
                    addConstantReferences(references, argument);
                }
            }

            @Override
            public void visitLdcInsn(Object value) {
                addConstantReferences(references, value);
            }

            @Override
            public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
                addDescriptorReferences(references, descriptor);
            }

            @Override
            public void visitTryCatchBlock(org.objectweb.asm.Label start, org.objectweb.asm.Label end, org.objectweb.asm.Label handler, String type) {
                addInternalName(references, type);
            }

            @Override
            public AnnotationVisitor visitInsnAnnotation(
                    int typeRef,
                    TypePath typePath,
                    String descriptor,
                    boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public AnnotationVisitor visitTryCatchAnnotation(
                    int typeRef,
                    TypePath typePath,
                    String descriptor,
                    boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public void visitLocalVariable(
                    String name,
                    String descriptor,
                    String signature,
                    org.objectweb.asm.Label start,
                    org.objectweb.asm.Label end,
                    int index) {
                addDescriptorReferences(references, descriptor);
                addSignatureReferences(references, signature);
            }

            @Override
            public AnnotationVisitor visitLocalVariableAnnotation(
                    int typeRef,
                    TypePath typePath,
                    org.objectweb.asm.Label[] start,
                    org.objectweb.asm.Label[] end,
                    int[] index,
                    String descriptor,
                    boolean visible) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }
        };
    }

    private static AnnotationVisitor annotationReferenceCollector(Set<String> references) {
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override
            public void visit(String name, Object value) {
                addConstantReferences(references, value);
            }

            @Override
            public void visitEnum(String name, String descriptor, String value) {
                addDescriptorReferences(references, descriptor);
            }

            @Override
            public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                addDescriptorReferences(references, descriptor);
                return annotationReferenceCollector(references);
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                return annotationReferenceCollector(references);
            }
        };
    }

    private static void addConstantReferences(Set<String> references, Object value) {
        if (value instanceof Type type) {
            addTypeReferences(references, type);
        } else if (value instanceof Handle handle) {
            addHandleReferences(references, handle);
        } else if (value instanceof String text) {
            addStringReferences(references, text);
        }
    }

    private static void addHandleReferences(Set<String> references, Handle handle) {
        if (handle == null) {
            return;
        }
        addInternalName(references, handle.getOwner());
        addMethodDescriptorReferences(references, handle.getDesc());
    }

    private static void addStringReferences(Set<String> references, String text) {
        Matcher matcher = Pattern.compile("L([^;]+);").matcher(text);
        while (matcher.find()) {
            addInternalName(references, matcher.group(1));
        }
    }

    private static void addDescriptorReferences(Set<String> references, String descriptor) {
        if (descriptor == null || descriptor.isEmpty()) {
            return;
        }
        try {
            addTypeReferences(references, Type.getType(descriptor));
        } catch (RuntimeException ignored) {
            addStringReferences(references, descriptor);
        }
    }

    private static void addMethodDescriptorReferences(Set<String> references, String descriptor) {
        if (descriptor == null || descriptor.isEmpty()) {
            return;
        }
        try {
            addTypeReferences(references, Type.getReturnType(descriptor));
            for (Type type : Type.getArgumentTypes(descriptor)) {
                addTypeReferences(references, type);
            }
        } catch (RuntimeException ignored) {
            addStringReferences(references, descriptor);
        }
    }

    private static void addTypeReferences(Set<String> references, Type type) {
        if (type == null) {
            return;
        }
        if (type.getSort() == Type.ARRAY) {
            addTypeReferences(references, type.getElementType());
        } else if (type.getSort() == Type.OBJECT) {
            addInternalName(references, type.getInternalName());
        } else if (type.getSort() == Type.METHOD) {
            addTypeReferences(references, type.getReturnType());
            for (Type argument : type.getArgumentTypes()) {
                addTypeReferences(references, argument);
            }
        }
    }

    private static void addSignatureReferences(Set<String> references, String signature) {
        if (signature == null || signature.isEmpty()) {
            return;
        }
        Matcher matcher = Pattern.compile("L([^;<]+)").matcher(signature);
        while (matcher.find()) {
            addInternalName(references, matcher.group(1));
        }
    }

    private static void addInternalNames(Set<String> references, String[] names) {
        if (names == null) {
            return;
        }
        for (String name : names) {
            addInternalName(references, name);
        }
    }

    private static void addInternalName(Set<String> references, String internalName) {
        if (internalName == null || internalName.isEmpty()) {
            return;
        }
        if (internalName.charAt(0) == '[') {
            addDescriptorReferences(references, internalName);
            return;
        }
        references.add(internalName);
    }

    private static String jsonStringValue(String text, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(text);
        if (!matcher.find()) {
            return null;
        }
        return unescapeJsonString(matcher.group(1));
    }

    private static List<String> jsonStringArrayValues(String text, String key) {
        Matcher arrayMatcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[(.*?)\\]", Pattern.DOTALL).matcher(text);
        if (!arrayMatcher.find()) {
            return List.of();
        }

        String array = arrayMatcher.group(1);
        Matcher valueMatcher = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"").matcher(array);
        List<String> values = new ArrayList<>();
        while (valueMatcher.find()) {
            values.add(unescapeJsonString(valueMatcher.group(1)));
        }
        return values;
    }

    private static String unescapeJsonString(String value) {
        StringBuilder out = new StringBuilder(value.length());
        boolean escape = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (escape) {
                switch (c) {
                    case '"', '\\', '/' -> out.append(c);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (i + 4 < value.length()) {
                            String hex = value.substring(i + 1, i + 5);
                            try {
                                out.append((char) Integer.parseInt(hex, 16));
                                i += 4;
                            } catch (NumberFormatException ignored) {
                                out.append('u').append(hex);
                                i += 4;
                            }
                        } else {
                            out.append('u');
                        }
                    }
                    default -> out.append(c);
                }
                escape = false;
            } else if (c == '\\') {
                escape = true;
            } else {
                out.append(c);
            }
        }
        if (escape) {
            out.append('\\');
        }
        return out.toString();
    }

    private static String escapeJsonString(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private static boolean isMixinConfigEntry(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        String fileName = lower;
        int slash = fileName.lastIndexOf('/');
        if (slash >= 0) {
            fileName = fileName.substring(slash + 1);
        }
        return fileName.endsWith(".json")
                && (fileName.startsWith("mixins")
                || fileName.endsWith(".mixins.json")
                || fileName.contains(".mixin."));
    }

    private static boolean isMixinResourceEntry(String name) {
        return isMixinConfigEntry(name) || isMixinRefmapEntry(name);
    }

    private static boolean isMixinRefmapEntry(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        String fileName = lower;
        int slash = fileName.lastIndexOf('/');
        if (slash >= 0) {
            fileName = fileName.substring(slash + 1);
        }
        return fileName.endsWith(".refmap.json") || fileName.contains("refmap");
    }

    private static void writeEntry(
            JarOutputStream out,
            Set<String> written,
            String name,
            byte[] bytes,
            long time) throws IOException {
        String normalized = name.replace('\\', '/');
        if (!written.add(normalized)) {
            return;
        }
        JarEntry entry = new JarEntry(normalized);
        if (time > 0) {
            entry.setTime(time);
        }
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }

    private static void writeZipEntry(
            ZipOutputStream out,
            Set<String> written,
            String name,
            byte[] bytes,
            long time) throws IOException {
        String normalized = name.replace('\\', '/');
        if (!written.add(normalized)) {
            return;
        }
        ZipEntry entry = new ZipEntry(normalized);
        if (time > 0) {
            entry.setTime(time);
        }
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }

    private static boolean isClassEntry(String name) {
        return name.endsWith(".class");
    }

    private static boolean isJarEntry(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    private static boolean isTextResource(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".json")
                || lower.endsWith(".toml")
                || lower.endsWith(".properties")
                || lower.endsWith(".cfg")
                || lower.endsWith(".accesswidener")
                || lower.endsWith(".mcmeta")
                || lower.endsWith(".txt");
    }

    private static String classEntryPrefix(String name) {
        if (!name.startsWith("META-INF/versions/")) {
            return "";
        }

        int versionStart = "META-INF/versions/".length();
        int versionEnd = name.indexOf('/', versionStart);
        if (versionEnd < 0) {
            return "";
        }
        return name.substring(0, versionEnd + 1);
    }

    private static boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.startsWith("META-INF/")
                && upper.indexOf('/', "META-INF/".length()) < 0
                && (upper.endsWith(".SF")
                || upper.endsWith(".RSA")
                || upper.endsWith(".DSA")
                || upper.endsWith(".EC"));
    }

    private static boolean isJarIndex(String name) {
        return name.equalsIgnoreCase("META-INF/INDEX.LIST");
    }

    private static String nextAutomaticPackagePrefix(NameGenerator generator, Set<String> usedPrefixes) {
        String candidate;
        do {
            candidate = generator.nextPackageName() + "/" + generator.nextPackageName();
        } while (!usedPrefixes.add(candidate));
        return candidate;
    }

    private static boolean isCoveredByExplicitPackagePrefixRule(
            String packageName,
            List<PackagePrefixRule> rules) {
        if (packageName.isEmpty()) {
            return false;
        }
        for (PackagePrefixRule rule : rules) {
            if (rule.matches(packageName)) {
                return true;
            }
        }
        return false;
    }

    private static String packageName(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? "" : internalName.substring(0, slash);
    }

    private record JarEntryData(String name, byte[] bytes, long time) {
    }

    private record JarWorkItem(Path inputJar, Path outputJar, ReadJar jar) {
    }

    private record ReadJar(
            List<JarEntryData> entries,
            Map<String, ClassInfo> classes,
            List<ClassInfo> mixinAnalysisClasses,
            List<ClassInfo> nestedDependencyClasses,
            List<JarEntryData> nestedEntries,
            Manifest manifest) {
    }

    private record TransformResult(byte[] bytes, int encryptedStrings, int obfuscatedIntegers, int opaqueBranches) {
    }

    private record NestedTransformResult(byte[] bytes, int encryptedStrings, int obfuscatedIntegers, int opaqueBranches) {
    }

    private record ServiceFile(String name, byte[] bytes) {
    }
}
