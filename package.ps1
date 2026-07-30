$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$appName = "Kafuscator"
$distRoot = Join-Path $root "dist"
$packageInput = Join-Path $root "build\package-input"
$appImage = Join-Path $distRoot $appName
$zipPath = Join-Path $distRoot "$appName-windows-x64.zip"
$buildInfoPath = Join-Path $root "src\main\java\dev\mckafei\obf\BuildInfo.java"

function Get-BuildInfoString($content, $name) {
    $pattern = 'static\s+final\s+String\s+' + [regex]::Escape($name) + '\s*=\s*"([^"]+)"'
    if ($content -match $pattern) {
        return $Matches[1]
    }
    throw "Could not read BuildInfo.$name."
}

$buildInfoText = [System.IO.File]::ReadAllText($buildInfoPath, [System.Text.Encoding]::UTF8)
$appVersion = Get-BuildInfoString $buildInfoText "VERSION"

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

function Assert-UnderRoot($path) {
    $rootFull = [System.IO.Path]::GetFullPath($root).TrimEnd('\', '/')
    $pathFull = [System.IO.Path]::GetFullPath($path).TrimEnd('\', '/')
    if (-not $pathFull.StartsWith($rootFull + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to modify path outside workspace: $pathFull"
    }
}

function Write-Utf8File($path, $content) {
    $encoding = [System.Text.UTF8Encoding]::new($false)
    [System.IO.File]::WriteAllText($path, $content, $encoding)
}

& (Join-Path $root "build.ps1")

$jpackage = Resolve-JdkTool "jpackage"
New-Item -ItemType Directory -Force -Path $distRoot | Out-Null

Assert-UnderRoot $packageInput
if (Test-Path -LiteralPath $packageInput) {
    Remove-Item -LiteralPath $packageInput -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $packageInput | Out-Null
Copy-Item -LiteralPath (Join-Path $root "build\kafuscator.jar") -Destination $packageInput -Force

Assert-UnderRoot $appImage
Assert-UnderRoot $zipPath

if (Test-Path -LiteralPath $appImage) {
    Remove-Item -LiteralPath $appImage -Recurse -Force
}
if (Test-Path -LiteralPath $zipPath) {
    Remove-Item -LiteralPath $zipPath -Force
}

$packageArgs = @(
    "--type", "app-image",
    "--name", $appName,
    "--input", $packageInput,
    "--main-jar", "kafuscator.jar",
    "--main-class", "dev.mckafei.obf.Main",
    "--dest", $distRoot,
    "--app-version", $appVersion,
    "--vendor", "mckafei",
    "--description", "Java JAR obfuscator",
    "--java-options", "-Dfile.encoding=UTF-8"
)

& $jpackage @packageArgs

$launcher = Join-Path $appImage "Open-Kafuscator.bat"
$launcherContent = @(
    '@echo off',
    'start "" "%~dp0Kafuscator.exe" %*'
) -join [System.Environment]::NewLine
Write-Utf8File $launcher $launcherContent

$readme = Join-Path $appImage "README.txt"
$readmeContent = @(
    "Kafuscator Obfuscator $appVersion",
    "",
    "How to open:",
    "1. Double-click Kafuscator.exe.",
    "2. Or double-click Open-Kafuscator.bat.",
    "",
    "Basic flow:",
    "1. Select the input JAR.",
    "2. Select the output JAR.",
    "3. Confirm the mapping file path.",
    "4. Keep the default options and click Start.",
    "5. You can also drag a JAR or mapping file into the window or onto the launcher.",
    "",
    "Command line:",
    "Kafuscator.exe -i input.jar -o output.jar --map output.map.txt --seed 1337 --rename-packages",
    "",
    "Notes:",
    "- Keep the mapping file private.",
    "- Fixed seeds are useful for reproducing builds.",
    "- Use a different seed for each public release.",
    "- This app image includes a Java runtime."
) -join [System.Environment]::NewLine
Write-Utf8File $readme $readmeContent

Compress-Archive -LiteralPath $appImage -DestinationPath $zipPath -Force

Write-Host "Packaged app image: $appImage"
Write-Host "Packaged zip:       $zipPath"
