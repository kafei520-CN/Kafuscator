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
        List<Path> compatibilityInputJars,
        long seed,
        boolean renameClasses,
        boolean renameMembers,
        boolean encryptStrings,
        boolean stripDebug,
        boolean renamePackages,
        NameMode nameMode,
        ObfuscationProfile profile,
        ContractVerificationMode contractVerification,
        boolean conservativeMixinRules,
        boolean conservativeExternalRules,
        List<PackagePrefixRule> packagePrefixRules,
        Map<Path, String> automaticPackagePrefixes,
        Map<String, String> automaticPackagePrefixByClass,
        List<String> keepPatterns) {
    ObfuscatorConfig {
        auxiliaryInputJars = List.copyOf(auxiliaryInputJars == null ? List.of() : auxiliaryInputJars);
        compatibilityInputJars = List.copyOf(compatibilityInputJars == null ? List.of() : compatibilityInputJars);
        renamePackages = renamePackages || !auxiliaryInputJars.isEmpty() || !compatibilityInputJars.isEmpty();
        packagePrefixRules = List.copyOf(packagePrefixRules == null ? List.of() : packagePrefixRules);
        automaticPackagePrefixes = Map.copyOf(automaticPackagePrefixes == null ? Map.of() : automaticPackagePrefixes);
        automaticPackagePrefixByClass = Map.copyOf(automaticPackagePrefixByClass == null
                ? Map.of()
                : automaticPackagePrefixByClass);
        keepPatterns = List.copyOf(keepPatterns == null ? List.of() : keepPatterns);
        profile = profile == null ? ObfuscationProfile.CUSTOM : profile;
        contractVerification = contractVerification == null
                ? ContractVerificationMode.defaultFor(profile)
                : contractVerification;
        if (profile != ObfuscationProfile.CUSTOM) {
            conservativeExternalRules = true;
        }
    }

    List<Path> allInputJars() {
        List<Path> paths = new ArrayList<>(1 + auxiliaryInputJars.size());
        paths.add(inputJar);
        paths.addAll(auxiliaryInputJars);
        return List.copyOf(paths);
    }

    List<Path> allSourceJars() {
        List<Path> paths = new ArrayList<>(1 + auxiliaryInputJars.size() + compatibilityInputJars.size());
        paths.add(inputJar);
        paths.addAll(auxiliaryInputJars);
        paths.addAll(compatibilityInputJars);
        return List.copyOf(paths);
    }
}
