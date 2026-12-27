param(
    [string]$Id,                         # unique run id (fresh server directory)
    [string[]]$Mods,                     # all JARs, Chunky included
    [int]$Radius = 500,                  # blocks around 0 0
    [string]$Seed = '2101202601',
    [int]$Port = 25790,
    [string]$Xmx = '4G',
    [int]$SettleSeconds = 0,             # afterwards wait until the chunks are unloaded, then write a histogram of live objects
    [int]$Repeat = 1,                    # pre-generate that many squares one after another (leak check, needs SettleSeconds)
    [switch]$Jfr                         # record pregen.jfr (allocation samples, compilations, deoptimizations); not for timing comparisons
)
# Chunky pre-generates a square on a real NeoForge 21.1.268 server. Everything is measured from outside the game (server
# log, GC log, process counters), so a server without any VeloCore JAR is measured in exactly the same way.
$ErrorActionPreference = 'Stop'
$w = $env:VELOCORE_HOME
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'; $jcmd = Join-Path $env:JAVA_HOME 'bin\jcmd.exe'
$dir = "$w\stage13\pregen\$Id"
if (Test-Path $dir) { throw "run directory $dir already exists: use a new id" }
New-Item -ItemType Directory -Force "$dir\mods", "$dir\config" | Out-Null
foreach ($m in $Mods) { Copy-Item $m "$dir\mods" }
New-Item -ItemType Junction -Path "$dir\libraries" -Target "$w\stage11\21.1.268\server\libraries" | Out-Null
[IO.File]::WriteAllText("$dir\eula.txt", "eula=true`n")
[IO.File]::WriteAllText("$dir\server.properties", "server-port=$Port`nlevel-seed=$Seed`nonline-mode=false`nserver-ip=127.0.0.1`nspawn-protection=0`nmax-tick-time=-1`nview-distance=8`nsimulation-distance=8`nenable-status=false`n")
$psi = New-Object Diagnostics.ProcessStartInfo $java, "-Xms$Xmx -Xmx$Xmx -Xlog:gc:file=gc.log:time @libraries/net/neoforged/neoforge/21.1.268/win_args.txt nogui"
$psi.WorkingDirectory = $dir; $psi.UseShellExecute = $false; $psi.RedirectStandardInput = $true; $psi.CreateNoWindow = $true
$psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
$all = [Diagnostics.Stopwatch]::StartNew()
$p = [Diagnostics.Process]::Start($psi)
$p.BeginOutputReadLine(); $p.BeginErrorReadLine()        # drained and dropped: logs\latest.log has the same lines
$log = "$dir\logs\latest.log"
$bad = New-Object System.Collections.Generic.List[string]
function Wait-Line([string]$pattern, [int]$seconds) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $seconds) {
        if (Test-Path $log) { $m = Select-String -Path $log -Pattern $pattern | Select-Object -First 1; if ($m) { return $m.Line } }
        if ($p.HasExited) { throw "server exited while waiting for '$pattern'" }
        Start-Sleep -Milliseconds 500
    }
    throw "timeout waiting for '$pattern'"
}
function Get-Time([string]$line) {
    if ($line -notmatch '(\d\d):(\d\d):(\d\d)\.(\d\d\d)') { throw "no time in: $line" }
    [int]$matches[1] * 3600 + [int]$matches[2] * 60 + [int]$matches[3] + [int]$matches[4] / 1000
}
function Send-Line([string]$command) { $p.StandardInput.WriteLine($command); $p.StandardInput.Flush() }
$out = [ordered]@{ id = $Id; mods = @($Mods | ForEach-Object { Split-Path $_ -Leaf }); radius = $Radius; seed = $Seed }
try {
    $null = Wait-Line 'Done \(' 240
    $out.startSeconds = [math]::Round($all.Elapsed.TotalSeconds, 1)
    foreach ($c in 'gamerule doMobSpawning false', 'chunky world minecraft:overworld', 'chunky center 0 0', "chunky radius $Radius") { Send-Line $c }
    Start-Sleep 4                                       # spawn chunks and start-up work finish
    & $jcmd $p.Id GC.run | Out-Null                     # clean start: the first line of the window
    if ($Jfr) { & $jcmd $p.Id JFR.start name=pregen settings=profile filename=pregen.jfr | Out-Null }
    $p.Refresh(); $cpu0 = $p.TotalProcessorTime.TotalSeconds
    Send-Line 'chunky start'
    $a = Get-Time (Wait-Line 'Task started' 30)
    $end = Wait-Line 'Task finished' 600
    $b = Get-Time $end
    $p.Refresh(); $out.processCpuSeconds = [math]::Round($p.TotalProcessorTime.TotalSeconds - $cpu0, 1)
    if ($Jfr) { & $jcmd $p.Id JFR.stop name=pregen | Out-Null }
    & $jcmd $p.Id GC.run | Out-Null                     # its "before" value closes the allocation sum, its "after" is the live heap
    if ($b -lt $a) { $b += 86400 }
    $out.finishLine = $end.Substring($end.IndexOf('Task finished'))
    $out.chunks = [int]([regex]::Match($end, 'Processed: (\d+)').Groups[1].Value)
    $out.generationSeconds = [math]::Round($b - $a, 2)
    $out.chunksPerSecond = [math]::Round($out.chunks / ($b - $a), 2)
    $p.Refresh(); $out.peakWorkingSetMiB = [math]::Round($p.PeakWorkingSet64 / 1MB)
    if ($SettleSeconds) {
        $out.settledHeapMiB = @()
        for ($n = 1; $n -le $Repeat; $n++) {
            if ($n -gt 1) {
                Send-Line "chunky center $(($n - 1) * (2 * $Radius + 512)) 0"; Send-Line 'chunky start'
                $sw = [Diagnostics.Stopwatch]::StartNew()
                while (@(Select-String -Path $log -Pattern 'Task finished').Count -lt $n) { if ($p.HasExited -or $sw.Elapsed.TotalMinutes -gt 10) { throw "square $n not finished" }; Start-Sleep 1 }
            }
            Start-Sleep $SettleSeconds
            & $jcmd $p.Id GC.run | Out-Null
            & $jcmd $p.Id GC.class_histogram | Set-Content -Encoding UTF8 "$dir\histogram-$n.txt"     # live objects only
            $out.settledHeapMiB += [math]::Round([double](([IO.File]::ReadAllLines("$dir\histogram-$n.txt") | Where-Object { $_ -match '^Total' }) -split '\s+')[2] / 1MB, 1)
        }
    }
    Send-Line 'stop'
    if (-not $p.WaitForExit(180000)) { $bad.Add('stop timeout') }
} catch { $bad.Add("$_") } finally { if (-not $p.HasExited) { $p.Kill(); $p.WaitForExit() } }
if ($p.ExitCode -ne 0) { $bad.Add("exit code $($p.ExitCode)") }
$sum = 0; $last = 0; $count = 0; $pause = 0.0; $full = 0
foreach ($l in [IO.File]::ReadAllLines("$dir\gc.log")) {
    if ($l -notmatch 'Pause (\w+).*?(\d+)M->(\d+)M\(\d+M\) ([\d.,]+)ms') { continue }
    $before = [int]$matches[2]; $after = [int]$matches[3]; $ms = [double]($matches[4] -replace ',', '.'); $system = $matches[1] -eq 'Full' -and $l.Contains('Diagnostic Command')
    if ($system) { $full++; if ($full -eq 1) { $last = $after; continue } }
    if ($full -eq 0) { continue }
    $sum += $before - $last; $last = $after
    if ($system) { $out.liveHeapMiB = $after; break }
    $count++; $pause += $ms
}
if ($full -lt 2) { $bad.Add("GC window not found ($full)") }
$out.allocatedMiB = $sum; $out.gcCount = $count; $out.gcPauseMs = [math]::Round($pause, 1)
$text = if (Test-Path $log) { [IO.File]::ReadAllText($log) } else { '' }
$out.saved = $text.Contains('All dimensions are saved'); if (-not $out.saved) { $bad.Add('world not saved') }
$out.selfCheck = [regex]::Match($text, 'Self-check finished[^\r\n]*').Value
$err = @($text -split "`n" | Where-Object { $_ -match '/(ERROR|FATAL)\]' }); $out.errorLines = $err.Count
if (@($err | Where-Object { $_ -match 'velocore' }).Count) { $bad.Add('VeloCore error lines') }
[IO.Directory]::Delete("$dir\libraries")                # removes the junction only
$out.seconds = [int]$all.Elapsed.TotalSeconds; $out.failures = @($bad); $out.ok = $bad.Count -eq 0
$json = $out | ConvertTo-Json -Depth 4 -Compress
[IO.File]::WriteAllText("$dir\pregen.json", $json)
if ($out.ok -and (Test-Path "$dir\world")) { Remove-Item "$dir\world" -Recurse -Force -Confirm:$false }   # created by this run
$json
if ($bad.Count) { exit 1 }
