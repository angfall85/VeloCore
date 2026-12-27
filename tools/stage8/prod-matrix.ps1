param([string]$Out, [string[]]$Only = @(),
    [string]$Release = '',    # release JAR under test (server side)
    [string]$Bench = '')      # benchmark JAR of the same version (client side)
# Production client/server matrix: each scenario is a fresh instance under work\stage8\prod\<name>.
$ErrorActionPreference = 'Stop'
$Only = @($Only | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$sp = $PSScriptRoot
$project = (Resolve-Path "$PSScriptRoot\..\..").Path
$w = $env:VELOCORE_HOME
$rel = if ($Release) { $Release } else { "$project\release\velocore-0.3.0-beta.jar" }
$bench = if ($Bench) { $Bench } else { "$w\stage12\jars\velocore-0.3.0-beta-bench.jar" }
$off = "$project\tests\config\all-off.toml"
$files = @{}
Import-Csv "$project\compat-mods\manifest.csv" | Where-Object Sha512Ok -eq 'True' | ForEach-Object { $files[$_.Slug] = "$project\compat-mods\$($_.File)" }
function Get-Jars([string]$slugs) { @($slugs.Split(',') | ForEach-Object { if (-not $files[$_]) { throw "unknown slug $_" }; $files[$_] }) }

$content = 'create,biomes-o-plenty,glitchcore,terrablender,terralith,lithostitched,deeperdarker,aether,owo-lib,naturalist,mekanism,quark,zeta,guard-villagers,creeper-overhaul,geckolib,resourceful-lib,resourceful-config,yungs-better-dungeons,yungs-api,jei,mezzconfig'
$srvOpt = 'lithium,ferrite-core,modernfix,c2me-neoforge,noisium,scalablelux,alternate-current,ai-improvements'
$cliOpt = 'sodium,sodium-extra,cloth-config,entityculling,moreculling,immediatelyfast,badoptimizations,better-block-entities,modernfix,ferrite-core,lithium'

# Iris overlay: Complementary Reimagined enabled in the real client.
$iris = "$w\stage8\overlays\iris-complementary"
if (-not (Test-Path $iris)) {
    New-Item -ItemType Directory -Force "$iris\shaderpacks", "$iris\config" | Out-Null
    Copy-Item "$project\compat-mods\shaderpacks\ComplementaryReimagined_r5.10.1.zip" "$iris\shaderpacks\"
    [IO.File]::WriteAllText("$iris\config\iris.properties", "enableShaders=true`nshaderPack=ComplementaryReimagined_r5.10.1.zip`ndisableUpdateMessage=true`n", (New-Object Text.UTF8Encoding($false)))
}

$scenarios = [ordered]@{
    'p2-srvvelo-cliplain'   = @{ ServerMods = @($rel); NoClientProbe = $true }
    'p3-srvplain-clivelo'   = @{ ClientMods = @($bench) }
    'p4-both-alloff'        = @{ ServerMods = @($rel); ClientMods = @($bench); ServerConfig = $off; ClientConfig = $off }
    'p5-srvoff-clion'       = @{ ServerMods = @($rel); ClientMods = @($bench); ServerConfig = $off }
    'p6-srvon-clioff'       = @{ ServerMods = @($rel); ClientMods = @($bench); ClientConfig = $off }
    'p7-optstacks'          = @{ ServerMods = @($rel) + (Get-Jars $srvOpt); ClientMods = @($bench) + (Get-Jars $cliOpt) }
    'p8-iris-shader'        = @{ ServerMods = @($rel); ClientMods = @($bench) + (Get-Jars 'sodium,iris'); ClientOverlay = $iris }
    'p9-content'            = @{ ServerMods = @($rel) + (Get-Jars $content); ClientMods = @($bench) + (Get-Jars $content); ClientXmx = '6G' }
    'p10-content-velooff'   = @{ ServerMods = @(Get-Jars $content); ClientMods = @($bench) + (Get-Jars $content); ClientConfig = $off; ClientXmx = '6G' }
    'p11-srvbench-velo'     = @{ ServerMods = @($bench); NoClient = $true; ServerBench = $true; LevelType = 'minecraft:flat' }
    'p12-srvbench-optstack' = @{ ServerMods = @($bench) + (Get-Jars $srvOpt); NoClient = $true; ServerBench = $true; LevelType = 'minecraft:flat' }
    'p13-bmc5'              = @{ ServerPack = "$w\stage8\packs\bmc5-server"; ClientPack = "$w\stage8\packs\bmc5-client"; ServerMods = @($rel); ClientMods = @($bench); ClientXmx = '8G'; ClientTimeout = 20 }
    'p15-content-dims'      = @{ ServerMods = @($rel) + (Get-Jars $content); ClientMods = @($bench) + (Get-Jars $content); ClientXmx = '6G'; Dimensions = 'minecraft:the_nether,minecraft:the_end,aether:the_aether,deeperdarker:otherside' }
    'p16-moonrise'          = @{ ServerMods = @($rel) + (Get-Jars 'moonrise-opt'); ClientMods = @($bench) + (Get-Jars 'moonrise-opt,sodium') }
    'p17-cobble-dims'       = @{ ServerPack = "$w\stage8\packs\cobble-server"; ClientPack = "$w\stage8\packs\cobble-client"; ServerMods = @($rel); ClientMods = @($bench); ClientRemove = @('languagereload*'); ClientXmx = '6G'; ClientTimeout = 20; Dimensions = 'minecraft:the_nether,minecraft:the_end' }
    'p14-cobblemon'         = @{ ServerPack = "$w\stage8\packs\cobble-server"; ClientPack = "$w\stage8\packs\cobble-client"; ServerMods = @($rel); ClientMods = @($bench); ClientXmx = '6G'; ClientTimeout = 20 }
}
$port = 25610
if (-not (Test-Path $Out)) { 'name,ok,seconds,summary' | Set-Content -Encoding UTF8 $Out }
foreach ($name in $scenarios.Keys) {
    $port++
    if ($Only.Count -and $name -notin $Only) { continue }
    $id = "$name-" + (Get-Date -Format 'HHmmss')
    $args2 = $scenarios[$name]
    $sw = [Diagnostics.Stopwatch]::StartNew()
    try {
        $json = & "$sp\prod-scenario.ps1" -Name $id -Port $port @args2 | Out-String
        $r = $json | ConvertFrom-Json
        $ok = ($r.serverStopped_run1 -and $r.serverStopped_run2 -and $r.veloCoreErrorLines -eq 0) -and
            ($(if ($args2.NoClient) { $r.serverBenchOk -eq $true } elseif ($args2.NoClientProbe) { $r.joined -and $r.stillConnected } else { $r.connectOk -eq $true }))
        $summary = ($json -replace '\s+', ' ').Replace('"', "'")
    } catch {
        $ok = $false
        $summary = "EXCEPTION: $($_.Exception.Message)".Replace('"', "'")
    }
    "$id,$ok,$([math]::Round($sw.Elapsed.TotalSeconds)),`"$summary`"" | Add-Content -Encoding UTF8 $Out
}
'DONE' | Add-Content -Encoding UTF8 $Out
