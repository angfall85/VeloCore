# Offline JFR analysis of a dedicated-server benchmark (-PserverBench=id -PprofileJfr=true), JDK only.
# Attributes Server-thread allocation samples inside the measured window to subsystems by the first five
# non-JDK frames of each sample, the same method as the Stage 5 report.
param([Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9_-]{1,32}$')][string]$Profile)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$dir = Join-Path $root "run/server-bench-$Profile"
$recording = Join-Path $dir 'server-ticks.jfr'
$json = Join-Path $dir 'server-tick.json'
if (!(Test-Path -LiteralPath $recording -PathType Leaf)) { throw "No recording in $dir" }
$data = Get-Content -LiteralPath $json -Raw | ConvertFrom-Json
$classes = Join-Path $root 'build/jfr-reader'
New-Item -Type Directory -Force -Path $classes | Out-Null
$javaOptions = @("-Djava.io.tmpdir=$classes", "-Duser.home=$classes", "-XX:-UsePerfData")
$csv = Join-Path $dir 'allocations.csv'
$prev = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
& "$env:JAVA_HOME/bin/java.exe" @javaOptions "$PSScriptRoot/AllocationReport.java" $recording `
    $data.allocation.startEpochMs $data.allocation.endEpochMs > $csv 2> (Join-Path $dir 'gc.csv')
$code = $LASTEXITCODE
$ErrorActionPreference = $prev
if ($code) { throw "JFR read failed. See $dir/gc.csv" }
$rows = Import-Csv -LiteralPath $csv | Where-Object { $_.phase -eq 'window1' -and $_.thread -eq 'Server thread' }
$groups = [ordered]@{
    'Brain'                              = 'Brain\.'
    'Brain.getRunningBehaviors'          = 'Brain\.getRunningBehaviors'
    'GateBehavior'                       = 'GateBehavior\.'
    'PoiManager.getInChunk'              = 'PoiManager\.getInChunk'
    'BlockCollisions'                    = 'BlockCollisions\.'
    'CollisionGetter.findSupportingBlock' = 'findSupportingBlock'
    'CollisionGetter.noCollision'        = 'noCollision'
    'ItemEntity.tick'                    = 'ItemEntity\.tick'
    # Allocated directly by VeloCore code: the sampled frame is a VeloCore class or a merged velocore$ handler.
    'VeloCore (top frame)'               = '^(CollisionSupport|CollisionFlags|MixinAudit)\.|^\w+\.velocore\$'
}
$total = ($rows | Measure-Object -Property estimatedBytes -Sum).Sum
$result = [ordered]@{ profile = $Profile; serverThreadMiB = [Math]::Round($total / 1MB, 1) }
foreach ($name in $groups.Keys) {
    $sum = ($rows | Where-Object { $_.stack -match $groups[$name] } | Measure-Object -Property estimatedBytes -Sum).Sum
    $result[$name] = [Math]::Round([double]$sum / 1MB, 1)
}
[pscustomobject]$result
