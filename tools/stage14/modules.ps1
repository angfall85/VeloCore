param(
    [string]$Prefix,                                             # unique series name
    [string]$Jar,                                                # benchmark JAR
    [ValidateSet('generation', 'other')][string]$Lane,           # two independent halves, may run side by side
    [string]$NeoVersion = '21.1.268'
)
# Every module alone: all modules are off in the configuration file, one is switched on with -Dvelocore.<module>=true.
# The run must show exactly this module as active, and the game must behave like vanilla:
#   generation  12 modules: SURFACE digests (two overworld squares, the Nether, the End), structures and, for each run, the
#               probes against the vanilla algorithms; compared with a run without any module
#   other       3 entity modules: stress scene and probes on the dedicated server; 4 rendering modules: client, SURFACE and
#               saved chunks, sky/fog blend check
$ErrorActionPreference = 'Stop'
$project = Split-Path (Split-Path $PSScriptRoot)
$off = "$project\tests\config\all-off.toml"
$failed = 0
if ($Lane -eq 'generation') {
    $base = $null
    foreach ($m in 'none', 'chunkPacking', 'surfaceContext', 'aquiferScratch', 'climateLookup', 'materialRules', 'surfaceSequence', 'jigsawJoints',
        'noiseBuffers', 'noiseWrap', 'aquiferSearch', 'beardifierBounds', 'blockCounts') {
        $jvm = @('-Dvelocore.genSquares=2', '-Dvelocore.genReloads=1', '-Dvelocore.genProbes=true') + $(if ($m -ne 'none') { "-Dvelocore.$m=true" })
        $o = & "$project\tools\stage12\gen-run.ps1" -Id "$Prefix-$m" -Jar $Jar -NeoVersion $NeoVersion -Config $off -Jvm $jvm -Xmx 3G -Port 25771 | ConvertFrom-Json
        if (-not $base) { $base = $o }
        $want = if ($m -eq 'none') { '' } else { $m }
        $ok = $o.ok -and $o.active -eq $want -and $o.surfaceDigest -eq $base.surfaceDigest -and $o.structures -eq $base.structures
        if (-not $ok) { $failed++ }
        "$m ok=$ok active=[$($o.active)] chunks=$($o.surfaceChunks) digest=$($o.surfaceDigest) probeMismatches=$($o.probes.mismatches) $($o.seconds)s $($o.failures -join '; ')"
        $world = "$env:VELOCORE_HOME\stage12\runs\gen-bench-$Prefix-$m\world"
        if ($ok -and (Test-Path $world)) { Remove-Item $world -Recurse -Force -Confirm:$false }     # created by this run
    }
} else {
    foreach ($m in 'brainTick', 'poiScan', 'blockCollision', 'sectionPositions', 'skyColor', 'shaderSamplers', 'modelVariants') {
        $side = if ($m -in 'brainTick', 'poiScan', 'blockCollision') { 'server' } else { 'client' }
        $id = "$Prefix-$m"
        $o = & "$project\tools\stage11\neo-run.ps1" -NeoVersion $NeoVersion -Side $side -Id $id -Jar $Jar -Config $off -AllowMissing -Seconds 15 -Xmx 3G -Port 25772 -Jvm "-Dvelocore.$m=true" | ConvertFrom-Json
        $file = "$env:VELOCORE_HOME\stage11\runs\" + $(if ($side -eq 'client') { "bench-$id\fresh.json" } else { "server-bench-$id\server-tick.json" })
        $d = [IO.File]::ReadAllText($file) | ConvertFrom-Json
        $active = @($d.config.moduleStatus.PSObject.Properties | Where-Object { $_.Value.state -eq 'ACTIVE' } | ForEach-Object Name) -join ','
        $probes = if ($side -eq 'server') { $d.collisionProbe.mismatches + $d.dataProbe.mismatches + $d.brainProbe.mismatches } else { $d.blendCheck.mismatches }
        $ok = $o.ok -and $active -eq $m -and $probes -eq 0
        if (-not $ok) { $failed++ }
        "$m ok=$ok active=[$active] probeMismatches=$probes $($o.mechanics) $($o.surfaceEqualsVanilla) $($o.savedChunksEqual) $($o.seconds)s $($o.failures -join '; ')"
    }
}
"failed: $failed"
exit $failed
