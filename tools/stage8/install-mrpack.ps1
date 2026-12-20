param([string]$Pack, [string]$Dest, [ValidateSet('client', 'server')][string]$Side, [string]$Cache)
# Installs a Modrinth .mrpack into $Dest for one side: verified downloads (SHA-512, cdn.modrinth.com only),
# overrides and side overrides. Paths are checked to stay inside $Dest. Downloads are cached by SHA-512.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$h = @{ 'User-Agent' = 'velocore-compat-test/0.1 (local testing)' }
$destFull = [IO.Path]::GetFullPath($Dest)
New-Item -ItemType Directory -Force $destFull, $Cache | Out-Null
function Resolve-Inside([string]$rel) {
    if ([IO.Path]::IsPathRooted($rel) -or $rel -match '(^|[\\/])\.\.([\\/]|$)') { throw "unsafe path $rel" }
    $full = [IO.Path]::GetFullPath((Join-Path $destFull $rel))
    if (-not $full.StartsWith($destFull + [IO.Path]::DirectorySeparatorChar)) { throw "path escapes the pack: $rel" }
    return $full
}
$zip = [IO.Compression.ZipFile]::OpenRead($Pack)
try {
    $reader = New-Object IO.StreamReader(($zip.Entries | Where-Object FullName -eq 'modrinth.index.json').Open())
    $index = $reader.ReadToEnd() | ConvertFrom-Json
    $reader.Close()
    $n = 0; $skipped = 0
    foreach ($f in $index.files) {
        if ($f.env -and $f.env.$Side -eq 'unsupported') { $skipped++; continue }
        $target = Resolve-Inside $f.path
        $cached = Join-Path $Cache $f.hashes.sha512
        if (-not (Test-Path $cached)) {
            $url = @($f.downloads)[0]
            if (([uri]$url).Host -ne 'cdn.modrinth.com') { throw "unexpected host for $($f.path): $url" }
            Invoke-WebRequest -UseBasicParsing -Headers $h $url -OutFile "$cached.part"
            $sha = [BitConverter]::ToString([Security.Cryptography.SHA512]::Create().ComputeHash([IO.File]::ReadAllBytes("$cached.part"))).Replace('-', '').ToLower()
            if ($sha -ne $f.hashes.sha512) { Remove-Item "$cached.part"; throw "SHA-512 mismatch $($f.path)" }
            Move-Item "$cached.part" $cached
        }
        New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
        Copy-Item $cached $target -Force
        $n++
    }
    $o = 0
    foreach ($prefix in @('overrides/', "$Side-overrides/")) {
        foreach ($e in $zip.Entries | Where-Object { $_.FullName.StartsWith($prefix) -and -not $_.FullName.EndsWith('/') }) {
            $target = Resolve-Inside $e.FullName.Substring($prefix.Length)
            New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($e, $target, $true)
            $o++
        }
    }
    "$($index.name) $($index.versionId) [$Side]: $n files, $skipped not for this side, $o override files; requires $($index.dependencies | ConvertTo-Json -Compress)"
} finally { $zip.Dispose() }
