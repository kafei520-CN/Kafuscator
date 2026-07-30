$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$version = "1.12.0"
$toolDir = Join-Path $root "tools\vineflower"
$jarPath = Join-Path $toolDir "vineflower-$version.jar"
$githubUrl = "https://github.com/Vineflower/vineflower/releases/download/$version/vineflower-$version.jar"
$mavenUrl = "https://repo1.maven.org/maven2/org/vineflower/vineflower/$version/vineflower-$version.jar"

New-Item -ItemType Directory -Force -Path $toolDir | Out-Null

if (-not (Test-Path -LiteralPath $jarPath)) {
    $tmp = "$jarPath.download"
    if (Test-Path -LiteralPath $tmp) {
        Remove-Item -LiteralPath $tmp -Force
    }

    try {
        Write-Host "Downloading Vineflower $version from GitHub..."
        Invoke-WebRequest -Uri $githubUrl -OutFile $tmp -UseBasicParsing
    } catch {
        Write-Host "GitHub download failed, trying Maven Central..."
        Invoke-WebRequest -Uri $mavenUrl -OutFile $tmp -UseBasicParsing
    }

    if ((Get-Item -LiteralPath $tmp).Length -lt 100000) {
        Remove-Item -LiteralPath $tmp -Force
        throw "Downloaded Vineflower jar is unexpectedly small."
    }

    Move-Item -LiteralPath $tmp -Destination $jarPath -Force
}

Write-Output $jarPath
