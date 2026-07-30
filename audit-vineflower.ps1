param(
    [string] $InputJar = "E:\Project\NT\build\libs\nt-1.0.1-obf.jar",

    [string] $OutputDir,

    [string[]] $Needles = @(
        "getScreen",
        "setNewScreen",
        "isProtected",
        "validate",
        "TitleScreen",
        "ValidationScreen",
        "StartupGuard",
        "confirmButton",
        "tokenInput",
        "IProtectionGate",
        "ProtectionGate",
        "ProtectionException",
        "DeviceFingerprint"
    )
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$inputPath = [System.IO.Path]::GetFullPath($InputJar)
if (-not $OutputDir) {
    $baseName = [System.IO.Path]::GetFileNameWithoutExtension($inputPath)
    $OutputDir = Join-Path $root "build\vineflower-audit\$baseName"
}

& (Join-Path $root "decompile-vineflower.ps1") -InputJar $inputPath -OutputDir $OutputDir -Clean

$files = Get-ChildItem -LiteralPath $OutputDir -Recurse -File -Include *.java,*.kt,*.txt
Write-Host ""
Write-Host "Vineflower audit:"
Write-Host "Input:  $inputPath"
Write-Host "Output: $([System.IO.Path]::GetFullPath($OutputDir))"
Write-Host ""

$foundAny = $false
foreach ($needle in $Needles) {
    $matches = @($files | Select-String -SimpleMatch -Pattern $needle -ErrorAction SilentlyContinue)
    if ($matches.Count -eq 0) {
        Write-Host "MISSING $needle"
        continue
    }

    $foundAny = $true
    Write-Host "FOUND   $needle"
    foreach ($match in $matches | Select-Object -First 12) {
        $outputFull = [System.IO.Path]::GetFullPath($OutputDir).TrimEnd('\', '/')
        $matchFull = [System.IO.Path]::GetFullPath($match.Path)
        if ($matchFull.StartsWith($outputFull + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) {
            $relative = $matchFull.Substring($outputFull.Length + 1)
        } else {
            $relative = $matchFull
        }
        Write-Host ("  {0}:{1}: {2}" -f $relative, $match.LineNumber, $match.Line.Trim())
    }
    if ($matches.Count -gt 12) {
        Write-Host "  ... $($matches.Count - 12) more"
    }
}

if ($foundAny) {
    exit 1
}
