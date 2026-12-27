param(
    [ValidateSet('run', 'sum')][string]$Mode = 'run',
    [ValidateSet('client', 'server')][string]$Side,
    [string]$Prefix,                                        # unique series name
    [string[]]$Versions = @('21.1.22', '21.1.268')
)
# Interleaved comparison on two NeoForge versions: A = all modules off, B = VeloCore. Every version gets the order
# A B B A, and the versions alternate, so slow drift of the machine affects all of them alike. One run at a time.
$w = $env:VELOCORE_HOME
$project = Split-Path (Split-Path $PSScriptRoot)
$plan = @(@(0, 'A1'), @(1, 'A1'), @(1, 'B1'), @(0, 'B1'), @(0, 'B2'), @(1, 'B2'), @(1, 'A2'), @(0, 'A2'))
function Get-Id($v, $slot) { "$Prefix-$($v.Replace('.','_'))-$slot" }
if ($Mode -eq 'run') {
    foreach ($step in $plan) {
        $v = $Versions[$step[0]]; $slot = $step[1]
        $config = if ($slot -like 'A*') { "$project\tests\config\all-off.toml" } else { '' }
        $cpu = [math]::Round((Get-Counter '\Processor(_Total)\% Processor Time' -SampleInterval 2 -ErrorAction SilentlyContinue).CounterSamples[0].CookedValue)
        $json = & "$PSScriptRoot\neo-run.ps1" -NeoVersion $v -Side $Side -Id (Get-Id $v $slot) -Jar "$w\stage12\jars\velocore-0.3.0-beta-bench.jar" -Config $config -Seconds 45 -Xmx 4G
        $r = $json | ConvertFrom-Json
        "$($r.id) ok=$($r.ok) $($r.seconds)s cpuBefore=$cpu% $($r.failures -join '; ')"
    }
    exit 0
}
$metrics = if ($Side -eq 'server') {
    [ordered]@{ 'server alloc MiB' = { $args[0].allocation.serverAllocatedBytes / 1MB }; 'GC ms' = { $args[0].gc.collectionMs }; 'MSPT mean' = { $args[0].ticks.meanMs }; 'MSPT p99' = { $args[0].ticks.p99Ms } }
} else {
    [ordered]@{ 'total alloc MiB' = { $args[0].allocation.totalAllocatedBytes / 1MB }; 'render alloc MiB' = { $args[0].allocation.renderAllocatedBytes / 1MB }
        'server alloc MiB' = { $args[0].allocation.serverAllocatedBytes / 1MB }; 'GC ms' = { $args[0].gc.collectionMs }; 'FPS' = { $args[0].frames.fps }
        '1% low FPS' = { $args[0].frames.low1Fps }; 'rebuild ms' = { $args[0].rebuild.rebuildMs }; 'chunk mean ms' = { $args[0].chunkTimes.meanMs }; 'world load ms' = { $args[0].worldLoadMs } }
}
foreach ($v in $Versions) {
    "== $v $Side"
    $runs = [ordered]@{}
    foreach ($slot in 'A1', 'B1', 'B2', 'A2') {
        $file = if ($Side -eq 'server') { "server-bench-$(Get-Id $v $slot)\server-tick.json" } else { "bench-$(Get-Id $v $slot)\fresh.json" }
        $runs[$slot] = [IO.File]::ReadAllText("$w\stage11\runs\$file") | ConvertFrom-Json
    }
    foreach ($m in $metrics.Keys) {
        $x = @{}; foreach ($slot in $runs.Keys) { $x[$slot] = [double](& $metrics[$m] $runs[$slot]) }
        $a = ($x.A1 + $x.A2) / 2; $b = ($x.B1 + $x.B2) / 2
        $apart = [math]::Max($x.B1, $x.B2) -lt [math]::Min($x.A1, $x.A2) -or [math]::Min($x.B1, $x.B2) -gt [math]::Max($x.A1, $x.A2)
        '{0,-18} A {1,9:N2} {2,9:N2} | B {3,9:N2} {4,9:N2} | {5,9:N2} -> {6,9:N2}  {7,6:N1}%  apart={8}' -f $m, $x.A1, $x.A2, $x.B1, $x.B2, $a, $b, $(if ($a) { ($b - $a) / $a * 100 }), $apart
    }
}
