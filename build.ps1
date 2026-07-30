$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
& (Join-Path $root "deps.ps1")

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

$javac = Resolve-JdkTool "javac"
$jar = Resolve-JdkTool "jar"

$build = Join-Path $root "build"
$classes = Join-Path $build "classes"
$stage = Join-Path $build "fat"
$sourcesFile = Join-Path $build "sources.txt"
$outputJar = Join-Path $build "kafuscator.jar"
$manifest = Join-Path $build "kafuscator-manifest.mf"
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

New-Item -ItemType Directory -Force -Path $build | Out-Null

if (Test-Path -LiteralPath $classes) {
    Remove-Item -LiteralPath $classes -Recurse -Force
}
if (Test-Path -LiteralPath $stage) {
    Remove-Item -LiteralPath $stage -Recurse -Force
}

New-Item -ItemType Directory -Force -Path $classes | Out-Null
New-Item -ItemType Directory -Force -Path $stage | Out-Null

$sources = Get-ChildItem -Path (Join-Path $root "src\main\java") -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
[System.IO.File]::WriteAllLines($sourcesFile, $sources, [System.Text.UTF8Encoding]::new($false))

$classpath = (Get-ChildItem -Path (Join-Path $root "lib") -Filter *.jar | ForEach-Object { $_.FullName }) -join ";"

& $javac -encoding UTF-8 -cp $classpath -d $classes "@$sourcesFile"

Copy-Item -Path (Join-Path $classes "*") -Destination $stage -Recurse -Force

Add-Type -AssemblyName System.IO.Compression.FileSystem
Get-ChildItem -Path (Join-Path $root "lib") -Filter *.jar | ForEach-Object {
    $archive = [System.IO.Compression.ZipFile]::OpenRead($_.FullName)
    try {
        foreach ($entry in $archive.Entries) {
            if ($entry.FullName.EndsWith("/")) {
                continue
            }
            $target = Join-Path $stage $entry.FullName
            $targetDir = Split-Path -Parent $target
            if ($targetDir) {
                New-Item -ItemType Directory -Force -Path $targetDir | Out-Null
            }
            [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
        }
    } finally {
        $archive.Dispose()
    }
}

$metaInf = Join-Path $stage "META-INF"
if (Test-Path -LiteralPath $metaInf) {
    Get-ChildItem -Path $metaInf -Recurse -Include *.SF,*.RSA,*.DSA,*.EC -ErrorAction SilentlyContinue |
        Remove-Item -Force
}

if (Test-Path -LiteralPath $outputJar) {
    Remove-Item -LiteralPath $outputJar -Force
}

$manifestContent = @(
    "Manifest-Version: 1.0",
    "Main-Class: dev.mckafei.obf.Main",
    "Implementation-Title: Kafuscator",
    "Implementation-Version: $appVersion",
    ""
) -join "`n"
[System.IO.File]::WriteAllText($manifest, $manifestContent, [System.Text.UTF8Encoding]::new($false))

& $jar --create --file $outputJar --manifest $manifest -C $stage .

Write-Host "Built $outputJar"
