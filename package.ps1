$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$appName = "Kafuscator"
$distRoot = Join-Path $root "dist"
$packageInput = Join-Path $root "build\package-input"
$appImage = Join-Path $distRoot $appName
$zipPath = Join-Path $distRoot "$appName-windows-x64.zip"
$buildInfoPath = Join-Path $root "src\main\java\dev\mckafei\obf\BuildInfo.java"
$userGuidePath = Join-Path $root "docs\USER_GUIDE.md"
$licensePath = Join-Path $root "LICENSE"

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

if (-not (Test-Path -LiteralPath $userGuidePath -PathType Leaf)) {
    throw "User guide does not exist: $userGuidePath"
}
if (-not (Test-Path -LiteralPath $licensePath -PathType Leaf)) {
    throw "License does not exist: $licensePath"
}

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

Copy-Item -LiteralPath $userGuidePath -Destination (Join-Path $appImage "README.md") -Force
Copy-Item -LiteralPath $licensePath -Destination (Join-Path $appImage "LICENSE") -Force

Compress-Archive -LiteralPath $appImage -DestinationPath $zipPath -Force

Write-Host "Packaged app image: $appImage"
Write-Host "Packaged zip:       $zipPath"
