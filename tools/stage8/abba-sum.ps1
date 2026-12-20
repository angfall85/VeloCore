param([string]$Root = (Resolve-Path "$PSScriptRoot\..\..").Path)
# ABBA summary of Stage 8 benefit runs: A = VeloCore modules on, B = all-off config; same mods otherwise.
function Get-Mean($xs) { ($xs | Measure-Object -Average).Average }
function Show-Delta($name, $a, $b, [switch]$HigherBetter) {
    $ma = Get-Mean $a; $mb = Get-Mean $b
    $d = if ($mb) { ($ma - $mb) / $mb * 100 } else { 0 }
    "{0,-28} A={1,-28} B={2,-28} meanA={3,10:N2} meanB={4,10:N2} delta={5,7:N1}%" -f $name, (($a | ForEach-Object { '{0:N2}' -f $_ }) -join ' '), (($b | ForEach-Object { '{0:N2}' -f $_ }) -join ' '), $ma, $mb, $d
}
"== client ABBA (sodium, lithium, ferrite-core, modernfix, immediatelyfast, entityculling)"
$ca = 's8abA1r', 's8abA2r', 's8abA3', 's8abA4' | ForEach-Object { Get-Content "$Root\run\bench-$_\fresh.json" -Raw | ConvertFrom-Json }
$cb = 's8abB1r', 's8abB2r', 's8abB3', 's8abB4' | ForEach-Object { Get-Content "$Root\run\bench-$_\fresh.json" -Raw | ConvertFrom-Json }
"active A: " + (($ca[0].config.moduleStatus.PSObject.Properties | Where-Object { $_.Value.state -eq 'ACTIVE' } | ForEach-Object Name) -join ',')
"active B: " + (($cb[0].config.moduleStatus.PSObject.Properties | Where-Object { $_.Value.state -eq 'ACTIVE' } | ForEach-Object Name) -join ',')
Show-Delta 'fps' ($ca | ForEach-Object { $_.frames.fps }) ($cb | ForEach-Object { $_.frames.fps })
Show-Delta 'low1Fps' ($ca | ForEach-Object { $_.frames.low1Fps }) ($cb | ForEach-Object { $_.frames.low1Fps })
Show-Delta 'render alloc MB' ($ca | ForEach-Object { $_.allocation.renderAllocatedBytes / 1MB }) ($cb | ForEach-Object { $_.allocation.renderAllocatedBytes / 1MB })
Show-Delta 'integrated server alloc MB' ($ca | ForEach-Object { $_.allocation.serverAllocatedBytes / 1MB }) ($cb | ForEach-Object { $_.allocation.serverAllocatedBytes / 1MB })
Show-Delta 'total alloc MB' ($ca | ForEach-Object { $_.allocation.totalAllocatedBytes / 1MB }) ($cb | ForEach-Object { $_.allocation.totalAllocatedBytes / 1MB })
Show-Delta 'rebuild ms' ($ca | ForEach-Object { $_.rebuild.rebuildMs }) ($cb | ForEach-Object { $_.rebuild.rebuildMs })
Show-Delta 'rebuild render alloc MB' ($ca | ForEach-Object { $_.rebuild.renderAllocatedBytes / 1MB }) ($cb | ForEach-Object { $_.rebuild.renderAllocatedBytes / 1MB })
Show-Delta 'chunk gen mean ms' ($ca | ForEach-Object { $_.chunkTimes.meanMs }) ($cb | ForEach-Object { $_.chunkTimes.meanMs })
Show-Delta 'world load ms' ($ca | ForEach-Object { $_.worldLoadMs }) ($cb | ForEach-Object { $_.worldLoadMs })
Show-Delta 'gc ms' ($ca | ForEach-Object { $_.gc.collectionMs }) ($cb | ForEach-Object { $_.gc.collectionMs })
foreach ($set in @(@{ Name = 'server ABBA (lithium, ferrite-core, modernfix)'; A = 's8sabA1r', 's8sabA2r'; B = 's8sabB1r', 's8sabB2r' },
                   @{ Name = 'server ABBA (22 content mods)'; A = 's8scA1r', 's8scA2r'; B = 's8scB1r', 's8scB2r' })) {
    "== " + $set.Name
    $sa = $set.A | ForEach-Object { Get-Content "$Root\run\server-bench-$_\server-tick.json" -Raw | ConvertFrom-Json }
    $sb = $set.B | ForEach-Object { Get-Content "$Root\run\server-bench-$_\server-tick.json" -Raw | ConvertFrom-Json }
    "active A: " + (($sa[0].config.moduleStatus.PSObject.Properties | Where-Object { $_.Value.state -eq 'ACTIVE' } | ForEach-Object Name) -join ',')
    Show-Delta 'mspt' ($sa | ForEach-Object { $_.ticks.meanMs }) ($sb | ForEach-Object { $_.ticks.meanMs })
    Show-Delta 'p99 ms' ($sa | ForEach-Object { $_.ticks.p99Ms }) ($sb | ForEach-Object { $_.ticks.p99Ms })
    Show-Delta 'server thread alloc MB' ($sa | ForEach-Object { $_.allocation.serverAllocatedBytes / 1MB }) ($sb | ForEach-Object { $_.allocation.serverAllocatedBytes / 1MB })
    Show-Delta 'gc ms' ($sa | ForEach-Object { $_.gc.collectionMs }) ($sb | ForEach-Object { $_.gc.collectionMs })
    "mechanics A: " + (($sa | ForEach-Object { $_.mechanics | ConvertTo-Json -Compress }) -join ' | ')
    "mechanics B: " + (($sb | ForEach-Object { $_.mechanics | ConvertTo-Json -Compress }) -join ' | ')
    "probes A: " + (($sa | ForEach-Object { "coll=$($_.collisionProbe.mismatches) data=$($_.dataProbe.mismatches)" }) -join ' | ')
}
