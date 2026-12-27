param(
    [string]$Name,                    # series name; run ids are <Name>-<config>-<round>
    [string]$Jar,                     # benchmark JAR, the same one for every configuration
    [string]$Modules,                 # comma-separated modules under test
    [string]$Configs,                 # semicolon-separated: "vanilla" (every VeloCore module off), "none", "all" or a comma-separated subset that is switched on
    [int]$Rounds = 5,
    [int]$FirstRound = 1,
    [ValidateSet('gen', 'load')][string]$Kind = 'gen',
    [string]$NeoVersion = '21.1.268',
    [string[]]$Mods = @(),
    [string]$Xmx = '5G'
)
# Runs every configuration once per round, one game at a time, and reverses the order in every second round (A B C, C B A,
# ...), so a slow drift of the machine does not favour a configuration. Only the modules under test are switched; all
# other modules keep their defaults. One JSON line per run goes to %VELOCORE_HOME%\stage12\<Name>.jsonl.
$ErrorActionPreference = 'Stop'
$under = $Modules -split ','
$list = $Configs -split ';'
$file = "$env:VELOCORE_HOME\stage12\$Name.jsonl"
$size = if ($Kind -eq 'gen') { '-Dvelocore.genSquares=5', '-Dvelocore.genDimensions=false', '-Dvelocore.genReloads=0' }
        else { '-Dvelocore.genSquares=2', '-Dvelocore.genDimensions=false', '-Dvelocore.genReloads=5' }
for ($r = $FirstRound; $r -lt $FirstRound + $Rounds; $r++) {
    $order = @($list); if ($r % 2 -eq 0) { [array]::Reverse($order) }
    foreach ($c in $order) {
        $on = if ($c -eq 'all') { $under } elseif ($c -in 'none', 'vanilla') { @() } else { $c -split ',' }
        $jvm = @($size) + @($under | ForEach-Object { "-Dvelocore.$_=$(($on -contains $_).ToString().ToLower())" })
        $short = if ($c.Length -gt 30) { "set$([array]::IndexOf($list, $c))" } else { $c -replace ',', '+' }
        $line = & "$PSScriptRoot\gen-run.ps1" -Id "$Name-$short-$r" -Jar $Jar -NeoVersion $NeoVersion -Mods $Mods -Jvm $jvm -Xmx $Xmx -Expect ($on -join ',') -Config $(if ($c -eq 'vanilla') { "$PSScriptRoot\..\..\tests\config\all-off.toml" } else { '' })
        $o = $line | ConvertFrom-Json
        $o | Add-Member config $c; $o | Add-Member round $r
        [IO.File]::AppendAllText($file, ($o | ConvertTo-Json -Depth 5 -Compress) + "`n")
        "$r $c ok=$($o.ok) $($o.failures -join '; ')"
        # Worlds are only needed by failed runs.
        if ($o.ok -and (Test-Path "$env:VELOCORE_HOME\stage12\runs\gen-bench-$($o.id)\world")) { Remove-Item "$env:VELOCORE_HOME\stage12\runs\gen-bench-$($o.id)\world" -Recurse -Force -Confirm:$false }
    }
}
