param(
    [string]$Prefix,                     # a flight series of series.ps1 made with sectionsPerTick in the report
    [string[]]$Configs = @('off', 'v100'),
    [int]$Rounds = 5,
    [string]$Visit = 'fresh',
    [int]$BinWidth = 100
)
# Is a different frame rate explained by a different amount of terrain on the screen? Every second of the flight becomes
# one point (terrain sections drawn, frames in that second); the configurations are compared at equal numbers of sections.
$ErrorActionPreference = 'Stop'
$points = foreach ($c in $Configs) {
    for ($r = 1; $r -le $Rounds; $r++) {
        $f = "$env:VELOCORE_HOME\stage11\runs\bench-$Prefix-$c-$r\$Visit.json"
        if (-not (Test-Path $f)) { continue }
        $d = [IO.File]::ReadAllText($f) | ConvertFrom-Json
        $perSecond = New-Object int[] 400; $t = 0.0
        foreach ($ns in $d.frameIntervalsNs) { $t += $ns; $perSecond[[int][math]::Floor($t / 1e9)]++ }
        $s = $d.flight.sectionsPerTick
        for ($k = 0; ($k + 1) * 20 -le $s.Count -and $k -lt [math]::Floor($t / 1e9); $k++) {
            [pscustomobject]@{ config = $c; round = $r; second = $k; sections = ($s[($k * 20)..($k * 20 + 19)] | Measure-Object -Average).Average; fps = $perSecond[$k] }
        }
    }
}
foreach ($c in $Configs) {
    $x = @($points | Where-Object config -eq $c)
    "{0,-9} seconds {1}, sections drawn on average {2:n0}, frames per second {3:n0}" -f $c, $x.Count, ($x | Measure-Object sections -Average).Average, ($x | Measure-Object fps -Average).Average
}
"sections drawn | $(($Configs | ForEach-Object { "$_ frames/s (seconds)" }) -join ' | ') | difference"
$weighted = 0.0; $weight = 0
$points | Group-Object { [math]::Floor($_.sections / $BinWidth) } | Sort-Object { [int]$_.Name } | ForEach-Object {
    $from = [int]$_.Name * $BinWidth; $g = $_.Group
    $m = foreach ($c in $Configs) { $x = @($g | Where-Object config -eq $c); [pscustomobject]@{ n = $x.Count; fps = ($x | Measure-Object fps -Average).Average } }
    $diff = ''
    if ($m.Count -eq 2 -and $m[0].n -ge 3 -and $m[1].n -ge 3) {
        $d = $m[1].fps / $m[0].fps - 1; $n = [math]::Min($m[0].n, $m[1].n); $weighted += $d * $n; $weight += $n
        $diff = '{0:+0.0;-0.0;0.0}%' -f (100 * $d)
    }
    '{0,5} .. {1,-5} | {2} | {3}' -f $from, ($from + $BinWidth - 1), (($m | ForEach-Object { '{0,7:n0} ({1})' -f $_.fps, $_.n }) -join ' | '), $diff
}
if ($weight) { 'at equal numbers of sections, weighted: {0:+0.0;-0.0;0.0}%' -f (100 * $weighted / $weight) }
