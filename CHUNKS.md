# Чанки VeloCore · технічні рішення Етапу 4

[Дані вимірювань](TEST_REPORT.md) · [Відтворення](BENCHMARK.md) · [Зведення CSV](results/stage4/summary.csv) · [Порівняння пар](results/stage4/comparison.csv)

## Виявлені вузькі місця (JFR `profileD`)

Аналіз CPU- та алокаційного профілю `profileD` (після Етапу 3, з активним `sectionPositions`) під час створення світу, автозбережень, генерації 8 чанків до `FULL` (`after1`) та їхнього повторного завантаження й збереження (`after2`) показав чотири чіткі вузькі місця, які не потребують змін алгоритмів генерації чи багатопотокової архітектури Minecraft:

1. **`PalettedContainer.pack` (збереження та вивантаження чанків):** #1 джерело алокацій на `Server thread` у всіх фазах — 255,5 МіБ у `window1` (автозбереження під час гри), 3 028,1 МіБ у `after1` і 108,6 МіБ у `after2`, плюс 48 вибірок CPU у `after1` (`unpack` + `swapPalette`). Навіть для однорідних секцій (`ZeroBitStorage`, 50–70% усіх секцій) ваніль створювала `HashMapPalette`, `int[4096]` і виконувала цикл на 4 096 елементів.
2. **`SurfaceRules$Context.updateY` (генерація поверхні):** 1 558,6 МіБ у `startup` (339 вибірок лямбд + 248 вибірок `Suppliers$NonSerializableMemoizingSupplier`) і 280,1 МіБ у `after1`. На кожному кроці по Y кожної колонки створювалися два тимчасові об’єкти для лінивого читання біому.
3. **`Aquifer$NoiseBasedAquifer.computeSubstance` (генерація водоносів):** 239,5 МіБ у `startup` + 89,9 МіБ у `after1` на алокації `new MutableDouble(Double.NaN)` для кожного блоку при перевірці бар’єрного шуму.
4. **`Climate$RTree` (пошук біомів):** 209 вибірок CPU (`130` у `startup` + `79` у `after1`) у `Climate$RTree$SubTree.search` через розіменування 7 окремих об’єктів `Climate.Parameter` на кожному вузлі дерева та алокації `long[7]` у `TargetPoint.toParameterArray()`.

## Реалізовані модулі та перемикачі

Усі чотири модулі працюють як в інтегрованому, так і у виділеному сервері, увімкнені за замовчуванням і вимикаються окремо аргументами JVM (`-Dvelocore.<модуль>=false`):

### 1. `chunkPacking` (`PalettedContainerMixin` + `ChunkPackScratch`)
- **Швидкий шлях для `ZeroBitStorage`:** якщо `storage.getBits() == 0` і `strategy.calculateBitsForSerialization(idMap, 1) == 0`, повертає `new PackedData<>(List.of(palette.valueFor(0)), Optional.empty())` усередині `acquire()/release()` без `HashMapPalette`, `int[4096]` і 4096-ітераційного циклу.
- **Повторне використання буфера та O(1)-перемапування:** для багатозначних секцій використовує потоковий `ThreadLocal<ChunkPackScratch>` (`int[4096]` для блоків, `int[64]` для біомів і таблицю перемапування `int[256]` — ~17 КіБ на потік збереження). Масив не виходить за межі виклику `pack()` (`new SimpleBitStorage(...)` копіює дані у власний `long[]`).
- **Гарантія побітової ідентичності NBT:** для кожного унікального вихідного ID уперше викликається `packedPalette.idFor(palette.valueFor(oldId))`, а результат кешується у `remap[oldId]`. Навіть за наявності дублікатів у пошкодженій або модованій палітрі порядок записів у `palette` і біти `data` побітово збігаються з ваніллю. Для `GlobalPalette` (>256 записів) і нестандартних палітр використовується точний ванільний шлях.
- Використовує мінімальний Access Transformer ([accesstransformer.cfg](src/main/resources/META-INF/accesstransformer.cfg)) лише для розширення видимості `PaletteResize`, `PalettedContainer$Data` і `Strategy.calculateBitsForSerialization` (без змін поведінки чи байткоду при вимкненому модулі).

### 2. `surfaceContext` (`SurfaceRulesContextMixin`)
- Замінює створення лямбди й `Suppliers.memoize(...)` у `SurfaceRules$Context.updateY` одним багаторазовим `Supplier<Holder<Biome>>` на екземпляр `Context` (який є однопотоковим у межах `SurfaceSystem.buildSurface`).
- Зберігає повну сумісність із полем `context.biome` (`Supplier<Holder<Biome>>`), ліниве обчислення за першим `.get()` та скидання кешу при кожному `updateY`.
- Автоматично пропускається за наявності `modernfix` (який оптимізує той самий метод у `perf.worldgen_allocation`) або `c2me` (`opts-allocs` перезаписує `updateY`, Етап 8).

### 3. `aquiferScratch` (`NoiseBasedAquiferMixin`)
- Використовує `@WrapOperation` на `NEW MutableDouble(double)` у `Aquifer$NoiseBasedAquifer.computeSubstance` (`require = 0, allow = 1`), повторно використовуючи одне поле `MutableDouble` на екземпляр `NoiseBasedAquifer` (однопотоковий у межах одного `NoiseChunk`).
- Не скасовує `computeSubstance` і не змінює жодної формули чи порядку обчислень.
- Автоматично пропускається за наявності `c2me` (`opts-worldgen-vanilla` перезаписує `computeSubstance` власною безалокаційною версією, Етап 8).

### 4. `climateLookup` (`ClimateRTreeMixin` + `ClimateRTreeNodeMixin` + `ClimateBounds`)
- У `Climate$RTree.search` `@WrapOperation` на `TargetPoint.toParameterArray()` заповнює потоковий `ThreadLocal<long[7]>` (56 байт на потік генерації), який не виходить за межі виклику `search`.
- У `Climate$RTree$Node.<init>` 7 об’єктів `Climate.Parameter` розгортаються в один суцільний масив `long[14]`, а `@WrapMethod` на `distance(long[])` обчислює ту саму 64-бітну цілочисельну відстань без автобоксингу `java.lang.Long` і без обходу 7 вказівників. Для не-7D просторів автоматично виконується ванільний метод.

## Аналіз сумісності та відхилені варіанти

| Компонент / Мод | Аналіз сумісності |
| --- | --- |
| **Sodium / Embeddium** | Не змінюють серверне збереження палітр, `SurfaceRules`, `Aquifer` чи `Climate.RTree`. Модулі Етапу 4 не перетинаються з рендерером. |
| **FerriteCore** | Оптимізує стани блоків, моделі та кеші пам’яті; не переписує `PalettedContainer.pack`, `SurfaceRules$Context.updateY`, `Aquifer` чи `Climate$RTree`. |
| **ModernFix** | `perf.worldgen_allocation` перезаписує `SurfaceRules$Context.updateY` і `Climate.RTree.create`, а `flat_climate_search` замінює пошук у `Climate.ParameterList`. VeloCore автоматично пропускає `surfaceContext` і (з аудиту) `climateLookup` за наявності `modernfix`. |
| **Lithium** | **Уточнено аудитом:** Lithium (`chunk.serialization`) перезаписує саме `PalettedContainer.pack`, тому `chunkPacking` тепер пропускається за наявності `lithium`. FerriteCore, ModernFix, Sodium і Embeddium змінюють інші методи `PalettedContainer` (`acquire`/`release`, `read`, `copy`), тож з ними модуль активний. Перевірка запуском — у [COMPATIBILITY.md](COMPATIBILITY.md). |
| **C2ME / Chunky** | **Уточнено на Етапі 8:** C2ME перезаписує `SurfaceRules$Context.updateY` і `Aquifer$NoiseBasedAquifer.computeSubstance`, тому `surfaceContext` і `aquiferScratch` пропускаються за `c2me`; `climateLookup` лишається (C2ME лише обгортає `Climate$ParameterList.findValueIndex`). Усі потокові буфери (`ChunkPackScratch`, `ClimateBounds`) ізольовані через `ThreadLocal`; `SurfaceRules$Context` і `NoiseBasedAquifer` локальні для кожного завдання генерації чанка. |

**Свідомо відхилені варіанти Етапу 4:**
- **Зміна `LayerLightSectionStorage.swapSectionMap` (клонування `Long2ObjectOpenHashMap`):** подвійна буферизація забезпечує потокобезпечність між потоком освітлення та сервером/клієнтом; втручання змінює багатопотокову архітектуру освітлення і конфліктує зі спеціалізованими рушіями світла.
- **Переупорядкування `ImprovedNoise` / `PerlinNoise` / `DensityFunctions`:** ризик розбіжності на 1 ULP у числах із рухомою комою може змінити межі печер або висоту поверхні, що порушує вимогу побітового збереження генерації світу.
- **Кешування `ServerChunkCache.getChunk`:** у профілях `profileD`/`profileF` займає <0,2% CPU-вибірок і вже покривається Lithium (`mixin.world.chunk_access`).
- **Пул `double[]` у `DensityFunctions$Ap2.fillArray`:** метод рекурсивний і може взаємодіяти з кастомними модовими `DensityFunction`; відкладено без доведеної потреби після значного зниження алокацій чотирма безпечнішими модулями.
