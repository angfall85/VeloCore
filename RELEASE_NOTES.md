# VeloCore 1.0.0 — Release Notes

**The first stable release: faster world generation and chunk loading, support for older NeoForge 21.1.x builds, and correctness fixes.** Please report problems through [Issues](https://github.com/angfall85/VeloCore/issues/new/choose).

## Changes since 0.1.0-beta

Versions 0.1.1-beta, 0.2.0-beta and 0.3.0-beta were not published separately; their changes are included here.

- **World generation and chunk loading: eight new modules** (`materialRules`, `surfaceSequence`, `jigsawJoints`, `noiseBuffers`, `noiseWrap`, `aquiferSearch`, `beardifierBounds`, `blockCounts`). Generated worlds are identical to vanilla. Measurements are below.
- **NeoForge 21.1.22 and newer (21.1.x) are supported** with one JAR; before, 21.1.268 was required. The range was lowered after real client and server runs on seven NeoForge builds.
- **Mob AI (`brainTick`):** behaviors that another mod adds to or removes from a mob directly (for example through SmartBrainLib's `BrainUtils`) now take effect immediately, as in vanilla. Before, VeloCore kept using its cached list.
- **Collisions (`blockCollision`):** if another mod changes `getBlockCollisions`, the block collision iterator or the collision queries, VeloCore now runs the vanilla code there instead of bypassing that mod's change. The log names the reason.
- **World generation (`noiseBuffers`, only in the unpublished 0.3.0-beta):** a noise request of more than 4,096 points at the ninth or a deeper level of nesting could cause an `ArrayIndexOutOfBoundsException` in the next smaller request. World settings of Minecraft request at most 4,096 points, so the error could only be reached through another mod's code. It is fixed and covered by a regression test.
- All three problems were found by code review and reproduced with tests. No report from a real game is known.
- The measured results below were corrected: the lower MSPT and the exact size of the time gains given for 0.1.0-beta were not reproduced in later series.
- Existing worlds and settings stay valid. NeoForge adds the eight new switches to `config/velocore-startup.toml` by itself; all of them are on by default.

## Requirements

- Minecraft **1.21.1**
- Java **21**
- NeoForge **21.1.22 or newer from the 21.1.x line** (declared dependency `[21.1.22, 21.2)`)

Version 1.0.0 was tested on NeoForge **21.1.22 and 21.1.268**, client and dedicated server; 21.1.50, 21.1.100, 21.1.150, 21.1.200 and 21.1.247 were tested with 0.3.0-beta. The builds in between and builds newer than 21.1.268 are allowed but were not tested separately; the Mixin self-check reports any module that fails to apply. On 21.1.21 and older the game refuses to load VeloCore: the MixinExtras version bundled there cannot apply `climateLookup`.

## What VeloCore does

VeloCore removes avoidable temporary objects from hot paths of chunk generation, entity ticking, collisions and rendering, without changing vanilla mechanics, world generation or graphics. It contains 19 modules:

- **Client memory:** `sectionPositions`.
- **Chunks and world generation:** `chunkPacking`, `surfaceContext`, `aquiferScratch`, `climateLookup`, `materialRules`, `surfaceSequence`, `jigsawJoints`, `noiseBuffers`, `noiseWrap`, `aquiferSearch`, `beardifierBounds`, `blockCounts`.
- **Entities and server ticks:** `brainTick`, `poiScan`, `blockCollision`.
- **Rendering:** `skyColor`, `shaderSamplers`, `modelVariants`.

What each module does is described in the [README](README.md#modules).

- **Every module can be switched off on its own:** on the settings screen (Mods list → VeloCore → Config), in `config/velocore-startup.toml`, or with the JVM argument `-Dvelocore.<module>=false`. Changes take effect after a restart.
- **Automatic compatibility skips:** modules already covered by Sodium, Embeddium, Iris, Oculus, Lithium, ModernFix, Noisium, C2ME or Moonrise are not applied when those mods are present, so VeloCore does not duplicate their work.
- **Self-check on every launch:** every selected Mixin must be applied and every handler present in the final bytecode. The result is logged (`[VeloCore] Self-check …`) and shown on the settings screen.
- **No world data:** VeloCore adds no blocks, items, entities, network packets or saved data. It can be added to and removed from existing worlds, and is optional on each side (a server with VeloCore accepts clients without it, and vice versa).
- **Privacy:** no network requests, no data collection. The developer measurement recorder is off by default.

## Measured results

The optimizations are the same as in 0.3.0-beta. A direct comparison of both versions (6 interleaved rounds) shows no measurable difference in generation time (+0.1% and +0.6%, within the noise) and identical chunks. The series below were made with 0.3.0-beta, except for the flight series.

**World generation and chunk loading.** Dedicated server on NeoForge 21.1.268 without other mods, 5 interleaved rounds, medians, compared with VeloCore's modules switched off. Every difference has the same sign in all 5 rounds.

| | Temporary allocations | CPU time | Elapsed time |
| --- | --- | --- | --- |
| Terrain and surface | −75% | −18% | −9% |
| Remaining steps up to `FULL` | −52% | −13% | −5% |
| Loading saved chunks | +3% | no confirmed effect | −13% |

This is a load test with hundreds of chunks requested at once. The +3% allocations while loading come from vanilla's light engine: chunks arrive faster, so it copies its section maps more often.

**Pre-generating 4,225 chunks with Chunky**, compared with a server without the VeloCore JAR, 5 rounds: **+9%** chunks per second, **−17%** CPU time, **−56%** temporary allocations, **−39%** GC pauses. Next to Lithium, FerriteCore and ModernFix: +3.5% chunks per second, −11% CPU time.

**Flying over new terrain (1.0.0)** without other mods, 5 interleaved rounds per speed, medians, compared with VeloCore's modules switched off:

| | 20 blocks/s | 33 blocks/s (elytra with rockets) |
| --- | --- | --- |
| Chunks generated in 45 seconds | keeps up in both cases | **+9%** |
| Integrated server MSPT, mean / 99th percentile | **−13% / −24%** | **−9% / −23%** |
| Temporary allocations | **−38%** | **−42%** |
| GC pauses | **−22%** | **−31%** |
| Average FPS | no change | −19%, see below |

At 33 blocks/s vanilla cannot generate chunks fast enough. With VeloCore more of them arrive in time and 28% more terrain sections are drawn, so the average FPS is lower. At an equal number of drawn sections it is not lower.

**Client and dedicated server** without other mods, compared with VeloCore's modules switched off (client 11 rounds, server 5 rounds, medians):

| | Client | Dedicated server (stress scene) |
| --- | --- | --- |
| Temporary allocations | **−48%** | **−30%** (server thread) |
| GC pauses | **−48%** | −35% (4 of 5 rounds) |
| Average FPS | no change (−0.5%) | — |
| 1% low / 0.1% low FPS | **+10% / +17%** | — |
| MSPT | −8% (integrated server) | no confirmed effect |
| Section rebuild time | −14% | — |

**Next to Sodium, Iris, Lithium, FerriteCore, ModernFix, ImmediatelyFast and Entity Culling** six world generation modules stay active. FPS, MSPT and memory do not change measurably; the gain is limited to world generation. Allocations of the render thread were 4% higher in all 5 rounds for a reason that was not found.

The main effect is fewer allocations, shorter GC pauses and faster world generation. **Average FPS does not increase.** All figures come from one laptop (Intel i5-12450HX, 16 GB, RTX 3050 Laptop, Windows 11). Full data and earlier series: [test report](TEST_REPORT.md), sections 14 to 9 (in Ukrainian).

**Equivalence checks:**

- Probes against vanilla code report 0 differences in collisions, mob AI passes, palette packing and point-of-interest queries. A deliberately broken control variant is always detected.
- Chunk digests up to the `SURFACE` stage and assembled structures are identical with VeloCore on and off in the Overworld, the Nether and the End on six different seeds (16,800 chunks).
- Stress scene mechanics are unchanged.

## Compatibility

Tested with:

- 23 optimization mods and 22 content mods, in 24 client and server groups;
- the Complementary Reimagined and BSL shaders through Iris;
- 14 real client ↔ server installations made with the official NeoForge installer, including VeloCore on one side only;
- the modpacks All the Mods 10 Lite (204 mods, NeoForge 21.1.247, client only) and Cobblemon Official 1.8.4 (without LanguageReload, which crashes on NeoForge 21.1.268 by itself);
- Sodium, Iris, ImmediatelyFast, Entity Culling, Lithium, FerriteCore and ModernFix in the versions that match each of the seven NeoForge builds.

This list was tested with 0.3.0-beta. With 1.0.0, whose code differs by one condition, the following was repeated on NeoForge 21.1.22 and 21.1.268: all modules on the client and the dedicated server, the set Sodium, Iris, ImmediatelyFast, Entity Culling, Lithium, FerriteCore and ModernFix, and adding the JAR to an existing world and removing it. World generation with VeloCore on and off was also compared next to Noisium, Lithium, ModernFix, C2ME, Moonrise, YUNG's API, Terralith, Biomes O' Plenty and zFastNoise: identical in every case. Each module was checked to switch itself off next to the installed mods in its conflict list and to name the mod in the log.

Sodium 0.6.9 together with Iris 1.8.8 does not start every time on NeoForge 21.1.100 (`requires neoforge 21.1.115 or above`): both mods embed the same Fabric API modules with different requirements. VeloCore is not involved; update NeoForge to 21.1.115 or newer.

The first two items were tested on NeoForge 21.1.268. On NeoForge 21.1.22 and 21.1.50, FerriteCore 7.0.0 and Lithium 0.14.0-beta.1 crash each other at startup, also without VeloCore; use newer versions of these mods.

On NeoForge 21.1.22 and 21.1.50 the process of a dedicated server may not end after `stop` if a configuration file was changed while it was running; the world is already saved at that point. This is a [NeoForge issue](https://github.com/neoforged/NeoForge/issues/1626) and also happens without VeloCore. It did not occur on 21.1.100 and the newer tested builds.

Full matrix: [COMPATIBILITY.md](COMPATIBILITY.md).

## Known limitations

- Minecraft 1.21.1 and NeoForge 21.1.22 or newer from the 21.1.x line only; no Fabric, Quilt or Forge.
- One version of most third-party mods was tested. If a future version changes the same methods, the self-check marks the module as `FAILED`; switch it off.
- Some modules replace a vanilla method completely, so injections by unknown mods into the middle of those methods do not run. `blockCollision` notices such Mixins and returns to vanilla code.
- Next to Sodium, Lithium and ModernFix the benefit is small.
- Average FPS does not increase; when flying faster than chunks can be generated it can be lower, because more terrain is drawn.
- Tested on Windows 11 only, with one player connected to the dedicated server.
- After removal, NeoForge logs a one-time warning about the missing mod; the world is not affected.

Full list: [LIMITATIONS.md](LIMITATIONS.md).

## Download and verification

| File | Size | SHA-256 |
| --- | --- | --- |
| `velocore-1.0.0.jar` | 329,897 bytes | `564a5fc3f83b6d68bab0447c5b1b5b8ad47feca7007c0c6446ce5228e0e1242a` |

To check the file on Windows, run this in PowerShell:

```powershell
Get-FileHash .\velocore-1.0.0.jar -Algorithm SHA256
```

A clean checkout of this release's source builds a byte-identical JAR (`.\dev.bat build`, see the [README](README.md#building-from-source)).

## Use of AI

VeloCore was developed with substantial help from AI coding assistants, under the direction and review of the author. Every optimization was verified by equivalence probes against vanilla code and by paired ABBA measurements before it was accepted.

## License

[MIT](LICENSE), © 2026 Angfall. Minecraft is a trademark of Mojang AB; VeloCore is not affiliated with Mojang or Microsoft.
