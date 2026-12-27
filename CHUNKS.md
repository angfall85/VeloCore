# Чанки VeloCore · технічні рішення Етапів 4 і 12

## Етап 12 · генерація й завантаження (0.3.0-beta)

Профіль JFR виділеного сервера з увімкненими модулями Етапів 3–7. До `SURFACE` 53,6% вибіркових алокацій робочих потоків припадало на ітератори двох методів з аудиту: `MaterialRuleList.calculate` (39,1%) і `SequenceRule.tryApply` (14,5%). Серед методів найбільше власного часу CPU забирав `Aquifer$NoiseBasedAquifer.computeSubstance` (24%), далі `Beardifier.compute` (9%). Під час завантаження `PalettedContainer.count` займав 36,7% CPU серверного потоку.

| Модуль | Рішення | Чому результат той самий |
| --- | --- | --- |
| `materialRules` | Цикл за індексом замість ітератора | Той самий порядок правил, той самий перший результат, відмінний від `null` |
| `surfaceSequence` | Один ітератор `RuleIterator` на правило | Правило створюється для одного чанка й використовується одним потоком; обхід завжди починається спочатку |
| `jigsawJoints` | Цикл по збереженому масиву типів замість стріму | Той самий порядок і те саме порівняння рядків; невідома назва й `null` дають порожній результат |
| `noiseBuffers` | `ThreadLocal` зі стосом масивів для вкладених сум | Кожен рівень вкладеності має свій масив; виняток посеред обчислення не псує буфери (перевірено пробою). З 1.0.0 таблиця масивів росте правильно й тоді, коли запит на понад 4 096 елементів припав на дев’ятий або дальший рівень ([звіт](TEST_REPORT.md), розділ 14.2) |
| `noiseWrap` | Одна функція на `NoiseChunk` замість нової на кожен вузол | Виклик веде до того самого методу того самого об’єкта |
| `aquiferSearch` | 12 сусідніх центрів обчислюються раз на комірку | Центри залежать лише від комірки; порядок порівнянь і правила нічиєї збережено |
| `beardifierBounds` | Спільний бокс усіх частин і з’єднань, розширений на 12 блоків | Ядро впливу ванілі має радіус 12; за межами внесок точно `0.0` |
| `blockCounts` | Масив лічильників за індексом палітри | Ті самі пари «стан — кількість»; для глобальної палітри й чужих сховищ працює ванільний код |

**Потокобезпечність.** `NoiseChunk`, водоносний шар, `Beardifier` і контекст правил поверхні належать одному чанку, і їх у кожен момент використовує один крок генерації — так само, як у ванілі. Спільними між потоками є лише `ThreadLocal`-буфери `noiseBuffers` та незмінна таблиця `jigsawJoints`. Проба запускає спільні функції шуму у 8 потоках: 4,3 млн значень без розбіжностей.

**Сумісність міксинів.** Модулі, що замінюють метод цілком, мають пріоритет 500, нижчий за стандартний. Тому ін’єктори інших модів (наприклад, YUNG’s API у `Beardifier.compute`) і власний `aquiferScratch` застосовуються поверх них.

**Не чіпали:** копії карт освітлення під час завантаження (потрібні для потоків; саме вони дають +3% алокацій, коли `blockCounts` прискорює завантаження, — [звіт](TEST_REPORT.md), розділ 13.6), кодеки та NBT, побудову дерева функцій щільності (`mapAll`) — найбільше джерело алокацій, що лишилося.

Виміри — у [звіті](TEST_REPORT.md), розділ 12. Далі — Етап 4.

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
- **Пул `double[]` у `DensityFunctions$Ap2.fillArray`** (реалізовано на Етапі 12 як `noiseBuffers`, з окремим масивом на кожен рівень рекурсії): метод рекурсивний і може взаємодіяти з кастомними модовими `DensityFunction`; відкладено без доведеної потреби після значного зниження алокацій чотирма безпечнішими модулями.
