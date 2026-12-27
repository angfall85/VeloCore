param([string]$Prefix, [ValidateSet('client', 'server')][string]$Side, [string[]]$Versions, [int]$Seconds = 15,
    [string]$Jar = "$env:VELOCORE_HOME\stage12\jars\velocore-0.3.0-beta-bench.jar",
    [string]$Exclude = '')  # file name prefix of a mod to leave out, e.g. lithium
# Runs VeloCore next to the optimization mods of each NeoForge version's time (client: 7 mods, server: 3 of them).
# Older mod versions: %VELOCORE_HOME%\stage11\mods (names and checksums in its manifest.csv); current ones: compat-mods.
$w = $env:VELOCORE_HOME
$old = "$w\stage11\mods"
$new = Join-Path (Split-Path (Split-Path $PSScriptRoot)) 'compat-mods'
$s2024 = "$old\sodium-neoforge-0.6.0-beta.2+mc1.21.1.jar", "$old\iris-neoforge-1.8.0-beta.4+mc1.21.1.jar",
    "$old\ImmediatelyFast-NeoForge-1.2.21+1.21.1.jar", "$old\entityculling-neoforge-1.6.7-mc1.21.jar",
    "$old\lithium-neoforge-0.14.0-snapshot+mc1.21.1-build.88.jar", "$old\ferritecore-7.0.0-neoforge.jar",
    "$old\modernfix-neoforge-5.19.3+mc1.21.1.jar"
$now = "$new\iris-neoforge-1.8.14-beta.1+mc1.21.1.jar", "$new\ImmediatelyFast-NeoForge-1.6.15+1.21.1.jar",
    "$new\entityculling-neoforge-1.12.3-mc1.21.1.jar", "$new\lithium-neoforge-0.15.4+mc1.21.1.jar",
    "$new\ferritecore-7.0.3-neoforge.jar", "$new\modernfix-neoforge-5.28.0+mc1.21.1.jar"
# Iris 1.8.12 needs 21.1.169, Sodium 0.8.12 needs 21.1.219, FerriteCore 7.0.2 needs 21.1.51 (their own metadata).
# FerriteCore 7.0.0 and Lithium 0.14.0-beta.1 crash together without VeloCore: use -Exclude for 21.1.22 and 21.1.50.
$sets = @{
    '21.1.22'  = $s2024
    '21.1.50'  = $s2024
    '21.1.100' = "$old\sodium-neoforge-0.6.9+mc1.21.1.jar", "$old\iris-neoforge-1.8.8+mc1.21.1.jar",
        "$old\ImmediatelyFast-NeoForge-1.3.5+1.21.1.jar", "$old\entityculling-neoforge-1.7.4-mc1.21.jar",
        "$old\lithium-neoforge-0.14.8+mc1.21.1.jar", "$old\ferritecore-7.0.2-neoforge.jar", "$old\modernfix-neoforge-5.20.2+mc1.21.1.jar"
    '21.1.150' = "$old\sodium-neoforge-0.6.9+mc1.21.1.jar", "$old\iris-neoforge-1.8.8+mc1.21.1.jar",
        "$old\ImmediatelyFast-NeoForge-1.3.5+1.21.1.jar", "$old\entityculling-neoforge-1.7.4-mc1.21.jar",
        "$old\lithium-neoforge-0.15.0+mc1.21.1.jar", "$old\ferritecore-7.0.2-neoforge.jar", "$old\modernfix-neoforge-5.20.2+mc1.21.1.jar"
    '21.1.200' = "$old\sodium-neoforge-0.6.13+mc1.21.1.jar", "$old\iris-neoforge-1.8.12+mc1.21.1.jar",
        "$old\ImmediatelyFast-NeoForge-1.6.6+1.21.1.jar", "$old\entityculling-neoforge-1.8.2-mc1.21.jar",
        "$old\lithium-neoforge-0.15.0+mc1.21.1.jar", "$old\ferritecore-7.0.2-neoforge.jar", "$old\modernfix-neoforge-5.24.3+mc1.21.1.jar"
    '21.1.247' = @("$old\sodium-neoforge-0.8.12+mc1.21.1.jar") + $now
    '21.1.268' = @("$new\sodium-neoforge-0.8.15+mc1.21.1.jar") + $now
}
foreach ($v in $Versions) {
    $mods = $sets[$v]
    if ($Exclude) { $mods = @($mods | Where-Object { (Split-Path $_ -Leaf) -notlike "$Exclude*" }) }
    foreach ($m in $mods) { if (-not (Test-Path $m)) { throw "missing $m" } }
    if ($Side -eq 'server') { $mods = @($mods | Where-Object { (Split-Path $_ -Leaf) -match '^(lithium|ferritecore|modernfix)' }) }
    & "$PSScriptRoot\neo-run.ps1" -NeoVersion $v -Side $Side -Id "$Prefix-$($v.Replace('.','_'))" -Mods $mods -Seconds $Seconds `
        -Jar $Jar -Xmx 3G -AllowMissing
}
exit 0
