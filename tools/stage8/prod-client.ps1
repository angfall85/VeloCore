param(
    [string]$ClientDir,          # launcher directory with versions/ and libraries/ (installer output)
    [string]$GameDir,            # isolated game directory (mods/, config/, options.txt)
    [string]$AssetsDir,          # assets root with indexes/17.json and objects/
    [string]$User = 'VeloTester',
    [int]$Width = 1280, [int]$Height = 720,
    [string[]]$Jvm = @(),        # extra JVM arguments, e.g. -Dvelocore.bench=id
    [string]$QuickPlay = '',     # host:port to join at startup
    [string]$QuickPlaySingle = '', # saves/ folder name of a singleplayer world to open at startup
    [string]$Xmx = '4G',
    [string]$NeoVersion = '21.1.268', # installed version in ClientDir
    [int]$TimeoutMinutes = 20
)
# Starts the installed NeoForge client exactly as the official launcher does (version JSON arguments and libraries),
# with an offline account. Returns the exit code; output goes to $GameDir\launcher-output.log.
$ErrorActionPreference = 'Stop'
$java = (Join-Path $env:JAVA_HOME 'bin\java.exe')
$nf = Get-Content "$ClientDir\versions\neoforge-$NeoVersion\neoforge-$NeoVersion.json" -Raw | ConvertFrom-Json
$van = Get-Content "$ClientDir\versions\$($nf.inheritsFrom)\$($nf.inheritsFrom).json" -Raw | ConvertFrom-Json
$features = @{ has_custom_resolution = $true; is_quick_play_multiplayer = [bool]$QuickPlay; is_quick_play_singleplayer = [bool]$QuickPlaySingle }

function Test-Rules($rules) {
    if (-not $rules) { return $true }
    $allowed = $false
    foreach ($r in $rules) {
        $match = $true
        if ($r.os) {
            if ($r.os.name -and $r.os.name -ne 'windows') { $match = $false }
            if ($r.os.arch -and $r.os.arch -notin @('x86_64', 'x64')) { $match = $false }
        }
        if ($r.features) {
            foreach ($p in $r.features.PSObject.Properties) { if ([bool]$features[$p.Name] -ne [bool]$p.Value) { $match = $false } }
        }
        if ($match) { $allowed = $r.action -eq 'allow' }
    }
    return $allowed
}

# Libraries: NeoForge first, then vanilla ones not already provided (same group:artifact:classifier).
$seen = @{}; $cp = New-Object System.Collections.Generic.List[string]
foreach ($l in @($nf.libraries) + @($van.libraries)) {
    if (-not (Test-Rules $l.rules) -or -not $l.downloads.artifact) { continue }
    $parts = $l.name.Split(':')
    $key = $parts[0] + ':' + $parts[1] + ':' + ($(if ($parts.Count -gt 3) { $parts[3] } else { '' }))
    if ($seen[$key]) { continue }
    $seen[$key] = $true
    $path = Join-Path "$ClientDir\libraries" ($l.downloads.artifact.path -replace '/', '\')
    if (-not (Test-Path $path)) { throw "missing library $path" }
    $cp.Add($path)
}
$versionJar = "$ClientDir\versions\neoforge-$NeoVersion\neoforge-$NeoVersion.jar"
if (-not (Test-Path $versionJar)) { Copy-Item "$ClientDir\versions\$($nf.inheritsFrom)\$($nf.inheritsFrom).jar" $versionJar }
$cp.Add($versionJar)

$natives = Join-Path $GameDir 'natives'
New-Item -ItemType Directory -Force $natives | Out-Null
$md5 = [Security.Cryptography.MD5]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes("OfflinePlayer:$User"))
$md5[6] = ($md5[6] -band 0x0f) -bor 0x30; $md5[8] = ($md5[8] -band 0x3f) -bor 0x80
$uuid = ([BitConverter]::ToString($md5) -replace '-', '').ToLower()
$vars = @{
    natives_directory = $natives; launcher_name = 'velocore-test'; launcher_version = '1'; classpath = ($cp -join ';')
    library_directory = "$ClientDir\libraries"; classpath_separator = ';'; version_name = "neoforge-$NeoVersion"
    auth_player_name = $User; game_directory = $GameDir; assets_root = $AssetsDir; assets_index_name = $van.assetIndex.id
    auth_uuid = $uuid; auth_access_token = '0'; clientid = '0'; auth_xuid = '0'; user_type = 'legacy'; version_type = 'release'
    resolution_width = "$Width"; resolution_height = "$Height"; quickPlayMultiplayer = $QuickPlay; quickPlaySingleplayer = $QuickPlaySingle
}
function Expand-Arg([string]$s) { [regex]::Replace($s, '\$\{([a-z_A-Z]+)\}', { param($m) if ($vars.ContainsKey($m.Groups[1].Value)) { $vars[$m.Groups[1].Value] } else { throw "unknown variable $($m.Value)" } }) }
function Get-Args($list) {
    $out = @()
    foreach ($a in $list) {
        if ($a -is [string]) { $out += Expand-Arg $a; continue }
        if (-not (Test-Rules $a.rules)) { continue }
        foreach ($x in @($a.value)) { $out += Expand-Arg $x }
    }
    return $out
}
$jvmArgs = @("-Xmx$Xmx", '-Xms1G') + $Jvm + (Get-Args $van.arguments.jvm) + (Get-Args $nf.arguments.jvm)
$gameArgs = (Get-Args $van.arguments.game) + (Get-Args $nf.arguments.game)
$all = $jvmArgs + @($nf.mainClass) + $gameArgs
# The classpath is longer than a Windows command line allows: pass everything in a java @argfile, one quoted
# argument per line (inside quotes a backslash escapes, so it is doubled).
$argFile = Join-Path $GameDir 'launch-args.txt'
$text = ($all | ForEach-Object { '"' + ($_ -replace '\\', '\\' -replace '"', '\"') + '"' }) -join "`n"
[IO.File]::WriteAllText($argFile, $text, (New-Object Text.UTF8Encoding($false)))
$log = Join-Path $GameDir 'launcher-output.log'
$p = Start-Process -FilePath $java -ArgumentList "`"@$argFile`"" -WorkingDirectory $GameDir -PassThru -NoNewWindow `
    -RedirectStandardOutput $log -RedirectStandardError (Join-Path $GameDir 'launcher-error.log')
$null = $p.Handle  # keeps the process handle so ExitCode is available after the wait
if (-not $p.WaitForExit($TimeoutMinutes * 60000)) { $p.Kill(); throw "client timeout after $TimeoutMinutes minutes" }
$p.ExitCode
