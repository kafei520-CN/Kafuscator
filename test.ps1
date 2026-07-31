$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
& (Join-Path $root "build.ps1")

function Resolve-JdkTool($name) {
    if ($env:JAVA_HOME) {
        $candidate = Join-Path $env:JAVA_HOME "bin\$name.exe"
        if (Test-Path -LiteralPath $candidate) {
            return $candidate
        }
    }

    $cmd = Get-Command $name -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }

    throw "Could not find $name. Install a JDK or set JAVA_HOME."
}

function IndexOfBytes($haystack, $needle) {
    if ($needle.Length -eq 0 -or $haystack.Length -lt $needle.Length) {
        return -1
    }
    for ($i = 0; $i -le $haystack.Length - $needle.Length; $i++) {
        $ok = $true
        for ($j = 0; $j -lt $needle.Length; $j++) {
            if ($haystack[$i + $j] -ne $needle[$j]) {
                $ok = $false
                break
            }
        }
        if ($ok) {
            return $i
        }
    }
    return -1
}

$javac = Resolve-JdkTool "javac"
$javap = Resolve-JdkTool "javap"
$jar = Resolve-JdkTool "jar"
$java = Resolve-JdkTool "java"

$bridgeProbeSourceRoot = Join-Path $root "build\bridge-probe-src"
$bridgeProbeBuild = Join-Path $root "build\bridge-probe-classes"
if (Test-Path -LiteralPath $bridgeProbeSourceRoot) {
    Remove-Item -LiteralPath $bridgeProbeSourceRoot -Recurse -Force
}
if (Test-Path -LiteralPath $bridgeProbeBuild) {
    Remove-Item -LiteralPath $bridgeProbeBuild -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $bridgeProbeSourceRoot | Out-Null
New-Item -ItemType Directory -Force -Path $bridgeProbeBuild | Out-Null
$bridgeProbeSource = Join-Path $bridgeProbeSourceRoot "BridgeCompatibilityProbe.java"
[System.IO.File]::WriteAllText(
    $bridgeProbeSource,
    @'
import java.nio.file.Path;
import java.util.ListIterator;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class BridgeCompatibilityProbe {
    public static void main(String[] args) throws Exception {
        MethodNode left = readMethod(Path.of(args[0]), args[1], "remove", "(Ljava/lang/Object;)V");
        MethodNode right = readMethod(Path.of(args[0]), args[2], "remove", "(Ljava/lang/Object;)V");
        requireLineNumber(left, args[1]);
        requireLineNumber(right, args[2]);
        compareBridgeMethods(left, right, args[1] + " -> " + args[2]);
        compareBridgeMethods(right, left, args[2] + " -> " + args[1]);
    }

    private static MethodNode readMethod(Path jarPath, String internalName, String name, String desc) throws Exception {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry entry = jar.getJarEntry(internalName + ".class");
            if (entry == null) {
                throw new AssertionError("Missing class entry: " + internalName + ".class");
            }
            ClassNode cls = new ClassNode();
            new ClassReader(jar.getInputStream(entry).readAllBytes()).accept(cls, 0);
            for (MethodNode method : cls.methods) {
                if (method.name.equals(name) && method.desc.equals(desc)) {
                    return method;
                }
            }
            throw new AssertionError("Missing method " + name + desc + " in " + internalName);
        }
    }

    private static void requireLineNumber(MethodNode method, String owner) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LineNumberNode) {
                return;
            }
        }
        throw new AssertionError("Bridge remove(Object) should keep LineNumberTable: " + owner);
    }

    private static void compareBridgeMethods(MethodNode a, MethodNode b, String label) {
        ListIterator<AbstractInsnNode> aNodes = a.instructions.iterator();
        ListIterator<AbstractInsnNode> bNodes = b.instructions.iterator();
        int index = 0;
        while (aNodes.hasNext() && bNodes.hasNext()) {
            AbstractInsnNode left = aNodes.next();
            AbstractInsnNode right = bNodes.next();
            if (left instanceof LabelNode) {
                index++;
                continue;
            }
            if (left instanceof MethodInsnNode leftMethod) {
                if (!(right instanceof MethodInsnNode rightMethod)) {
                    throw new AssertionError(label + " mismatched invoke node at " + index);
                }
                if (!leftMethod.name.equals(rightMethod.name)) {
                    throw new AssertionError(label + " mismatched invoke name at " + index);
                }
                if (!leftMethod.desc.equals(rightMethod.desc)) {
                    throw new AssertionError(label + " mismatched invoke desc at " + index);
                }
            } else if (left.getOpcode() != right.getOpcode()) {
                throw new AssertionError(label + " mismatched opcode at " + index);
            } else if (left instanceof VarInsnNode leftVar) {
                if (!(right instanceof VarInsnNode rightVar) || leftVar.var != rightVar.var) {
                    throw new AssertionError(label + " mismatched var load at " + index);
                }
            } else if (left instanceof TypeInsnNode leftType && left.getOpcode() == Opcodes.CHECKCAST) {
                if (!(right instanceof TypeInsnNode rightType) || !leftType.desc.equals(rightType.desc)) {
                    throw new AssertionError(label + " mismatched cast at " + index);
                }
            }
            index++;
        }
        if (aNodes.hasNext() || bNodes.hasNext()) {
            throw new AssertionError(label + " mismatched bridge method length at " + index);
        }
    }
}
'@,
    [System.Text.UTF8Encoding]::new($false))
$asmClasspath = "$(Join-Path $root "lib\asm-9.7.1.jar");$(Join-Path $root "lib\asm-tree-9.7.1.jar")"
& $javac -encoding UTF-8 -cp $asmClasspath -d $bridgeProbeBuild $bridgeProbeSource

$nameProbeSourceRoot = Join-Path $root "build\namegen-probe-src"
$nameProbeBuild = Join-Path $root "build\namegen-probe-classes"
if (Test-Path -LiteralPath $nameProbeSourceRoot) {
    Remove-Item -LiteralPath $nameProbeSourceRoot -Recurse -Force
}
if (Test-Path -LiteralPath $nameProbeBuild) {
    Remove-Item -LiteralPath $nameProbeBuild -Recurse -Force
}
$nameProbePackageDir = Join-Path $nameProbeSourceRoot "dev\mckafei\obf"
New-Item -ItemType Directory -Force -Path $nameProbePackageDir | Out-Null
New-Item -ItemType Directory -Force -Path $nameProbeBuild | Out-Null
$nameProbeSource = Join-Path $nameProbePackageDir "NameGeneratorReservedProbe.java"
[System.IO.File]::WriteAllText(
    $nameProbeSource,
    @'
package dev.mckafei.obf;

import java.util.Set;

public final class NameGeneratorReservedProbe {
    private static final Set<String> RESERVED = Set.of(
            "_", "abstract", "assert", "boolean", "break", "byte", "case", "catch",
            "char", "class", "const", "continue", "default", "do", "double", "else",
            "enum", "exports", "extends", "final", "finally", "float", "for", "goto",
            "if", "implements", "import", "instanceof", "int", "interface", "long",
            "module", "native", "new", "open", "opens", "package", "private",
            "protected", "provides", "public", "record", "requires", "return",
            "sealed", "short", "static", "strictfp", "super", "switch", "synchronized",
            "this", "throw", "throws", "to", "transient", "transitive", "true", "try",
            "uses", "var", "void", "volatile", "while", "with", "yield");

    public static void main(String[] args) {
        NameGenerator generator = new NameGenerator(NameMode.ASCII);
        for (int i = 0; i < 512; i++) {
            assertAllowed(generator.nextPackageName(), "package", i);
            assertAllowed(generator.nextClassName(), "class", i);
            assertAllowed(generator.nextMemberName(), "member", i);
        }
    }

    private static void assertAllowed(String value, String kind, int index) {
        if (RESERVED.contains(value)) {
            throw new AssertionError(kind + " name used Java reserved word at " + index + ": " + value);
        }
    }
}
'@,
    [System.Text.UTF8Encoding]::new($false))
& $javac -encoding UTF-8 -cp (Join-Path $root "build\classes") -d $nameProbeBuild $nameProbeSource
& $java -cp "$nameProbeBuild;$(Join-Path $root "build\classes")" dev.mckafei.obf.NameGeneratorReservedProbe

$externalBuild = Join-Path $root "build\external-classes"
$exampleBuild = Join-Path $root "build\example-classes"
$loaderBuild = Join-Path $root "build\loader-classes"
$nestedSourceRoot = Join-Path $root "build\nested-mixin-src"
$nestedBuild = Join-Path $root "build\nested-mixin-classes"
$nestedEntryRoot = Join-Path $root "build\nested-jar-entry"
$compatibilitySourceRoot = Join-Path $root "build\compatibility-mixin-src"
$compatibilityBuild = Join-Path $root "build\compatibility-mixin-classes"
if (Test-Path -LiteralPath $externalBuild) {
    Remove-Item -LiteralPath $externalBuild -Recurse -Force
}
if (Test-Path -LiteralPath $exampleBuild) {
    Remove-Item -LiteralPath $exampleBuild -Recurse -Force
}
if (Test-Path -LiteralPath $loaderBuild) {
    Remove-Item -LiteralPath $loaderBuild -Recurse -Force
}
if (Test-Path -LiteralPath $nestedSourceRoot) {
    Remove-Item -LiteralPath $nestedSourceRoot -Recurse -Force
}
if (Test-Path -LiteralPath $nestedBuild) {
    Remove-Item -LiteralPath $nestedBuild -Recurse -Force
}
if (Test-Path -LiteralPath $nestedEntryRoot) {
    Remove-Item -LiteralPath $nestedEntryRoot -Recurse -Force
}
if (Test-Path -LiteralPath $compatibilitySourceRoot) {
    Remove-Item -LiteralPath $compatibilitySourceRoot -Recurse -Force
}
if (Test-Path -LiteralPath $compatibilityBuild) {
    Remove-Item -LiteralPath $compatibilityBuild -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $externalBuild | Out-Null
New-Item -ItemType Directory -Force -Path $exampleBuild | Out-Null
New-Item -ItemType Directory -Force -Path $loaderBuild | Out-Null
New-Item -ItemType Directory -Force -Path $nestedBuild | Out-Null
New-Item -ItemType Directory -Force -Path $compatibilityBuild | Out-Null

$externalSources = Get-ChildItem -Path (Join-Path $root "examples\external\src") -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
& $javac -g -encoding UTF-8 -d $externalBuild $externalSources

$externalJar = Join-Path $root "build\external-deps.jar"
& $jar --create --file $externalJar -C $externalBuild .

$sources = Get-ChildItem -Path (Join-Path $root "examples\hello\src") -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
& $javac -g -encoding UTF-8 -cp $externalJar -d $exampleBuild $sources

$nestedContractPackageDir = Join-Path $nestedSourceRoot "com\example\contract"
New-Item -ItemType Directory -Force -Path $nestedContractPackageDir | Out-Null
$nestedContractSource = Join-Path $nestedContractPackageDir "NestedContract.java"
[System.IO.File]::WriteAllText(
    $nestedContractSource,
    @'
package com.example.contract;

public interface NestedContract {
    boolean isRemoved();
}
'@,
    [System.Text.UTF8Encoding]::new($false))
$nestedContractBaseSource = Join-Path $nestedContractPackageDir "NestedContractBase.java"
[System.IO.File]::WriteAllText(
    $nestedContractBaseSource,
    @'
package com.example.contract;

public class NestedContractBase {
    public boolean isRemoved() {
        return false;
    }
}
'@,
    [System.Text.UTF8Encoding]::new($false))
& $javac -g -encoding UTF-8 -d $exampleBuild $nestedContractSource $nestedContractBaseSource

$loaderSources = Get-ChildItem -Path (Join-Path $root "examples\loader\src") -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
& $javac -g -encoding UTF-8 -d $loaderBuild $loaderSources

$manifest = Join-Path $root "build\hello-manifest.mf"
[System.IO.File]::WriteAllText(
    $manifest,
    "Manifest-Version: 1.0`nMain-Class: com.example.Hello`n`n",
    [System.Text.UTF8Encoding]::new($false))

$helloJar = Join-Path $root "build\hello.jar"
$defaultJar = Join-Path $root "build\hello-obf-default.jar"
$defaultMap = Join-Path $root "build\hello-obf-default.map.txt"
$obfJar = Join-Path $root "build\hello-obf.jar"
$map = Join-Path $root "build\hello-obf.map.txt"

& $jar --create --file $helloJar --manifest $manifest -C $exampleBuild .
$resources = Join-Path $root "examples\hello\resources"
if (Test-Path -LiteralPath $resources) {
    & $jar --update --file $helloJar -C $resources .
}

$nestedPackageDir = Join-Path $nestedSourceRoot "com\example\nested"
New-Item -ItemType Directory -Force -Path $nestedPackageDir | Out-Null
$nestedMixinSource = Join-Path $nestedPackageDir "MixinFromNestedJar.java"
[System.IO.File]::WriteAllText(
    $nestedMixinSource,
    @'
package com.example.nested;

import com.example.NestedMixinTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NestedMixinTarget.class)
public final class MixinFromNestedJar {
    private MixinFromNestedJar() {
    }

    @Inject(
            method = "tick",
            at = {
                    @At(
                            value = "INVOKE",
                            target = "Lcom/example/NestedMixinTarget;call(Lcom/example/NestedMixinDependency;)V")
            })
    private void fromNestedJar(CallbackInfo ci) {
    }
}
'@,
    [System.Text.UTF8Encoding]::new($false))
$nestedExternalChildSource = Join-Path $nestedPackageDir "NestedExternalChild.java"
[System.IO.File]::WriteAllText(
    $nestedExternalChildSource,
    @'
package com.example.nested;

import com.example.NestedDependencyBase;

public final class NestedExternalChild extends NestedDependencyBase {
    public int read() {
        impacts.put("nested", 2);
        registerAll();
        return impacts.size();
    }
}
'@,
    [System.Text.UTF8Encoding]::new($false))
$nestedInheritedInterfaceChildSource = Join-Path $nestedPackageDir "NestedInheritedInterfaceChild.java"
[System.IO.File]::WriteAllText(
    $nestedInheritedInterfaceChildSource,
    @'
package com.example.nested;

import com.example.contract.NestedContract;
import com.example.contract.NestedContractBase;

public final class NestedInheritedInterfaceChild extends NestedContractBase implements NestedContract {
}
'@,
    [System.Text.UTF8Encoding]::new($false))
& $javac -g -encoding UTF-8 -cp $exampleBuild -d $nestedBuild `
    $nestedMixinSource `
    $nestedExternalChildSource `
    $nestedInheritedInterfaceChildSource
$nestedJar = Join-Path $root "build\nested-mixin.jar"
if (Test-Path -LiteralPath $nestedJar) {
    Remove-Item -LiteralPath $nestedJar -Force
}
& $jar --create --file $nestedJar -C $nestedBuild .
$nestedJarEntryDir = Join-Path $nestedEntryRoot "META-INF\jarjar"
New-Item -ItemType Directory -Force -Path $nestedJarEntryDir | Out-Null
Copy-Item -LiteralPath $nestedJar -Destination (Join-Path $nestedJarEntryDir "nested-mixin.jar") -Force
& $jar --update --file $helloJar -C $nestedEntryRoot .

$compatibilityPackageDir = Join-Path $compatibilitySourceRoot "com\example\compat"
New-Item -ItemType Directory -Force -Path $compatibilityPackageDir | Out-Null
$compatibilityMixinSource = Join-Path $compatibilityPackageDir "ExternalBridgeMixin.java"
[System.IO.File]::WriteAllText(
    $compatibilityMixinSource,
    @'
package com.example.compat;

import com.example.BridgeStorage;
import com.example.BridgeTarget;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BridgeTarget.class)
public abstract class ExternalBridgeMixin extends BridgeStorage<String> {
    public void invokeBridge(String value) {
        super.remove(value);
    }
}
'@,
    [System.Text.UTF8Encoding]::new($false))
& $javac -g -encoding UTF-8 -cp $exampleBuild -d $compatibilityBuild $compatibilityMixinSource
$compatibilityFixtureJar = Join-Path $root "build\compatibility-mixin.jar"
if (Test-Path -LiteralPath $compatibilityFixtureJar) {
    Remove-Item -LiteralPath $compatibilityFixtureJar -Force
}
& $jar --create --file $compatibilityFixtureJar -C $compatibilityBuild .

$originalOutput = (& $java -cp "$helloJar;$externalJar" com.example.Hello).Trim()
if ($originalOutput -ne "Hello, Kafuscator from industrial") {
    throw "Unexpected original output: $originalOutput"
}

& $java -jar (Join-Path $root "build\kafuscator.jar") -i $helloJar -o $defaultJar --map $defaultMap --seed 1337 --rename-packages | Out-Host
if (Select-String -LiteralPath $defaultMap -SimpleMatch "com/example/InternalEntry.render(Ljava/lang/StringBuilder;II)V" -Quiet) {
    throw "Public override of an external abstract class should not be remapped by default: com/example/InternalEntry.render(Ljava/lang/StringBuilder;II)V"
}
if (-not (Select-String -LiteralPath $defaultMap -SimpleMatch "# conservativeExternalRules: false" -Quiet)) {
    throw "Default mapping should record conservativeExternalRules=false."
}
if (-not (Select-String -LiteralPath $defaultMap -SimpleMatch "# profile: custom" -Quiet)) {
    throw "Default mapping should record profile=custom."
}
if (Select-String -LiteralPath $defaultMap -SimpleMatch "com/example/ExternalServiceProvider.name()Ljava/lang/String;" -Quiet) {
    throw "External ServiceLoader provider method should not be remapped by default: com/example/ExternalServiceProvider.name()Ljava/lang/String;"
}
if (Select-String -LiteralPath $defaultMap -SimpleMatch "com/example/ExternalStructImpl.sizeof()I" -Quiet) {
    throw "External ABI method reachable from ServiceLoader provider should not be remapped by default: com/example/ExternalStructImpl.sizeof()I"
}
if (Select-String -LiteralPath $defaultMap -SimpleMatch "com/example/ExternalConfigProbe.registerConfigLate(Lcom/example/external/ExternalConfigBuilder;)V" -Quiet) {
    throw "Method implementing an external interface should not be remapped by default: com/example/ExternalConfigProbe.registerConfigLate(Lcom/example/external/ExternalConfigBuilder;)V"
}
if (Select-String -LiteralPath $defaultMap -SimpleMatch "com/example/ExternalScreenProbe.init(Ljava/lang/StringBuilder;)V" -Quiet) {
    throw "Protected external superclass override should not be remapped by default: com/example/ExternalScreenProbe.init(Ljava/lang/StringBuilder;)V"
}
if (Select-String -LiteralPath $defaultMap -SimpleMatch "com/example/ExternalScreenProbe.render(Ljava/lang/StringBuilder;)V" -Quiet) {
    throw "Public external superclass override should not be remapped by default: com/example/ExternalScreenProbe.render(Ljava/lang/StringBuilder;)V"
}

& $java -jar (Join-Path $root "build\kafuscator.jar") -i $helloJar -o $obfJar --map $map --seed 1337 --profile compat-strong | Out-Host

if (-not (Select-String -LiteralPath $map -SimpleMatch "[contract-validation]" -Quiet)) {
    throw "compat-strong mapping should include contract validation audit."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "mode=enforce" -Quiet)) {
    throw "compat-strong should enable enforce contract verification by default."
}
if (-not (Select-String -LiteralPath $map -Pattern "^round=.*failed=0" -Quiet)) {
    throw "compat-strong contract validation should have no failed findings."
}
if (-not (Select-String -LiteralPath $map -Pattern "^round=.*verified=[1-9][0-9]*" -Quiet)) {
    throw "compat-strong contract validation should verify at least one linkage contract."
}
if (-not (Select-String -LiteralPath $map -Pattern "^round=1 .*protected=[1-9][0-9]*" -Quiet)) {
    throw "compat-strong contract validation should demonstrate automatic protection replanning."
}
if (-not (Select-String -LiteralPath $map -Pattern "^round=.*verified-kinds=.*lambda=" -Quiet)) {
    throw "compat-strong contract validation should audit LambdaMetafactory linkage."
}
if (-not (Select-String -LiteralPath $map -Pattern "^round=.*verified-kinds=.*service-loader=" -Quiet)) {
    throw "compat-strong contract validation should audit ServiceLoader linkage."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "output service-loader=verified contracts=" -Quiet)) {
    throw "compat-strong should validate ServiceLoader contracts in the written output."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "output lambda=verified contracts=" -Quiet)) {
    throw "compat-strong should validate LambdaMetafactory contracts in the written output."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "output interface-dispatch=verified contracts=" -Quiet)) {
    throw "compat-strong should validate inherited interface contracts in the written output."
}
if (-not (Select-String -LiteralPath $map -Pattern "^round=.*verified-kinds=.*interface-dispatch=" -Quiet)) {
    throw "compat-strong contract validation should audit inherited interface dispatch."
}

Add-Type -AssemblyName System.IO.Compression.FileSystem

function Read-ZipEntryBytes($jarPath, $entryName) {
    $archive = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $jarPath))
    try {
        $entry = $archive.GetEntry($entryName)
        if (-not $entry) {
            throw "Missing entry '$entryName' in $jarPath"
        }
        $stream = $entry.Open()
        try {
            $ms = New-Object System.IO.MemoryStream
            $stream.CopyTo($ms)
            return $ms.ToArray()
        } finally {
            $stream.Dispose()
        }
    } finally {
        $archive.Dispose()
    }
}

function Read-ZipEntryText($jarPath, $entryName) {
    return [System.Text.Encoding]::UTF8.GetString((Read-ZipEntryBytes $jarPath $entryName))
}

function Assert-NestedJarEntryExists($jarPath, $nestedJarEntry, $entryName) {
    $nestedBytes = Read-ZipEntryBytes $jarPath $nestedJarEntry
    $stream = New-Object System.IO.MemoryStream
    $stream.Write($nestedBytes, 0, $nestedBytes.Length)
    $stream.Position = 0
    $archive = New-Object System.IO.Compression.ZipArchive(
        $stream,
        [System.IO.Compression.ZipArchiveMode]::Read,
        $false)
    try {
        if (-not $archive.GetEntry($entryName)) {
            throw "Missing nested JAR entry: $nestedJarEntry!/$entryName"
        }
    } finally {
        $archive.Dispose()
        $stream.Dispose()
    }
}

function Assert-BytesEqual($left, $right, $label) {
    if ($left.Length -ne $right.Length) {
        throw "$label byte length differs: $($left.Length) != $($right.Length)"
    }
    for ($i = 0; $i -lt $left.Length; $i++) {
        if ($left[$i] -ne $right[$i]) {
            throw "$label bytes differ at offset $i"
        }
    }
}

function Assert-MixinInitializerPreserved($bytes, $label) {
    $pattern = [System.Text.Encoding]::UTF8.GetBytes("mixin-constructor-secret")
    if ((IndexOfBytes $bytes $pattern) -lt 0) {
        throw "Mixin initializer bytecode should remain readable to Mixin: $label"
    }
}

function Assert-DebugAttributePresent($bytes, $label) {
    $pattern = [System.Text.Encoding]::UTF8.GetBytes("LineNumberTable")
    if ((IndexOfBytes $bytes $pattern) -lt 0) {
        throw "Mixin class should keep debug attributes even when global strip-debug is enabled: $label"
    }
}

function Assert-BridgeLineNumberTable($jarPath, $internalName, $label) {
    $binaryName = $internalName.Replace('/', '.')
    $lines = & $javap -classpath $jarPath -v -p $binaryName
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -notmatch '^\s+public void remove\(java\.lang\.Object\);') {
            continue
        }

        $limit = [Math]::Min($lines.Count - 1, $i + 30)
        for ($j = $i; $j -le $limit; $j++) {
            if ($lines[$j] -match 'LineNumberTable:') {
                return
            }
        }
        throw "Bridge remove(Object) should keep LineNumberTable for Mixin bridge comparison: $label"
    }

    throw "Missing bridge remove(Object) method in $label"
}

function Assert-BridgeMixinCompatible($jarPath, $mixinInternalName, $targetInternalName, $label) {
    $probeClasspath = "$bridgeProbeBuild;$asmClasspath"
    & $java -cp $probeClasspath BridgeCompatibilityProbe $jarPath $mixinInternalName $targetInternalName
    if ($LASTEXITCODE -ne 0) {
        throw "Bridge methods should match Sponge comparison rules: $label"
    }
}

function Assert-MixinConfigClassesResolvable($zip, $configText, $entryName) {
    $json = $configText | ConvertFrom-Json
    if ($json.plugin) {
        $pluginEntry = $json.plugin.Replace('.', '/') + ".class"
        if (-not $zip.GetEntry($pluginEntry)) {
            throw "Mixin JSON plugin does not resolve to a class entry in ${entryName}: $pluginEntry"
        }
    }

    foreach ($key in @("mixins", "client", "server")) {
        if (-not ($json.PSObject.Properties.Name -contains $key)) {
            continue
        }
        foreach ($mixin in $json.$key) {
            $binaryName = if ($json.package) { $json.package + "." + $mixin } else { $mixin }
            $classEntry = $binaryName.Replace('.', '/') + ".class"
            if (-not $zip.GetEntry($classEntry)) {
                throw "Mixin JSON class does not resolve to a class entry in ${entryName}: $binaryName -> $classEntry"
            }
        }
    }
}

function Get-JsonProperty($object, $name) {
    if (-not $object) {
        return $null
    }
    $property = $object.PSObject.Properties[$name]
    if (-not $property) {
        return $null
    }
    return $property.Value
}

function Read-JarManifestValue($jarPath, $key) {
    $archive = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $jarPath))
    try {
        $entry = $archive.GetEntry("META-INF/MANIFEST.MF")
        if (-not $entry) {
            throw "Missing manifest in $jarPath"
        }
        $reader = New-Object System.IO.StreamReader($entry.Open())
        try {
            while (($line = $reader.ReadLine()) -ne $null) {
                if ($line.StartsWith($key + ": ")) {
                    return $line.Substring($key.Length + 2).Trim()
                }
            }
        } finally {
            $reader.Dispose()
        }
    } finally {
        $archive.Dispose()
    }
    throw "Missing manifest value '$key' in $jarPath"
}

$obfuscatedMainClass = Read-JarManifestValue $obfJar "Main-Class"
$runtimeClasspath = "$obfJar;$externalJar"

$obfuscatedOutput = (& $java -cp $runtimeClasspath $obfuscatedMainClass).Trim()
if ($obfuscatedOutput -ne $originalOutput) {
    throw "Unexpected obfuscated output: $obfuscatedOutput"
}

$verifiedOutput = (& $java -Xverify:all -cp $runtimeClasspath $obfuscatedMainClass).Trim()
if ($verifiedOutput -ne $originalOutput) {
    throw "Unexpected verifier output: $verifiedOutput"
}

function Read-ClassMapping($mapPath, $classKey) {
    $line = Select-String -LiteralPath $mapPath -SimpleMatch "$classKey ->" | Select-Object -First 1
    if (-not $line) {
        throw "Missing class mapping: $classKey"
    }

    return ($line.Line -split " -> ", 2)[1].Trim()
}

$mappedPackageGuardCaller = Read-ClassMapping $map "com/guardroot/PackageGuardCaller"
if (-not $mappedPackageGuardCaller.StartsWith("com/guardroot/")) {
    throw "StackWalker caller package guard should keep its package prefix: $mappedPackageGuardCaller"
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "# packagePrefix: com/guardroot -> com/guardroot" -Quiet)) {
    throw "Implicit StackWalker caller package guard prefix should be recorded."
}

$hiddenMainClass = Read-ClassMapping $map "com/example/HiddenCallMain"
$hiddenMainClass = $hiddenMainClass.Replace('/', '.')
$loaderOutput = (& $java -cp $loaderBuild com.example.loader.ObfuscatedMainRunner $hiddenMainClass $obfJar $externalJar).Trim()
if ($loaderOutput -ne "static:hidden:field:true") {
    throw "Unexpected isolated hidden-call output: $loaderOutput"
}

function First-TwoPackageParts($internalName) {
    $parts = $internalName -split "/"
    if ($parts.Length -lt 3) {
        return ""
    }
    return "$($parts[0])/$($parts[1])"
}

function Read-MethodMapping($mapPath, $methodKey) {
    $line = Select-String -LiteralPath $mapPath -SimpleMatch $methodKey | Select-Object -First 1
    if (-not $line) {
        throw "Missing method mapping: $methodKey"
    }

    return ($line.Line -split " -> ", 2)[1].Trim()
}

function Read-FieldMapping($mapPath, $fieldKey) {
    $line = Select-String -LiteralPath $mapPath -SimpleMatch $fieldKey | Select-Object -First 1
    if (-not $line) {
        throw "Missing field mapping: $fieldKey"
    }

    return ($line.Line -split " -> ", 2)[1].Trim()
}

function Assert-MixinSafeName($name, $label) {
    if ($name -notmatch '^[A-Za-z_$][A-Za-z0-9_$]*$') {
        throw "Mapped mixin selector name is not Mixin-safe: $label -> $name"
    }
}

function Assert-MixinSafeInternalName($name, $label) {
    if ($name -notmatch '^[A-Za-z_$][A-Za-z0-9_$]*(/[A-Za-z_$][A-Za-z0-9_$]*)*$') {
        throw "Mapped mixin selector owner is not Mixin-safe: $label -> $name"
    }
}

function Assert-RiskMethodLine($mapPath, $needle, $label) {
    if (-not (Select-String -LiteralPath $mapPath -SimpleMatch $needle -Quiet)) {
        throw "Missing risk audit method line for ${label}: $needle"
    }
}

$mappedTargetClass = "com/example/TargetRenderer"
$mappedBridgeTargetClass = "com/example/BridgeTarget"
$mappedBridgeMixinClass = Read-ClassMapping $map "com/example/mixin/BridgeStorageMixin"
try {
    $mappedBareLocalTargetClass = Read-ClassMapping $map "com/example/BareLocalTarget"
} catch {
    $mappedBareLocalTargetClass = "com/example/BareLocalTarget"
}
$mappedMixinDependencyClass = "com/example/MixinDependency"
$mappedReadyUpMethod = "readyUp"
$mappedRenderShadowsMethod = "renderShadows"
$mappedInvokeOnlyMethod = "invokeOnly"
$mappedRelayMethod = "relay"
$mappedSnapshotsMethod = Read-MethodMapping $map "com/example/FrameSupplier.snapshots()Ljava/util/Map;"
$mappedCovariantFactoryMethod = Read-MethodMapping $map 'com/example/CovariantLambdaProbe$StandardFactory.create(Lcom/example/CovariantLambdaProbe$RecipeInput;)Lcom/example/CovariantLambdaProbe$Recipe;'
$mappedFrameCountField = "frameCount"
$mappedKotlinObjectNameField = Read-FieldMapping $map "com/example/KotlinObjectLike.name Ljava/lang/String;"
if (Select-String -LiteralPath $map -SimpleMatch "com/example/TargetRenderer ->" -Quiet) {
    throw "Mixin annotation target class should not be remapped when annotations are left untouched: com/example/TargetRenderer"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/BridgeTarget ->" -Quiet) {
    throw "Mixin bridge target class should not be remapped when annotations are left untouched: com/example/BridgeTarget"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/MixinDependency ->" -Quiet) {
    throw "Mixin annotation descriptor class should not be remapped when annotations are left untouched: com/example/MixinDependency"
}
foreach ($memberKey in @(
    "com/example/TargetRenderer.readyUp()V",
    "com/example/TargetRenderer.renderShadows()V",
    "com/example/TargetRenderer.invokeOnly()V",
    "com/example/TargetRenderer.relay(Lcom/example/MixinDependency;)Lcom/example/MixinDependency;",
    "com/example/TargetRenderer.frameCount I"
)) {
    if (Select-String -LiteralPath $map -SimpleMatch "$memberKey ->" -Quiet) {
        throw "Mixin annotation target member should not be remapped when annotations are left untouched: $memberKey"
    }
}
foreach ($memberKey in @(
    'com/example/mixin/DemoMixin.kafuscator$getCounter()I',
    'com/example/mixin/DemoMixin.getFrameCount()I',
    'com/example/mixin/DemoMixin.kafuscator$callTarget()V'
)) {
    if (Select-String -LiteralPath $map -SimpleMatch $memberKey -Quiet) {
        throw "Mixin annotated accessor/invoker method should not be renamed: $memberKey"
    }
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/mixin/BridgeStorageMixin.remove(Ljava/lang/String;)V" -Quiet) {
    throw "Mixin bridge target method should not be renamed: com/example/mixin/BridgeStorageMixin.remove(Ljava/lang/String;)V"
}
if ($mappedSnapshotsMethod -eq "snapshots") {
    throw "Lambda functional interface method should be remapped: com/example/FrameSupplier.snapshots()Ljava/util/Map;"
}
if ($mappedCovariantFactoryMethod -eq "create") {
    throw "Covariant lambda functional interface method should be remapped: com/example/CovariantLambdaProbe`$StandardFactory.create(Lcom/example/CovariantLambdaProbe`$RecipeInput;)Lcom/example/CovariantLambdaProbe`$Recipe;"
}
if ($mappedKotlinObjectNameField -eq "name") {
    throw "Non-INSTANCE Kotlin object field should still be remapped: com/example/KotlinObjectLike.name Ljava/lang/String;"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/RecordReflectionProbe.label Ljava/lang/String; ->" -Quiet) {
    throw "Record component field should not be remapped: com/example/RecordReflectionProbe.label"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/RecordReflectionProbe.label()Ljava/lang/String; ->" -Quiet) {
    throw "Record component accessor should not be remapped: com/example/RecordReflectionProbe.label()Ljava/lang/String;"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/KotlinObjectLike.INSTANCE Lcom/example/KotlinObjectLike;" -Quiet) {
    throw "Kotlin object INSTANCE field should not be remapped."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "# conservativeExternalRules: true" -Quiet)) {
    throw "External conservative preset should be enabled in the main runtime regression."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "# profile: compat-strong" -Quiet)) {
    throw "Main runtime regression should use compat-strong profile."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "[risk-classes]" -Quiet)) {
    throw "Mapping should include class risk audit section."
}
if (-not (Select-String -LiteralPath $map -SimpleMatch "[risk-methods]" -Quiet)) {
    throw "Mapping should include method risk audit section."
}
Assert-RiskMethodLine $map "com/example/Greeter.greet(Ljava/lang/String;)Ljava/lang/String; risk=GREEN planned=constants" "Green Greeter.greet"
if (Select-String -LiteralPath $map -SimpleMatch "planned=constants,flatten,opaque" -Quiet) {
    throw "compat-strong must not use control-flow transforms; reserve them for aggressive."
}
$mappedHelloClass = Read-ClassMapping $map "com/example/Hello"
$mappedHelloMessage = Read-MethodMapping $map "com/example/Hello.message()Ljava/lang/String;"
Assert-RiskMethodLine $map "$mappedHelloClass.$mappedHelloMessage()Ljava/lang/String; risk=YELLOW planned=none actual=none reasons=reflection" "Yellow reflection method"
Assert-RiskMethodLine $map "com/example/TargetRenderer.renderShadows()V risk=RED planned=none actual=none reasons=mixin-selector-target" "Red TargetRenderer.renderShadows"
if (Select-String -LiteralPath $map -SimpleMatch "com/example/InternalEntry.render(Ljava/lang/StringBuilder;II)V" -Quiet) {
    throw "Method implementing a transitive external abstract parent should not be remapped: com/example/InternalEntry.render(Ljava/lang/StringBuilder;II)V"
}
$originalTargetReference = "Lcom/example/TargetRenderer;readyUp()V"
$mappedTargetReference = "L$mappedTargetClass;$mappedReadyUpMethod()V"
$originalJsonMethodReference = "Lcom/example/TargetRenderer;renderShadows()V"
$mappedJsonMethodReference = "L$mappedTargetClass;$mappedRenderShadowsMethod()V"
$originalComplexReference = "Lcom/example/TargetRenderer;relay(Lcom/example/MixinDependency;)Lcom/example/MixinDependency;"
$mappedComplexReference = "L$mappedTargetClass;$mappedRelayMethod(L$mappedMixinDependencyClass;)L$mappedMixinDependencyClass;"
$originalDescriptorReference = "(Lcom/example/MixinDependency;)Lcom/example/MixinDependency;"
$mappedDescriptorReference = "(L$mappedMixinDependencyClass;)L$mappedMixinDependencyClass;"
$originalFieldReference = "Lcom/example/TargetRenderer;frameCount:I"
$mappedFieldReference = "L$mappedTargetClass;$mappedFrameCountField:I"
$originalMixinMethodSelector = "renderShadows"
$mappedMixinMethodSelector = $mappedRenderShadowsMethod
$originalMixinFieldSelector = "frameCount"
$mappedMixinFieldSelector = $mappedFrameCountField
$originalMixinInvokerSelector = "invokeOnly"
$mappedMixinInvokerSelector = $mappedInvokeOnlyMethod
$noRemapTargetReference = "Lcom/example/NoRemapTarget;hook(Lcom/example/NoRemapDependency;)Lcom/example/NoRemapDependency;"
$noRemapMethodSelector = "keepName"
$mixinClassNames = @(
    "com/example/mixin/DummyMixinPlugin",
    "com/example/mixin/BareLocalMixin",
    "com/example/mixin/BridgeStorageMixin",
    "com/example/mixin/DemoMixin",
    "com/example/mixin/DemoMixin`$1",
    "com/example/mixin/NoRemapMixin",
    "com/example/mixin/ShadowProbeMixin",
    "com/example/mixin/UnlistedMixin",
    "com/example/mixin/sub/NestedMixin"
)
$pluginFilteredMixinClassNames = @(
    "com/example/mixin/impl/sodium/PluginFilteredSodiumMixin",
    "com/example/mixin/impl/vanilla/PluginFilteredVanillaMixin"
)
$mappedMixinClasses = @{}
foreach ($name in $mixinClassNames) {
    $mappedName = Read-ClassMapping $map $name
    if ($mappedName -eq $name) {
        throw "Mixin class should be remapped by default: $name"
    }
    Assert-MixinSafeInternalName $mappedName $name
    $mappedMixinClasses[$name] = $mappedName
}
$mappedDemoMixinClass = $mappedMixinClasses["com/example/mixin/DemoMixin"]
$mappedDemoMixinInnerClass = $mappedMixinClasses["com/example/mixin/DemoMixin`$1"]
$expectedDemoMixinInnerPrefix = $mappedDemoMixinClass + "`$"
if (-not $mappedDemoMixinInnerClass.StartsWith($expectedDemoMixinInnerPrefix)) {
    throw "Mixin nested class should keep its outer prefix: com/example/mixin/DemoMixin`$1 -> $mappedDemoMixinInnerClass"
}
$mappedNoRemapMixinClass = $mappedMixinClasses["com/example/mixin/NoRemapMixin"]
$mappedShadowProbeClass = $mappedMixinClasses["com/example/mixin/ShadowProbeMixin"]
$mappedUnlistedMixinClass = $mappedMixinClasses["com/example/mixin/UnlistedMixin"]
$originalMixinEntries = @(
    "mixins.example.json",
    "mixins.ownerrefs.json",
    "iris.refmap.json",
    "com/example/mixin/DummyMixinPlugin.class",
    "com/example/mixin/BareLocalMixin.class",
    "com/example/mixin/BridgeStorageMixin.class",
    "com/example/mixin/DemoMixin.class",
    "com/example/mixin/DemoMixin`$1.class",
    "com/example/mixin/NoRemapMixin.class",
    "com/example/mixin/UnlistedMixin.class",
    "com/example/mixin/sub/NestedMixin.class",
    "com/example/mixin/impl/sodium/PluginFilteredSodiumMixin.class",
    "com/example/mixin/impl/vanilla/PluginFilteredVanillaMixin.class"
)

$zip = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $obfJar))
try {
    $needles = @(
        "dev/mckafei/obf/runtime",
        "StringCipher",
        "Base64"
    )
    foreach ($needle in $needles) {
        $pattern = [System.Text.Encoding]::UTF8.GetBytes($needle)
        foreach ($entry in $zip.Entries) {
            $stream = $entry.Open()
            try {
                $ms = New-Object System.IO.MemoryStream
                $stream.CopyTo($ms)
                if ((IndexOfBytes $ms.ToArray() $pattern) -ge 0) {
                    throw "Plain string '$needle' still appears in $($entry.FullName)."
                }
            } finally {
                $stream.Dispose()
            }
        }
    }

    $mixinEntry = $zip.GetEntry("$mappedDemoMixinClass.class")
    if (-not $mixinEntry) {
        throw "Missing mapped DemoMixin class entry: $mappedDemoMixinClass.class"
    }
    $stream = $mixinEntry.Open()
    try {
        $ms = New-Object System.IO.MemoryStream
        $stream.CopyTo($ms)
        $mixinBytes = $ms.ToArray()
    } finally {
        $stream.Dispose()
    }

    Assert-MixinInitializerPreserved $mixinBytes "DemoMixin"
    Assert-DebugAttributePresent $mixinBytes "DemoMixin"
    Assert-RiskMethodLine $map "$mappedDemoMixinClass.render(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V risk=YELLOW planned=none actual=none reasons=mixin-handler,mixin-class" "Yellow DemoMixin.render"

    $originalTargetPattern = [System.Text.Encoding]::UTF8.GetBytes($originalTargetReference)
    $mappedTargetPattern = [System.Text.Encoding]::UTF8.GetBytes($mappedTargetReference)
    if ((IndexOfBytes $mixinBytes $originalTargetPattern) -lt 0) {
        throw "Mixin annotation target reference should remain unchanged in DemoMixin: $originalTargetReference"
    }

    $originalComplexPattern = [System.Text.Encoding]::UTF8.GetBytes($originalComplexReference)
    $mappedComplexPattern = [System.Text.Encoding]::UTF8.GetBytes($mappedComplexReference)
    if ((IndexOfBytes $mixinBytes $originalComplexPattern) -lt 0) {
        throw "Complex mixin annotation target reference should remain unchanged in DemoMixin: $originalComplexReference"
    }

    $originalFieldPattern = [System.Text.Encoding]::UTF8.GetBytes($originalFieldReference)
    $mappedFieldPattern = [System.Text.Encoding]::UTF8.GetBytes($mappedFieldReference)
    if ((IndexOfBytes $mixinBytes $originalFieldPattern) -lt 0) {
        throw "Mixin annotation field target reference should remain unchanged in DemoMixin: $originalFieldReference"
    }

    $originalMixinMethodPattern = [System.Text.Encoding]::UTF8.GetBytes($originalMixinMethodSelector)
    $mappedMixinMethodPattern = [System.Text.Encoding]::UTF8.GetBytes($mappedMixinMethodSelector)
    if ((IndexOfBytes $mixinBytes $originalMixinMethodPattern) -lt 0) {
        throw "Mixin annotation method selector should remain unchanged in DemoMixin: $originalMixinMethodSelector"
    }

    $originalMixinFieldPattern = [System.Text.Encoding]::UTF8.GetBytes($originalMixinFieldSelector)
    $mappedMixinFieldPattern = [System.Text.Encoding]::UTF8.GetBytes($mappedMixinFieldSelector)
    if ((IndexOfBytes $mixinBytes $originalMixinFieldPattern) -lt 0) {
        throw "Mixin annotation field selector should remain unchanged in DemoMixin: $originalMixinFieldSelector"
    }

    $originalMixinInvokerPattern = [System.Text.Encoding]::UTF8.GetBytes($originalMixinInvokerSelector)
    $mappedMixinInvokerPattern = [System.Text.Encoding]::UTF8.GetBytes($mappedMixinInvokerSelector)
    if ((IndexOfBytes $mixinBytes $originalMixinInvokerPattern) -lt 0) {
        throw "Mixin annotation invoker selector should remain unchanged in DemoMixin: $originalMixinInvokerSelector"
    }

    $noRemapEntry = $zip.GetEntry("$mappedNoRemapMixinClass.class")
    if (-not $noRemapEntry) {
        throw "Missing mapped NoRemapMixin class entry: $mappedNoRemapMixinClass.class"
    }
    $stream = $noRemapEntry.Open()
    try {
        $ms = New-Object System.IO.MemoryStream
        $stream.CopyTo($ms)
        $noRemapBytes = $ms.ToArray()
    } finally {
        $stream.Dispose()
    }
    if ((IndexOfBytes $noRemapBytes ([System.Text.Encoding]::UTF8.GetBytes($noRemapTargetReference))) -lt 0) {
        throw "remap=false mixin target reference should remain unchanged: $noRemapTargetReference"
    }
    if ((IndexOfBytes $noRemapBytes ([System.Text.Encoding]::UTF8.GetBytes($noRemapMethodSelector))) -lt 0) {
        throw "remap=false mixin method selector should remain unchanged: $noRemapMethodSelector"
    }

    $unlistedEntry = $zip.GetEntry("$mappedUnlistedMixinClass.class")
    if (-not $unlistedEntry) {
        throw "Missing mapped UnlistedMixin class entry: $mappedUnlistedMixinClass.class"
    }
    $stream = $unlistedEntry.Open()
    try {
        $ms = New-Object System.IO.MemoryStream
        $stream.CopyTo($ms)
        $unlistedBytes = $ms.ToArray()
    } finally {
        $stream.Dispose()
    }
    Assert-RiskMethodLine $map "$mappedUnlistedMixinClass.beforeReadyUp(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V risk=YELLOW planned=none actual=none reasons=mixin-handler,mixin-class" "Yellow UnlistedMixin.beforeReadyUp"
    if ((IndexOfBytes $unlistedBytes ([System.Text.Encoding]::UTF8.GetBytes("readyUp"))) -lt 0) {
        throw "Unlisted mixin method selector should remain unchanged in UnlistedMixin: readyUp"
    }

    $ownerRefsEntry = $zip.GetEntry("mixins.ownerrefs.json")
    if (-not $ownerRefsEntry) {
        throw "Missing mixins.ownerrefs.json entry."
    }
    $stream = $ownerRefsEntry.Open()
    try {
        $ms = New-Object System.IO.MemoryStream
        $stream.CopyTo($ms)
        $ownerRefsText = [System.Text.Encoding]::UTF8.GetString($ms.ToArray())
    } finally {
        $stream.Dispose()
    }
    foreach ($plain in @($originalTargetReference, $originalJsonMethodReference, $originalDescriptorReference)) {
        if (-not $ownerRefsText.Contains($plain)) {
            throw "Mixin JSON owner reference should remain unchanged in mixins.ownerrefs.json: $plain"
        }
    }
    if (-not $ownerRefsText.Contains('"mixin": "LevelRendererAccessor"')) {
        throw "Mixin JSON simple class name starting with L should remain unchanged."
    }
    if ($ownerRefsText.Contains("LevelRendererAccesso;")) {
        throw "Mixin JSON simple class name was corrupted into a descriptor."
    }

    $refmapText = Read-ZipEntryText $obfJar "iris.refmap.json"
    $refmapJson = $refmapText | ConvertFrom-Json
    $refmapMappings = Get-JsonProperty $refmapJson "mappings"
    $refmapData = Get-JsonProperty $refmapJson "data"
    $refmapNotch = Get-JsonProperty $refmapData "notch"
    $refmapSearge = Get-JsonProperty $refmapData "searge"
    if (-not (Get-JsonProperty $refmapMappings $mappedDemoMixinClass)) {
        throw "Refmap mixin class key was not remapped: $mappedDemoMixinClass"
    }
    if (Get-JsonProperty $refmapMappings "com/example/mixin/DemoMixin") {
        throw "Refmap still contains original DemoMixin class key."
    }
    if (-not (Get-JsonProperty $refmapMappings $mappedNoRemapMixinClass)) {
        throw "Refmap no-remap mixin class key was not remapped: $mappedNoRemapMixinClass"
    }
    if (-not (Get-JsonProperty $refmapNotch $mappedDemoMixinClass)) {
        throw "Refmap nested mixin class key was not remapped: $mappedDemoMixinClass"
    }
    if (Get-JsonProperty $refmapNotch "com/example/mixin/DemoMixin") {
        throw "Refmap still contains original nested DemoMixin class key."
    }
    if (-not (Get-JsonProperty $refmapSearge $mappedMixinClasses["com/example/mixin/sub/NestedMixin"])) {
        throw "Refmap nested mixin class key was not remapped: com/example/mixin/sub/NestedMixin"
    }
    if ((Get-JsonProperty (Get-JsonProperty $refmapNotch $mappedDemoMixinClass) "self") -ne "com/example/mixin/DemoMixin") {
        throw "Refmap value should remain unchanged for mixin key remapping."
    }
    if ((Get-JsonProperty (Get-JsonProperty $refmapMappings $mappedDemoMixinClass) "renderShadows") -ne "Lcom/example/TargetRenderer;readyUp()V") {
        throw "Refmap target reference should remain unchanged after structured remap."
    }
    if ((Get-JsonProperty (Get-JsonProperty $refmapMappings $mappedNoRemapMixinClass) "keepOriginalSelectors") -ne $noRemapTargetReference) {
        throw "Refmap no-remap target reference should remain unchanged after structured remap."
    }

    $mixinConfigEntry = $zip.GetEntry("mixins.example.json")
    if (-not $mixinConfigEntry) {
        throw "Missing mixins.example.json entry."
    }
    $stream = $mixinConfigEntry.Open()
    try {
        $ms = New-Object System.IO.MemoryStream
        $stream.CopyTo($ms)
        $mixinConfigText = [System.Text.Encoding]::UTF8.GetString($ms.ToArray())
    } finally {
        $stream.Dispose()
    }
    $mappedMixinPackage = $mappedDemoMixinClass.Substring(0, $mappedDemoMixinClass.LastIndexOf('/')).Replace('/', '.')
    $mappedDemoMixinSimple = $mappedDemoMixinClass.Substring($mappedDemoMixinClass.LastIndexOf('/') + 1)
    if (-not $mixinConfigText.Contains('"package": "' + $mappedMixinPackage + '"')) {
        throw "Mixin JSON package was not remapped: $mappedMixinPackage"
    }
    if (-not $mixinConfigText.Contains('"refmap": "iris.refmap.json"')) {
        throw "Mixin JSON refmap path should remain unchanged."
    }
    if (-not $mixinConfigText.Contains('"' + $mappedDemoMixinSimple + '"')) {
        throw "Mixin JSON class list was not remapped: $mappedDemoMixinSimple"
    }
    if ($mixinConfigText.Contains('"DemoMixin"')) {
        throw "Mixin JSON still contains original DemoMixin class name."
    }
    if ($mixinConfigText.Contains('"com.example.mixin.DummyMixinPlugin"')) {
        throw "Mixin JSON still contains original plugin class name."
    }
    Assert-MixinConfigClassesResolvable $zip $mixinConfigText "mixins.example.json"

    if (Select-String -LiteralPath $map -SimpleMatch "com/example/mixin/ShadowProbeMixin.frameCount I ->" -Quiet) {
        throw "Mixin shadow field should not be renamed: com/example/mixin/ShadowProbeMixin.frameCount I"
    }
    if (Select-String -LiteralPath $map -SimpleMatch "com/example/mixin/ShadowProbeMixin.keepMeToo()V ->" -Quiet) {
        throw "Mixin shadow method should not be renamed: com/example/mixin/ShadowProbeMixin.keepMeToo()V"
    }
    if (-not $zip.GetEntry("$mappedShadowProbeClass.class")) {
        throw "Missing mapped ShadowProbeMixin class entry: $mappedShadowProbeClass.class"
    }

    foreach ($entryName in @("mixins.example.json", "mixins.ownerrefs.json", "iris.refmap.json")) {
        if (-not $zip.GetEntry($entryName)) {
            throw "Expected mixin resource entry was not preserved: $entryName"
        }
    }
    foreach ($name in $mixinClassNames) {
        $mappedName = $mappedMixinClasses[$name]
        if (-not $zip.GetEntry("$mappedName.class")) {
            throw "Expected mapped mixin entry was not written: $mappedName.class"
        }
        if ($zip.GetEntry("$name.class")) {
            throw "Original mixin entry should be renamed by default: $name.class"
        }
    }
    foreach ($name in $pluginFilteredMixinClassNames) {
        if (Select-String -LiteralPath $map -SimpleMatch "$name ->" -Quiet) {
            throw "Mixin class used by plugin prefix filters should keep its original runtime name: $name"
        }
        if (-not $zip.GetEntry("$name.class")) {
            throw "Expected plugin-filtered mixin entry to keep original name: $name.class"
        }
    }
    if (-not $mixinConfigText.Contains('"impl.sodium.PluginFilteredSodiumMixin"')) {
        throw "Plugin-filtered Sodium mixin should stay under the original JSON class name."
    }
    if (-not $mixinConfigText.Contains('"impl.vanilla.PluginFilteredVanillaMixin"')) {
        throw "Plugin-filtered Vanilla mixin should stay under the original JSON class name."
    }

    Assert-BridgeLineNumberTable $obfJar $mappedBridgeMixinClass "BridgeStorageMixin"
    Assert-BridgeLineNumberTable $obfJar $mappedBridgeTargetClass "BridgeTarget"
    Assert-BridgeMixinCompatible $obfJar $mappedBridgeMixinClass $mappedBridgeTargetClass "BridgeStorageMixin -> BridgeTarget"

    $targetBytes = Read-ZipEntryBytes $obfJar "com/example/TargetRenderer.class"
    if ((IndexOfBytes $targetBytes ([System.Text.Encoding]::UTF8.GetBytes("LocalVariableTable"))) -lt 0) {
        throw "MixinExtras @Local(name=...) target should keep LocalVariableTable: com/example/TargetRenderer"
    }
    if ((IndexOfBytes $targetBytes ([System.Text.Encoding]::UTF8.GetBytes("trackedLocal"))) -lt 0) {
        throw "MixinExtras @Local(name=...) target should keep named local variable: trackedLocal"
    }
    $bareTargetBytes = Read-ZipEntryBytes $obfJar ($mappedBareLocalTargetClass + ".class")
    if ((IndexOfBytes $bareTargetBytes ([System.Text.Encoding]::UTF8.GetBytes("LocalVariableTable"))) -lt 0) {
        throw "MixinExtras @Local target should keep LocalVariableTable: com/example/BareLocalTarget"
    }
    if ((IndexOfBytes $bareTargetBytes ([System.Text.Encoding]::UTF8.GetBytes("localValue"))) -lt 0) {
        throw "MixinExtras @Local target should keep unnamed local variable: localValue"
    }
} finally {
    $zip.Dispose()
}

if (Select-String -LiteralPath $map -SimpleMatch "com/example/TargetRenderer.renderShadows()V ->" -Quiet) {
    throw "Mixin target method should remain unchanged: com/example/TargetRenderer.renderShadows()V"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/TargetRenderer.readyUp()V ->" -Quiet) {
    throw "Mixin target method should remain unchanged: com/example/TargetRenderer.readyUp()V"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/TargetRenderer.frameCount I ->" -Quiet) {
    throw "Mixin target field should remain unchanged: com/example/TargetRenderer.frameCount I"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/TargetRenderer.invokeOnly()V ->" -Quiet) {
    throw "Mixin invoker target method should remain unchanged: com/example/TargetRenderer.invokeOnly()V"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/TargetRenderer.relay(Lcom/example/MixinDependency;)Lcom/example/MixinDependency; ->" -Quiet) {
    throw "Mixin descriptor target method should remain unchanged: com/example/TargetRenderer.relay(Lcom/example/MixinDependency;)Lcom/example/MixinDependency;"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/NoRemapTarget ->" -Quiet) {
    throw "remap=false mixin target class should not be remapped: com/example/NoRemapTarget"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/NoRemapDependency ->" -Quiet) {
    throw "remap=false mixin target descriptor class should not be remapped: com/example/NoRemapDependency"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/NestedMixinTarget ->" -Quiet) {
    throw "Nested JAR Mixin target class should not be remapped: com/example/NestedMixinTarget"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/NestedMixinDependency ->" -Quiet) {
    throw "Nested JAR Mixin target descriptor class should not be remapped: com/example/NestedMixinDependency"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/nested/NestedExternalChild ->" -Quiet) {
    throw "Nested JAR classes must keep their names to preserve embedded-module access: com/example/nested/NestedExternalChild"
}
Assert-NestedJarEntryExists $obfJar "META-INF/jarjar/nested-mixin.jar" "com/example/nested/NestedExternalChild.class"
Assert-NestedJarEntryExists $obfJar "META-INF/jarjar/nested-mixin.jar" "com/example/nested/NestedInheritedInterfaceChild.class"
if (Select-String -LiteralPath $map -SimpleMatch "com/example/NestedDependencyBase.impacts Ljava/util/Map; ->" -Quiet) {
    throw "Member inherited by a nested dependency class should not be renamed: com/example/NestedDependencyBase.impacts"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/NestedDependencyBase.registerAll()V ->" -Quiet) {
    throw "Method inherited by a nested dependency class should not be renamed: com/example/NestedDependencyBase.registerAll()V"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/contract/NestedContract.isRemoved()Z ->" -Quiet) {
    throw "Nested interface contract must keep the inherited outer implementation name: com/example/contract/NestedContract.isRemoved()Z"
}
if (Select-String -LiteralPath $map -SimpleMatch "com/example/contract/NestedContractBase.isRemoved()Z ->" -Quiet) {
    throw "Outer inherited interface implementation must keep the nested contract name: com/example/contract/NestedContractBase.isRemoved()Z"
}

$auxObfJar = Join-Path $root "build\hello-obf-with-aux.jar"
$auxMap = Join-Path $root "build\hello-obf-with-aux.map.txt"
$externalObfJar = Join-Path $root "build\external-deps-obf.jar"
& $java -jar (Join-Path $root "build\kafuscator.jar") -i $helloJar -o $auxObfJar --map $auxMap --seed 7331 --aux $externalJar | Out-Host

if (-not (Test-Path -LiteralPath $externalObfJar)) {
    throw "Auxiliary output JAR was not created: $externalObfJar"
}
if (-not (Select-String -LiteralPath $auxMap -SimpleMatch "# auxiliaryInput:" -Quiet)) {
    throw "Auxiliary input should be recorded in the shared mapping file."
}
if (-not (Select-String -LiteralPath $auxMap -SimpleMatch "# auxiliaryOutput:" -Quiet)) {
    throw "Auxiliary output should be recorded in the shared mapping file."
}
if (-not (Select-String -LiteralPath $auxMap -SimpleMatch "# automaticPackagePrefix:" -Quiet)) {
    throw "Auxiliary obfuscation should record automatic package prefixes."
}
if ((Select-String -LiteralPath $auxMap -SimpleMatch "# runtimeStringClassForInput:").Count -lt 2) {
    throw "Auxiliary obfuscation should record per-input runtime string helpers."
}
if (-not (Select-String -LiteralPath $auxMap -SimpleMatch "com/example/external/ExternalEntry.render(Ljava/lang/StringBuilder;II)V" -Quiet)) {
    throw "Shared aux plan should remap auxiliary abstract method: com/example/external/ExternalEntry.render(Ljava/lang/StringBuilder;II)V"
}

$auxMainClass = Read-JarManifestValue $auxObfJar "Main-Class"
$auxOutput = (& $java -cp "$auxObfJar;$externalObfJar" $auxMainClass).Trim()
if ($auxOutput -ne $originalOutput) {
    throw "Unexpected shared aux output: $auxOutput"
}
$auxVerifiedOutput = (& $java -Xverify:all -cp "$auxObfJar;$externalObfJar" $auxMainClass).Trim()
if ($auxVerifiedOutput -ne $originalOutput) {
    throw "Unexpected shared aux verifier output: $auxVerifiedOutput"
}

$mappedExternalEntryClass = Read-ClassMapping $auxMap "com/example/external/ExternalEntry"
$mappedAuxMainProbeClass = Read-ClassMapping $auxMap "com/example/keep/PackagePrefixProbe"
if (Select-String -LiteralPath $auxMap -SimpleMatch "com/example/Greeter ->" -Quiet) {
    throw "Reflective Class.forName target should not be remapped by default: com/example/Greeter"
}
if ($mappedAuxMainProbeClass.StartsWith("com/example/keep/")) {
    throw "Auxiliary mode should automatically enable package renaming for non-reflective packages: $mappedAuxMainProbeClass"
}
if (Select-String -LiteralPath $auxMap -SimpleMatch "com/example/TargetRenderer ->" -Quiet) {
    throw "Auxiliary mode should keep Mixin annotation target class unchanged: com/example/TargetRenderer"
}
if ((First-TwoPackageParts $mappedAuxMainProbeClass) -eq (First-TwoPackageParts $mappedExternalEntryClass)) {
    throw "Main and auxiliary JAR classes should receive different automatic package prefixes: $mappedAuxMainProbeClass vs $mappedExternalEntryClass"
}
$externalZip = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $externalObfJar))
try {
    if (-not $externalZip.GetEntry("$mappedExternalEntryClass.class")) {
        throw "Auxiliary output does not contain mapped ExternalEntry class: $mappedExternalEntryClass.class"
    }
    if ($externalZip.GetEntry("com/example/external/ExternalEntry.class")) {
        throw "Auxiliary output still contains original ExternalEntry class name."
    }
} finally {
    $externalZip.Dispose()
}

$compatMainJar = Join-Path $root "build\hello-obf-with-compat.jar"
$compatMainMap = Join-Path $root "build\hello-obf-with-compat.map.txt"
$compatExternalJar = Join-Path $root "build\external-deps-obf-with-compat.jar"
$compatExternalMap = Join-Path $root "build\external-deps-obf-with-compat.map.txt"
& $java -jar (Join-Path $root "build\kafuscator.jar") -i $helloJar -o $compatMainJar --map $compatMainMap --seed 7331 --compat $externalJar | Out-Host
& $java -jar (Join-Path $root "build\kafuscator.jar") -i $externalJar -o $compatExternalJar --map $compatExternalMap --seed 7331 --compat $helloJar | Out-Host
$compatMainPrefix = (Select-String -LiteralPath $compatMainMap -SimpleMatch "# automaticPackagePrefix:" | Select-Object -First 1).Line
$compatExternalPrefix = (Select-String -LiteralPath $compatExternalMap -SimpleMatch "# automaticPackagePrefix:" | Select-Object -First 1).Line
if ([string]::IsNullOrWhiteSpace($compatMainPrefix) -or [string]::IsNullOrWhiteSpace($compatExternalPrefix)) {
    throw "Independent compatibility mode should record an automatic package prefix."
}
if ($compatMainPrefix -eq $compatExternalPrefix) {
    throw "Independent compatibility outputs should use different automatic package prefixes."
}

$compatReferenceJar = Join-Path $root "build\hello-obf-compat-reference.jar"
$compatReferenceMap = Join-Path $root "build\hello-obf-compat-reference.map.txt"
& $java -jar (Join-Path $root "build\kafuscator.jar") -i $helloJar -o $compatReferenceJar --map $compatReferenceMap --seed 7331 --compat $compatibilityFixtureJar | Out-Host
if (-not (Select-String -LiteralPath $compatReferenceMap -SimpleMatch "# compatibilityInput: $compatibilityFixtureJar" -Quiet)) {
    throw "Compatibility inputs should be recorded in the mapping file."
}
if (Select-String -LiteralPath $compatReferenceMap -SimpleMatch "com/example/BridgeStorage ->" -Quiet) {
    throw "Class inherited by an external Mixin must not be remapped: com/example/BridgeStorage"
}
if (Select-String -LiteralPath $compatReferenceMap -SimpleMatch "com/example/BridgeStorage.remove(Ljava/lang/Object;)V ->" -Quiet) {
    throw "Member invoked by an external Mixin must not be remapped: com/example/BridgeStorage.remove(Ljava/lang/Object;)V"
}
if (Select-String -LiteralPath $compatReferenceMap -SimpleMatch "com/example/BridgeTarget ->" -Quiet) {
    throw "Mixin target named by an external annotation must not be remapped: com/example/BridgeTarget"
}

$prefixObfJar = Join-Path $root "build\hello-obf-prefix-rules.jar"
$prefixMap = Join-Path $root "build\hello-obf-prefix-rules.map.txt"
& $java -jar (Join-Path $root "build\kafuscator.jar") `
    -i $helloJar `
    -o $prefixObfJar `
    --map $prefixMap `
    --seed 4242 `
    --rename-packages `
    --aux $externalJar `
    --redirect-package-prefix com/example=test/main `
    --redirect-package-prefix com/example/external=test/foreign `
    --keep-package-prefix com/example/keep | Out-Host

$prefixMainClass = Read-JarManifestValue $prefixObfJar "Main-Class"
$prefixOutput = (& $java -cp "$prefixObfJar;$externalObfJar" $prefixMainClass).Trim()
if ($prefixOutput -ne $originalOutput) {
    throw "Unexpected package prefix rule output: $prefixOutput"
}
if (-not (Select-String -LiteralPath $prefixMap -SimpleMatch "# packagePrefix: com/example -> test/main" -Quiet)) {
    throw "Package prefix redirect should be recorded in mapping file."
}
$prefixMappedGreeter = Read-ClassMapping $prefixMap "com/example/Greeter"
if (-not $prefixMappedGreeter.StartsWith("com/example/")) {
    throw "Mixin package should stay in place even when a redirect rule targets it: $prefixMappedGreeter"
}
$prefixMappedExternalEntry = Read-ClassMapping $prefixMap "com/example/external/ExternalEntry"
if (-not $prefixMappedExternalEntry.StartsWith("test/foreign/")) {
    throw "Longer package prefix redirect did not apply to com/example/external/ExternalEntry: $prefixMappedExternalEntry"
}
$prefixMappedKeep = Read-ClassMapping $prefixMap "com/example/keep/PackagePrefixProbe"
if (-not $prefixMappedKeep.StartsWith("com/example/keep/")) {
    throw "Package prefix keep did not apply to com/example/keep/PackagePrefixProbe: $prefixMappedKeep"
}

$conservativeJar = Join-Path $root "build\hello-obf-mixin-conservative.jar"
$conservativeMap = Join-Path $root "build\hello-obf-mixin-conservative.map.txt"
& $java -jar (Join-Path $root "build\kafuscator.jar") -i $helloJar -o $conservativeJar --map $conservativeMap --seed 1337 --rename-packages --mixin-conservative --external-conservative | Out-Host

$conservativeMainClass = Read-JarManifestValue $conservativeJar "Main-Class"
$conservativeOutput = (& $java -cp "$conservativeJar;$externalJar" $conservativeMainClass).Trim()
if ($conservativeOutput -ne $originalOutput) {
    throw "Unexpected conservative mixin output: $conservativeOutput"
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$conservativeZip = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $conservativeJar))
try {
    foreach ($entryName in $originalMixinEntries) {
        if (-not $conservativeZip.GetEntry($entryName)) {
            throw "Expected conservative mixin entry was not preserved: $entryName"
        }
        $originalMixinBytes = Read-ZipEntryBytes $helloJar $entryName
        $conservativeMixinBytes = Read-ZipEntryBytes $conservativeJar $entryName
        Assert-BytesEqual $originalMixinBytes $conservativeMixinBytes "Conservative mixin entry $entryName"
    }
    $originalMixinConfigBytes = Read-ZipEntryBytes $helloJar "mixins.example.json"
    $conservativeMixinConfigBytes = Read-ZipEntryBytes $conservativeJar "mixins.example.json"
    Assert-BytesEqual $originalMixinConfigBytes $conservativeMixinConfigBytes "Conservative mixin config mixins.example.json"
} finally {
    $conservativeZip.Dispose()
}

foreach ($name in $mixinClassNames) {
    if (Select-String -LiteralPath $conservativeMap -SimpleMatch "$name ->" -Quiet) {
        throw "Mixin class should not be remapped by conservative rules: $name"
    }
}
foreach ($name in $pluginFilteredMixinClassNames) {
    if (Select-String -LiteralPath $conservativeMap -SimpleMatch "$name ->" -Quiet) {
        throw "Plugin-filtered mixin class should not be remapped by conservative rules: $name"
    }
}
if (Select-String -LiteralPath $conservativeMap -SimpleMatch "com/example/TargetRenderer ->" -Quiet) {
    throw "Mixin target class should not be remapped by conservative rules: com/example/TargetRenderer"
}
if (Select-String -LiteralPath $conservativeMap -Pattern "^com/example/TargetRenderer\..* -> " -Quiet) {
    throw "Mixin target members should not be remapped by conservative rules: com/example/TargetRenderer"
}
if (Select-String -LiteralPath $conservativeMap -Pattern "^com/example/MixinDependency(\\.| ->).* -> " -Quiet) {
    throw "Classes directly referenced by no-touch mixin code should not be remapped: com/example/MixinDependency"
}
if (Select-String -LiteralPath $conservativeMap -Pattern "^org/spongepowered/asm/mixin.* -> " -Quiet) {
    throw "Mixin framework classes should not be remapped by conservative rules."
}

Write-Host "All checks passed."
