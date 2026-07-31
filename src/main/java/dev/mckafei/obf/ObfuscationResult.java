package dev.mckafei.obf;

record ObfuscationResult(
        int renamedClasses,
        int renamedFields,
        int renamedMethods,
        int encryptedStrings,
        int obfuscatedIntegers,
        int opaqueBranches,
        int greenClasses,
        int yellowClasses,
        int redClasses,
        int greenMethods,
        int yellowMethods,
        int redMethods) {
}
