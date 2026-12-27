param(
    [string]$Name,                       # unique series name
    [string]$NeoVersion = '21.1.22',
    [string[]]$Mods = @(),               # JARs; none = plain NeoForge
    [int]$Runs = 20,
    [int]$Port = 25781,
    [int]$PlaySeconds = 0,               # seconds between "Done" and "stop"
    [int]$ExitSeconds = 30,              # a process still alive that long after "All dimensions are saved" hangs
    [int]$FirstRun = 1,
    [switch]$TouchConfig                # change config\neoforge-common.toml while the server runs (NeoForge issue 1626)
)
# Does the server process end after "stop"? Starts and stops a dedicated server again and again in one directory (the
# world is kept, so later starts are fast). A process that does not end is recorded with two thread dumps, then killed.
$ErrorActionPreference = 'Stop'
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'; $jcmd = Join-Path $env:JAVA_HOME 'bin\jcmd.exe'
$dir = "$env:VELOCORE_HOME\stage14\shutdown\$Name"
if ($FirstRun -eq 1) {
    if (Test-Path $dir) { throw "series $dir already exists: use a new name" }
    New-Item -ItemType Directory -Force "$dir\mods" | Out-Null
    foreach ($m in $Mods) { Copy-Item $m "$dir\mods" }
    New-Item -ItemType Junction -Path "$dir\libraries" -Target "$env:VELOCORE_HOME\stage11\$NeoVersion\server\libraries" | Out-Null
    [IO.File]::WriteAllText("$dir\eula.txt", "eula=true`n")
    [IO.File]::WriteAllText("$dir\server.properties", "server-port=$Port`nlevel-type=minecraft\:flat`nonline-mode=false`nserver-ip=127.0.0.1`nview-distance=4`nsimulation-distance=4`nenable-status=false`n")
}
$hangs = 0; $bad = 0; $slowest = 0.0
for ($n = $FirstRun; $n -lt $FirstRun + $Runs; $n++) {
    $psi = New-Object Diagnostics.ProcessStartInfo $java, "-Xms512M -Xmx1G @libraries/net/neoforged/neoforge/$NeoVersion/win_args.txt nogui"
    $psi.WorkingDirectory = $dir; $psi.UseShellExecute = $false; $psi.CreateNoWindow = $true
    $psi.RedirectStandardInput = $true; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
    $p = [Diagnostics.Process]::Start($psi); $p.BeginOutputReadLine(); $p.BeginErrorReadLine()
    $log = "$dir\logs\latest.log"; $began = Get-Date
    function Test-Log([string]$pattern) { (Test-Path $log) -and (Get-Item $log).LastWriteTime -ge $began -and (Select-String -Path $log -Pattern $pattern -Quiet) }
    while (-not (Test-Log 'Done \(') -and -not $p.HasExited -and ((Get-Date) - $began).TotalSeconds -lt 180) { Start-Sleep -Milliseconds 300 }
    if ($TouchConfig) { Start-Sleep 3; [IO.File]::AppendAllText("$dir\config\neoforge-common.toml", "#touched$n`n"); Start-Sleep 4; "run $n reload seen: $(Select-String -Path "$dir\logs\debug.log" -Pattern 'changed, re-loading' -Quiet)" }
    if ($PlaySeconds) { Start-Sleep $PlaySeconds }
    if (-not $p.HasExited) { $p.StandardInput.WriteLine('stop'); $p.StandardInput.Flush() }
    while (-not $p.HasExited -and -not (Test-Log 'All dimensions are saved') -and ((Get-Date) - $began).TotalSeconds -lt 240) { Start-Sleep -Milliseconds 200 }
    $saved = Test-Log 'All dimensions are saved'
    $sw = [Diagnostics.Stopwatch]::StartNew()
    if ($p.WaitForExit($ExitSeconds * 1000)) {
        $slowest = [math]::Max($slowest, $sw.Elapsed.TotalSeconds)
        if ($p.ExitCode -ne 0 -or -not $saved) { $bad++; "run $n exit code $($p.ExitCode) saved=$saved" }
    } else {
        $hangs++
        foreach ($k in 1, 2) { & $jcmd $p.Id Thread.print -l | Set-Content -Encoding UTF8 "$dir\hang-$n-$k.txt"; Start-Sleep 3 }
        Copy-Item $log "$dir\hang-$n.log"
        $p.Kill(); $p.WaitForExit()
        "run $n HANGS after saving=$saved, thread dumps hang-$n-*.txt"
    }
}
"$Name on ${NeoVersion}: runs $Runs, hangs $hangs, other failures $bad, slowest exit after saving $([math]::Round($slowest, 1)) s"
