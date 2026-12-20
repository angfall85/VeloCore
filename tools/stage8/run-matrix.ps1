param([string]$Root, [string]$Plan, [string]$Out)
# Runs dev benchmark runs one after another. Plan lines: id|task|gradle properties (space separated), # = comment.
Remove-Item Env:NoDefaultCurrentDirectoryInExePath -ErrorAction SilentlyContinue
Set-Location $Root
$env:VELOCORE_HOME = (Resolve-Path ..\..\work).Path
if (-not $env:JAVA_HOME) { throw 'Set JAVA_HOME for this session (see README)' }
if (-not (Test-Path $Out)) { 'id,task,exit,seconds,failure' | Set-Content -Encoding UTF8 $Out }
foreach ($line in Get-Content $Plan) {
    if (-not $line.Trim() -or $line.TrimStart().StartsWith('#')) { continue }
    $parts = $line.Split('|')
    $id = $parts[0].Trim(); $task = $parts[1].Trim(); $props = $parts[2].Trim()
    $log = "run\$id.log"
    $sw = [Diagnostics.Stopwatch]::StartNew()
    cmd /c "dev.bat $task --offline $props > $log 2>&1"
    $code = $LASTEXITCODE
    $sw.Stop()
    $failure = ''
    if ($code -ne 0) {
        $m = Select-String -Path $log -Pattern 'What went wrong' -Context 0, 2 | Select-Object -First 1
        if ($m) { $failure = ($m.Context.PostContext -join ' ').Replace(',', ';').Replace('"', "'") }
    }
    "$id,$task,$code,$([int]$sw.Elapsed.TotalSeconds),""$failure""" | Add-Content -Encoding UTF8 $Out
}
'DONE' | Add-Content -Encoding UTF8 $Out
