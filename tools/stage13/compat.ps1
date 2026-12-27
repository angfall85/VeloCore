param(
    [string]$Prefix,                                  # unique series name
    [ValidateSet('client', 'server')][string]$Side,
    [string]$Only = '',                               # group names, comma-separated ('' = all groups of the side)
    [string]$Jar = "$env:VELOCORE_HOME\stage12\jars\velocore-0.3.0-beta-bench.jar",
    [int]$Port = 25710,
    [switch]$Coverage                                 # only list the mods of compat-mods\manifest.csv that no group uses
)
# Compatibility matrix on NeoForge 21.1.268 with the mods of compat-mods\manifest.csv. For every run the state of each
# module is compared with the conflict lists in ModuleSelector.java: a module must be off exactly when one of its
# conflicting mods is installed, it must name that mod, and every other module must be active.
$ErrorActionPreference = 'Stop'
$project = Split-Path (Split-Path $PSScriptRoot)
$files = @{}
Import-Csv "$project\compat-mods\manifest.csv" | Where-Object Sha512Ok -eq 'True' | ForEach-Object { $files[$_.Slug] = "$project\compat-mods\$($_.File)" }
$files['oculus-stub'] = "$env:VELOCORE_HOME\stage13\jars\oculus-stub.jar"     # metadata only: there is no Oculus for 1.21.1
$content = 'create,biomes-o-plenty,glitchcore,terrablender,terralith,lithostitched,deeperdarker,aether,owo-lib,naturalist,mekanism,quark,zeta,guard-villagers,creeper-overhaul,geckolib,resourceful-lib,resourceful-config,yungs-better-dungeons,yungs-api,jei,mezzconfig'
$groups = [ordered]@{
    client = [ordered]@{
        'sodium' = 'sodium'; 'embeddium' = 'embeddium'; 'iris' = 'sodium,iris'; 'oculus' = 'oculus-stub'
        'optclient' = 'badoptimizations,moreculling,cloth-config,entityculling,immediatelyfast,ferrite-core'
        'opt17' = 'sodium,sodium-extra,cloth-config,entityculling,moreculling,immediatelyfast,badoptimizations,better-block-entities,modernfix,ferrite-core,lithium,scalablelux,c2me-neoforge,noisium,zfastnoise,ai-improvements,alternate-current'
        'complementary' = 'sodium,iris,entityculling,immediatelyfast,modernfix,ferrite-core,lithium'
        'bsl' = 'sodium,iris,sodium-extra,cloth-config,moreculling'
        'embstack' = 'embeddium,entityculling,immediatelyfast,modernfix,ferrite-core,lithium,badoptimizations'
        'moonstack' = 'moonrise-opt,sodium,lithium,ferrite-core,modernfix'
        'horizons' = 'distanthorizons,sodium'
        'dynamicfps' = 'dynamic-fps,sodium,chunky'
        'content' = $content; 'contentoff' = $content
    }
    server = [ordered]@{
        'lithium' = 'lithium'; 'modernfix' = 'modernfix'; 'noisium' = 'noisium'; 'c2me' = 'c2me-neoforge'; 'moonrise' = 'moonrise-opt'
        'opt11' = 'lithium,ferrite-core,modernfix,c2me-neoforge,servercore,noisium,zfastnoise,scalablelux,ai-improvements,alternate-current,chunky'
        'servercore' = 'servercore,lithium,ferrite-core,modernfix'
        'moonstack' = 'moonrise-opt,lithium,ferrite-core,modernfix'
        'content' = $content; 'contentoff' = $content
    }
}
if ($Coverage) {
    $used = @($groups.client.Values) + @($groups.server.Values) | ForEach-Object { $_ -split ',' } | Sort-Object -Unique
    "used $(@($used | Where-Object { $_ -ne 'oculus-stub' }).Count) of $(@($files.Keys | Where-Object { $_ -ne 'oculus-stub' }).Count); unused: $(@($files.Keys | Where-Object { $_ -notin $used }) -join ', ')"
    exit 0
}
# Conflict lists straight from the source, and the mod ids behind the file slugs.
$conflicts = [ordered]@{}
$clientOnly = @()
foreach ($m in [regex]::Matches([IO.File]::ReadAllText("$project\src\main\java\dev\velocore\ModuleSelector.java"), 'new Module\("(\w+)", "\w+", (true|false), List\.of\([^)]*\), List\.of\(([^)]*)\)\)')) {
    $name = $m.Groups[1].Value
    $conflicts[$name] = @([regex]::Matches($m.Groups[3].Value, '"([^"]+)"') | ForEach-Object { $_.Groups[1].Value })
    if ($m.Groups[2].Value -eq 'true') { $clientOnly += $name }
}
if ($conflicts.Count -ne 19) { throw "expected 19 modules in ModuleSelector.java, found $($conflicts.Count)" }
$idOf = @{ 'c2me-neoforge' = 'c2me'; 'moonrise-opt' = 'moonrise'; 'oculus-stub' = 'oculus' }
$failed = 0
foreach ($g in $groups.$Side.Keys) {
    if ($Only -and ($Only -split ',') -notcontains $g) { continue }
    $slugs = $groups.$Side.$g -split ','
    $jars = @($slugs | ForEach-Object { if (-not $files[$_]) { throw "unknown slug $_" }; $files[$_] })
    $a = @{ NeoVersion = '21.1.268'; Side = $Side; Id = "$Prefix-$g"; Jar = $Jar; Mods = $jars; Seconds = 15; Port = $Port; AllowMissing = $true; Xmx = $(if ($g -like 'content*' -and $Side -eq 'client') { '5G' } else { '3G' }) }
    if ($g -like 'content*') { $a.ModdedWorld = $true }
    if ($g -eq 'contentoff') { $a.Config = "$project\tests\config\all-off.toml" }
    if ($g -in 'complementary', 'bsl') {
        $zip = if ($g -eq 'bsl') { 'BSL_v10.1.9.zip' } else { 'ComplementaryReimagined_r5.10.1.zip' }
        $overlay = "$env:VELOCORE_HOME\stage13\overlays\$g"
        New-Item -ItemType Directory -Force "$overlay\shaderpacks", "$overlay\config" | Out-Null
        Copy-Item "$project\compat-mods\shaderpacks\$zip" "$overlay\shaderpacks" -Force
        [IO.File]::WriteAllText("$overlay\config\iris.properties", "enableShaders=true`nshaderPack=$zip`ndisableUpdateMessage=true`n")
        $a.Overlay = $overlay
    }
    if ($g -eq 'horizons') {                         # otherwise its update window waits for a click in front of the title screen
        $overlay = "$env:VELOCORE_HOME\stage13\overlays\$g"
        New-Item -ItemType Directory -Force "$overlay\config" | Out-Null
        [IO.File]::WriteAllText("$overlay\config\DistantHorizons.toml", "_version = 6`n[client]`n`t[client.advanced]`n`t`t[client.advanced.autoUpdater]`n`t`t`tenableAutoUpdater = false`n")
        $a.Overlay = $overlay
    }
    $o = & "$project\tools\stage11\neo-run.ps1" @a | ConvertFrom-Json
    $dir = "$env:VELOCORE_HOME\stage11\runs\$(if ($Side -eq 'client') { 'bench' } else { 'server-bench' })-$Prefix-$g"
    $report = "$dir\$(if ($Side -eq 'client') { 'fresh' } else { 'server-tick' }).json"
    $wrong = @(); $off = @()
    if (Test-Path $report) {
        $status = ([IO.File]::ReadAllText($report) | ConvertFrom-Json).config.moduleStatus
        $installed = @($slugs | ForEach-Object { if ($idOf[$_]) { $idOf[$_] } else { $_ } })
        foreach ($m in $conflicts.Keys) {
            $by = @($conflicts[$m] | Where-Object { $_ -in $installed })
            $want = if ($Side -eq 'server' -and $m -in $clientOnly) { 'NOT_ON_THIS_SIDE' } elseif ($g -eq 'contentoff') { 'DISABLED' } elseif ($by.Count) { 'AUTO_DISABLED' } else { 'ACTIVE' }
            $s = $status.$m
            if ($want -eq 'AUTO_DISABLED') { $off += "$m($($s.conflict))" }
            $okState = if ($want -eq 'DISABLED') { $s.state -notin 'ACTIVE', 'FAILED', 'AUTO_DISABLED' } else { $s.state -eq $want }
            if (-not $okState -or ($want -eq 'AUTO_DISABLED' -and $s.conflict -notin $by)) { $wrong += "$m=$($s.state):$($s.conflict), expected $want" }
        }
    } else { $wrong += 'no report' }
    $ok = $o.ok -and -not $wrong.Count
    if (-not $ok) { $failed++ }
    [ordered]@{ group = $g; ok = $ok; seconds = $o.seconds; active = "$($o.modules_fresh)$($o.modules_server)"; autoDisabled = $off -join ' '; wrongStates = $wrong -join '; '
        surface = $o.surfaceEqualsVanilla; surfaceDigests = $o.surfaceDigests; saved = $o.savedChunksEqual; kept = $o.kept; mspt = $o.mspt; mechanics = $o.mechanics; mismatches = $o.mismatches
        errorLines = $o.errorLines; firstErrors = @($o.firstErrors); failures = $o.failures -join '; ' } | ConvertTo-Json -Depth 3 -Compress
}
"groups failed: $failed"
exit $failed
