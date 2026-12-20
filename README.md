<p align="center">
  <img src="velocore-logo.png" alt="VeloCore logo" width="160">
</p>

# VeloCore

**English** · [Українська](README.uk.md)

**Memory, chunk, entity and rendering optimizations for Minecraft 1.21.1 on NeoForge.** Version `0.1.0-beta`, [MIT](LICENSE) license, by Angfall. [Release notes](RELEASE_NOTES.md).

VeloCore removes avoidable temporary objects from hot paths of the game: chunk generation, entity ticking, collisions and rendering. Vanilla mechanics, world generation and graphics stay the same: every optimization is checked by probes against the original Minecraft code. Each of the 11 modules can be switched off on its own. Modules already covered by Sodium, Lithium, ModernFix, Iris, C2ME or Moonrise are skipped automatically, so VeloCore can be installed next to them.

> **Status:** beta for testing. See the [known limitations](#known-limitations).

## Requirements

| | Version |
| --- | --- |
| Minecraft | **1.21.1** (this version only) |
| Java | **21** |
| NeoForge | **21.1.268 or newer from the 21.1.x line** (declared dependency: `[21.1.268, 21.2)`) |

Full testing (benchmarks, equivalence probes, compatibility, install and removal) was done on NeoForge **21.1.268** on Windows 11. The game will load VeloCore on newer 21.1.x builds, but they have not been tested separately. If a module fails to apply on a newer build, the Mixin self-check that runs on every launch reports it.

## Modules

| Module | Side | What it does | Skipped automatically next to |
| --- | --- | --- | --- |
| `sectionPositions` | client | A section coordinate table instead of a new `SectionPos` for every section in every frame ([details, UA](MEMORY.md)) | Sodium, Embeddium |
| `chunkPacking` | both | Fast packing of single-value sections and a per-thread buffer in `PalettedContainer.pack` ([details, UA](CHUNKS.md)) | Lithium |
| `surfaceContext` | both | A reusable lazy biome supplier in `SurfaceRules$Context` | ModernFix, C2ME |
| `aquiferScratch` | both | Reuses a `MutableDouble` in aquifer generation | C2ME |
| `climateLookup` | both | Per-thread buffers and flat bounds in the `Climate$RTree` biome lookup | ModernFix |
| `brainTick` | both | Flat behavior arrays in `Brain` and stream-free loops in `GateBehavior` ([details, UA](ENTITIES.md)) | Lithium |
| `poiScan` | both | Section iteration without boxing in `PoiManager.getInChunk` | Lithium |
| `blockCollision` | both | Allocation-free collision fast paths and exact culling of blocks that cannot intersect the box | Lithium, Moonrise |
| `skyColor` | client | Bit-exact sky and fog color blending without intermediate vectors ([details, UA](RENDERING.md)) | Sodium, Embeddium |
| `shaderSamplers` | client | Constant sampler names instead of string concatenation on every draw call | Embeddium, Iris, Oculus |
| `modelVariants` | client | Weighted model selection without `Optional`, iterator and lambda (same random number consumption) | Sodium, Embeddium |

On every launch a self-check confirms that each selected Mixin was applied and that all of its handlers are present in the final bytecode. The result is written to the log (`[VeloCore] Self-check …`) and shown on the settings screen.

## Measured results

Final Stage 9 comparison: 4 runs of each configuration, interleaved as ABCD → DCBA → BADC → CDAB, every run with a fresh profile and a fresh world. Values are means of 4 runs; `*` marks a difference larger than two standard errors. Full tables, conditions and spread are in the [test report](TEST_REPORT.md), section 9.4 (in Ukrainian; the raw data is in [`results/stage9/perf/`](results/stage9/perf/)).

**Without other mods** (VeloCore vs. NeoForge with VeloCore's modules switched off):

| Metric | Client | Dedicated server |
| --- | --- | --- |
| Temporary allocations | **−54%*** (all threads), render thread −54%* | server thread **−31%*** |
| Garbage collection pauses | **−56%*** | **−43%*** |
| Section rebuild time | −13%* | — |
| Chunk generation time | −5%* | — |
| Stress scene MSPT | — | −8%* |
| 1% low FPS | +17%* | — |
| Average FPS | unchanged (−0.6%) | — |

**Next to popular optimization mods** (Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling on the client; Lithium, FerriteCore, ModernFix on the server): 2 client modules and 1 server module stay active. Render thread allocations −12%*, total client allocations −9%*, FPS unchanged. On the server there is no measurable difference: VeloCore does not duplicate what Lithium and ModernFix already do.

**Equivalence:**

- Probes against vanilla code report 0 differences: 51,204 collision intersections, 16,000 collision queries, 8,112 palette containers, all point-of-interest queries. A deliberately broken control variant proves that the probe detects errors.
- SHA-256 digests of chunks generated up to the `SURFACE` stage match the vanilla reference.
- The stress scene mechanics (furnaces, hoppers, pistons, mob movement) give the same results as without VeloCore, with the same natural variation (199–200 piston transitions in every configuration).

All measurements come from one laptop (Intel i5-12450HX, 16 GB, RTX 3050 Laptop), 4 runs per configuration. The main effect is fewer allocations and shorter GC pauses; FPS and MSPT differences of a few percent should be confirmed on other machines.

## Compatibility

Tested with 23 optimization mods and 22 content mods (alone and in stacks), the Complementary Reimagined and BSL shaders through Iris, and 16 real client ↔ server installations made with the official NeoForge installer. The Mixins of two modpacks (268 and 75 mods) were checked by static analysis. Full matrix: [COMPATIBILITY.md](COMPATIBILITY.md) (in Ukrainian).

- Install the mod on each side where you want its optimizations. A server with VeloCore accepts clients without it, and the other way round.
- Saved worlds stay compatible both ways: VeloCore can be added to an existing world and removed from it.

## Installation

1. Install NeoForge 21.1.268 or newer from the 21.1.x line for Minecraft 1.21.1 (Java 21).
2. Put `velocore-0.1.0-beta.jar` into the `mods` folder.
3. Optionally switch off individual modules: Mods list → VeloCore → Config, or the file `config/velocore-startup.toml`. Changes take effect after a restart.

More about the client, the dedicated server, removal and privacy: [INSTALL.md](INSTALL.md) (in Ukrainian).

**Privacy.** VeloCore makes no network requests, collects no data and changes no system settings. The JAR bytecode was checked for network calls, process launches, reflection and file writes ([test report](TEST_REPORT.md), section 9.2). The developer measurement recorder is off by default and only starts with the `-Dvelocore.metrics=true` JVM argument.

## Known limitations

- Minecraft 1.21.1 and NeoForge 21.1.x only; Fabric, Quilt and Forge are not supported. Full testing was done on NeoForge 21.1.268.
- One version of each third-party mod was tested. If a newer version of another mod changes the same methods, the self-check reports the module as failed (`FAILED`); switch that module off.
- Some modules replace a vanilla method completely; injections by unknown mods into the middle of those methods then do not run.
- Next to Sodium, Lithium and ModernFix the benefit is small, because most modules are skipped.
- All measurements were made on one Windows 11 laptop; Linux and macOS were not tested. The dedicated server was tested with one connected player.
- After VeloCore is removed, NeoForge logs a one-time warning about the missing mod. It has no effect on the world.

Full list: [LIMITATIONS.md](LIMITATIONS.md) (in Ukrainian).

## Building from source

A 64-bit JDK 21 is required. Set `JAVA_HOME` for the current PowerShell session only; no system settings need to change.

```powershell
$env:JAVA_HOME = '<path to JDK 21>'
.\dev.bat build
```

- `dev.bat` runs Gradle Wrapper 9.2.1 and keeps all Gradle and NeoForm caches in `.local/` (or in `%VELOCORE_HOME%` if set). The first run downloads Minecraft, NeoForge and dependencies; later builds can use `--offline`.
- If `dev.bat` reports that `gradlew.bat` was not found, remove the `NoDefaultCurrentDirectoryInExePath` variable for the current session: `Remove-Item Env:NoDefaultCurrentDirectoryInExePath`.
- `build` also runs offline checks: `verifyMetrics`, `verifyPositions`, `verifyChunks`, `verifyTicks`, `verifyRender`, `verifyConfig`.
- The JAR is written to `build/libs/velocore-0.1.0-beta.jar`. A clean checkout of this repository builds a JAR byte-identical to the released one.

## Testing and benchmarks

| Command | What it does |
| --- | --- |
| `.\dev.bat runClient` | Regular development client in `run/client/` |
| `.\dev.bat runClient -Pbench=<id>` | Automated client benchmark in a fresh world `run/bench-<id>/` |
| `.\dev.bat runServer -PserverBench=<id>` | Dedicated server stress benchmark with collision and data equivalence probes |
| `.\dev.bat runClient -Pbench=<id> -PcompatMods=sodium,iris` | Benchmark together with other mods from `compat-mods/` on the non-recompiled game |
| `.\dev.bat runClient -Pbench=<id> -PconfigFile=tests/config/all-off.toml -PexpectDisabled=…` | The same with all modules switched off (control run) |

Every run needs a new id; existing profiles are protected from reuse. Benchmark code is compiled only with `-Pbench` or `-PserverBench` and is not part of the release JAR. Measurement protocol, formulas and parameters: [BENCHMARK.md](BENCHMARK.md) (in Ukrainian).

**Vanilla reference for the probes.** The repository contains no Mojang code. The vanilla algorithms that the probes compare VeloCore against are copied at benchmark build time by `gradle/vanilla-reference.gradle` from the decompiled Minecraft sources that NeoForge creates locally. Runs with `-PcompatMods` use the sources of a regular build, so run `.\dev.bat build` first.

## Repository layout

| Path | Contents |
| --- | --- |
| `src/main/` | Mod code: modules, Mixins, configuration, settings screen, self-check, measurement recorder |
| `src/benchmark/` | Benchmark scenarios and equivalence probes (benchmark builds only) |
| `src/metricsCheck/` | Offline checks run by `build` |
| `gradle/vanilla-reference.gradle` | Generator of the probes' vanilla reference classes |
| `tests/` | Test configuration files and the vanilla `SURFACE` chunk reference |
| `tools/` | Analysis of JSON, JFR and heap dumps, static analysis of other mods' Mixins, world comparison; real installation scripts (`tools/stage8`, `tools/stage9`) |
| `compat-mods/manifest.csv` | Versions, sources and checksums of the third-party mods used for compatibility tests (the JARs themselves are not distributed) |
| `results/stage9/perf/` | Raw data of the final Stage 9 comparison |
| `.github/ISSUE_TEMPLATE/` | Bug report and feature request templates |
| `velocore-logo.png` | Logo for the READMEs and the NeoForge mod list (copied into the JAR at build time) |

Raw data of earlier stages (run JSON, screenshots, heap analyses) contains local paths of the test machine and is not part of the repository. Links to `results/` in the stage reports only work in the local copy; all summary figures are given in the reports themselves.

## Documentation

The detailed project documentation is in Ukrainian.

[Release notes](RELEASE_NOTES.md) · [Installation](INSTALL.md) · [Limitations](LIMITATIONS.md) · [Compatibility](COMPATIBILITY.md) · [Configuration](CONFIG.md) · [Test report](TEST_REPORT.md) · [Measurement protocol](BENCHMARK.md) · [Memory](MEMORY.md) · [Chunks](CHUNKS.md) · [Entities and ticks](ENTITIES.md) · [Rendering](RENDERING.md) · [Changelog](CHANGELOG.md) · [Roadmap](ROADMAP.md) · [Tasks](TODO.md)

## Bug reports and suggestions

Please use the templates in [Issues](https://github.com/angfall85/VeloCore/issues/new/choose). For a bug, attach `logs/latest.log` (or the file from `crash-reports/`), your mod list and the `[VeloCore] Self-check` lines from the log. Reports in English or Ukrainian are welcome.

## Use of AI

VeloCore was developed with substantial help from AI coding assistants. A large part of the code, tests, benchmark scenarios and documentation was produced with their help under the direction of the author, who set the tasks, made the decisions and reviewed the results. No optimization was accepted without verification: equivalence is confirmed by probes against vanilla code and the effect by paired ABBA measurements described in the [test report](TEST_REPORT.md). The code and the results are open to independent review.

## License

- **VeloCore code** is licensed under the [MIT License](LICENSE), © 2026 Angfall. The license text is also included in the JAR (`LICENSE_velocore`).
- Template files of the [official NeoForge 1.21.1 MDK](https://github.com/NeoForgeMDKs/MDK-1.21.1-ModDevGradle/tree/6440947d1b46d8eab8a29258ab3be4d3bbf43caf) — [NeoForged MIT](TEMPLATE_LICENSE.txt); Gradle Wrapper — Apache-2.0.
- The JAR contains no third-party libraries and no Minecraft code. Minecraft (Mojang EULA), NeoForge (LGPL-2.1), Mixin and MixinExtras (MIT) and the other libraries are provided by the game at runtime ([list](TEST_REPORT.md), section 9.6).

Minecraft is a trademark of Mojang AB. VeloCore is an unofficial mod and is not affiliated with Mojang or Microsoft.
