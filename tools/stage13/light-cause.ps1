param(
    [ValidateSet('run', 'sum')][string]$Mode = 'run',
    [string]$Prefix,                 # unique series name
    [string]$Jar,                    # benchmark JAR
    [string]$Agent,                  # LightCounter.jar (see README)
    [int]$Rounds = 5,
    [int]$DelayNs = 3500             # placebo: extra time per counted section
)
# Why does chunk loading allocate more with blockCounts? off = module off, on = module on, slow = module on, but every
# count takes DelayNs longer again (same data, other timing). One game at a time, the order rotates every round.
$ErrorActionPreference = 'Stop'
$configs = 'off', 'on', 'slow'
if ($Mode -eq 'run') {
    for ($r = 1; $r -le $Rounds; $r++) {
        for ($k = 0; $k -lt 3; $k++) {
            $c = $configs[($k + $r) % 3]
            $delay = if ($c -eq 'slow') { $DelayNs } else { 0 }
            $jvm = "-javaagent:$Agent=$delay", "-Dvelocore.blockCounts=$(($c -ne 'off').ToString().ToLower())", '-Dvelocore.genSquares=2', '-Dvelocore.genDimensions=false', '-Dvelocore.genReloads=5'
            $o = & "$PSScriptRoot\..\stage12\gen-run.ps1" -Id "$Prefix-$c-$r" -Jar $Jar -Jvm $jvm -Xmx 5G | ConvertFrom-Json
            "$($o.id) ok=$($o.ok) $($o.seconds)s $($o.failures -join '; ')"
        }
    }
    exit 0
}
$rows = foreach ($c in $configs) { for ($r = 1; $r -le $Rounds; $r++) {
    $dir = "$env:VELOCORE_HOME\stage12\runs\gen-bench-$Prefix-$c-$r"
    $d = [IO.File]::ReadAllText("$dir\gen.json") | ConvertFrom-Json
    $counts = @(Import-Csv "$dir\light-counts.csv")
    $sum = [ordered]@{ config = $c; wallMs = 0; allocMiB = 0; workerMiB = 0; batches = 0; copies = 0; updates = 0; recounts = 0 }
    foreach ($p in $d.phases | Where-Object { $_.phase -eq 'load' -and $_.measured }) {
        $sum.wallMs += $p.wallMs; $sum.allocMiB += $p.allocatedBytes / 1MB; $sum.workerMiB += $p.workerAllocatedBytes / 1MB
        $before = $counts | Where-Object { [long]$_.epochMs -le $p.startEpochMs } | Select-Object -Last 1
        $after = $counts | Where-Object { [long]$_.epochMs -le $p.endEpochMs + 25 } | Select-Object -Last 1
        foreach ($k in 'batches', 'copies', 'updates', 'recounts') { $sum[$k] += [long]$after.$k - [long]$before.$k }
    }
    [pscustomobject]$sum
} }
$rows | Format-Table config, @{n='wallMs';e={'{0:n0}' -f $_.wallMs}}, @{n='allocMiB';e={'{0:n0}' -f $_.allocMiB}}, @{n='workerMiB';e={'{0:n0}' -f $_.workerMiB}}, batches, copies, updates, recounts -AutoSize | Out-String -Width 160
$rows | Group-Object config | ForEach-Object { $g = $_.Group; '{0,-5} mean: {1}' -f $_.Name, ((('wallMs', 'allocMiB', 'workerMiB', 'batches', 'copies', 'updates', 'recounts') | ForEach-Object { $k = $_; '{0} {1:n0}' -f $k, ($g | Measure-Object $k -Average).Average }) -join ', ') }
# Least squares over all runs: MiB of worker threads per light map copy.
$mx = ($rows | Measure-Object copies -Average).Average; $my = ($rows | Measure-Object workerMiB -Average).Average; $sxy = 0; $sxx = 0; $syy = 0
foreach ($q in $rows) { $sxy += ($q.copies - $mx) * ($q.workerMiB - $my); $sxx += [math]::Pow($q.copies - $mx, 2); $syy += [math]::Pow($q.workerMiB - $my, 2) }
'workers = {0:n1} MiB + {1:n1} KiB x copies, r = {2:n3} over {3} runs' -f ($my - $sxy / $sxx * $mx), (1024 * $sxy / $sxx), ($sxy / [math]::Sqrt($sxx * $syy)), @($rows).Count