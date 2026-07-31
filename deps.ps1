$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$lib = Join-Path $root "lib"
New-Item -ItemType Directory -Force -Path $lib | Out-Null

$asmVersion = "9.7.1"
$base = "https://repo.maven.apache.org/maven2/org/ow2/asm"
$artifacts = @(
    "asm",
    "asm-commons",
    "asm-tree",
    "asm-analysis"
)

foreach ($artifact in $artifacts) {
    $file = Join-Path $lib "$artifact-$asmVersion.jar"
    if (Test-Path -LiteralPath $file) {
        continue
    }

    $url = "$base/$artifact/$asmVersion/$artifact-$asmVersion.jar"
    Write-Host "Downloading $url"
    Invoke-WebRequest -Uri $url -OutFile $file
}

Write-Host "Dependencies are ready in $lib"
