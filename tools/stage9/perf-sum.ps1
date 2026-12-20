param(
    [string]$Root = (Resolve-Path "$PSScriptRoot\..\..").Path,
    [string]$Csv = ''              # optional: write one row per run here
)
# Summary of the Stage 9 four-way comparison (4 runs per configuration, order ABCD DCBA BADC CDAB):
#   A = NeoForge with VeloCore installed but every module off (no VeloCore mixin is applied),
#   B = NeoForge + VeloCore, C = NeoForge + optimization mods (VeloCore all off), D = C + VeloCore.
# Client runs: run/bench-s9c<X><n>/fresh.json; server runs: run/server-bench-s9s<X><n>/server-tick.json.
$configs = 'A', 'B', 'C', 'D'
$names = @{ A = 'NeoForge'; B = 'NeoForge + VeloCore'; C = 'NeoForge + optimization mods'; D = 'optimization mods + VeloCore' }

function Get-Stat($xs) {
    $xs = @($xs | Where-Object { $_ -ne $null })
    $n = $xs.Count
    if ($n -eq 0) { return [pscustomobject]@{ n = 0; mean = $null; sd = $null; se = $null } }
    $mean = ($xs | Measure-Object -Average).Average
    $sd = if ($n -gt 1) { [math]::Sqrt((($xs | ForEach-Object { ($_ - $mean) * ($_ - $mean) }) | Measure-Object -Sum).Sum / ($n - 1)) } else { 0 }
    [pscustomobject]@{ n = $n; mean = $mean; sd = $sd; se = $sd / [math]::Sqrt($n) }
}
# Difference of means in percent of the reference and whether it exceeds two combined standard errors.
function Get-Delta($a, $ref) {
    if (-not $ref.mean) { return '' }
    $d = ($a.mean - $ref.mean) / $ref.mean * 100
    $se = [math]::Sqrt($a.se * $a.se + $ref.se * $ref.se)
    $sig = if ($se -gt 0 -and [math]::Abs($a.mean - $ref.mean) -gt 2 * $se) { '*' } else { ' ' }
    '{0,7:N1}%{1}' -f $d, $sig
}
function Show-Metric([string]$label, [hashtable]$values) {
    $s = @{}; foreach ($c in $configs) { $s[$c] = Get-Stat $values[$c] }
    $cells = ($configs | ForEach-Object { '{0,10:N1}+-{1,-7:N1}' -f $s[$_].mean, $s[$_].sd }) -join ' '
    '{0,-30} {1}  B/A {2}  C/A {3}  D/C {4}  D/A {5}' -f $label, $cells, (Get-Delta $s.B $s.A), (Get-Delta $s.C $s.A), (Get-Delta $s.D $s.C), (Get-Delta $s.D $s.A)
}
function Read-Runs([string]$pattern, [string]$file) {
    $runs = @{}
    foreach ($c in $configs) {
        $runs[$c] = @(1..4 | ForEach-Object {
            $p = Join-Path $Root ("run\" + ($pattern -f $c, $_) + "\$file")
            if (Test-Path $p) { Get-Content $p -Raw | ConvertFrom-Json }
        })
    }
    $runs
}
function Get-Active($run) { @($run.config.moduleStatus.PSObject.Properties | Where-Object { $_.Value.state -eq 'ACTIVE' } | ForEach-Object Name) }

$rows = @()
'== client (singleplayer, integrated server): mean +- sd of 4 runs; * = difference larger than 2 standard errors'
$cl = Read-Runs 'bench-s9c{0}{1}' 'fresh.json'
foreach ($c in $configs) { "{0} {1,-30} runs={2} active={3}" -f $c, $names[$c], $cl[$c].Count, ((Get-Active $cl[$c][0]) -join ',') }
$metric = { param($f) $h = @{}; foreach ($c in $configs) { $h[$c] = @($cl[$c] | ForEach-Object { & $f $_ }) }; $h }
Show-Metric 'FPS' (& $metric { param($r) $r.frames.fps })
Show-Metric '1% low FPS' (& $metric { param($r) $r.frames.low1Fps })
Show-Metric 'frame p99 ms' (& $metric { param($r) $r.frames.times.p99Ms })
Show-Metric 'render thread alloc MB' (& $metric { param($r) $r.allocation.renderAllocatedBytes / 1MB })
Show-Metric 'integrated server alloc MB' (& $metric { param($r) $r.allocation.serverAllocatedBytes / 1MB })
Show-Metric 'total alloc MB' (& $metric { param($r) $r.allocation.totalAllocatedBytes / 1MB })
Show-Metric 'GC ms' (& $metric { param($r) $r.gc.collectionMs })
Show-Metric 'section rebuild ms' (& $metric { param($r) $r.rebuild.rebuildMs })
Show-Metric 'chunk generation mean ms' (& $metric { param($r) $r.chunkTimes.meanMs })
Show-Metric 'world load ms' (& $metric { param($r) $r.worldLoadMs })
foreach ($c in $configs) { foreach ($r in $cl[$c]) { $rows += [pscustomobject]@{ side = 'client'; config = $c; id = $r.profile; fps = $r.frames.fps; low1 = $r.frames.low1Fps
    renderAllocMB = [math]::Round($r.allocation.renderAllocatedBytes / 1MB, 1); totalAllocMB = [math]::Round($r.allocation.totalAllocatedBytes / 1MB, 1)
    gcMs = $r.gc.collectionMs; rebuildMs = $r.rebuild.rebuildMs; chunkMeanMs = $r.chunkTimes.meanMs; worldLoadMs = $r.worldLoadMs; mspt = $null; serverAllocMB = [math]::Round($r.allocation.serverAllocatedBytes / 1MB, 1) } } }

''
'== dedicated server (stress scene): mean +- sd of 4 runs'
$sv = Read-Runs 'server-bench-s9s{0}{1}' 'server-tick.json'
foreach ($c in $configs) { "{0} {1,-30} runs={2} active={3}" -f $c, $names[$c], $sv[$c].Count, ((Get-Active $sv[$c][0]) -join ',') }
$metric = { param($f) $h = @{}; foreach ($c in $configs) { $h[$c] = @($sv[$c] | ForEach-Object { & $f $_ }) }; $h }
Show-Metric 'MSPT' (& $metric { param($r) $r.ticks.meanMs })
Show-Metric 'tick p99 ms' (& $metric { param($r) $r.ticks.p99Ms })
Show-Metric 'server thread alloc MB' (& $metric { param($r) $r.allocation.serverAllocatedBytes / 1MB })
Show-Metric 'GC ms' (& $metric { param($r) $r.gc.collectionMs })
foreach ($c in $configs) {
    $mech = @($sv[$c] | ForEach-Object { $_.mechanics | ConvertTo-Json -Compress }) -join ' | '
    "mechanics {0}: {1}" -f $c, $mech
    "probes {0}: {1}" -f $c, (($sv[$c] | ForEach-Object { "audit=$($_.mixinAudit.ok) coll=$($_.collisionProbe.mismatches) data=$($_.dataProbe.mismatches)" }) -join ' | ')
}
foreach ($c in $configs) { foreach ($r in $sv[$c]) { $rows += [pscustomobject]@{ side = 'server'; config = $c; id = $r.profile; fps = $null; low1 = $null; renderAllocMB = $null
    totalAllocMB = [math]::Round($r.allocation.totalAllocatedBytes / 1MB, 1); gcMs = $r.gc.collectionMs; rebuildMs = $null; chunkMeanMs = $null; worldLoadMs = $null
    mspt = $r.ticks.meanMs; serverAllocMB = [math]::Round($r.allocation.serverAllocatedBytes / 1MB, 1) } } }
if ($Csv) { $rows | Export-Csv -NoTypeInformation -Encoding UTF8 $Csv }
