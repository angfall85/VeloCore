# VeloCore 0.1.0-beta — Release Notes

**First public release.** A beta for testing: please report problems through [Issues](https://github.com/angfall85/VeloCore/issues/new/choose).

## Requirements

- Minecraft **1.21.1**
- Java **21**
- NeoForge **21.1.268 or newer from the 21.1.x line** (declared dependency `[21.1.268, 21.2)`)

Full testing was done on NeoForge **21.1.268**. Newer 21.1.x builds are allowed but were not tested separately; the Mixin self-check reports any module that fails to apply.

## What VeloCore does

VeloCore removes avoidable temporary objects from hot paths of chunk generation, entity ticking, collisions and rendering, without changing vanilla mechanics, world generation or graphics. It contains 11 modules:

- **Client memory:** `sectionPositions`.
- **Chunks:** `chunkPacking`, `surfaceContext`, `aquiferScratch`, `climateLookup`.
- **Entities and server ticks:** `brainTick`, `poiScan`, `blockCollision`.
- **Rendering:** `skyColor`, `shaderSamplers`, `modelVariants`.

What each module does is described in the [README](README.md#modules).

- **Every module can be switched off on its own:** on the settings screen (Mods list → VeloCore → Config), in `config/velocore-startup.toml`, or with the JVM argument `-Dvelocore.<module>=false`. Changes take effect after a restart.
- **Automatic compatibility skips:** modules already covered by Sodium, Embeddium, Iris, Oculus, Lithium, ModernFix, C2ME or Moonrise are not applied when those mods are present, so VeloCore does not duplicate their work.
- **Self-check on every launch:** every selected Mixin must be applied and every handler present in the final bytecode. The result is logged (`[VeloCore] Self-check …`) and shown on the settings screen.
- **No world data:** VeloCore adds no blocks, items, entities, network packets or saved data. It can be added to and removed from existing worlds, and is optional on each side (a server with VeloCore accepts clients without it, and vice versa).
- **Privacy:** no network requests, no data collection. The developer measurement recorder is off by default.

## Measured results

The figures below come from 4 interleaved runs per configuration on one laptop (Intel i5-12450HX, 16 GB, RTX 3050 Laptop, Windows 11). `*` marks a difference larger than two standard errors.

**Without other mods**, compared with NeoForge with VeloCore's modules switched off:

| | Client | Dedicated server (stress scene) |
| --- | --- | --- |
| Temporary allocations | −54%* | −31%* (server thread) |
| GC pauses | −56%* | −43%* |
| Section rebuild time | −13%* | — |
| Chunk generation time | −5%* | — |
| MSPT | — | −8%* |
| 1% low FPS | +17%* | — |
| Average FPS | unchanged (−0.6%) | — |

**Next to Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast and Entity Culling**, only 2 client modules and 1 server module stay active:

- client: render thread allocations −12%*, total client allocations −9%*, FPS unchanged;
- dedicated server (Lithium, FerriteCore, ModernFix): no measurable difference.

The main effect is fewer allocations and shorter GC pauses. Average FPS does not change. Differences of a few percent in FPS or MSPT come from a single machine and may be smaller on yours. Full data: [test report](TEST_REPORT.md), section 9.4 (in Ukrainian), raw data in [`results/stage9/perf/`](results/stage9/perf/).

**Equivalence checks:**

- Probes against vanilla code report 0 differences in collisions, palette packing and point-of-interest queries. A deliberately broken control variant is always detected.
- Chunk digests up to the `SURFACE` stage match vanilla.
- Stress scene mechanics are unchanged.

## Compatibility

Tested with:

- 23 optimization mods and 22 content mods, alone and in stacks;
- the Complementary Reimagined and BSL shaders through Iris;
- 16 real client ↔ server installations made with the official NeoForge installer.

Full matrix: [COMPATIBILITY.md](COMPATIBILITY.md).

## Known limitations

- Minecraft 1.21.1 and NeoForge 21.1.x only; no Fabric, Quilt or Forge.
- One version of each third-party mod was tested. If a future version changes the same methods, the self-check marks the module as `FAILED`; switch it off.
- Some modules replace a vanilla method completely, so injections by unknown mods into the middle of those methods do not run.
- Next to Sodium, Lithium and ModernFix the benefit is small.
- Tested on Windows 11 only, with one player connected to the dedicated server.
- After removal, NeoForge logs a one-time warning about the missing mod; the world is not affected.

Full list: [LIMITATIONS.md](LIMITATIONS.md).

## Download and verification

| File | Size | SHA-256 |
| --- | --- | --- |
| `velocore-0.1.0-beta.jar` | 303,387 bytes | `989df9409f3a04ca8a548584fdb7fae8276e0bd1a62d79288da3f59d71d05acc` |

To check the file on Windows, run this in PowerShell:

```powershell
Get-FileHash .\velocore-0.1.0-beta.jar -Algorithm SHA256
```

A clean checkout of this release's source builds a byte-identical JAR (`.\dev.bat build`, see the [README](README.md#building-from-source)).

## Use of AI

VeloCore was developed with substantial help from AI coding assistants, under the direction and review of the author. Every optimization was verified by equivalence probes against vanilla code and by paired ABBA measurements before it was accepted.

## License

[MIT](LICENSE), © 2026 Angfall. Minecraft is a trademark of Mojang AB; VeloCore is not affiliated with Mojang or Microsoft.
