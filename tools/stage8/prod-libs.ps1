param([string]$ClientDir)
# Downloads the vanilla 1.21.1 libraries that apply to Windows (the official launcher's job), verified by SHA-1.
$ErrorActionPreference = 'Stop'
$v = Get-Content "$ClientDir\versions\1.21.1\1.21.1.json" -Raw | ConvertFrom-Json
function Test-Rules($rules) {
    if (-not $rules) { return $true }
    $allowed = $false
    foreach ($r in $rules) {
        $match = $true
        if ($r.os) {
            if ($r.os.name -and $r.os.name -ne 'windows') { $match = $false }
            if ($r.os.arch -and $r.os.arch -ne 'x86_64' -and $r.os.arch -ne 'x64') { $match = $false }
        }
        if ($r.features) { $match = $false }
        if ($match) { $allowed = $r.action -eq 'allow' }
    }
    return $allowed
}
$n = 0; $bytes = 0
foreach ($l in $v.libraries) {
    if (-not (Test-Rules $l.rules)) { continue }
    $a = $l.downloads.artifact
    if (-not $a) { continue }
    $target = Join-Path "$ClientDir\libraries" ($a.path -replace '/', '\')
    if (-not (Test-Path $target)) {
        if (([uri]$a.url).Host -ne 'libraries.minecraft.net') { throw "unexpected host $($a.url)" }
        New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
        Invoke-WebRequest -UseBasicParsing $a.url -OutFile $target
        $n++; $bytes += $a.size
    }
    $sha = (Get-FileHash $target -Algorithm SHA1).Hash.ToLower()
    if ($sha -ne $a.sha1) { Remove-Item $target; throw "SHA-1 mismatch $($a.path)" }
}
"downloaded $n files, $([math]::Round($bytes / 1MB, 1)) MiB; all applicable libraries verified"
