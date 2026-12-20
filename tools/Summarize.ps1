# Reads benchmark JSON only. Redirect the pipeline to Export-Csv to persist a table.
param([Parameter(Mandatory)][string[]]$Path, [switch]$Invariant)
$ErrorActionPreference = 'Stop'

function ConvertTo-MiB($samples, [string]$field, [string]$statistic) {
    $values = @($samples | ForEach-Object { $_.$field } | Where-Object { $null -ne $_ })
    if ($values.Count -gt 0) {
        $stats = $values | Measure-Object -Average -Maximum
        [Math]::Round($stats.$statistic / 1MB, 2)
    }
}

function Format-Number($value) {
    if ($null -ne $value) { [Math]::Round([double]$value, 4) }
}

foreach ($pattern in $Path) {
    foreach ($file in Get-ChildItem -Path $pattern -File) {
        if ($file.Name -match '(^|-)lifetime\.json$' -or $file.Name -in @('usercache.json', 'usernamecache.json')) { continue }
        $d = Get-Content -LiteralPath $file.FullName -Raw -Encoding utf8 | ConvertFrom-Json
        if ($d.scenario -notmatch '^(fresh|reload([2-9]|1[01])?)$' -or $d.elapsedNs -lt 45000000000 -or
            $d.referenceFrames -lt 1 -or $d.overflow -or $d.seed -ne 2101202601 -or
            $d.graphics.width -ne 1280 -or $d.graphics.height -ne 720 -or
            $d.graphics.renderDistance -ne 10 -or $d.graphics.simulationDistance -ne 8 -or
            $d.graphics.vsync -or $d.graphics.graphics -ne 'FANCY' -or $d.graphics.fov -ne 70 -or
            $d.graphics.maxFps -ne 260 -or $d.warmupMs -lt 15000) {
            throw "Unexpected profile or incomplete window in $file"
        }
        if ($d.metricsEnabled) {
            $total = ($d.frameIntervalsNs | Measure-Object -Sum).Sum
            if ($total -ne $d.elapsedNs -or $d.frameIntervalsNs.Count -ne $d.referenceFrames -or
                $d.tickDurationsNs.Count -ne $d.ticks.count -or $d.frames.times.count -ne $d.referenceFrames -or
                [Math]::Abs($d.frames.fps - ($d.referenceFrames * 1e9 / $total)) -gt 0.000001) {
                throw "Raw sample mismatch in $file"
            }
        }
        $row = [pscustomobject]@{
            Profile = $d.profile
            Scenario = $d.scenario
            Visit = $d.visit
            SectionPositions = $d.sectionPositionsActive
            Seconds = Format-Number ($d.elapsedNs / 1e9)
            RenderBytesPerFrame = $(if ($null -ne $d.allocation.renderAllocatedBytes) {
                Format-Number ($d.allocation.renderAllocatedBytes / $d.referenceFrames)
            })
            ServerBytesPerTick = $(if ($null -ne $d.allocation.serverAllocatedBytes -and $d.ticks.count -gt 0) {
                Format-Number ($d.allocation.serverAllocatedBytes / $d.ticks.count)
            })
            AllocatedMiBPerSecond = $(if ($null -ne $d.allocation.totalAllocatedBytes) {
                Format-Number ($d.allocation.totalAllocatedBytes / 1MB / ($d.elapsedNs / 1e9))
            })
            Metrics = $d.metricsEnabled
            StartupMs = $d.startupMs
            WorldMs = Format-Number $d.worldLoadMs
            Frames = $d.referenceFrames
            FPS = Format-Number $d.referenceFps
            Low1 = Format-Number $d.frames.low1Fps
            Low01 = Format-Number $d.frames.low01Fps
            FrameMs = Format-Number $d.frames.times.meanMs
            P50 = Format-Number $d.frames.times.p50Ms
            P90 = Format-Number $d.frames.times.p90Ms
            P95 = Format-Number $d.frames.times.p95Ms
            P99 = Format-Number $d.frames.times.p99Ms
            P999 = Format-Number $d.frames.times.p999Ms
            WorkingSetMiB = ConvertTo-MiB $d.memory workingSetBytes Average
            PeakWorkingSetMiB = ConvertTo-MiB $d.memory workingSetBytes Maximum
            SystemUsedMiB = ConvertTo-MiB $d.memory systemUsedBytes Average
            HeapUsedMiB = ConvertTo-MiB $d.memory heapUsedBytes Average
            PeakHeapMiB = ConvertTo-MiB $d.memory heapUsedBytes Maximum
            HeapCommittedMiB = ConvertTo-MiB $d.memory heapCommittedBytes Average
            GCCount = $d.gc.collections
            GCTimeMs = $d.gc.collectionMs
            Ticks = $(if ($null -ne $d.ticks) { $d.ticks.count })
            TPS = Format-Number $d.tps
            MSPT = Format-Number $d.ticks.meanMs
            TickP99 = Format-Number $d.ticks.p99Ms
            ChunkOperation = $d.chunkOperation
            VerifiedChunks = $d.chunkTimes.count
            ChunkMeanMs = Format-Number $d.chunkTimes.meanMs
            ChunkP50Ms = Format-Number $d.chunkTimes.p50Ms
            RebuildMs = Format-Number $d.rebuild.rebuildMs
            RebuildBusyFps = Format-Number $d.rebuild.busyFps
            RebuildMaxFrameMs = Format-Number $d.rebuild.maxFrameMs
            RebuildSections = $d.rebuild.renderedSections
            RebuildTotalMiB = $(if ($null -ne $d.rebuild.totalAllocatedBytes) { Format-Number ($d.rebuild.totalAllocatedBytes / 1MB) })
            RebuildRenderMiB = $(if ($null -ne $d.rebuild.renderAllocatedBytes) { Format-Number ($d.rebuild.renderAllocatedBytes / 1MB) })
            RebuildGC = $d.rebuild.gcCount
            BlendSamples = $d.blendCheck.samples
            BlendMismatches = $d.blendCheck.mismatches
            SkyBytesPerCall = Format-Number $d.blendCheck.wiring.skyColorBytesPerCall
            StoneQuadsBytesPerCall = Format-Number $d.blendCheck.wiring.stoneQuadsBytesPerCall
        }
        if ($Invariant) {
            foreach ($field in $row.PSObject.Properties) {
                if ($field.Value -is [double]) {
                    $field.Value = $field.Value.ToString('0.####', [cultureinfo]::InvariantCulture)
                }
            }
        }
        $row
    }
}
