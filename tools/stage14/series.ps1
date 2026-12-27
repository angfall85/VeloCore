param(
    [ValidateSet('run', 'sum')][string]$Mode = 'run',
    [ValidateSet('fly', 'gen')][string]$Kind,
    [string]$Prefix,                         # unique series name
    [string]$Configs,                        # comma-separated, see below; the first one (or "stack") is the base of the comparison
    [int]$Rounds = 5,
    [int]$FirstRound = 1,
    [int]$Speed = 20,                        # fly: blocks per second (sprint flying in creative mode: about 22)
    [string]$Jar100                          # another benchmark JAR for off, v100 and stack*
)
# Interleaved comparisons, one game at a time, every run in a new profile and world. The computer must be idle.
#   off       VeloCore with every module off (no mixin applied)
#   v030      0.3.0-beta: the old NoiseBuffers with the benchmark classes of Stage 14
#   v100      1.0.0
#   stack     Sodium, Iris (no shader pack), Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling; VeloCore as in "off"
#   stack100  the same mods with VeloCore 1.0.0
# fly: a client flies over new terrain (fresh.json) and, after reopening the world, over the saved chunks (reload.json).
# gen: five squares of 400 chunks on a dedicated server up to SURFACE and then FULL (tools/stage12), three of them measured.
$ErrorActionPreference = 'Stop'
$w = $env:VELOCORE_HOME
$project = Split-Path (Split-Path $PSScriptRoot)
$jars = @{ v030 = "$w\stage14\jars\velocore-0.3.0-beta-bench14.jar"; v100 = "$w\stage14\jars\velocore-1.0.0-bench.jar" }
if ($Jar100) { $jars.v100 = $Jar100 }
$list = $Configs -split ','
$allOff = "$project\tests\config\all-off.toml"
$mods = "$project\compat-mods"
$stack = 'sodium-neoforge-0.8.15+mc1.21.1.jar', 'iris-neoforge-1.8.14-beta.1+mc1.21.1.jar', 'ImmediatelyFast-NeoForge-1.6.15+1.21.1.jar',
    'entityculling-neoforge-1.12.3-mc1.21.1.jar', 'lithium-neoforge-0.15.4+mc1.21.1.jar', 'ferritecore-7.0.3-neoforge.jar', 'modernfix-neoforge-5.28.0+mc1.21.1.jar' | ForEach-Object { "$mods\$_" }
function Read-Json([string]$path) { [IO.File]::ReadAllText($path) | ConvertFrom-Json }

if ($Mode -eq 'run') {
    for ($r = $FirstRound; $r -lt $FirstRound + $Rounds; $r++) {
        $order = @(for ($k = 0; $k -lt $list.Count; $k++) { $list[($k + $r) % $list.Count] }); if ($r % 2 -eq 0) { [array]::Reverse($order) }
        foreach ($c in $order) {
            $id = "$Prefix-$c-$r"
            $jar = if ($c -eq 'v030') { $jars.v030 } else { $jars.v100 }
            $config = if ($c -in 'off', 'stack') { $allOff } else { '' }
            $cpu = try { [math]::Round((Get-Counter '\Processor(_Total)\% Processor Time' -SampleInterval 2 -ErrorAction Stop).CounterSamples[0].CookedValue) } catch { '?' }      # information only
            if ($Kind -eq 'fly') {
                $o = & "$project\tools\stage11\neo-run.ps1" -NeoVersion 21.1.268 -Side client -Id $id -Jar $jar -Mods @(if ($c -like 'stack*') { $stack }) -Config $config -AllowMissing -Seconds 45 -Xmx 4G -Jvm "-Dvelocore.fly=$Speed" | ConvertFrom-Json
                "$id ok=$($o.ok) $($o.seconds)s cpuBefore=$cpu% modules $($o.modules_fresh) SURFACE $($o.surfaceEqualsVanilla) errors $($o.errorLines) $($o.failures -join '; ')"
            } else {
                $o = & "$project\tools\stage12\gen-run.ps1" -Id $id -Jar $jar -Config $config -Jvm '-Dvelocore.genSquares=5', '-Dvelocore.genDimensions=false', '-Dvelocore.genReloads=0' | ConvertFrom-Json
                "$id ok=$($o.ok) $($o.seconds)s cpuBefore=$cpu% digest $($o.surfaceDigest) $($o.failures -join '; ')"
                if ($o.ok) { Remove-Item "$w\stage12\runs\gen-bench-$id\world" -Recurse -Force -Confirm:$false }      # created by this run
            }
        }
    }
    exit 0
}
$metrics = [ordered]@{}
if ($Kind -eq 'gen') {
    foreach ($phase in 'surface', 'full') { foreach ($k in 'wallMs', 'processCpuMs', 'workerCpuMs', 'allocatedBytes', 'gcMs') { $metrics["$phase $k"] = [scriptblock]::Create("param(`$d) `$d.$phase.$k") } }
} else {
    foreach ($visit in 'fresh', 'reload') {
        foreach ($m in @(
            @('Average FPS', '$d.X.frames.fps'), @('1% Low FPS', '$d.X.frames.low1Fps'), @('0.1% Low FPS', '$d.X.frames.low01Fps'),
            @('frame time p99.9 ms', '$d.X.frames.times.p999Ms'), @('longest frame ms', '$d.X.frames.times.maxMs'),
            @('MSPT mean', '$d.X.ticks.meanMs'), @('MSPT p99', '$d.X.ticks.p99Ms'),
            @('total alloc MiB', '$d.X.allocation.totalAllocatedBytes / 1MB'), @('render alloc MiB', '$d.X.allocation.renderAllocatedBytes / 1MB'), @('server alloc MiB', '$d.X.allocation.serverAllocatedBytes / 1MB'),
            @('GC count', '$d.X.gc.collections'), @('GC ms', '$d.X.gc.collectionMs'),
            @('heap used mean MiB', '($d.X.memory | Measure-Object heapUsedBytes -Average).Average / 1MB'), @('working set max MiB', '($d.X.memory | Measure-Object workingSetBytes -Maximum).Maximum / 1MB'),
            @('chunks generated', '$d.X.flight.chunksGenerated'), @('chunks loaded', '$d.X.flight.chunksLoaded'),
            @('near chunks present, mean', '$d.X.flight.nearPresentMean'), @('near chunks present, min', '$d.X.flight.nearPresentMin'), @('ticks with near gaps', '$d.X.flight.ticksWithNearGaps'),
            @('ticks over a missing chunk', '$d.X.flight.ticksOverMissingChunk'), @('catch-up after the flight ms', '$d.X.flight.catchUpMs'), @('sections drawn, mean', '$d.X.flight.sectionsMean'))) {
            $metrics["$visit | $($m[0])"] = [scriptblock]::Create("param(`$d) $($m[1].Replace('$d.X', "`$d.$visit"))")
        }
    }
}
function Get-Median($v) { $s = @($v | Sort-Object); $n = $s.Count; if ($n % 2) { $s[($n - 1) / 2] } else { ($s[$n / 2 - 1] + $s[$n / 2]) / 2 } }
$data = @{}
foreach ($c in $list) {
    $data[$c] = [ordered]@{}
    for ($r = $FirstRound; $r -lt $FirstRound + $Rounds; $r++) {
        if ($Kind -eq 'gen') { $f = "$w\stage12\runs\gen-bench-$Prefix-$c-$r\result.json"; if (Test-Path $f) { $data[$c]["r$r"] = Read-Json $f } }
        else { $f = "$w\stage11\runs\bench-$Prefix-$c-$r"; if (Test-Path "$f\reload.json") { $data[$c]["r$r"] = [pscustomobject]@{ fresh = Read-Json "$f\fresh.json"; reload = Read-Json "$f\reload.json" } } }
    }
}
"$Kind $Prefix runs: $(($list | ForEach-Object { "$_=$($data[$_].Count)" }) -join ' ')"
if ($Kind -eq 'gen') { "different SURFACE digests: $(@($list | ForEach-Object { $data[$_].Values } | ForEach-Object surfaceDigest | Sort-Object -Unique).Count) (1 = all runs identical)" }
else {
    # The flights end at slightly different places; biomes and structure starts are compared chunk by chunk.
    $ref = $null; $checked = 0; $different = 0; $savedSame = 0; $savedAll = 0
    foreach ($c in $list) { foreach ($d in $data[$c].Values) {
        if (-not $ref) { $ref = @{}; foreach ($x in $d.fresh.flight.path) { $ref["$($x.x),$($x.z)"] = "$($x.biomes) $($x.structures)" } }
        $blocks = @{}
        foreach ($x in $d.fresh.flight.path) { $blocks["$($x.x),$($x.z)"] = $x.blocks }
        foreach ($x in @($d.fresh.flight.path) + @($d.reload.flight.path)) { $k = "$($x.x),$($x.z)"; if ($ref.ContainsKey($k)) { $checked++; if ($ref[$k] -ne "$($x.biomes) $($x.structures)") { $different++ } } }
        foreach ($x in $d.reload.flight.path) { $k = "$($x.x),$($x.z)"; if ($blocks.ContainsKey($k)) { $savedAll++; if ($blocks[$k] -eq $x.blocks) { $savedSame++ } } }
    } }
    "biomes and structures along the path: $checked chunk checks against the first run, different $different; blocks after saving and loading: $savedSame of $savedAll identical"
}
'median [min .. max], change of the median, how many rounds are lower/higher than the base run of the same round'
foreach ($m in $metrics.Keys) {
    "== $m"
    $v = @{}
    foreach ($c in $list) { $v[$c] = [ordered]@{}; foreach ($r in $data[$c].Keys) { $v[$c][$r] = [double](& $metrics[$m] $data[$c][$r]) } }
    foreach ($c in $list) {
        if (-not $v[$c].Count) { continue }
        $bases = @(if ($c -eq 'stack100') { 'stack' } elseif ($c -eq 'v100') { 'off', 'v030' } elseif ($c -eq 'v030') { 'off' }) | Where-Object { $_ -and $list -contains $_ -and $v[$_].Count }
        $x = @($v[$c].Values); $med = Get-Median $x; $range = $x | Measure-Object -Minimum -Maximum
        $note = foreach ($b in $bases) {
            $bm = Get-Median @($v[$b].Values); $lo = 0; $hi = 0
            foreach ($r in $v[$c].Keys) { if ($v[$b].Contains($r)) { if ($v[$c][$r] -lt $v[$b][$r]) { $lo++ } elseif ($v[$c][$r] -gt $v[$b][$r]) { $hi++ } } }
            '{0,7:+0.0;-0.0;0.0}% vs {1,-5} lower {2} higher {3}' -f $(if ($bm) { 100 * ($med / $bm - 1) } else { 0 }), $b, $lo, $hi
        }
        '{0,-9} {1,12:n2}  [{2:n2} .. {3:n2}]  {4}' -f $c, $med, $range.Minimum, $range.Maximum, ($note -join ' | ')
    }
}
