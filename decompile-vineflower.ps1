param(
    [Parameter(Mandatory = $true)]
    [string] $InputJar,

    [string] $OutputDir,

    [switch] $Clean,

    [switch] $ListFiles,

    [switch] $OpenFolder
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path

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

function Assert-SafeCleanPath($path) {
    $full = [System.IO.Path]::GetFullPath($path).TrimEnd('\', '/')
    $rootFull = [System.IO.Path]::GetFullPath($root).TrimEnd('\', '/')
    if (-not $full.StartsWith($rootFull + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to clean output outside this workspace: $full"
    }
    if ($full.Length -le ($rootFull.Length + 8)) {
        throw "Refusing to clean a broad workspace path: $full"
    }
}

$inputPath = [System.IO.Path]::GetFullPath($InputJar)
if (-not (Test-Path -LiteralPath $inputPath -PathType Leaf)) {
    throw "Input jar does not exist: $inputPath"
}

if (-not $OutputDir) {
    $baseName = [System.IO.Path]::GetFileNameWithoutExtension($inputPath)
    $OutputDir = Join-Path $root "build\vineflower\$baseName"
}
$outputPath = [System.IO.Path]::GetFullPath($OutputDir)

if ($Clean -and (Test-Path -LiteralPath $outputPath)) {
    Assert-SafeCleanPath $outputPath
    Remove-Item -LiteralPath $outputPath -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $outputPath | Out-Null

$java = Resolve-JdkTool "java"
$vineflowerJar = & (Join-Path $root "deps-vineflower.ps1") | Select-Object -Last 1

& $java -jar $vineflowerJar $inputPath $outputPath
if ($LASTEXITCODE -ne 0) {
    throw "Vineflower failed with exit code $LASTEXITCODE."
}

Write-Host "Vineflower output: $outputPath"

$javaFiles = @(Get-ChildItem -LiteralPath $outputPath -Recurse -File -Filter *.java -ErrorAction SilentlyContinue)
Write-Host "Decompiled java files: $($javaFiles.Count)"
if ($ListFiles) {
    foreach ($file in $javaFiles) {
        Write-Host $file.FullName
    }
}

if ($OpenFolder) {
    Start-Process -FilePath explorer.exe -ArgumentList @($outputPath)
}
