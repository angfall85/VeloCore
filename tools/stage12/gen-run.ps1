param(
    [string]$Id,                         # unique run id (fresh server directory)
    [string]$Jar,                        # benchmark JAR (gradle benchJar)
    [string]$NeoVersion = '21.1.268',    # installed in %VELOCORE_HOME%\stage11\<version>\server
    [string[]]$Mods = @(),               # further JARs
    [string]$Config = '',                # velocore-startup.toml ('' = created by the mod)
    [string[]]$Jvm = @(),                # e.g. -Dvelocore.materialRules=false, -Dvelocore.genSquares=4
    [switch]$Jfr,                        # record gen.jfr (profiles only, never together with measurements)
    [string]$Expect = '',                # modules that must be active, e.g. "materialRules,surfaceContext"
    [string]$Seed = '2101202601',        # level seed
    [int]$Port = 25760,
    [string]$Xmx = '4G'
)
# Runs the world generation benchmark (GenBenchmark) in a real NeoForge server installation, in a new directory with a
# new world. Prints one JSON line with the sums of the measured overworld squares; exit code 0 = the run is valid.
$ErrorActionPreference = 'Stop'
$work = $env:VELOCORE_HOME
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$dir = "$work\stage12\runs\gen-bench-$Id"
if (Test-Path $dir) { throw "run directory $dir already exists: use a new id" }
New-Item -ItemType Directory -Force "$dir\mods", "$dir\config" | Out-Null
foreach ($m in @($Jar) + $Mods) { Copy-Item $m "$dir\mods" }
if ($Config) { Copy-Item $Config "$dir\config\velocore-startup.toml" }
New-Item -ItemType Junction -Path "$dir\libraries" -Target "$work\stage11\$NeoVersion\server\libraries" | Out-Null
[IO.File]::WriteAllText("$dir\eula.txt", "eula=true`n")
[IO.File]::WriteAllText("$dir\server.properties", "server-port=$Port`nlevel-seed=$Seed`nonline-mode=false`nserver-ip=127.0.0.1`nspawn-protection=0`nmax-tick-time=-1`nview-distance=8`nsimulation-distance=8`nenable-status=false`n")
$a = @("-Xms$Xmx", "-Xmx$Xmx", "-Dvelocore.genBench=$Id") + $Jvm
if ($Jfr) { $a += '-XX:FlightRecorderOptions=repository=./jfr-temp,stackdepth=96', '-XX:StartFlightRecording=filename=gen.jfr,settings=profile,dumponexit=true' }
$a += "@libraries/net/neoforged/neoforge/$NeoVersion/win_args.txt", 'nogui'
$bad = New-Object System.Collections.Generic.List[string]
$sw = [Diagnostics.Stopwatch]::StartNew()
$p = Start-Process $java -ArgumentList $a -WorkingDirectory $dir -PassThru -NoNewWindow -RedirectStandardOutput "$dir\console.log" -RedirectStandardError "$dir\console-err.log"
$null = $p.Handle
if (-not $p.WaitForExit(420000)) { $p.Kill(); $p.WaitForExit(); $bad.Add('timeout') } elseif ($p.ExitCode -ne 0) { $bad.Add("exit code $($p.ExitCode)") }
[IO.Directory]::Delete("$dir\libraries")   # removes the junction only
$out = [ordered]@{ id = $Id; neoForge = $NeoVersion; seed = $Seed; started = (Get-Date).ToString('s'); seconds = [math]::Round($sw.Elapsed.TotalSeconds) }
if (Test-Path "$dir\gen.json") {
    $d = [IO.File]::ReadAllText("$dir\gen.json") | ConvertFrom-Json
    if ($d.mixinAudit.ok -ne $true) { $bad.Add("audit: $($d.mixinAudit.failures -join '; ')") }
    $active = @($d.mixinAudit.modules.PSObject.Properties | Where-Object { $_.Value -eq 'active' } | ForEach-Object Name)
    $out.active = $active -join ','
    foreach ($m in ($Expect -split ',' | Where-Object { $_ })) { if ($active -notcontains $m) { $bad.Add("$m is not active") } }
    foreach ($phase in 'surface', 'full', 'load') {
        $rows = @($d.phases | Where-Object { $_.phase -eq $phase -and $_.measured })
        $n = ($rows | Measure-Object chunks -Sum).Sum
        if (-not $n) { continue }
        $out[$phase] = [ordered]@{ chunks = $n }
        foreach ($k in 'wallMs', 'processCpuMs', 'workerCpuMs', 'allocatedBytes', 'gcCount', 'gcMs') { $out[$phase][$k] = [math]::Round(($rows | Measure-Object $k -Sum).Sum, 1) }
    }
    $loads = @($d.phases | Where-Object phase -eq 'load')
    if (@($loads | Where-Object { $_.revived -ne 0 -or $_.equalToSaved -ne $_.chunks }).Count) { $bad.Add('loaded chunks are revived or differ from the saved ones') }
    $sha = [Security.Cryptography.SHA256]::Create()
    $all = ($d.phases | Where-Object { $_.chunkDigests } | ForEach-Object { "$($_.dimension) $($_.x) $($_.z) $($_.chunkDigests -join ',')" }) -join "`n"
    $out.structures = "starts $(($d.phases | Measure-Object structureStarts -Sum).Sum), pieces $(($d.phases | Measure-Object structurePieces -Sum).Sum), $(($d.phases | Where-Object { $_.structureDigest } | ForEach-Object structureDigest) -join ' ')"
    if ($d.probes) { $out.probes = $d.probes; if ($d.probes.mismatches -ne 0) { $bad.Add('probe mismatches') } }
    $out.surfaceChunks = @($d.phases | Where-Object { $_.chunkDigests } | ForEach-Object { $_.chunkDigests }).Count
    $out.surfaceDigest = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($all))).Replace('-', '').ToLower().Substring(0, 16)
} else { $bad.Add('missing gen.json') }
$err = @(if (Test-Path "$dir\logs\latest.log") { Select-String -Path "$dir\logs\latest.log" -Pattern '/(ERROR|FATAL)\]|^\s*at dev\.velocore' })
$out.errorLines = $err.Count
$out.firstErrors = @($err | Select-Object -First 3 | ForEach-Object { $_.Line.Substring(0, [math]::Min(220, $_.Line.Length)) })
if (@($err | Where-Object { $_.Line -match 'velocore' }).Count) { $bad.Add('VeloCore error lines') }
$out.failures = @($bad)
$out.ok = $bad.Count -eq 0
$json = $out | ConvertTo-Json -Depth 5 -Compress
[IO.File]::WriteAllText("$dir\result.json", $json)
$json
if ($bad.Count) { exit 1 }
