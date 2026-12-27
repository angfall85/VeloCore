param(
    [string]$Prefix,                                                     # unique series name
    [string]$Jar,                                                        # benchmark JAR
    [string[]]$Seeds = @('0', '1', '-1', '42', '8675309', '-4172144997902289642')
)
# World generation with VeloCore and with every module off on several level seeds: five overworld squares, the Nether and
# the End, every SURFACE chunk hashed, plus the assembled structures. The two servers of a seed run side by side: only
# results are compared here, never times.
$ErrorActionPreference = 'Stop'
$off = (Resolve-Path "$PSScriptRoot\..\..\tests\config\all-off.toml").Path
$n = 0; $failed = 0
foreach ($seed in $Seeds) {
    $n++
    $jobs = foreach ($c in 'off', 'on') {
        Start-Job -ScriptBlock { param($script, $a) & $script @a } -ArgumentList "$PSScriptRoot\..\stage12\gen-run.ps1", @{
            Id = "$Prefix-$c-$n"; Jar = $Jar; Seed = $seed; Xmx = '3G'; Port = $(if ($c -eq 'on') { 25781 } else { 25782 })
            Config = $(if ($c -eq 'off') { $off } else { '' }); Jvm = @('-Dvelocore.genSquares=5', '-Dvelocore.genReloads=0') }
    }
    $r = $jobs | Receive-Job -Wait -AutoRemoveJob | ForEach-Object { $_ | ConvertFrom-Json }
    $a = $r | Where-Object { $_.id -like "$Prefix-off-*" }; $b = $r | Where-Object { $_.id -like "$Prefix-on-*" }
    $real = ([IO.File]::ReadAllText("$env:VELOCORE_HOME\stage12\runs\gen-bench-$Prefix-on-$n\gen.json") | ConvertFrom-Json).seed
    $same = $a.ok -and $b.ok -and "$real" -eq $seed -and $a.surfaceDigest -eq $b.surfaceDigest -and $a.structures -eq $b.structures
    if (-not $same) { $failed++ }
    "seed $seed (world $real): identical=$same chunks=$($b.surfaceChunks) off=$($a.surfaceDigest) on=$($b.surfaceDigest) modules on=$(@($b.active -split ',').Count) off=$(@($a.active -split ',' | Where-Object { $_ }).Count) | $($b.structures) $($a.failures -join ';') $($b.failures -join ';')"
}
"seeds $n, different $failed"
exit $failed