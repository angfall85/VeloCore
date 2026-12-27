param(
    [string]$NeoVersion,                 # installed in %VELOCORE_HOME%\stage11\<version>\client and \server
    [ValidateSet('client', 'server')][string]$Side,
    [string]$Id,                         # unique run id (fresh game directory)
    [string]$Jar,                        # benchmark JAR (gradle benchJar)
    [string[]]$Mods = @(),               # further JARs
    [string]$Config = '',                # velocore-startup.toml ('' = created by the mod)
    [string]$TestMode = '',              # level, getter or iterator: add velocoretest.jar (server)
    [string]$TestJar = '',              # another build of the test mod
    [int]$Seconds = 45,                  # measured client window per world visit
    [int]$Port = 25700,
    [string]$Xmx = '4G',
    [switch]$ScreenProbe,                # also drive the settings screen (client)
    [switch]$AllowMissing,               # record the state of the modules, do not require all of them
    [int]$Visits = 2,                    # client: how many times the world is opened
    [int]$Ticks = 600,                   # server: measured ticks
    [string]$Overlay = '',               # folder copied over the client directory (shader packs, config)
    [string[]]$Jvm = @(),                # further JVM arguments
    [int]$TimeoutMinutes = 0,            # client: 0 = derived from the visits; large packs start slowly
    [switch]$ModdedWorld                 # content mods change world generation: record the digests, do not compare them with vanilla
)
# Runs the benchmark JAR in a real NeoForge installation (no Gradle, no development files) and checks the result files
# by the same rules as runClient/runServer in build.gradle. Prints one JSON line; exit code 0 = all checks passed.
$ErrorActionPreference = 'Stop'
$work = $env:VELOCORE_HOME
$project = (Resolve-Path "$PSScriptRoot\..\..").Path
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$base = "$work\stage11\$NeoVersion"
$dir = "$work\stage11\runs\" + $(if ($Side -eq 'client') { "bench-$Id" } else { "server-bench-$Id" })
if (Test-Path $dir) { throw "run directory $dir already exists: use a new id" }
New-Item -ItemType Directory -Force "$dir\mods", "$dir\config" | Out-Null
foreach ($m in @($Jar) + $Mods) { Copy-Item $m "$dir\mods" }
if ($TestMode) { Copy-Item $(if ($TestJar) { $TestJar } else { "$work\stage11\jars\velocoretest-0.2.0-beta.jar" }) "$dir\mods" }
if ($Config) { Copy-Item $Config "$dir\config\velocore-startup.toml" }
if ($Overlay) { Copy-Item "$Overlay\*" $dir -Recurse -Force }
# ModernFix without FerriteCore stops at a warning screen that waits for a click.
if ($Mods -match 'modernfix') { [IO.File]::WriteAllText("$dir\config\modernfix-mixins.properties", "mixin.feature.warn_missing_perf_mods=false`n") }
$bad = New-Object System.Collections.Generic.List[string]
$out = [ordered]@{ id = $Id; neoForge = $NeoVersion; side = $Side; started = (Get-Date).ToString('s'); jarSha256 = (Get-FileHash $Jar -Algorithm SHA256).Hash.ToLower() }
$modules = 'chunkPacking', 'surfaceContext', 'aquiferScratch', 'climateLookup',
    'materialRules', 'surfaceSequence', 'jigsawJoints', 'noiseBuffers', 'noiseWrap', 'aquiferSearch', 'beardifierBounds', 'blockCounts', 'brainTick', 'poiScan', 'blockCollision', 'sectionPositions', 'skyColor', 'shaderSamplers', 'modelVariants'
function Read-Json([string]$p) { if (Test-Path $p) { [IO.File]::ReadAllText($p) | ConvertFrom-Json } else { $bad.Add("missing $(Split-Path $p -Leaf)"); $null } }
function Test-Audit($d, [int]$expected, [string]$where) {
    if (-not $d) { return }
    if ($d.mixinAudit.ok -ne $true) { $bad.Add("$where audit: $($d.mixinAudit.failures -join '; ')") }
    if ($d.config.ok -ne $true) { $bad.Add("$where config: $($d.config.failures -join '; ')") }
    $states = [ordered]@{}; foreach ($m in $modules) { $states[$m] = $d.config.moduleStatus.$m.state }
    $active = @($modules | Where-Object { $states[$_] -eq 'ACTIVE' }).Count
    $out["modules_$where"] = "$active/$expected"
    if ($active -ne $expected) { $out["inactive_$where"] = (@($modules | Where-Object { $states[$_] -and $states[$_] -notin 'ACTIVE', 'NOT_ON_THIS_SIDE' } | ForEach-Object { $x = $d.config.moduleStatus.$_.conflict; "$_=$($states[$_])$(if ($x) { ":$x" })" }) -join ', ') }
    if (@($modules | Where-Object { $states[$_] -eq 'FAILED' }).Count) { $bad.Add("$where has FAILED modules") }
    if (-not $AllowMissing -and $active -ne $expected) { $bad.Add("$where active $active of $expected") }
}
$sw = [Diagnostics.Stopwatch]::StartNew()
if ($Side -eq 'client') {
    Copy-Item "$project\src\benchmark\options.txt" "$dir\options.txt"
    try { $out.exit = & "$project\tools\stage8\prod-client.ps1" -ClientDir "$base\client" -NeoVersion $NeoVersion -GameDir $dir -AssetsDir "$work\g\caches\neoformruntime\assets" -Xmx $Xmx -TimeoutMinutes ([math]::Max($TimeoutMinutes, [math]::Max(8, $Visits * ($Seconds + 75) / 60))) `
            -Jvm (@("-Dvelocore.bench=$Id", '-Dvelocore.control=false', "-Dvelocore.visits=$Visits", "-Dvelocore.seconds=$Seconds", "-Dvelocore.screenProbe=$($ScreenProbe.ToString().ToLower())") + $Jvm) } catch { $bad.Add("$_") }
    if ($out.exit -ne 0) { $bad.Add("exit code $($out.exit)") }
    $fresh = Read-Json "$dir\fresh.json"; $reload = Read-Json "$dir\reload.json"
    $want = if ($Config) { 0 } else { 19 }
    Test-Audit $fresh $want 'fresh'; Test-Audit $reload $want 'reload'
    if ($ScreenProbe -and $fresh) { $out.screenProbe = $fresh.screenProbe.ok; if ($fresh.screenProbe.ok -ne $true) { $bad.Add("settings screen: $($fresh.screenProbe.failures -join '; ')") } }
    if ($fresh -and $reload) {
        $ref = (Read-Json "$project\tests\reference\surface-2101202601.json").surface
        $same = 0; $again = 0; $biomes = 0
        for ($i = 0; $i -lt 8; $i++) {
            $f = $fresh.surfaceDigests[$i]; $r = $reload.surfaceDigests[$i]
            if ($f.digest -eq $ref[$i].digest) { $same++ }; if ($f.digest -eq $r.digest) { $again++ }; if ($f.parts.biomes -eq $ref[$i].parts.biomes) { $biomes++ }
        }
        $out.surfaceEqualsVanilla = "$same/8"; $out.surfaceAfterReload = "$again/8"; $out.biomesEqualVanilla = "$biomes/8"
        $out.surfaceDigests = (@($fresh.surfaceDigests | ForEach-Object { ([string]$_.digest).Substring(0, 8) }) -join ' ')
        if ((-not $ModdedWorld -and $same -ne 8) -or $again -ne 8) { $bad.Add('SURFACE digests differ') }
        $out.chunksVerified = "$($fresh.allChunksVerified)/$($reload.allChunksVerified)"
        if (-not $fresh.allChunksVerified -or -not $reload.allChunksVerified) { $bad.Add('FULL chunks not verified') }
        $full = 0; for ($i = 0; $i -lt 8; $i++) { if ($fresh.chunkRequests[$i].digest -and $fresh.chunkRequests[$i].digest -eq $reload.chunkRequests[$i].digest) { $full++ } }
        $out.savedChunksEqual = "$full/8"
    }
    $life = Read-Json "$dir\lifetime.json"
    if ($life) { $kept = @(($life | Where-Object { $_.phase -eq 'forcedGc' }).stillReachableOrPending); $out.closedWorldsKept = $kept.Count; if ($kept.Count) { $out.kept = $kept -join ','; if (@($kept | Where-Object { $_ -notlike "$Visits/*" }).Count) { $bad.Add('closed worlds kept') } } }
    $log = "$dir\logs\latest.log"
} else {
    New-Item -ItemType Junction -Path "$dir\libraries" -Target "$base\server\libraries" | Out-Null
    [IO.File]::WriteAllText("$dir\eula.txt", "eula=true`n")
    [IO.File]::WriteAllText("$dir\server.properties", "server-port=$Port`nlevel-type=minecraft\:flat`nlevel-seed=2101202601`nonline-mode=false`nserver-ip=127.0.0.1`nspawn-protection=0`nmax-tick-time=-1`nview-distance=8`nsimulation-distance=8`nenable-status=false`nmotd=VeloCore-Server-Bench`n")
    $a = @('-Xms1G', "-Xmx$Xmx", "-Dvelocore.serverBench=$Id", "-Dvelocore.serverBenchTicks=$Ticks") + $Jvm + $(if ($TestMode) { "-Dvelocoretest.mode=$TestMode" }) + @("@libraries/net/neoforged/neoforge/$NeoVersion/win_args.txt", 'nogui')
    $p = Start-Process $java -ArgumentList $a -WorkingDirectory $dir -PassThru -NoNewWindow -RedirectStandardOutput "$dir\console.log" -RedirectStandardError "$dir\console-err.log"
    $null = $p.Handle
    if (-not $p.WaitForExit(300000 + $Ticks * 100)) { $p.Kill(); $bad.Add('server timeout') } else { $out.exit = $p.ExitCode; if ($p.ExitCode -ne 0) { $bad.Add("exit code $($p.ExitCode)") } }
    $d = Read-Json "$dir\server-tick.json"
    Test-Audit $d $(if ($Config) { 0 } else { 15 }) 'server'
    if ($d) {
        $out.mspt = [math]::Round($d.ticks.meanMs, 2)
        $out.mechanics = "chest $($d.mechanics.targetChestItems), ingots $($d.mechanics.furnaceIngots), moved $($d.mechanics.movedMobs), pistons $($d.mechanics.pistonTransitions)"
        if ($d.measuredTicks -ne $Ticks -or $d.mechanics.targetChestItems -le 0 -or $d.mechanics.furnaceIngots -le 0 -or $d.mechanics.movedMobs -le 0 -or $d.mechanics.pistonTransitions -le 0) { $bad.Add('mechanics') }
        $out.mismatches = "collisions $($d.collisionProbe.mismatches), data $($d.dataProbe.mismatches), brain $($d.brainProbe.mismatches)"
        $out.directCollisionQueries = $d.mixinAudit.directCollisionQueries
        if (-not $AllowMissing -and ($d.collisionProbe.mismatches -or $d.dataProbe.mismatches -or $d.brainProbe.mismatches -or $d.collisionProbe.hits -le 0 -or $d.dataProbe.poiRecords -le 0 -or $d.brainProbe.directChanges -le 0)) { $bad.Add('probes') }
        if (-not $Config -and $d.mixinAudit.modules.brainTick -eq 'active' -and $d.brainProbe.allocation.brainBytesPerPass -gt 1) { $bad.Add('brain passes allocate') }
        if (-not $Config -and -not $AllowMissing -and $d.mixinAudit.directCollisionQueries -ne ($TestMode -in '', 'level')) { $bad.Add('collision fast path state') }
    }
    if ($TestMode) { $t = Read-Json "$dir\testmod.json"; $out.testMod = "$($t.mode) ok=$($t.ok)"; if ($t.ok -ne $true) { $bad.Add("test mod: $($t.failures -join '; ')") } }
    [IO.Directory]::Delete("$dir\libraries")   # removes the junction only
    $log = "$dir\logs\latest.log"
}
if (Test-Path $log) {
    $err = @(Select-String -Path $log -Pattern '/(ERROR|FATAL)\]|^\s*at dev\.velocore')
    $out.errorLines = $err.Count; $out.firstErrors = @($err | Select-Object -First 3 | ForEach-Object { $_.Line.Substring(0, [math]::Min(220, $_.Line.Length)) })
    # The logger or a class of VeloCore, not the folder name in a path.
    $velo = @($err | Where-Object { $_.Line -match '\[(VeloCore|dev\.velocore)|dev\.velocore\.|velocore\.mixins' })
    $out.veloCoreErrorLines = $velo.Count
    if ($velo.Count) { $bad.Add("VeloCore error lines: $($velo.Count)") }
    $out.selfCheck = (Select-String -Path $log -Pattern 'Self-check finished.*' | Select-Object -First 1 | ForEach-Object { $_.Matches[0].Value })
}
$out.seconds = [int]$sw.Elapsed.TotalSeconds; $out.failures = @($bad); $out.ok = $bad.Count -eq 0
[IO.File]::WriteAllText("$dir\result.json", ($out | ConvertTo-Json -Depth 4), (New-Object Text.UTF8Encoding($false)))
$out | ConvertTo-Json -Depth 4 -Compress
if ($bad.Count) { exit 1 }