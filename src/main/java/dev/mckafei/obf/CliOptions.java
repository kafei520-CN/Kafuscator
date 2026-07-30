package dev.mckafei.obf;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class CliOptions {
    private CliOptions() {
    }

    static ObfuscatorConfig parse(String[] args) {
        if (args.length == 0) {
            throw new UsageException("Missing arguments.");
        }

        Path input = null;
        Path output = null;
        Path map = null;
        long seed = 0x4b41465553434cL;
        boolean renameClasses = true;
        boolean renameMembers = true;
        boolean encryptStrings = true;
        boolean stripDebug = true;
        boolean renamePackages = false;
        NameMode nameMode = NameMode.MOJIBAKE;
        boolean conservativeMixinRules = false;
        boolean conservativeExternalRules = false;
        List<PackagePrefixRule> packagePrefixRules = new ArrayList<>();
        List<String> keepPatterns = new ArrayList<>();
        List<Path> auxiliaryInputJars = new ArrayList<>();

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "-h", "--help" -> {
                    System.out.println(usage());
                    System.exit(0);
                }
                case "-i", "--input" -> input = Path.of(requireValue(args, ++i, arg));
                case "-o", "--output" -> output = Path.of(requireValue(args, ++i, arg));
                case "--aux" -> auxiliaryInputJars.add(Path.of(requireValue(args, ++i, arg)));
                case "--map" -> map = Path.of(requireValue(args, ++i, arg));
                case "--seed" -> seed = parseSeed(requireValue(args, ++i, arg));
                case "--keep" -> keepPatterns.add(requireValue(args, ++i, arg));
                case "--keep-package-prefix" -> packagePrefixRules.add(PackagePrefixRule.keep(requireValue(args, ++i, arg)));
                case "--redirect-package-prefix" -> packagePrefixRules.add(parsePackagePrefixRedirect(requireValue(args, ++i, arg)));
                case "--rename-packages" -> renamePackages = true;
                case "--no-class-rename" -> renameClasses = false;
                case "--no-member-rename" -> renameMembers = false;
                case "--no-string-encryption" -> encryptStrings = false;
                case "--keep-debug" -> stripDebug = false;
                case "--name-mode" -> nameMode = NameMode.parse(requireValue(args, ++i, arg));
                case "--mixin-conservative" -> conservativeMixinRules = true;
                case "--external-conservative" -> conservativeExternalRules = true;
                default -> throw new UsageException("Unknown argument: " + arg);
            }
        }

        if (input == null) {
            throw new UsageException("Missing -i/--input.");
        }
        if (output == null) {
            throw new UsageException("Missing -o/--output.");
        }
        if (!Files.isRegularFile(input)) {
            throw new UsageException("Input JAR does not exist: " + input);
        }
        for (Path auxiliary : auxiliaryInputJars) {
            if (!Files.isRegularFile(auxiliary)) {
                throw new UsageException("Auxiliary JAR does not exist: " + auxiliary);
            }
        }
        if (map == null) {
            map = Main.defaultMappingPath(output);
        }

        return new ObfuscatorConfig(
                input,
                output,
                map,
                List.copyOf(auxiliaryInputJars),
                seed,
                renameClasses,
                renameMembers,
                encryptStrings,
                stripDebug,
                renamePackages,
                nameMode,
                conservativeMixinRules,
                conservativeExternalRules,
                List.copyOf(packagePrefixRules),
                Map.of(),
                Map.of(),
                List.copyOf(keepPatterns));
    }

    static String usage() {
        return """
                %s - Java JAR obfuscator
                GUI:
                  java -jar build/kafuscator.jar
                  java -jar build/kafuscator.jar --gui

                CLI:
                  java -jar build/kafuscator.jar -i input.jar -o output.jar [options]

                Options:
                  -i, --input <jar>              input JAR
                  -o, --output <jar>             output JAR
                  --aux <jar>                    auxiliary JAR, repeatable; shares mapping and auto package prefixes
                  --map <file>                   mapping file
                  --seed <long>                  fixed random seed
                  --keep <glob>                  keep class/package glob, repeatable
                  --keep-package-prefix <pkg>    keep a package prefix when package renaming is enabled
                  --redirect-package-prefix <a=b> redirect a package prefix when package renaming is enabled
                  --rename-packages              rename packages too; automatically enabled when --aux is used
                  --no-class-rename              disable class renaming
                  --no-member-rename             disable field/method renaming
                  --no-string-encryption         disable string encryption
                  --keep-debug                   keep debug metadata
                  --name-mode <mojibake|ascii>   generated name style
                  --mixin-conservative           enable conservative Mixin rules
                  --external-conservative        enable conservative external-inheritance rules
                  -h, --help                     show help
                """.formatted(BuildInfo.displayName());
    }

    private static String requireValue(String[] args, int index, String option) {
        if (index >= args.length || args[index].startsWith("-")) {
            throw new UsageException(option + " requires a value.");
        }
        return args[index];
    }

    private static long parseSeed(String value) {
        try {
            if (value.toLowerCase(Locale.ROOT).startsWith("0x")) {
                return Long.parseUnsignedLong(value.substring(2), 16);
            }
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new UsageException("Invalid --seed value: " + value);
        }
    }

    private static PackagePrefixRule parsePackagePrefixRedirect(String value) {
        int separator = value.indexOf('=');
        if (separator < 0) {
            separator = value.indexOf("->");
        }
        if (separator < 0) {
            throw new UsageException("--redirect-package-prefix requires from=to.");
        }

        int separatorLength = value.startsWith("->", separator) ? 2 : 1;
        String source = value.substring(0, separator).trim();
        String target = value.substring(separator + separatorLength).trim();
        try {
            return PackagePrefixRule.redirect(source, target);
        } catch (IllegalArgumentException ex) {
            throw new UsageException("Invalid --redirect-package-prefix value: " + ex.getMessage());
        }
    }
}
