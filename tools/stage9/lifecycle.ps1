param(
    [string]$Name,                 # unique run id (fresh instance directory)
    [string]$VeloJar,              # release JAR under test
    [int]$Port = 25611,
    [string]$Seed = '2101202601',
    [int]$StaySeconds = 60,        # time in the world per phase
    [string]$NeoVersion = '21.1.268',
    [string]$ServerBase = '',      # installer output directories ('' = Stage 8 installation of 21.1.268)
    [string]$ClientBase = '',
    [string]$Xmx = '4G',
    [string]$World = ''            # start from a copy of this saved world (another NeoForge version): singleplayer phases only
)
# Installs VeloCore into an existing world and removes it again, on a real dedicated server and in singleplayer:
#   S1 server + client without VeloCore (the world is created), S2 both with VeloCore, S3 both without it again;
#   the saved world is then opened in singleplayer with VeloCore (C1) and without it (C2).
# Every phase leaves the game normally (server "stop", client window closed), so the world is saved as by a player.
# After each phase: a copy of the world, error lines, VeloCore lines, level.dat scan and a region comparison.
$ErrorActionPreference = 'Stop'
$work = $env:VELOCORE_HOME
$project = (Resolve-Path "$PSScriptRoot\..\..").Path
$java = (Join-Path $env:JAVA_HOME 'bin\java.exe')
$root = "$work\stage9\lifecycle\$Name"
if (Test-Path $root) { throw "instance $root already exists: use a new name" }
$server = New-Item -ItemType Directory -Force "$root\server"
$client = New-Item -ItemType Directory -Force "$root\client"
$result = [ordered]@{ name = $Name; neoForge = $NeoVersion; started = (Get-Date).ToString('s'); jar = (Split-Path $VeloJar -Leaf); jarSha256 = (Get-FileHash $VeloJar -Algorithm SHA256).Hash }
$phases = [ordered]@{}

function Write-Utf8([string]$path, [string]$text) { [IO.File]::WriteAllText($path, $text, (New-Object Text.UTF8Encoding($false))) }
function Get-OfflineUuid([string]$user) {
    $md5 = [Security.Cryptography.MD5]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes("OfflinePlayer:$user"))
    $md5[6] = ($md5[6] -band 0x0f) -bor 0x30; $md5[8] = ($md5[8] -band 0x3f) -bor 0x80
    $h = ([BitConverter]::ToString($md5) -replace '-', '').ToLower()
    "$($h.Substring(0,8))-$($h.Substring(8,4))-$($h.Substring(12,4))-$($h.Substring(16,4))-$($h.Substring(20,12))"
}

# --- instances (same layout as tools/stage8/prod-scenario.ps1) ---
New-Item -ItemType Junction -Path "$server\libraries" -Target "$ServerBase\libraries" | Out-Null
Copy-Item "$ServerBase\user_jvm_args.txt" $server
New-Item -ItemType Directory -Force "$server\mods", "$server\config", "$client\mods", "$client\config", "$client\saves" | Out-Null
Write-Utf8 "$server\eula.txt" "eula=true`n"
Write-Utf8 "$server\server.properties" "online-mode=false`nserver-ip=127.0.0.1`nserver-port=$Port`nlevel-seed=$Seed`nview-distance=10`nsimulation-distance=8`nspawn-protection=0`nmotd=VeloCore-Stage9-$Name`n"
Write-Utf8 "$server\ops.json" "[{`"uuid`":`"$(Get-OfflineUuid 'VeloTester')`",`"name`":`"VeloTester`",`"level`":4,`"bypassesPlayerLimit`":false}]"
$opts = [ordered]@{}
Get-Content "$project\src\benchmark\options.txt" | ForEach-Object { $i = $_.IndexOf(':'); if ($i -gt 0) { $opts[$_.Substring(0, $i)] = $_.Substring($i + 1) } }
$opts['onboardAccessibility'] = 'false'; $opts['pauseOnLostFocus'] = 'false'; $opts['tutorialStep'] = 'none'; $opts['fullscreen'] = 'false'
if (-not $opts.Contains('version')) { $opts['version'] = '3955' }
Write-Utf8 "$client\options.txt" ((($opts.Keys | ForEach-Object { "${_}:$($opts[$_])" }) -join "`n") + "`n")
$assets = "$work\g\caches\neoformruntime\assets"

function Set-VeloCore([bool]$installed) {
    foreach ($dir in "$server\mods", "$client\mods") {
        Get-ChildItem $dir -Filter 'velocore-*.jar' | Remove-Item
        if ($installed) { Copy-Item $VeloJar $dir }
    }
}

function Start-Server([string]$tag) {
    $cmdArgs = @('/c', "`"`"$java`" -Xms1G -Xmx$Xmx @user_jvm_args.txt @libraries/net/neoforged/neoforge/$NeoVersion/win_args.txt nogui > console-$tag.log 2>&1`"")
    $psi = New-Object Diagnostics.ProcessStartInfo 'cmd.exe', ($cmdArgs -join ' ')
    $psi.WorkingDirectory = $server.FullName; $psi.UseShellExecute = $false; $psi.RedirectStandardInput = $true; $psi.CreateNoWindow = $true
    $p = [Diagnostics.Process]::Start($psi)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalMinutes -lt 6) {
        Start-Sleep 2
        if ($p.HasExited) { throw "server exited during startup ($tag), see console-$tag.log" }
        if (Select-String -Path "$server\console-$tag.log" -Pattern 'Done \(' -Quiet -ErrorAction SilentlyContinue) { return $p }
    }
    throw "server startup timeout ($tag)"
}
function Stop-Server($p, [string]$tag) {
    $p.StandardInput.WriteLine('stop'); $p.StandardInput.Flush()
    if (-not $p.WaitForExit(180000)) { Get-CimInstance Win32_Process -Filter "ParentProcessId=$($p.Id)" | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }; throw "server did not stop ($tag)" }
    return [bool](Select-String -Path "$server\console-$tag.log" -Pattern 'All dimensions are saved' -Quiet)
}

# Starts the client like the official launcher; returns the job. The java process is found by its game directory.
function Start-Client([hashtable]$extra) {
    $a = @{ ClientDir = $ClientBase; GameDir = $client.FullName; AssetsDir = $assets; TimeoutMinutes = 10; Xmx = $Xmx; NeoVersion = $NeoVersion }
    foreach ($k in $extra.Keys) { $a[$k] = $extra[$k] }
    Start-Job -ScriptBlock { param($s, $a) & $s @a } -ArgumentList "$project\tools\stage8\prod-client.ps1", $a
}
function Get-ClientProcess { Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like "*$($client.FullName)*" } | Select-Object -First 1 }
# Leaves the game like a player closing the window: Minecraft disconnects or saves the singleplayer world, then exits.
function Close-Client($job, [hashtable]$phase) {
    $cim = Get-ClientProcess
    if ($cim) {
        $proc = Get-Process -Id $cim.ProcessId
        $phase.windowClosed = $proc.CloseMainWindow()
        $phase.clientExitedNormally = $proc.WaitForExit(120000)
        if (-not $phase.clientExitedNormally) { Stop-Process -Id $cim.ProcessId -Force }
    }
    Receive-Job $job -Wait -ErrorAction SilentlyContinue | Out-Null
    Remove-Job $job -Force
}
function Wait-Log([string]$path, [string]$pattern, [int]$minutes) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalMinutes -lt $minutes) {
        if ((Test-Path $path) -and (Select-String -Path $path -Pattern $pattern -Quiet)) { return $true }
        Start-Sleep 3
    }
    return $false
}
function Get-LogFacts([string[]]$logs) {
    $errors = @(); $velo = @(); $checks = @()
    foreach ($log in $logs) {
        if (-not (Test-Path $log)) { continue }
        $leaf = Split-Path $log -Leaf
        $errors += Select-String -Path $log -Pattern '/ERROR\]|Exception in|FATAL|^\s*at dev\.velocore' | ForEach-Object { "${leaf}: $($_.Line)" }
        $velo += Select-String -Path $log -Pattern 'velocore' | Where-Object { $_.Line -notmatch '\[VeloCore\] (Configuration |module |Self-check|\w+Mixin -> )|VeloCore \d+\.\d' } | ForEach-Object { "${leaf}: $($_.Line)" }
        $checks += Select-String -Path $log -Pattern '\[VeloCore\] Self-check finished.*' | ForEach-Object { "${leaf}: $($_.Matches[0].Value)" }
    }
    [ordered]@{ errorLines = $errors.Count; veloCoreErrorLines = @($errors | Where-Object { $_ -match 'dev\.velocore|\[VeloCore' }).Count
        otherVeloCoreLines = $velo; selfCheck = $checks; errors = @($errors | Select-Object -First 40) }
}
# level.dat is gzip NBT: report whether VeloCore left its id anywhere in it (it registers nothing, so it must not).
function Test-LevelDat([string]$world) {
    $in = [IO.File]::OpenRead("$world\level.dat")
    try {
        $gz = New-Object IO.Compression.GZipStream($in, [IO.Compression.CompressionMode]::Decompress)
        $ms = New-Object IO.MemoryStream; $gz.CopyTo($ms)
        $text = [Text.Encoding]::UTF8.GetString($ms.ToArray())
        return [ordered]@{ bytes = $ms.Length; mentionsVelocore = $text.ToLowerInvariant().Contains('velocore'); mentionsFml = $text.Contains('fml') }
    } finally { $in.Dispose() }
}
function Save-Snapshot([string]$world, [string]$tag) {
    $dst = "$root\snap-$tag"
    Copy-Item $world $dst -Recurse
    $regions = @(Get-ChildItem "$dst\region" -Filter '*.mca')
    return [ordered]@{ snapshot = "snap-$tag"; regionFiles = $regions.Count; regionBytes = ($regions | Measure-Object Length -Sum).Sum; levelDat = Test-LevelDat $dst }
}

function Invoke-ServerPhase([string]$tag, [bool]$velo) {
    Set-VeloCore $velo
    $phase = [ordered]@{ veloCore = $velo }
    $srv = Start-Server $tag
    try {
        Remove-Item "$client\logs\latest.log" -ErrorAction SilentlyContinue
        $job = Start-Client @{ QuickPlay = "127.0.0.1:$Port" }
        $phase.joined = Wait-Log "$server\console-$tag.log" 'VeloTester joined the game' 6
        Start-Sleep $StaySeconds
        $phase.stillConnected = -not (Select-String -Path "$server\console-$tag.log" -Pattern 'VeloTester lost connection: (?!Disconnected)' -Quiet)
        Close-Client $job $phase
        Start-Sleep 5
        $phase.leftNormally = [bool](Select-String -Path "$server\console-$tag.log" -Pattern 'VeloTester lost connection: Disconnected' -Quiet)
    } finally {
        $phase.serverSaved = Stop-Server $srv $tag
    }
    Copy-Item "$client\logs\latest.log" "$root\client-$tag.log" -ErrorAction SilentlyContinue
    $phase.logs = Get-LogFacts @("$server\console-$tag.log", "$root\client-$tag.log")
    $phase.world = Save-Snapshot "$server\world" $tag
    $phases[$tag] = $phase
}

function Invoke-SinglePhase([string]$tag, [bool]$velo) {
    Set-VeloCore $velo
    $phase = [ordered]@{ veloCore = $velo }
    Remove-Item "$client\logs\latest.log" -ErrorAction SilentlyContinue
    $job = Start-Client @{ QuickPlaySingle = 'lifecycle' }
    $phase.joined = Wait-Log "$client\logs\latest.log" 'VeloTester joined the game' 6
    Start-Sleep $StaySeconds
    Close-Client $job $phase
    Copy-Item "$client\logs\latest.log" "$root\client-$tag.log" -ErrorAction SilentlyContinue
    $phase.worldSaved = [bool](Select-String -Path "$root\client-$tag.log" -Pattern 'All dimensions are saved' -Quiet)
    $phase.logs = Get-LogFacts @("$root\client-$tag.log")
    $phase.world = Save-Snapshot "$client\saves\lifecycle" $tag
    $phases[$tag] = $phase
}

try {
    if ($World) {
        Copy-Item $World "$client\saves\lifecycle" -Recurse
        $phases['W0-original'] = [ordered]@{ world = Save-Snapshot $World 'W0-original' }
    } else {
        Invoke-ServerPhase 'S1-without' $false
        Invoke-ServerPhase 'S2-with' $true
        Invoke-ServerPhase 'S3-removed' $false
        Copy-Item "$server\world" "$client\saves\lifecycle" -Recurse
    }
    Invoke-SinglePhase 'C1-with' $true
    Invoke-SinglePhase 'C2-removed' $false
} catch {
    $result.exception = "$_"
} finally {
    Set-VeloCore $false
}
$result.phases = $phases

# Every saved chunk must still decode; consecutive snapshots are compared block by block (players and mobs change some).
$compare = @()
$tags = @($phases.Keys)
for ($i = 1; $i -lt $tags.Count; $i++) {
    $a = "$root\snap-$($tags[$i - 1])\region"; $b = "$root\snap-$($tags[$i])\region"
    $out = & $java "$project\tools\RegionCompare.java" $a $b 2>&1 | Out-String
    Write-Utf8 "$root\compare-$($tags[$i - 1])-vs-$($tags[$i]).txt" $out
    $compare += [ordered]@{ pair = "$($tags[$i - 1]) vs $($tags[$i])"; exit = $LASTEXITCODE; head = (($out -split "`r?`n") | Select-Object -First 8) -join ' | ' }
}
$result.regionCompare = $compare
$result.finished = (Get-Date).ToString('s')
Write-Utf8 "$root\lifecycle.json" ($result | ConvertTo-Json -Depth 6)
$result | ConvertTo-Json -Depth 6
