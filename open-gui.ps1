param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]] $Files
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$appJar = Join-Path $root "build\kafuscator.jar"

function Resolve-JavaLauncher {
    if ($env:JAVA_HOME) {
        $javaw = Join-Path $env:JAVA_HOME "bin\javaw.exe"
        if (Test-Path -LiteralPath $javaw) {
            return $javaw
        }

        $java = Join-Path $env:JAVA_HOME "bin\java.exe"
        if (Test-Path -LiteralPath $java) {
            return $java
        }
    }

    $cmd = Get-Command javaw -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }

    $cmd = Get-Command java -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }

    throw "Java was not found. Install a JDK or set JAVA_HOME."
}

function Quote-ProcessArgument($value) {
    '"' + ($value -replace '"', '\"') + '"'
}

if (-not (Test-Path -LiteralPath $appJar)) {
    & (Join-Path $root "build.ps1")
}

$java = Resolve-JavaLauncher
$arguments = @("-jar", (Quote-ProcessArgument $appJar), "--gui")
foreach ($file in $Files) {
    $arguments += Quote-ProcessArgument $file
}
Start-Process -FilePath $java -ArgumentList ($arguments -join " ") -WorkingDirectory $root
