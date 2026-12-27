# Опис оновлення для CurseForge · 1.0.0

Підготовлений текст. На CurseForge його ще не опубліковано; публікація — лише після погодження власника.

**Поля форми завантаження:** файл `velocore-1.0.0.jar` · Display name `VeloCore 1.0.0` · Release type `Release` · Game version `1.21.1` · Mod loader `NeoForge` · Java `21` · Environment `Client`, `Server` · Changelog type `Markdown`. Обов’язкових залежностей немає.

Текст для поля Changelog — усе, що нижче лінії.

---

## VeloCore 1.0.0

The first stable release. VeloCore reduces temporary memory allocations in world generation, entity ticking, collisions and rendering. Vanilla mechanics, world generation and graphics stay the same. This text lists all changes since 0.1.0-beta.

### New

- **Eight modules for world generation and chunk loading:** `materialRules`, `surfaceSequence`, `jigsawJoints`, `noiseBuffers`, `noiseWrap`, `aquiferSearch`, `beardifierBounds`, `blockCounts`. VeloCore now has 19 modules, and each one can be switched off on its own.
- **NeoForge 21.1.22 and newer builds of the 21.1.x line are supported** with one JAR. Before, 21.1.268 was required.

### Fixed

- `brainTick`: behaviors that another mod adds to or removes from a mob directly (for example through SmartBrainLib) now take effect immediately, as in vanilla.
- `blockCollision`: if another mod changes the block collision code, VeloCore now steps back to the vanilla code instead of bypassing that change.
- `noiseBuffers`: fixed a possible crash with very large, deeply nested noise requests from other mods. This module was not part of 0.1.0-beta, and vanilla world settings never reach the affected case.

### What to expect

Measured on one laptop (Intel i5-12450HX, 16 GB, RTX 3050 Laptop, Windows 11) without other mods, compared with all VeloCore modules switched off or, for pre-generation, with VeloCore not installed:

- Pre-generating a world with Chunky: about 9% more chunks per second, 17% less CPU time, 56% fewer temporary allocations.
- Flying over new terrain: 38–42% fewer temporary allocations, 22–31% shorter garbage collection pauses, 9–13% lower integrated server tick time.
- Standing still in a new world: 1% low FPS +10%.
- **Average FPS does not increase.** When you fly faster than chunks can be generated, it can even be lower, because more terrain is loaded and drawn.

Next to Sodium, Lithium and ModernFix most modules switch themselves off, because those mods already do the same work. What remains is a small gain in world generation (about 3.5% more chunks per second next to Lithium, FerriteCore and ModernFix) and no measurable change in FPS.

### Compatibility

- Minecraft 1.21.1, NeoForge 21.1.22 or newer (21.1.x), Java 21. Client and server; optional on each side.
- Existing worlds and settings stay valid. VeloCore stores nothing of its own in the world and can be removed at any time.
- 1.0.0 was tested on NeoForge 21.1.22 and 21.1.268, alone and together with Sodium, Iris, Lithium, FerriteCore, ModernFix, ImmediatelyFast and Entity Culling. The larger compatibility matrix (45 mods, two shader packs, two modpacks) was tested with 0.3.0-beta, whose code differs by one condition.

### Known limitations

- Tested on Windows 11 only, on one computer, with one player on the dedicated server. Linux and macOS were not tested.
- If another mod changes the same methods, the self-check in the log and on the settings screen marks the module as failed; switch that module off.

VeloCore was developed with substantial help from AI coding assistants under the direction and review of the author. Every optimization was checked against the original Minecraft code and measured before it was accepted.
