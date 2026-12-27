param(
    [ValidateSet('run', 'sum')][string]$Mode = 'run',
    [ValidateSet('client', 'server', 'pregen')][string]$Side,
    [string]$Prefix,                         # unique series name
    [int]$Rounds = 5,
    [int]$FirstRound = 1,
    [string]$Only = ''                       # run only these configurations, e.g. "off,v030"
)
# The five configurations of Stage 13, one game at a time; every round starts with another configuration.
#   off       client/server: VeloCore 0.3.0 with every module off (no mixin applied); pregen: no VeloCore JAR at all
#   v020      VeloCore 0.2.0-beta (its own benchmark JAR; pregen: the release JAR)
#   v030      VeloCore 0.3.0-beta
#   stack     Sodium, Iris (no shader pack), Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling; VeloCore as in "off"
#   stack030  the same mods with VeloCore 0.3.0-beta
$ErrorActionPreference = 'Stop'
$w = $env:VELOCORE_HOME
$project = Split-Path (Split-Path $PSScriptRoot)
$mods = "$project\compat-mods"
$serverStack = "$mods\lithium-neoforge-0.15.4+mc1.21.1.jar", "$mods\ferritecore-7.0.3-neoforge.jar", "$mods\modernfix-neoforge-5.28.0+mc1.21.1.jar"
$clientStack = @("$mods\sodium-neoforge-0.8.15+mc1.21.1.jar", "$mods\iris-neoforge-1.8.14-beta.1+mc1.21.1.jar",
    "$mods\ImmediatelyFast-NeoForge-1.6.15+1.21.1.jar", "$mods\entityculling-neoforge-1.12.3-mc1.21.1.jar") + $serverStack
$bench = @{ v020 = "$w\stage11\jars\velocore-0.2.0-beta-bench.jar"; v030 = "$w\stage12\jars\velocore-0.3.0-beta-bench.jar" }
$configs = 'off', 'v020', 'v030', 'stack', 'stack030'
$allOff = "$project\tests\config\all-off.toml"

function Get-ResultFile([string]$id) {
    switch ($Side) {
        'client' { "$w\stage11\runs\bench-$id\fresh.json" }
        'server' { "$w\stage11\runs\server-bench-$id\server-tick.json" }
        'pregen' { "$w\stage13\pregen\$id\pregen.json" }
    }
}
if ($Mode -eq 'run') {
    for ($r = $FirstRound; $r -lt $FirstRound + $Rounds; $r++) {
        for ($k = 0; $k -lt $configs.Count; $k++) {
            $c = $configs[($k * $(if ($r % 2) { 1 } else { 4 }) + $r) % 5]     # odd rounds forwards, even rounds backwards
            if ($Only -and ($Only -split ',') -notcontains $c) { continue }
            $id = "$Prefix-$c-$r"
            $stack = @(if ($c -like 'stack*') { if ($Side -eq 'client') { $clientStack } else { $serverStack } })
            $cpu = [math]::Round((Get-Counter '\Processor(_Total)\% Processor Time' -SampleInterval 2 -ErrorAction SilentlyContinue).CounterSamples[0].CookedValue)
            if ($Side -eq 'pregen') {
                $velo = @(switch ($c) { 'v020' { "$project\release\velocore-0.2.0-beta.jar" } 'v030' { "$project\release\velocore-0.3.0-beta.jar" } 'stack030' { "$project\release\velocore-0.3.0-beta.jar" } })
                $o = & "$PSScriptRoot\pregen.ps1" -Id $id -Mods (@("$mods\Chunky-NeoForge-1.4.23.jar") + $velo + $stack) | ConvertFrom-Json
            } else {
                $o = & "$project\tools\stage11\neo-run.ps1" -NeoVersion 21.1.268 -Side $Side -Id $id -Mods $stack -AllowMissing -Seconds 45 -Xmx 4G `
                    -Jar $(if ($c -eq 'v020') { $bench.v020 } else { $bench.v030 }) -Config $(if ($c -in 'off', 'stack') { $allOff } else { '' }) | ConvertFrom-Json
            }
            "$id ok=$($o.ok) $($o.seconds)s cpuBefore=$cpu% $($o.modules_fresh)$($o.modules_server) $($o.failures -join '; ')"
        }
    }
    exit 0
}
$metrics = switch ($Side) {
    'client' { [ordered]@{
        'Average FPS' = { param($d) $d.frames.fps }
        '1% Low FPS' = { param($d) $d.frames.low1Fps }
        '0.1% Low FPS' = { param($d) $d.frames.low01Fps }
        'frame time mean ms' = { param($d) $d.frames.times.meanMs }
        'frame time p99 ms' = { param($d) $d.frames.times.p99Ms }
        'frame time p99.9 ms' = { param($d) $d.frames.times.p999Ms }
        'integrated MSPT mean' = { param($d) $d.ticks.meanMs }
        'integrated MSPT p99' = { param($d) $d.ticks.p99Ms }
        'heap used mean MiB' = { param($d) ($d.memory | Measure-Object heapUsedBytes -Average).Average / 1MB }
        'working set max MiB' = { param($d) ($d.memory | Measure-Object workingSetBytes -Maximum).Maximum / 1MB }
        'total alloc MiB' = { param($d) $d.allocation.totalAllocatedBytes / 1MB }
        'render alloc MiB' = { param($d) $d.allocation.renderAllocatedBytes / 1MB }
        'server alloc MiB' = { param($d) $d.allocation.serverAllocatedBytes / 1MB }
        'GC count' = { param($d) $d.gc.collections }
        'GC ms' = { param($d) $d.gc.collectionMs }
        'section rebuild ms' = { param($d) $d.rebuild.rebuildMs }
        'chunk generation mean ms' = { param($d) $d.chunkTimes.meanMs }
        'world creation ms' = { param($d) $d.worldLoadMs } } }
    'server' { [ordered]@{
        'MSPT mean' = { param($d) $d.ticks.meanMs }
        'MSPT p50' = { param($d) $d.ticks.p50Ms }
        'MSPT p99' = { param($d) $d.ticks.p99Ms }
        'TPS' = { param($d) $d.tps }
        'heap used mean MiB' = { param($d) ($d.memory | Measure-Object heapUsedBytes -Average).Average / 1MB }
        'working set max MiB' = { param($d) ($d.memory | Measure-Object workingSetBytes -Maximum).Maximum / 1MB }
        'server alloc MiB' = { param($d) $d.allocation.serverAllocatedBytes / 1MB }
        'total alloc MiB' = { param($d) $d.allocation.totalAllocatedBytes / 1MB }
        'GC count' = { param($d) $d.gc.collections }
        'GC ms' = { param($d) $d.gc.collectionMs } } }
    'pregen' { [ordered]@{
        'chunks per second' = { param($d) $d.chunksPerSecond }
        'generation s' = { param($d) $d.generationSeconds }
        'process CPU s' = { param($d) $d.processCpuSeconds }
        'allocated MiB' = { param($d) $d.allocatedMiB }
        'GC count' = { param($d) $d.gcCount }
        'GC pause ms' = { param($d) $d.gcPauseMs }
        'live heap at end MiB' = { param($d) $d.liveHeapMiB }
        'peak working set MiB' = { param($d) $d.peakWorkingSetMiB }
        'server start s' = { param($d) $d.startSeconds } } }
}
function Get-Median($v) { $s = @($v | Sort-Object); $n = $s.Count; if ($n % 2) { $s[($n - 1) / 2] } else { ($s[$n / 2 - 1] + $s[$n / 2]) / 2 } }
$data = @{}
foreach ($c in $configs) {
    $data[$c] = [ordered]@{}
    for ($r = $FirstRound; $r -lt $FirstRound + $Rounds; $r++) {
        $f = Get-ResultFile "$Prefix-$c-$r"
        if (Test-Path $f) { $data[$c]["r$r"] = [IO.File]::ReadAllText($f) | ConvertFrom-Json }
    }
}
"$Side $Prefix runs: $(($configs | ForEach-Object { "$_=$($data[$_].Count)" }) -join ' ')"
'median [min .. max], change of the median, how many rounds are lower/higher than the base run of the same round'
foreach ($m in $metrics.Keys) {
    "== $m"
    $v = @{}
    foreach ($c in $configs) { $v[$c] = [ordered]@{}; foreach ($r in $data[$c].Keys) { $v[$c][$r] = [double](& $metrics[$m] $data[$c][$r]) } }
    foreach ($pair in @('off', ''), @('v020', 'off'), @('v030', 'off'), @('stack', ''), @('stack030', 'stack')) {
        $c = $pair[0]; $b = $pair[1]
        if (-not $v[$c].Count) { continue }
        $x = @($v[$c].Values); $med = Get-Median $x; $range = $x | Measure-Object -Minimum -Maximum
        $note = ''
        if ($b -and $v[$b].Count) {
            $bm = Get-Median @($v[$b].Values); $lo = 0; $hi = 0
            foreach ($r in $v[$c].Keys) { if ($v[$b].Contains($r)) { if ($v[$c][$r] -lt $v[$b][$r]) { $lo++ } elseif ($v[$c][$r] -gt $v[$b][$r]) { $hi++ } } }
            $note = '{0,7:+0.0;-0.0;0.0}% vs {1,-5} lower {2} higher {3}' -f $(if ($bm) { 100 * ($med / $bm - 1) } else { 0 }), $b, $lo, $hi
        }
        '{0,-9} {1,10:n2}  [{2:n2} .. {3:n2}]  {4}' -f $c, $med, $range.Minimum, $range.Maximum, $note
    }
}
