param([string]$File, [string]$Base = 'none', [string]$Phases = 'surface,full,load')
# Medians per configuration, the change against the base, and how many rounds agree with the sign of that change
# (each run is compared with the base run of the same round). A change counts as measured only if every round agrees.
$rows = [IO.File]::ReadAllLines($File) | Where-Object { $_ } | ForEach-Object { $_ | ConvertFrom-Json }
function Get-Median($v) { $s = @($v | Sort-Object); $n = $s.Count; if ($n % 2) { $s[($n - 1) / 2] } else { ($s[$n / 2 - 1] + $s[$n / 2]) / 2 } }
$configs = @($rows | ForEach-Object config | Select-Object -Unique)
foreach ($phase in $Phases -split ',') {
    if (-not ($rows | Where-Object { $_.$phase })) { continue }
    foreach ($metric in 'allocatedBytes', 'processCpuMs', 'workerCpuMs', 'wallMs', 'gcMs') {
        "== $phase $metric"
        $baseRows = @($rows | Where-Object { $_.config -eq $Base })
        $b = Get-Median ($baseRows | ForEach-Object { $_.$phase.$metric })
        foreach ($c in $configs) {
            $mine = @($rows | Where-Object { $_.config -eq $c })
            $v = Get-Median ($mine | ForEach-Object { $_.$phase.$metric })
            $down = 0; $up = 0
            foreach ($m in $mine) { $p = $baseRows | Where-Object { $_.round -eq $m.round } | Select-Object -First 1; if ($p) { if ($m.$phase.$metric -lt $p.$phase.$metric) { $down++ } elseif ($m.$phase.$metric -gt $p.$phase.$metric) { $up++ } } }
            $all = $mine | ForEach-Object { $_.$phase.$metric } | Measure-Object -Minimum -Maximum
            $scale = if ($metric -eq 'allocatedBytes') { 1MB } else { 1 }
            '{0,-45} n={1} median {2,10:n0}  [{3:n0} .. {4:n0}]  {5,7:+0.0;-0.0;0.0}%  lower {6} higher {7}' -f $c.Substring(0, [math]::Min(45, $c.Length)), $mine.Count, ($v / $scale), ($all.Minimum / $scale), ($all.Maximum / $scale), $(if ($b) { 100 * ($v / $b - 1) } else { 0 }), $down, $up
        }
    }
}
"== digests: $(@($rows | ForEach-Object surfaceDigest | Sort-Object -Unique) -join ', '); invalid runs: $(@($rows | Where-Object { -not $_.ok }).Count) of $($rows.Count)"
