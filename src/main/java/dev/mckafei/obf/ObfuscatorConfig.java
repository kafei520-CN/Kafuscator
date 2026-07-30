package dev.mckafei.obf;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

record ObfuscatorConfig(
        Path inputJar,
        Path outputJar,
        Path mappingFile,
        List<Path> auxiliaryInputJars,
        long seed,
        boolean renameClasses,
        boolean renameMembers,
        boolean encryptStrings,
        boolean stripDebug,
        boolean renamePackages,
        NameMode nameMode,
        boolean conservativeMixinRules,
        boolean conservativeExternalRules,
        List<PackagePrefixRule> packagePrefixRules,
        Map<Path, String> automaticPackagePrefixes,
        Map<String, String> automaticPackagePrefixByClass,
        List<String> keepPatterns) {
    ObfuscatorConfig {
        auxiliaryInputJars = List.copyOf(auxiliaryInputJars == null ? List.of() : auxiliaryInputJars);
        renamePackages = renamePackages || !auxiliaryInputJars.isEmpty();
        packagePrefixRules = List.copyOf(packagePrefixRules == null ? List.of() : packagePrefixRules);
        automaticPackagePrefixes = Map.copyOf(automaticPackagePrefixes == null ? Map.of() : automaticPackagePrefixes);
        automaticPackagePrefixByClass = Map.copyOf(automaticPackagePrefixByClass == null
                ? Map.of()
                : automaticPackagePrefixByClass);
        keepPatterns = List.copyOf(keepPatterns == null ? List.of() : keepPatterns);
    }

    List<Path> allInputJars() {
        List<Path> paths = new ArrayList<>(1 + auxiliaryInputJars.size());
        paths.add(inputJar);
        paths.addAll(auxiliaryInputJars);
        return List.copyOf(paths);
    }
}
