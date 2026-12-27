<p align="center">
  <img src="velocore-logo.png" alt="VeloCore logo" width="160">
</p>

# VeloCore

**English** · [Українська](README.uk.md)

**Memory, chunk, entity and rendering optimizations for Minecraft 1.21.1 on NeoForge.** Version `1.0.0`, [MIT](LICENSE) license, by Angfall. [Release notes](RELEASE_NOTES.md).

VeloCore removes avoidable temporary objects from hot paths of the game: chunk generation, entity ticking, collisions and rendering. Vanilla mechanics, world generation and graphics stay the same: every optimization is checked by probes against the original Minecraft code. Each of the 19 modules can be switched off on its own. Modules already covered by Sodium, Lithium, ModernFix, Iris, C2ME or Moonrise are skipped automatically, so VeloCore can be installed next to them.

> **Status:** first stable release. See the [known limitations](#known-limitations).

## Requirements

| | Version |
| --- | --- |
| Minecraft | **1.21.1** (this version only) |
| Java | **21** |
| NeoForge | **21.1.22 or newer from the 21.1.x line** (declared dependency: `[21.1.22, 21.2)`) |

One JAR covers the whole range. The client and the dedicated server were tested on NeoForge **21.1.22, 21.1.50, 21.1.100, 21.1.150, 21.1.200, 21.1.247 and 21.1.268** on Windows 11: every module applies, world generation matches vanilla, and existing worlds open with and without VeloCore. The builds in between and builds newer than 21.1.268 were not tested separately; the Mixin self-check that runs on every launch reports any module that fails to apply. Version 1.0.0 itself was tested on the oldest and the newest of them, 21.1.22 and 21.1.268; the other five were tested with 0.3.0-beta. The full compatibility matrix with other mods was made on 21.1.268 ([details](COMPATIBILITY.md), in Ukrainian).

## Modules

| Module | Side | What it does | Skipped automatically next to |
| --- | --- | --- | --- |
| `sectionPositions` | client | A section coordinate table instead of a new `SectionPos` for every section in every frame ([details, UA](MEMORY.md)) | Sodium, Embeddium |
| `chunkPacking` | both | Fast packing of single-value sections and a per-thread buffer in `PalettedContainer.pack` ([details, UA](CHUNKS.md)) | Lithium |
| `surfaceContext` | both | A reusable lazy biome supplier in `SurfaceRules$Context` | ModernFix, C2ME |
| `aquiferScratch` | both | Reuses a `MutableDouble` in aquifer generation | C2ME |
| `climateLookup` | both | Per-thread buffers and flat bounds in the `Climate$RTree` biome lookup | ModernFix |
| `materialRules` | both | No iterator for every generated block in `MaterialRuleList.calculate` | ModernFix, Noisium, C2ME |
| `surfaceSequence` | both | A reusable iterator in the `SurfaceRules` sequence rule | ModernFix, C2ME |
| `jigsawJoints` | both | Joint types of jigsaw structures (villages, trial chambers) without a stream per lookup | — |
| `noiseBuffers` | both | Per-thread temporary arrays for sums of density functions | C2ME |
| `noiseWrap` | both | One helper object per chunk when noise functions are prepared | — |
| `aquiferSearch` | both | A table of the nearest aquifer centers per cell instead of recomputing them for every block | C2ME |
| `beardifierBounds` | both | Skips the terrain adjustment around structures where no structure can reach | C2ME |
| `blockCounts` | both | Counts the blocks of a loaded section in an array instead of a hash map | Lithium, Moonrise |
| `brainTick` | both | Flat behavior arrays in `Brain` and stream-free loops in `GateBehavior` ([details, UA](ENTITIES.md)) | Lithium |
| `poiScan` | both | Section iteration without boxing in `PoiManager.getInChunk` | Lithium |
| `blockCollision` | both | Allocation-free collision fast paths and exact culling of blocks that cannot intersect the box | Lithium, Moonrise |
| `skyColor` | client | Bit-exact sky and fog color blending without intermediate vectors ([details, UA](RENDERING.md)) | Sodium, Embeddium |
| `shaderSamplers` | client | Constant sampler names instead of string concatenation on every draw call | Embeddium, Iris, Oculus |
| `modelVariants` | client | Weighted model selection without `Optional`, iterator and lambda (same random number consumption) | Sodium, Embeddium |

On every launch a self-check confirms that each selected Mixin was applied and that all of its handlers are present in the final bytecode. The result is written to the log (`[VeloCore] Self-check …`) and shown on the settings screen.

## Measured results

Version 1.0.0 contains the same optimizations as 0.3.0-beta and differs from it by one bug fix in `noiseBuffers`. Both versions were compared directly in 6 interleaved rounds of world generation: elapsed time differs by +0.1% (terrain and surface) and +0.6% (remaining steps), which is within the noise, and the generated chunks are identical. The larger series below were therefore made with 0.3.0-beta and not repeated; the flight series was made with 1.0.0.

### Flying over new terrain (1.0.0)

27 December 2026, NeoForge 21.1.268, client without other mods, spectator flight in a straight line over a new world for 45 seconds, 5 interleaved rounds per speed, medians. "Off" is VeloCore installed with every module switched off.

| | Off, 20 blocks/s | 1.0.0, 20 blocks/s | Difference | Off, 33 blocks/s | 1.0.0, 33 blocks/s | Difference |
| --- | --- | --- | --- | --- | --- | --- |
| Chunks generated | 1,432 | 1,400 | keeps up in both | 1,770 | 1,937 | **+9%** |
| Chunks present around the player | 289 of 289 | 289 of 289 | same | 235 of 289 | 257 of 289 | **+9%** |
| Integrated server MSPT, mean | 8.21 ms | 7.15 ms | **−13%** | 7.65 ms | 6.94 ms | **−9%** |
| Integrated server MSPT, 99th percentile | 36.5 ms | 27.8 ms | **−24%** | 28.8 ms | 22.3 ms | **−23%** |
| Temporary allocations | 57,230 MiB | 35,679 MiB | **−38%** | 55,625 MiB | 32,428 MiB | **−42%** |
| Garbage collection pauses | 1,059 ms | 822 ms | **−22%** | 1,065 ms | 739 ms | **−31%** |
| Average FPS | 169 | 170 | no change | 725 | 589 | −19% ¹ |
| 1% low FPS | 25.1 | 26.5 | not confirmed (4 of 5) | 62.2 | 60.1 | not confirmed (4 of 5) |

Differences in bold have the same sign in 5 of 5 rounds.

¹ At 33 blocks/s (an elytra with rockets) vanilla does not generate chunks fast enough, and the player flies towards missing terrain. With VeloCore more chunks arrive in time, so there is more to draw: 28% more visible terrain sections in a separate 3-round series. At an equal number of drawn sections the frame rate is not lower (+2.5%), and at 20 blocks/s, where both configurations keep up, it is the same.

### World generation and chunk loading (0.3.0-beta)

Dedicated server on NeoForge 21.1.268 without other mods, 26 December 2026: 5 interleaved rounds, a new world for every run, 1,200 generated or 3,200 loaded chunks measured per run. Medians; every difference in the 0.3.0-beta column has the same sign in all 5 rounds.

| | Modules off | Modules of 0.2.0-beta | 0.3.0-beta | 0.3.0-beta vs. off |
| --- | --- | --- | --- | --- |
| Terrain and surface: temporary allocations | 12,456 MiB | 9,926 MiB | 3,057 MiB | **−75%** |
| Terrain and surface: CPU time of the process | 53.3 s | 53.6 s | 44.0 s | **−18%** |
| Terrain and surface: elapsed time | 11.3 s | 11.4 s | 10.3 s | **−9%** |
| Remaining steps up to `FULL`: temporary allocations | 8,657 MiB | 7,577 MiB | 4,124 MiB | **−52%** |
| Remaining steps up to `FULL`: CPU time of the process | 31.4 s | 31.8 s | 27.5 s | **−13%** |
| Remaining steps up to `FULL`: elapsed time | 11.1 s | 11.1 s | 10.6 s | **−5%** |
| Loading saved chunks: elapsed time | 2.04 s | 2.08 s | 1.77 s | **−13%** |

The generated chunks are identical in all three configurations. This is a load test that requests hundreds of chunks at once; in normal play a difference is possible only while new terrain is generated or chunks are loaded. Details: [test report](TEST_REPORT.md), section 12 (in Ukrainian).

### Pre-generating a world with Chunky

The same comparison from the outside: a real server pre-generates 4,225 chunks (radius 500), and only the server log, the garbage collection log and process counters are read. Here "without VeloCore" means that the JAR is not installed. 26 December 2026, 5 interleaved rounds, medians.

| | Without VeloCore | 0.2.0-beta | 0.3.0-beta | 0.3.0-beta vs. without |
| --- | --- | --- | --- | --- |
| Chunks per second | 56.7 | 58.3 | 61.9 | **+9%** |
| CPU time of the process | 287 s | 286 s | 239 s | **−17%** |
| Temporary allocations | 117 GiB | 95 GiB | 52 GiB | **−56%** ¹ |
| Garbage collection pauses | 1.40 s | 1.10 s | 0.86 s | **−39%** |

Next to Lithium, FerriteCore and ModernFix, 0.3.0-beta still adds **+3.5%** chunks per second and saves **11%** CPU time. All differences in this paragraph and in the last column have the same sign in 5 of 5 rounds.

¹ The total depends on chance: while a chunk that should be unloaded is still busy, vanilla queues the same task again and again, which costs more than 1 GiB/s of allocations with and without VeloCore. Outside those periods the allocation rate fell from about 1,100 to 550 MiB/s (−50%).

### Client and dedicated server

26 December 2026, NeoForge 21.1.268, a fresh profile and world for every run, configurations interleaved, medians. "Off" is VeloCore installed with every module switched off (no Mixin applied; the measurement needs the mod). Client: static camera in a new world, 11 rounds for "off" and 0.3.0-beta (5 planned; 6 more were added because the average FPS was undecided). Server: stress scene with mobs, hoppers, furnaces and pistons, 5 rounds.

| | Off | 0.3.0-beta | Difference | Same sign |
| --- | --- | --- | --- | --- |
| **Client:** average FPS | 129.6 | 128.9 | no change (−0.5%) | 7 of 11 |
| Client: 1% low FPS | 89.2 | 97.7 | **+10%** | 10 of 11 |
| Client: 0.1% low FPS | 54.2 | 63.4 | **+17%** | 10 of 11 |
| Client: temporary allocations | 2,469 MiB | 1,291 MiB | **−48%** | 11 of 11 |
| Client: garbage collection pauses | 58 ms | 30 ms | **−48%** | 10 of 11 |
| Client: integrated server MSPT | 2.35 ms | 2.16 ms | **−8%** | 11 of 11 |
| Client: section rebuild | 508 ms | 439 ms | **−14%** | 11 of 11 |
| Client: generating a distant chunk | 435 ms | 399 ms | **−8%** | 11 of 11 |
| Client: peak process memory | 1,819 MiB | 1,787 MiB | −2% | 10 of 11 |
| **Server:** allocations of the server thread | 1,182 MiB | 824 MiB | **−30%** | 5 of 5 |
| Server: garbage collection pauses | 49 ms | 32 ms | −35% | 4 of 5 |
| Server: MSPT | 9.61 ms | 9.45 ms | no confirmed effect | 3 of 5 |

**Next to popular optimization mods** (Sodium, Iris, Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling) six world generation modules stay active. Average FPS (1,808 and 1,810), 1% low, MSPT and memory do not change measurably, neither on the client nor on the server; the gain is limited to world generation. Allocations of the render thread were 4% higher in all 5 rounds. None of the active modules runs on that thread, and the cause was not found.

Every number, 0.2.0-beta and the earlier series: [test report](TEST_REPORT.md), sections 13, 11.6, 10.4 and 9.4 (in Ukrainian); Stage 9 raw data: [`results/stage9/perf/`](results/stage9/perf/).

**Equivalence:**

- Probes against vanilla code report 0 differences: 51,204 collision intersections, 16,000 collision queries, 8,112 palette containers, all point-of-interest queries, 24,000 random mob AI ticks (including behaviors that other mods add or remove directly). A deliberately broken control variant proves that the probe detects errors.
- SHA-256 digests of chunks generated up to the `SURFACE` stage are identical with VeloCore on and off on six different seeds: 2,800 chunks per seed in the Overworld, the Nether and the End, 16,800 in total, and all structure pieces.
- The new world generation modules were compared with the vanilla algorithms on 2.4 million points around structures, 4.3 million noise sums on 8 threads and 9,648 chunk sections: 0 differences.
- The stress scene mechanics (furnaces, hoppers, pistons, mob movement) give the same results as without VeloCore, with the same natural variation (199–200 piston transitions in every configuration).

All measurements come from one laptop (Intel i5-12450HX, 16 GB, RTX 3050 Laptop). The main effect is fewer allocations, shorter GC pauses and faster world generation, not a higher average FPS; differences of a few percent should be confirmed on other machines.

## Compatibility

Tested with 23 optimization mods and 22 content mods (alone and in stacks), the Complementary Reimagined and BSL shaders through Iris, real client ↔ server installations made with the official NeoForge installer, and the modpacks **All the Mods 10 Lite** (204 mods, client) and Cobblemon Official (without LanguageReload, which crashes on this NeoForge build by itself). Every module that has a conflict list was checked to switch itself off next to each of the installed conflicting mods. Full matrix: [COMPATIBILITY.md](COMPATIBILITY.md) (in Ukrainian).

This matrix was made with 0.3.0-beta. With 1.0.0 the following was repeated on NeoForge 21.1.22 and 21.1.268: all modules on the client and the server, a set of seven popular optimization mods (Sodium, Iris, Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling), and adding VeloCore to an existing world and removing it. Content mods, shaders, modpacks and the other mods were not repeated, because the code differs only by one condition.

- Install the mod on each side where you want its optimizations. A server with VeloCore accepts clients without it, and the other way round.
- Saved worlds stay compatible both ways: VeloCore can be added to an existing world and removed from it.

## Installation

1. Install NeoForge 21.1.22 or newer from the 21.1.x line for Minecraft 1.21.1 (Java 21).
2. Put `velocore-1.0.0.jar` into the `mods` folder.
3. Optionally switch off individual modules: Mods list → VeloCore → Config, or the file `config/velocore-startup.toml`. Changes take effect after a restart.

More about the client, the dedicated server, removal and privacy: [INSTALL.md](INSTALL.md) (in Ukrainian).

**Privacy.** VeloCore makes no network requests, collects no data and changes no system settings. The JAR bytecode was checked for network calls, process launches, reflection and file writes ([test report](TEST_REPORT.md), section 9.2). The developer measurement recorder is off by default and only starts with the `-Dvelocore.metrics=true` JVM argument.

## Known limitations

- Minecraft 1.21.1 and NeoForge 21.1.22 or newer from the 21.1.x line only; Fabric, Quilt and Forge are not supported. Seven NeoForge builds were tested, not every build in between.
- One version of most third-party mods was tested; seven popular optimization mods were also tested in the versions of the older NeoForge builds. If a newer version of another mod changes the same methods, the self-check reports the module as failed (`FAILED`); switch that module off.
- Some modules replace a vanilla method completely; injections by unknown mods into the middle of those methods then do not run. `blockCollision` notices such Mixins and returns to vanilla code (see the log).
- Next to Sodium, Lithium and ModernFix the benefit is small, because most modules are skipped.
- All measurements were made on one Windows 11 laptop; Linux and macOS were not tested. The dedicated server was tested with one connected player.
- Average FPS does not increase. When you fly faster than chunks can be generated it can be lower than without VeloCore, because more terrain is loaded and drawn.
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
- The JAR is written to `build/libs/velocore-1.0.0.jar`.

## Testing and benchmarks

| Command | What it does |
| --- | --- |
| `.\dev.bat runClient` | Regular development client in `run/client/` |
| `.\dev.bat runClient -Pbench=<id>` | Automated client benchmark in a fresh world `run/bench-<id>/` |
| `.\dev.bat runServer -PserverBench=<id>` | Dedicated server stress benchmark with collision, mob AI and data equivalence probes |
| `.\dev.bat runClient -Pbench=<id> -PcompatMods=sodium,iris` | Benchmark together with other mods from `compat-mods/` on the non-recompiled game |
| `.\dev.bat runClient -Pbench=<id> -PconfigFile=tests/config/all-off.toml -PexpectDisabled=…` | The same with all modules switched off (control run) |

Every run needs a new id; existing profiles are protected from reuse. Benchmark code is compiled only with `-Pbench` or `-PserverBench` and is not part of the release JAR. Measurement protocol, formulas and parameters: [BENCHMARK.md](BENCHMARK.md) (in Ukrainian).

**Vanilla reference for the probes.** The repository contains no Mojang code. The vanilla algorithms that the probes compare VeloCore against are copied at benchmark build time by `gradle/vanilla-reference.gradle` from the decompiled Minecraft sources that NeoForge creates locally. Runs with `-PcompatMods` use the sources of a regular build, so run `.\dev.bat build` first.

## Repository layout

| Path | Contents |
| --- | --- |
| `src/main/` | Mod code: modules, Mixins, configuration, settings screen, self-check, measurement recorder |
| `src/benchmark/` | Benchmark scenarios and equivalence probes (benchmark builds only) |
| `src/testmod/` | Test mod for `-PtestMod` runs (never part of a release) |
| `src/metricsCheck/` | Offline checks run by `build` |
| `gradle/vanilla-reference.gradle` | Generator of the probes' vanilla reference classes |
| `tests/` | Test configuration files and the vanilla `SURFACE` chunk reference |
| `tools/` | Analysis of JSON, JFR and heap dumps, static analysis of other mods' Mixins, world comparison; real installation scripts (`tools/stage8`, `tools/stage9`), runs on several NeoForge versions (`tools/stage11`), world generation benchmark (`tools/stage12`), test series of 0.3.0-beta (`tools/stage13`) and of 1.0.0 (`tools/stage14`) |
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
