param(
    [string]$Name,                    # unique scenario id (fresh instance directory)
    [string[]]$ServerMods = @(),      # JARs for the server mods/ folder
    [string[]]$ClientMods = @(),      # JARs for the client mods/ folder
    [string]$ServerConfig = '',       # velocore-startup.toml for the server ('' = default)
    [string]$ClientConfig = '',       # velocore-startup.toml for the client
    [string]$ServerPack = '',         # installed modpack folder copied into the server (mods, config, ...)
    [string]$ClientPack = '',         # installed modpack folder copied into the client
    [switch]$NoClientProbe,           # client without VeloCore: join, stay 45 s, then end the client
    [switch]$NoClient,                # server only (start, stop, restart)
    [int]$Port = 25601,
    [string]$Seed = '2101202601',
    [string]$LevelType = 'minecraft:normal',
    [string[]]$ServerJvm = @(),
    [string]$ClientOverlay = '',    # folder copied over the client last (shaderpacks, config)
    [string]$ClientXmx = '4G',
    [int]$ClientTimeout = 12,
    [switch]$ServerBench,             # server runs the VeloCore tick benchmark (bench JAR) and halts by itself
    [string[]]$ClientRemove = @(),    # file name patterns removed from the client mods/ after the pack is copied
    [string[]]$ServerRemove = @(),
    [string]$Dimensions = ''          # dimensions the connect probe visits after the overworld
)
$ErrorActionPreference = 'Stop'
$work = $env:VELOCORE_HOME
$project = (Resolve-Path "$PSScriptRoot\..\..").Path
$scratch = $PSScriptRoot
$java = (Join-Path $env:JAVA_HOME 'bin\java.exe')
$root = "$work\stage8\prod\$Name"
if (Test-Path $root) { throw "instance $root already exists: use a new name" }
$server = New-Item -ItemType Directory -Force "$root\server"
$client = New-Item -ItemType Directory -Force "$root\client"
$result = [ordered]@{ name = $Name; started = (Get-Date).ToString('s') }

function Get-OfflineUuid([string]$user) {
    $md5 = [Security.Cryptography.MD5]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes("OfflinePlayer:$user"))
    $md5[6] = ($md5[6] -band 0x0f) -bor 0x30; $md5[8] = ($md5[8] -band 0x3f) -bor 0x80
    $h = ([BitConverter]::ToString($md5) -replace '-', '').ToLower()
    "$($h.Substring(0,8))-$($h.Substring(8,4))-$($h.Substring(12,4))-$($h.Substring(16,4))-$($h.Substring(20,12))"
}
function Write-Utf8([string]$path, [string]$text) { [IO.File]::WriteAllText($path, $text, (New-Object Text.UTF8Encoding($false))) }

# --- server instance ---
New-Item -ItemType Junction -Path "$server\libraries" -Target "$work\stage8\server-base\libraries" | Out-Null
Copy-Item "$work\stage8\server-base\user_jvm_args.txt" $server
if ($ServerPack) { Copy-Item "$ServerPack\*" $server -Recurse -Force }
New-Item -ItemType Directory -Force "$server\mods", "$server\config" | Out-Null
foreach ($pattern in $ServerRemove) { Get-ChildItem "$server\mods" -Filter $pattern | ForEach-Object { $result["serverRemoved_" + $_.Name] = $true; Remove-Item $_.FullName } }
foreach ($m in $ServerMods) { Copy-Item $m "$server\mods" }
if ($ServerConfig) { Copy-Item $ServerConfig "$server\config\velocore-startup.toml" }
Write-Utf8 "$server\eula.txt" "eula=true`n"
Write-Utf8 "$server\server.properties" "online-mode=false`nserver-ip=127.0.0.1`nserver-port=$Port`nlevel-seed=$Seed`nlevel-type=$($LevelType.Replace(':','\:'))`nview-distance=10`nsimulation-distance=8`nspawn-protection=0`nmotd=VeloCore-Stage8-$Name`nenable-status=true`n"
$uuid = Get-OfflineUuid 'VeloTester'
Write-Utf8 "$server\ops.json" "[{`"uuid`":`"$uuid`",`"name`":`"VeloTester`",`"level`":4,`"bypassesPlayerLimit`":false}]"

function Start-Server([string]$tag) {
    $cmdArgs = @('/c', "`"`"$java`" -Xms1G -Xmx4G $($ServerJvm -join ' ') @user_jvm_args.txt @libraries/net/neoforged/neoforge/21.1.268/win_args.txt nogui > console-$tag.log 2>&1`"")
    $psi = New-Object Diagnostics.ProcessStartInfo 'cmd.exe', ($cmdArgs -join ' ')
    $psi.WorkingDirectory = $server.FullName
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = $true
    $psi.CreateNoWindow = $true
    $p = [Diagnostics.Process]::Start($psi)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalMinutes -lt 6) {
        Start-Sleep 2
        if ($p.HasExited) { throw "server exited during startup ($tag), see console-$tag.log" }
        if (Select-String -Path "$server\console-$tag.log" -Pattern 'Done \(' -Quiet -ErrorAction SilentlyContinue) { break }
    }
    if ($sw.Elapsed.TotalMinutes -ge 6) { throw "server startup timeout ($tag)" }
    $result["serverStart_$tag"] = [math]::Round($sw.Elapsed.TotalSeconds, 1)
    return $p
}
function Stop-Server($p, [string]$tag) {
    $p.StandardInput.WriteLine('stop')
    $p.StandardInput.Flush()
    if (-not $p.WaitForExit(180000)) { Get-CimInstance Win32_Process -Filter "ParentProcessId=$($p.Id)" | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }; throw "server did not stop ($tag)" }
    $result["serverStopped_$tag"] = (Select-String -Path "$server\console-$tag.log" -Pattern 'All dimensions are saved|ThreadedAnvilChunkStorage: All dimensions are saved' -Quiet)
}

if ($ServerBench) {
    $ServerJvm += "-Dvelocore.serverBench=$Name"
    $srv = Start-Server 'bench'
    if (-not $srv.WaitForExit(600000)) { Get-CimInstance Win32_Process -Filter "ParentProcessId=$($srv.Id)" | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }; throw 'server benchmark did not finish' }
    $ServerJvm = @($ServerJvm | Where-Object { $_ -notlike '-Dvelocore.serverBench=*' })
    $tick = "$server\server-tick.json"
    $result.serverBenchOk = Test-Path $tick
    if (Test-Path $tick) { $j = Get-Content $tick -Raw | ConvertFrom-Json; $result.mspt = $j.ticks.meanMs; $result.mechanics = $j.mechanics; $result.audit = $j.mixinAudit.ok
        $result.collisionMismatches = $j.collisionProbe.mismatchKinds; $result.dataMismatches = $j.dataProbe.mismatchKinds }
}
$srv = Start-Server 'run1'
try {
    if (-not $NoClient) {
        # --- client instance ---
        if ($ClientPack) { Copy-Item "$ClientPack\*" $client -Recurse -Force }
        New-Item -ItemType Directory -Force "$client\mods", "$client\config" | Out-Null
        foreach ($pattern in $ClientRemove) { Get-ChildItem "$client\mods" -Filter $pattern | ForEach-Object { $result["removed_" + $_.Name] = $true; Remove-Item $_.FullName } }
        foreach ($m in $ClientMods) { Copy-Item $m "$client\mods" }
        if ($ClientConfig) { Copy-Item $ClientConfig "$client\config\velocore-startup.toml" }
        if ($ClientOverlay) { Copy-Item "$ClientOverlay\*" $client -Recurse -Force }
        # Keep a pack's own options, but the probe needs no onboarding screen and no pause menu when unfocused.
        $opts = [ordered]@{}
        if (Test-Path "$client\options.txt") { Get-Content "$client\options.txt" | ForEach-Object { $i = $_.IndexOf(':'); if ($i -gt 0) { $opts[$_.Substring(0, $i)] = $_.Substring($i + 1) } } }
        else { Get-Content "$project\src\benchmark\options.txt" | ForEach-Object { $i = $_.IndexOf(':'); if ($i -gt 0) { $opts[$_.Substring(0, $i)] = $_.Substring($i + 1) } } }
        $opts['onboardAccessibility'] = 'false'; $opts['pauseOnLostFocus'] = 'false'; $opts['tutorialStep'] = 'none'; $opts['fullscreen'] = 'false'
        if (-not $opts.Contains('version')) { $opts['version'] = '3955' }
        Write-Utf8 "$client\options.txt" ((($opts.Keys | ForEach-Object { "${_}:$($opts[$_])" }) -join "`n") + "`n")
        $assets = "$work\g\caches\neoformruntime\assets"
        if ($NoClientProbe) {
            $job = Start-Job -ScriptBlock { param($s, $a) & $s @a } -ArgumentList "$scratch\prod-client.ps1", @{
                ClientDir = "$work\stage8\client-base"; GameDir = $client.FullName; AssetsDir = $assets; QuickPlay = "127.0.0.1:$Port"; TimeoutMinutes = $ClientTimeout; Xmx = $ClientXmx }
            $sw = [Diagnostics.Stopwatch]::StartNew()
            while ($sw.Elapsed.TotalMinutes -lt ($ClientTimeout - 2) -and -not (Select-String -Path "$server\console-run1.log" -Pattern 'VeloTester joined the game' -Quiet)) { Start-Sleep 3 }
            $result.joined = Select-String -Path "$server\console-run1.log" -Pattern 'VeloTester joined the game' -Quiet
            Start-Sleep 45
            $result.stillConnected = -not (Select-String -Path "$server\console-run1.log" -Pattern 'VeloTester lost connection' -Quiet)
            # End only the client this scenario started (its java process works in the client folder).
            Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like "*$($client.FullName)*" } |
                ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
            Receive-Job $job -Wait -ErrorAction SilentlyContinue | Out-Null
            Remove-Job $job -Force
        } else {
            $code = & "$scratch\prod-client.ps1" -ClientDir "$work\stage8\client-base" -GameDir $client.FullName -AssetsDir $assets `
                -Jvm @("-Dvelocore.connectProbe=$Name", "-Dvelocore.connectDimensions=$Dimensions") -QuickPlay "127.0.0.1:$Port" -TimeoutMinutes $ClientTimeout -Xmx $ClientXmx
            $result.clientExit = $code
            $report = "$client\connect-$Name.json"
            $result.connectOk = (Test-Path $report) -and ((Get-Content $report -Raw | ConvertFrom-Json).ok -eq $true)
        }
    }
} finally {
    Stop-Server $srv 'run1'
}
# The saved world must load again.
$srv2 = Start-Server 'run2'
Stop-Server $srv2 'run2'

$errors = @()
foreach ($log in @("$server\console-run1.log", "$server\console-run2.log", "$client\logs\latest.log")) {
    if (Test-Path $log) {
        $errors += Select-String -Path $log -Pattern '/ERROR\]|^\s*at dev\.velocore|Exception in|FATAL' | ForEach-Object { "$(Split-Path $log -Leaf): $($_.Line)" }
    }
}
$result.errorLines = $errors.Count
$result.veloCoreErrorLines = @($errors | Where-Object { $_ -match 'dev\.velocore|\[VeloCore' }).Count
$result.serverSelfCheck = (Select-String -Path "$server\console-run1.log" -Pattern '\[VeloCore\] Self-check finished.*' | Select-Object -First 1 | ForEach-Object { $_.Matches[0].Value })
$result.clientSelfCheck = if (Test-Path "$client\logs\latest.log") { Select-String -Path "$client\logs\latest.log" -Pattern '\[VeloCore\] Self-check finished.*' | Select-Object -First 1 | ForEach-Object { $_.Matches[0].Value } }
$errors | Select-Object -First 200 | Set-Content -Encoding UTF8 "$root\error-lines.txt"
$result.finished = (Get-Date).ToString('s')
Write-Utf8 "$root\scenario.json" ($result | ConvertTo-Json -Depth 4)
$result | ConvertTo-Json -Depth 4
