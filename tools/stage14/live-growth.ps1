param(
    [string]$Id,                         # unique run id
    [string]$Jar,                        # benchmark JAR
    [string]$Config = '',                # '' = all modules on
    [int]$Visits = 6,
    [int]$Seconds = 25,
    [string]$Xmx = '3G',
    [string]$NeoVersion = '21.1.268'
)
# Which objects accumulate from one world visit to the next? The client flies over new terrain on every visit; a histogram
# of live objects (jcmd, forces a collection) is taken while each world warms up, at the same moment of every visit.
$ErrorActionPreference = 'Stop'
$project = Split-Path (Split-Path $PSScriptRoot)
$jcmd = Join-Path $env:JAVA_HOME 'bin\jcmd.exe'
$dir = "$env:VELOCORE_HOME\stage11\runs\bench-$Id"
$out = "$env:VELOCORE_HOME\stage14\live\$Id"
New-Item -ItemType Directory -Force $out | Out-Null
$job = Start-Job -ScriptBlock { param($s, $a) & $s @a } -ArgumentList "$project\tools\stage11\neo-run.ps1", @{
    NeoVersion = $NeoVersion; Side = 'client'; Id = $Id; Jar = $Jar; Config = $Config; AllowMissing = $true; Visits = $Visits; Seconds = $Seconds; Xmx = $Xmx
    Jvm = '-Dvelocore.fly=20', '-Dvelocore.flyNewLanes=true' }
$log = "$dir\logs\latest.log"; $taken = 0
while ($job.State -eq 'Running') {
    if ($taken -lt $Visits -and (Test-Path $log)) {
        $n = @(Select-String -Path $log -Pattern 'VeloCore benchmark warmup').Count
        if ($n -gt $taken) {
            Start-Sleep 4
            $target = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match "bench-$Id(\W|$)" } | Select-Object -First 1
            if (-not $target) { throw 'the client process was not found' }
            & $jcmd $target.ProcessId GC.class_histogram | Set-Content -Encoding UTF8 "$out\visit$n.txt"
            $taken = $n
        }
    }
    Start-Sleep 1
}
$r = Receive-Job $job | Where-Object { $_ -like '{*' } | ConvertFrom-Json; Remove-Job $job
"$Id ok=$($r.ok) histograms $taken $($r.failures -join '; ')"
