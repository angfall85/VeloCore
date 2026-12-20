param(
    [string]$Name,
    [string[]]$Mods = @(),       # VeloCore JAR (or none) + Chunky + other mods
    [string]$Config = '',        # velocore-startup.toml
    [int]$Radius = 1600,
    [string]$Seed = '2101202601',
    [int]$Port = 25640,
    [string]$Xmx = '6G'
)
# Long server stress test: Chunky pre-generates a square of the overworld, then the server is stopped and started
# again. Records the generation rate, the heap after each GC over time (gc.log) and all errors.
$ErrorActionPreference = 'Stop'
$work = $env:VELOCORE_HOME
$java = (Join-Path $env:JAVA_HOME 'bin\java.exe')
$server = "$work\stage8\pregen2\$Name"
if (Test-Path $server) { throw "$server already exists" }
New-Item -ItemType Directory -Force "$server\mods", "$server\config" | Out-Null
New-Item -ItemType Junction -Path "$server\libraries" -Target "$work\stage8\server-base\libraries" | Out-Null
Copy-Item "$work\stage8\server-base\user_jvm_args.txt" $server
foreach ($m in $Mods) { Copy-Item $m "$server\mods" }
if ($Config) { Copy-Item $Config "$server\config\velocore-startup.toml" }
$utf8 = New-Object Text.UTF8Encoding($false)
[IO.File]::WriteAllText("$server\eula.txt", "eula=true`n", $utf8)
[IO.File]::WriteAllText("$server\server.properties", "online-mode=false`nserver-ip=127.0.0.1`nserver-port=$Port`nlevel-seed=$Seed`nmax-tick-time=-1`nspawn-protection=0`nenable-status=false`nview-distance=10`n", $utf8)
$result = [ordered]@{ name = $Name; radius = $Radius; mods = @($Mods | ForEach-Object { Split-Path $_ -Leaf }) }

function Start-Server([string]$tag, [string]$extra = '') {
    $line = "/c `"`"$java`" -Xms2G -Xmx$Xmx $extra @user_jvm_args.txt @libraries/net/neoforged/neoforge/21.1.268/win_args.txt nogui > console-$tag.log 2>&1`""
    $psi = New-Object Diagnostics.ProcessStartInfo 'cmd.exe', $line
    $psi.WorkingDirectory = $server; $psi.UseShellExecute = $false; $psi.RedirectStandardInput = $true; $psi.CreateNoWindow = $true
    $p = [Diagnostics.Process]::Start($psi)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    # In PowerShell 5.1 Select-String on a missing file is a terminating error: test the path first.
    while (-not ((Test-Path "$server\console-$tag.log") -and (Select-String -Path "$server\console-$tag.log" -Pattern 'Done \(' -Quiet))) {
        Start-Sleep 2
        if ($p.HasExited -or $sw.Elapsed.TotalMinutes -gt 6) { throw "server start failed ($tag)" }
    }
    $result["start_$tag"] = [math]::Round($sw.Elapsed.TotalSeconds, 1)
    $p
}
function Send-Command($p, [string]$cmd) { $p.StandardInput.WriteLine($cmd); $p.StandardInput.Flush() }
function Stop-Server($p, [string]$tag) {
    Send-Command $p 'stop'
    if (-not $p.WaitForExit(300000)) { Get-CimInstance Win32_Process -Filter "ParentProcessId=$($p.Id)" | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }; throw "stop timeout ($tag)" }
    $result["saved_$tag"] = Select-String -Path "$server\console-$tag.log" -Pattern 'All dimensions are saved' -Quiet
}

$p = Start-Server 'gen' '-Xlog:gc:file=gc.log:uptime'
Send-Command $p 'gamerule doDaylightCycle false'
Send-Command $p 'chunky world minecraft:overworld'
Send-Command $p 'chunky center 0 0'
Send-Command $p "chunky radius $Radius"
Send-Command $p 'chunky start'
$sw = [Diagnostics.Stopwatch]::StartNew()
while (-not (Select-String -Path "$server\console-gen.log" -Pattern 'Task finished for minecraft:overworld' -Quiet)) {
    Start-Sleep 5
    if ($p.HasExited) { throw 'server exited during pre-generation' }
    if ($sw.Elapsed.TotalMinutes -gt 60) { throw 'pre-generation timeout' }
}
$result.genSeconds = [math]::Round($sw.Elapsed.TotalSeconds, 1)
$result.finishLine = (Select-String -Path "$server\console-gen.log" -Pattern 'Task finished for minecraft:overworld.*' | Select-Object -Last 1).Matches[0].Value
Send-Command $p 'neoforge tps'
Start-Sleep 3
Stop-Server $p 'gen'

# Heap after GC over time: compare the first and the last third of the run (a leak keeps growing).
$after = @()
foreach ($l in Get-Content "$server\gc.log") {
    if ($l -match '^\[(\d+(?:[.,]\d+)?)s\].*Pause (Young|Full).*?(\d+)M->(\d+)M\((\d+)M\)') {
        $after += [pscustomobject]@{ t = [double]($matches[1] -replace ',', '.'); kind = $matches[2]; after = [int]$matches[4] }
    }
}
$result.gcCount = $after.Count
if ($after.Count -ge 9) {
    $third = [math]::Floor($after.Count / 3)
    $result.heapAfterGcFirstThirdMinMB = ($after | Select-Object -First $third | Measure-Object after -Minimum).Minimum
    $result.heapAfterGcLastThirdMinMB = ($after | Select-Object -Last $third | Measure-Object after -Minimum).Minimum
    $result.heapAfterGcMaxMB = ($after | Measure-Object after -Maximum).Maximum
}
$p2 = Start-Server 'reload'
Send-Command $p2 'forceload query'
Start-Sleep 5
Stop-Server $p2 'reload'
$errors = foreach ($log in "$server\console-gen.log", "$server\console-reload.log") {
    Select-String -Path $log -Pattern '/ERROR\]|/FATAL\]|Exception' | ForEach-Object { "$(Split-Path $log -Leaf): $($_.Line)" }
}
$result.errorLines = @($errors).Count
$result.veloCoreErrorLines = @($errors | Where-Object { $_ -match 'velocore' }).Count
$errors | Select-Object -First 200 | Set-Content -Encoding UTF8 "$server\error-lines.txt"
$result.regionFiles = (Get-ChildItem "$server\world\region\*.mca").Count
$result.regionMB = [math]::Round(((Get-ChildItem "$server\world\region\*.mca" | Measure-Object Length -Sum).Sum / 1MB), 1)
[IO.File]::WriteAllText("$server\pregen.json", ($result | ConvertTo-Json -Depth 4), $utf8)
$result | ConvertTo-Json -Depth 4
