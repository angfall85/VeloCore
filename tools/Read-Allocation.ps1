# Offline analysis using only the configured JDK. Raw recordings stay in the test profile.
param([Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9_-]{1,32}$')][string]$Profile)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$dir = Join-Path $root "run/bench-$Profile"
$recording = Join-Path $dir 'allocations.jfr'
if (!(Test-Path -LiteralPath $recording -PathType Leaf)) { throw "No recording in $dir" }
$limits = foreach ($item in (Get-ChildItem -Path "$dir/fresh.json","$dir/reload*.json" |
    ForEach-Object { Get-Content $_.FullName -Raw | ConvertFrom-Json } | Sort-Object visit)) {
    $item.allocation.startEpochMs
    $item.allocation.endEpochMs
}
if (!$limits -or $limits.Count -lt 4) { throw 'Incomplete benchmark' }
$classes = Join-Path $root 'build/jfr-reader'
New-Item -Type Directory -Force -Path $classes | Out-Null
$javaOptions = @("-Djava.io.tmpdir=$classes", "-Duser.home=$classes", "-XX:-UsePerfData")
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
& "$env:JAVA_HOME/bin/java.exe" @javaOptions "$PSScriptRoot/AllocationReport.java" $recording @limits > "$dir/allocations.csv" 2> "$dir/gc.csv"
$code = $LASTEXITCODE
$ErrorActionPreference = $prevEap
if ($code) { throw "JFR read failed. See $dir/gc.csv" }
Write-Output "Saved allocations.csv and gc.csv in $dir"
