param([string]$Reference = 's10rel1\snap-S1-without', [string]$Control = 'lc1\snap-S1-without', [string]$Prefix = 's11',
    [string[]]$Versions = @('21.1.22', '21.1.50', '21.1.100', '21.1.150', '21.1.200', '21.1.247', '21.1.268'))
# Compares the worlds of tools/stage9/lifecycle.ps1 (same seed) with a world made without VeloCore on 21.1.268 (Reference),
# only chunks with the same generation status in both. Control is a second world made without VeloCore on 21.1.268.
# full     = decorated. Vanilla places some features in a different order from run to run and the world lives on, so two
#            vanilla worlds differ too: compare the S2-with rows with the control and S1-without rows, do not expect zero.
# carvers  = not decorated itself, but the decoration of a neighbour writes into it, so only chunks whose neighbours are
#            decorated at the same places are compared. A young world (S1-without) has no such chunks.
# The strict check of world generation is the SURFACE digest of the benchmark (neo-run.ps1), not this comparison.
$java = Join-Path $env:JAVA_HOME 'bin'
$r = "$env:VELOCORE_HOME\stage9\lifecycle"
$out = "$env:VELOCORE_HOME\stage11\regioncompare"
$classes = "$out\classes-$PID"
New-Item -ItemType Directory -Force $classes | Out-Null
& "$java\javac.exe" -encoding UTF-8 -d $classes (Join-Path (Split-Path $PSScriptRoot) 'RegionCompare.java')
if ($LASTEXITCODE -ne 0) { throw 'RegionCompare.java does not compile' }
$worlds = @(, @('21.1.268', 'control', "$r\$Control\region"))
foreach ($v in $Versions) { foreach ($k in 'S1-without', 'S2-with') { $worlds += , @($v, $k, "$r\$Prefix-$($v.Replace('.','_'))\snap-$k\region") } }
$jobs = foreach ($x in $worlds) { foreach ($st in 'carvers', 'full') {
    while (@(Get-Job -State Running).Count -ge 4) { Start-Sleep -Milliseconds 100 }
    Start-Job -ArgumentList $java, $classes, $out, "$r\$Reference\region", $x[2], $x[0], $x[1], $st -ScriptBlock {
        param($java, $classes, $out, $ref, $b, $v, $k, $st)
        $extra = @(if ($st -eq 'carvers') { 'sameNeighbours' })
        $o = & "$java\java.exe" -Xmx1g -cp $classes RegionCompare $ref $b "minecraft:$st" @extra
        [IO.File]::WriteAllLines("$out\$v-$k-$st.txt", [string[]]$o)
        '{0,-9} {1,-10} {2,-8} {3} | {4} | {5}' -f $v, $k, $st, ($o[0] -replace 'chunksA.*compared', 'compared'), ($o[1] -replace 'statusDiff=0 ', ''), $o[2]
    }
} }
$jobs | Wait-Job | Receive-Job
$jobs | Remove-Job
