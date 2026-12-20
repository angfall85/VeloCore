param([string]$Out)
$ErrorActionPreference = 'Continue'
$sp = $PSScriptRoot
$project = (Resolve-Path "$PSScriptRoot\..\..").Path
$w = $env:VELOCORE_HOME
# p9/p10 were rerun separately (run\s8-prod-matrix2.csv).

$files = @{}
Import-Csv "$project\compat-mods\manifest.csv" | Where-Object Sha512Ok -eq 'True' | ForEach-Object { $files[$_.Slug] = "$project\compat-mods\$($_.File)" }
$velo = "$w\stage8\jars\velocore-0.1.0-alpha.jar"
$chunky = $files['chunky']
$stack = @($files['lithium'], $files['ferrite-core'], $files['modernfix'])
# ABBA: on, off, off, on for vanilla; then the same for the optimization stack.
$runs = @(
    @{ n = 'g1-van-on'; m = @($velo, $chunky) }, @{ n = 'g2-van-off'; m = @($chunky) },
    @{ n = 'g3-van-off'; m = @($chunky) }, @{ n = 'g4-van-on'; m = @($velo, $chunky) },
    @{ n = 'g5-stk-on'; m = @($velo, $chunky) + $stack }, @{ n = 'g6-stk-off'; m = @($chunky) + $stack },
    @{ n = 'g7-stk-off'; m = @($chunky) + $stack }, @{ n = 'g8-stk-on'; m = @($velo, $chunky) + $stack }
)
if (-not (Test-Path $Out)) { 'name,ok,summary' | Set-Content -Encoding UTF8 $Out }
$port = 25650
foreach ($r in $runs) {
    $port++
    try {
        $json = & "$sp\pregen.ps1" -Name $r.n -Mods $r.m -Radius 1500 -Port $port | Out-String
        "$($r.n),True,`"$(($json -replace '\s+', ' ').Replace('"', "'"))`"" | Add-Content -Encoding UTF8 $Out
    } catch {
        "$($r.n),False,`"EXCEPTION: $($_.Exception.Message.Replace('"', "'"))`"" | Add-Content -Encoding UTF8 $Out
    }
}
'DONE' | Add-Content -Encoding UTF8 $Out
