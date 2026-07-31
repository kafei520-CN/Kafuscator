package dev.mckafei.obf;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            ObfuscatorGui.launch();
            return;
        }
        if (args[0].equals("--gui")) {
            ObfuscatorGui.launch(guiFileArgs(args, 1));
            return;
        }
        if (looksLikeFileDrop(args)) {
            ObfuscatorGui.launch(guiFileArgs(args, 0));
            return;
        }

        try {
            ObfuscatorConfig config = CliOptions.parse(args);
            ObfuscationResult result = new JarObfuscator(config).run();
            System.out.println("版本：  " + BuildInfo.displayVersion());
            System.out.println("输入：  " + config.inputJar());
            for (Path auxiliaryInput : config.auxiliaryInputJars()) {
                System.out.println("附属输入：" + auxiliaryInput);
                System.out.println("附属输出：" + Main.defaultOutputPath(auxiliaryInput));
            }
            System.out.println("输出：  " + config.outputJar());
            System.out.println("映射：  " + config.mappingFile());
            System.out.println("Profile: " + config.profile().cliName());
            System.out.println("Contract verification: " + config.contractVerification().cliName());
            System.out.println("外部保守规则：" + (config.conservativeExternalRules() ? "启用" : "关闭"));
            for (PackagePrefixRule rule : config.packagePrefixRules()) {
                System.out.println("包名前缀：" + rule.sourcePrefix() + " -> " + rule.targetPrefix());
            }
            System.out.println("已混淆类：    " + result.renamedClasses());
            System.out.println("已混淆字段：  " + result.renamedFields());
            System.out.println("已混淆方法：  " + result.renamedMethods());
            System.out.println("已加密字符串：" + result.encryptedStrings());
            System.out.println("已混淆整数：  " + result.obfuscatedIntegers());
            System.out.println("已插入假分支：" + result.opaqueBranches());
            System.out.println("Risk classes: green=" + result.greenClasses()
                    + ", yellow=" + result.yellowClasses()
                    + ", red=" + result.redClasses());
            System.out.println("Risk methods: green=" + result.greenMethods()
                    + ", yellow=" + result.yellowMethods()
                    + ", red=" + result.redMethods());
        } catch (UsageException ex) {
            System.err.println(ex.getMessage());
            System.err.println();
            System.err.println(CliOptions.usage());
            System.exit(2);
        } catch (Exception ex) {
            System.err.println("混淆失败：" + ex.getMessage());
            ex.printStackTrace(System.err);
            System.exit(1);
        }
    }

    static Path defaultMappingPath(Path outputJar) {
        String fileName = outputJar.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        Path parent = outputJar.getParent();
        Path mapping = Path.of(base + ".map.txt");
        return parent == null ? mapping : parent.resolve(mapping);
    }

    static Path defaultOutputPath(Path inputJar) {
        String base = baseNameForOutput(inputJar);
        Path parent = inputJar.getParent();
        Path output = Path.of(base + "-obf.jar");
        return parent == null ? output : parent.resolve(output);
    }

    static String baseNameForOutput(Path inputJar) {
        String fileName = inputJar.getFileName().toString();
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (lowerName.endsWith(".jar.disabled")) {
            return fileName.substring(0, fileName.length() - ".jar.disabled".length());
        }
        if (lowerName.endsWith(".jar")) {
            return fileName.substring(0, fileName.length() - ".jar".length());
        }

        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static List<Path> guiFileArgs(String[] args, int startIndex) {
        List<Path> paths = new ArrayList<>();
        for (int i = startIndex; i < args.length; i++) {
            paths.add(Path.of(args[i]));
        }
        return paths;
    }

    private static boolean looksLikeFileDrop(String[] args) {
        if (args.length == 0) {
            return false;
        }
        for (String arg : args) {
            if (arg.startsWith("-") || !isSupportedDropFileName(arg)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSupportedDropFileName(String value) {
        try {
            Path fileName = Path.of(value).getFileName();
            if (fileName == null) {
                return false;
            }
            String name = fileName.toString().toLowerCase(Locale.ROOT);
            return name.endsWith(".jar")
                    || name.endsWith(".jar.disabled")
                    || name.endsWith(".map")
                    || name.endsWith(".map.txt")
                    || name.endsWith(".txt");
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
