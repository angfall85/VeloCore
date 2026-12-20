# VeloCore 0.1.0-beta · матриця сумісності

**Етап 8, 19–20 грудня 2026 року.** Minecraft 1.21.1, NeoForge 21.1.268 (FML 4.0.45), Eclipse Temurin 21.0.13, Windows 11.

**Чинність для 0.1.0-beta.** Матрицю складено на JAR `0.1.0-alpha` Етапу 8. Усі 60 класів `velocore-0.1.0-beta.jar` побітово збігаються з ним: змінено лише версію, ліцензію й автора в метаданих. Тому результати нижче чинні й для `0.1.0-beta`. На випускному JAR додатково повторено встановлення й видалення на наявному світі, а в підсумковому порівнянні Етапу 9 — стек Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast і Entity Culling ([звіт](TEST_REPORT.md), розділи 9.3–9.5). Відомі обмеження — у [LIMITATIONS.md](LIMITATIONS.md).

Усі сторонні моди, шейдери, модпаки та інсталятор NeoForge завантажено з офіційних джерел (Modrinth, maven.neoforged.net, Mojang) з перевіркою SHA-512/SHA-1. Їх використано лише в ізольованих тестових каталогах (`run/bench-<id>/`, `run/server-bench-<id>/`, `work/stage8/…`). До репозиторію й JAR VeloCore вони не входять. Повний список версій і контрольних сум — у `compat-mods/manifest.csv`.

## Підсумок

| Що перевірено | Результат |
| --- | --- |
| 23 оптимізаційні моди (+ бібліотека Cloth Config), окремо та в стеках до 17 JAR | Сумісні. Конфлікти C2ME і Moonrise знайдено й усунено (автопропуск модулів) |
| 22 контентні моди (нові моби, блоки, механізми, біоми, виміри) | Сумісні. VeloCore не змінює модову генерацію світу (SURFACE-відбитки з VeloCore = без нього, 8/8) |
| Шейдери Complementary Reimagined r5.10.1 і BSL v10.1.9 через Iris | Сумісні, зображення без артефактів |
| Справжні інсталяції: офіційний інсталятор NeoForge, лаунчер-сумісний запуск клієнта, виділений сервер | 16 сценаріїв клієнт ↔ сервер з різними конфігураціями VeloCore на обох сторонах, зокрема модові виміри, пройдено; 0 помилок VeloCore |
| Генерація світу й збереження | Відповідає ванілі: SURFACE-чанки побітово, 8 прегенерованих світів по 35 721 чанку — у межах ванільної різниці між запусками |
| Тривалі стрес-тести | 8 входів у світ, 6 000 тіків сервера, 8 прегенерацій: без збоїв, без росту пам’яті |
| Додаткова користь поряд з іншими оптимізаторами | Клієнт зі стеком Sodium/Lithium/ModernFix: алокації рендер-потоку −10,4%, FPS без змін. Сервер з контентними модами: алокації −27,8%. Сервер з Lithium + ModernFix: користі немає, VeloCore не дублює їх |
| Модпак Cobblemon Official 1.8.4 (75 модів, Sinytra Connector) | Сумісний з VeloCore. Сам пак на NeoForge 21.1.268 падає через LanguageReload (і без VeloCore) |
| Модпак Better MC (BMC5) v31 (268 модів) | Не запускається на NeoForge 21.1.268 і без VeloCore (Moonlight 2.18.18, `wetland_whimsy`). VeloCore вимагає 21.1.268, тому разом їх використати неможливо |
| Інтерфейс налаштувань: 5 роздільних здатностей × масштаби GUI 1–4 і «авто», українська та англійська | 25/25 комбінацій без обрізання й перекриття після виправлення |
| Утримання пам’яті після виходу зі світу | VeloCore нічого не утримує. Останній закритий світ до відкриття наступного тримають Iris, Better Block Entities, Mekanism, Chunky і C2ME |

## Протестовані версії

### Оптимізаційні моди

| Мод | Версія | Сторона | Модулі VeloCore, що пропускаються | Результат |
| --- | --- | --- | --- | --- |
| Sodium | 0.8.15 | клієнт | `sectionPositions`, `skyColor`, `modelVariants` | ✅ |
| Iris | 1.8.14-beta.1 | клієнт | + `shaderSamplers` | ✅ |
| Embeddium | 1.0.15 | клієнт | `sectionPositions`, `skyColor`, `shaderSamplers`, `modelVariants` | ✅ |
| Lithium | 0.15.4 | обидві | `chunkPacking`, `brainTick`, `poiScan`, `blockCollision` | ✅ |
| FerriteCore | 7.0.3 | обидві | — | ✅ |
| ModernFix | 5.28.0 | обидві | `surfaceContext`, `climateLookup` | ✅ |
| ImmediatelyFast | 1.6.15 | клієнт | — | ✅ |
| Entity Culling | 1.12.3 | клієнт | — | ✅ |
| More Culling | 1.0.11 (+ Cloth Config 15.0.166) | клієнт | — | ✅ |
| Sodium Extra | 0.9.7 | клієнт | — (`shaderSamplers` лишається активним поряд з його `ModifyExpressionValue`) | ✅ |
| BadOptimizations | 3.0.1 | клієнт | — | ✅ |
| Dynamic FPS | 3.11.4 | клієнт | — | ✅ |
| Better Block Entities | 1.3.4 | клієнт | — | ✅ |
| Distant Horizons | 3.4.1 | обидві | — | ✅ |
| C2ME | 0.4.0-alpha.0.124 | обидві | `surfaceContext`, `aquiferScratch` (**нове**) | ✅ після виправлення |
| Moonrise | 0.1.0-beta.15 | обидві | `blockCollision` (**нове**) | ✅ після виправлення |
| Noisium | 2.3.0 | обидві | — | ✅ |
| zFastNoise | 1.0.13 | обидві | — | ✅ |
| ScalableLux | 0.1.0.1 | обидві | — | ✅ |
| ServerCore | 1.5.19 | сервер | — | ✅ |
| AI Improvements | 0.5.3 | обидві | — | ✅ |
| Alternate Current | 1.9.0 | сервер | — | ✅ |
| Chunky | 1.4.23 | сервер | — | ✅ |

Embeddium, Oculus і Sodium взаємно несумісні між собою (за їхніми власними оголошеннями), тому перевірялися в різних групах. Так само Moonrise несумісний з C2ME, а zFastNoise — з Moonrise.

### Контентні моди

Create 6.0.10, Biomes O’ Plenty 21.1.0.14 (+ GlitchCore 2.1.0.2, TerraBlender 4.1.0.8), Terralith 2.6.2 (+ Lithostitched 1.8.1), Deeper Darker 1.4.1, The Aether 1.5.10, Naturalist 2.0.7, Mekanism 10.7.19.85, Quark 4.1-490 (+ Zeta 1.1-41), Guard Villagers 2.4.14, Creeper Overhaul 4.0.6 (+ Resourceful Lib 3.0.12, Resourceful Config 3.0.11), YUNG’s Better Dungeons 5.1.4 (+ YUNG’s API 5.1.9), JEI 19.76.1.484 (+ Mezz Config 0.7.5), GeckoLib 4.9.6, owo-lib 0.12.15.6-beta.1. Разом 22 JAR, усі одночасно в одному профілі. Результат: ✅.

### Шейдери та модпаки

| Назва | Версія | Результат |
| --- | --- | --- |
| Complementary Reimagined | r5.10.1 | ✅ (Iris + Sodium, dev і справжній клієнт) |
| BSL Shaders | v10.1.9 | ✅ (Iris + Sodium + Sodium Extra + More Culling, українська мова) |
| Cobblemon Official [NeoForge] | 1.8.4 | ✅ з VeloCore (без LanguageReload, див. нижче) |
| Better MC [NeoForge] BMC5 | v31 | ⛔ не стартує на NeoForge 21.1.268 незалежно від VeloCore |

## Метод

1. **Статичний аналіз.** `tools/MixinScan.java` (ASM) читає всі конфігурації Mixin кожного JAR, зокрема вкладені (jar-in-jar), і записує ціль, тип ін’єкції, метод і точку `@At`. Перетини з цілями VeloCore зведено для всіх 46 JAR, а також для повних модпаків (BMC5 — 268 модів, Cobblemon — 75).
2. **Рішення.** Якщо інший мод перезаписує або перенаправляє той самий код чи вже містить ту саму оптимізацію, VeloCore пропускає свій модуль (`ModuleSelector`). Якщо мод змінює лише сусідній код, модуль лишається активним.
3. **Dev-прогони.** Для кожної комбінації — новий профіль (`-PcompatMods=…`) на неперекомпільованій грі. Кожен клієнтський прогін: новий світ і повторне відкриття, перебудова всіх секцій, 8 чанків із SHA-256 `fresh == reload`, 8 чанків етапу SURFACE, самоперевірка `MixinAudit`, перевірка утримання закритих світів. Серверний: 100 + 600 тіків стрес-сцени, ванільні механіки, проби колізій і даних.
4. **Справжні інсталяції.** Офіційний інсталятор NeoForge 21.1.268 (SHA-256/SHA-1 звірено з maven) створив сервер і клієнтський каталог лаунчера. Клієнт запускається так само, як офіційний лаунчер: аргументи й бібліотеки з JSON версій, офлайн-акаунт. До клієнта додається тестовий JAR (`benchJar`), який без системних властивостей нічого не робить, а з `-Dvelocore.connectProbe` підключається до сервера, обходить 4 точки світу (нові чанки) і модові виміри, робить знімки та коректно від’єднується. Після кожного сценарію сервер зупиняється, а збережений світ відкривається ще раз.

## Знайдені конфлікти та виправлення (Етап 8)

| Мод | Що він робить з кодом VeloCore | Виправлення |
| --- | --- | --- |
| C2ME | `opts-allocs` перезаписує `SurfaceRules$Context.updateY`, `opts-worldgen-vanilla` — `Aquifer$NoiseBasedAquifer.computeSubstance` власними версіями без алокацій | `surfaceContext` і `aquiferScratch` пропускаються за `c2me`. `climateLookup` лишається: C2ME лише обгортає `Climate$ParameterList.findValueIndex`, свіжі SURFACE-чанки з C2ME = ванільні (8/8) |
| Moonrise | `collisions.LevelMixin` додає в `Level` власні `noCollision`, `findSupportingBlock`, `collidesWithSuffocatingBlock`, тож стандартні методи `CollisionGetter`, які пришвидшує VeloCore, для світу більше не викликаються. Це дублювання оптимізації | `blockCollision` пропускається за `moonrise`. `chunkPacking` і `poiScan` лишаються: Moonrise змінює `PalettedContainer.get/getAndSet` і пошуки `PoiManager.find*`, але не `pack` і не `getInChunk` |
| Інтерфейс налаштувань | Довга назва C2ME у стані «Сумісність: …» не вміщалася в рядок (-19 px), а текст «Вимкнеться після перезапуску» — на GUI 342×256 (-42 px) | Компактна назва (ідентифікатор мода) і дворядкове розміщення рядка; перевірка в 25 комбінаціях розміру й масштабу |

Зміна списків конфліктів змінює коментарі в `config/velocore-startup.toml`, тому NeoForge один раз перепише наявний файл користувача, зберігши копію `.bak`. Значення налаштувань не змінюються.

Сумісні без змін (перевірено статично й запуском):

- BadOptimizations кешує колір неба в `ClientLevel.getSkyColor` (`@Inject` HEAD/RETURN), але не змінює `FogRenderer.setupColor`. Це доповнює `skyColor` VeloCore (точний дешевший шлях обчислення при промаху кешу).
- Sodium Extra додає `@ModifyExpressionValue` у `ShaderInstance.setDefaultUniforms` поряд з `@ModifyConstant` модуля `shaderSamplers`. Модуль лишився активним, аудит підтвердив підключення.
- Entity Culling, More Culling, Better Block Entities, ScalableLux мають `@Inject` в інші методи `LevelRenderer`/`ClientLevel`/`WeightedBakedModel`.
- Quark/Biolith, Lithostitched, Create, Distant Horizons змінюють ті самі класи, але інші методи.
- У повних модпаках усі перетини на рівні методів припадають на моди, з якими VeloCore вже пропускає модуль (Sodium, Lithium, ModernFix, Iris), або на `@Inject`-сумісні зміни (BadOptimizations `getSkyColor`, FancyMenu `setLevel`). На рівні класу — лише `wetland_whimsy` у `Climate$RTree`.

### Попередній аудит (Етап 7)

| Модуль VeloCore | Що роблять інші моди з тим самим кодом | Рішення |
| --- | --- | --- |
| `sectionPositions` (`LevelRenderer`) | Sodium та Embeddium замінюють рендерер секцій | Пропуск за `sodium`, `embeddium` |
| `skyColor` (`ClientLevel.getSkyColor`, `FogRenderer.setupColor`) | Sodium та Embeddium мають `@Redirect` на `CubicSampler.gaussianSampleVec3` у `setupColor`. Iris додає лише `@Inject` | Пропуск за `sodium`, `embeddium` |
| `shaderSamplers` (`ShaderInstance.setDefaultUniforms`) | Embeddium робить ту саму оптимізацію. Iris додає `@Inject` у `apply` | Пропуск за `embeddium`, `iris`, `oculus` |
| `modelVariants` (`WeightedBakedModel`) | Sodium та Embeddium перезаписують `getQuads`/`getRenderTypes` | Пропуск за `sodium`, `embeddium` |
| `chunkPacking` (`PalettedContainer.pack`) | Lithium перезаписує `pack` | Пропуск за `lithium` |
| `surfaceContext` (`SurfaceRules$Context.updateY`) | ModernFix перезаписує `updateY` | Пропуск за `modernfix` (+ `c2me`) |
| `climateLookup` (`Climate$RTree`) | ModernFix перезаписує `Climate.RTree.create` | Пропуск за `modernfix` |
| `aquiferScratch` | — | Пропуск за `c2me` (Етап 8) |
| `brainTick` | Lithium перезаписує `startEachNonRunningBehavior`, `GateBehavior.tickOrStop` | Пропуск за `lithium` |
| `poiScan` (`PoiManager.getInChunk`) | Lithium перезаписує `getInChunk` | Пропуск за `lithium` |
| `blockCollision` | Lithium додає власний `noCollision` | Пропуск за `lithium` (+ `moonrise`) |

Кожне рішення записується в журнал (`[VeloCore] <Mixin> -> <ціль>: skipped: mod '<id>' is installed`), потрапляє у звіт аудиту й показується на екрані налаштувань як «Сумісність: \<мод\>».

## Прогони в середовищі розробки

Кожен прогін — новий профіль на неперекомпільованій грі (`-PcompatMods`). Усі нижче пройшли самоперевірку `MixinAudit` на першому й повторному вході, а 8 повністю згенерованих чанків мають однаковий SHA-256 до й після збереження (`allChunksVerified`).

### Клієнт

| Прогін | Моди | Активні модулі | FPS | SURFACE = ваніла | Останній закритий світ утримує |
| --- | --- | --- | --- | --- | --- |
| `s8bo1` | BadOptimizations, More Culling, Cloth Config, Entity Culling, ImmediatelyFast; українська мова | 11 з 11 | 140 | 8/8 | — |
| `s8opt1`–`s8opt8` | 17 модів: Sodium, Sodium Extra, Cloth Config, Entity Culling, More Culling, ImmediatelyFast, BadOptimizations, Better Block Entities, ModernFix, FerriteCore, Lithium, ScalableLux, C2ME, Noisium, zFastNoise, AI Improvements, Alternate Current | 1 (`shaderSamplers`) | 1 637–1 757 | 8/8 (див. «Гонка C2ME») | Better Block Entities |
| `s8iris1`, `s8iris3` | Sodium, Iris, Entity Culling, ImmediatelyFast, ModernFix, FerriteCore, Lithium + Complementary Reimagined | 1 (`aquiferScratch`) | 208 | 8/8 | Iris |
| `s8iris2`, `s8iris4` | Sodium, Iris, Sodium Extra, Cloth Config, More Culling + BSL; українська мова | 7 | 242 | 8/8 | Iris |
| `s8iris5` | Sodium, Iris, Entity Culling, ImmediatelyFast + Complementary Reimagined | 7 | 202 | 8/8 | Iris |
| `s8emb1`, `s8emb2` | Embeddium, Entity Culling, ImmediatelyFast, ModernFix, FerriteCore, Lithium, BadOptimizations | 1 (`aquiferScratch`) | 1 758–1 767 | 8/8 | `s8emb1`: світ утримано без знімка купи (до нової перевірки); `s8emb2`: нічого |
| `s8moon1` | Moonrise, Sodium, Lithium, FerriteCore, ModernFix | 2 | 1 916 | 8/8 | — |
| `s8moon2r` | Moonrise, Sodium | 7 (`blockCollision` — «Сумісність: moonrise») | 1 906 | 8/8 | — |
| `s8c2me1`, `s8c2me3` | C2ME | 9 | 137–141 | 8/8 (у `s8c2me3` 5 чанків C2ME змінював під час читання, біоми ванільні) | `s8c2me1`: нічого; `s8c2me3`: C2ME (інтегрований сервер) |
| `s8dh1` | Distant Horizons, Sodium | 8 | 333 | 8/8 | — |
| `s8dyn1`–`s8dyn3` | Dynamic FPS, Sodium, Chunky | 8 | 1 792–1 908 | 8/8 | Chunky (інтегрований сервер) |
| `s8cont1`, `s8cont2` | 22 контентні моди | 11 | 101–103 | модова генерація; = `s8cont1off` 8/8 | Mekanism |
| `s8cont1off` | 22 контентні моди, VeloCore вимкнено файлом | 0 | 103 | — | так само (без VeloCore) |
| `s8long1r` | без інших модів, 8 входів × 45 с | 11 | 133 | 8/8 | нічого за 8 входів |
| `s8long2r` | Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling; 8 входів × 45 с | 2 | 1 807 | 8/8 | нічого за 8 входів |
| `s8long3` | без інших модів, VeloCore вимкнено файлом; 8 входів × 45 с (контроль) | 0 | — | 8/8 | нічого за 8 входів |
| `s8abA*r`, `s8abB*r` | Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling (ABBA, див. «Додаткова користь») | 2 / 0 | 1 892–1 894 | 8/8 | — |

Екран налаштувань у справжньому меню перевірено в `s8opt3` (5 роздільних здатностей × масштаби GUI 1–4 і «авто», українська та англійська, 25 комбінацій) і в `s8cont1`/`s8cont2` (22 контентні моди). Зображення з шейдерами перевірено за скріншотами прогонів `s8iris*` і справжнього клієнта (`p8`): тіні, вода, небо й туман без артефактів. Поряд з Iris і Sodium усі 4 модулі рендерингу VeloCore пропускаються, тож на зображення вони не впливають. Активні лише модулі генерації й тіків.

### Виділений сервер

Стрес-сцена: 100 тіків прогріву + 600 (або 6 000) виміряних тіків, 164 моби, 96 печей, годинник з поршнями, сортування в скрині. Проби `collisionProbe` і `dataProbe` порівнюють код з дослівною копією ванільного.

| Прогін | Моди | Активні модулі | MSPT | Механіки | Відмінності проб від ванілі |
| --- | --- | --- | --- | --- | --- |
| `s8srvplain1` | — | 7 з 7 | 8,37 | 296 предметів, 96 злитків, 164 моби, 199 перемикань | 0 |
| `s8srvopt1` | Lithium, FerriteCore, ModernFix, C2ME, ServerCore, Noisium, zFastNoise, ScalableLux, AI Improvements, Alternate Current, Chunky | 0 з 7 | 7,58 | ті самі (200 перемикань) | Lithium: `noCollision` 988, `pack` 8 112 |
| `s8srvcore1` | ServerCore | 7 з 7 | 5,03 | ті самі | 0 |
| `s8srvcore2` | ServerCore, Lithium, FerriteCore, ModernFix | 1 з 7 | 4,21 | ті самі | Lithium: 988 / 8 112 |
| `s8srvmoon1` | Moonrise, Lithium, FerriteCore, ModernFix | 1 з 7 | 8,69 | ті самі | Moonrise: 5 453; Lithium: `pack` 8 112 |
| `s8srvmoon2r` | Moonrise | 6 з 7 (`blockCollision` — «Сумісність: moonrise») | 7,23 | ті самі | Moonrise: 5 455 у колізіях; `pack` і `getInChunk` 0 |
| `s8srvcont1` / `s8srvcont1off` | 22 контентні моди, VeloCore увімк. / вимк. | 7 / 0 | 9,58 / 10,74 | ті самі | 0 / 0 |
| `s8srvlong1` / `s8srvlong2r`, `s8srvlong3` | — , 6 000 тіків, увімк. / вимк. | 7 / 0 | 4,65 / 8,80, 10,59 | 2 304 предмети, 960 злитків, 2 000 / 1 999 перемикань | 0 / 0 |

Відмінності проб належать коду інших модів, а не VeloCore: модуль, чий код вони перевіряють, у цих прогонах пропущено. Gradle зупинив би збірку, якби відмінність була в активному модулі.

- Lithium: `noCollision` відрізняється від ванілі лише для вироджених боксів товщиною ~10⁻⁸ блока; `pack` повертає список палітри типу `Arrays$ArrayList` замість `ArrayList` (вміст однаковий).
- Moonrise: власні `noCollision` (2 438), `findSupportingBlock` (2 533) і `collidesWithSuffocatingBlock` (484) відрізняються від ванілі на межових боксах (на ~10⁻⁷ блока від грані). Приклад: для зомбі у боксі завтовшки 10⁻⁸ Moonrise знаходить опорний блок, ваніла — ні. Тому VeloCore і не накладає свій `blockCollision` поверх Moonrise. `chunkPacking` і `poiScan` поряд з Moonrise дають 0 відмінностей.

Абсолютний MSPT окремих прогонів не можна порівнювати між собою. На гібридному процесорі ноутбука (Intel i5-12450HX, 4 P- і 4 E-ядра) той самий сценарій дає 4–9 мс залежно від того, на якому ядрі опиниться серверний потік і в якому стані енергоменеджмент. `s8srvlong1` до того ж ішов паралельно з `RegionCompare`. Для оцінки користі використано лише серії ABBA, виконані підряд (див. нижче).

## Справжні інсталяції: клієнт ↔ виділений сервер

Сервер створено офіційним інсталятором NeoForge 21.1.268, клієнт запускається так само, як офіційний лаунчер. Кожен сценарій — новий каталог `work/stage8/prod/<назва>/`. Клієнт підключається, обходить 4 точки світу (нові чанки, щонайменше 300 завантажених чанків на точці), робить знімки й від’єднується. Сервер зупиняється, а збережений світ запускається ще раз.

| Сценарій | Сервер | Клієнт | Результат |
| --- | --- | --- | --- |
| `p1b` | VeloCore, типова конфігурація (7 з 7) | VeloCore, типова (11 з 11) | ✅ |
| `p2` | VeloCore | без VeloCore | ✅ вхід, гра, від’єднання |
| `p3` | без VeloCore | VeloCore | ✅ |
| `p4` | VeloCore, усе вимкнено | VeloCore, усе вимкнено | ✅ |
| `p5` | VeloCore вимкнено | VeloCore увімкнено | ✅ |
| `p6` | VeloCore увімкнено | VeloCore вимкнено | ✅ |
| `p7` | + Lithium, FerriteCore, ModernFix, C2ME, Noisium, ScalableLux, Alternate Current, AI Improvements (0 з 7) | + 11 клієнтських оптимізаторів (2 з 11) | ✅ |
| `p8` | VeloCore | + Sodium, Iris, Complementary Reimagined (7 з 11) | ✅ зображення коректне |
| `p9` / `p10` | 22 контентні моди, VeloCore увімк. / вимк. | те саме | ✅ / ✅ |
| `p11` | стрес-сцена на справжньому сервері, VeloCore | — | ✅ MSPT 13,6, механіки й проби як у dev |
| `p12` | те саме + оптимізаційний стек | — | ✅ MSPT 9,40, лише відомі відмінності Lithium |
| `p14b` | Cobblemon Official 1.8.4 + VeloCore (3 з 7) | той самий пак + VeloCore (3 з 11), без LanguageReload | ✅ |
| `p15` | 22 контентні моди + VeloCore (7 з 7) | те саме (11 з 11); крім 4 точок звичайного світу — Незер, Енд, `aether:the_aether`, `deeperdarker:otherside` | ✅ 8 місць, 300–526 чанків на кожному, виміри відображаються коректно |
| `p16` | Moonrise + VeloCore (6 з 7, `blockCollision` — «Сумісність: moonrise») | Moonrise, Sodium + VeloCore (7 з 11) | ✅ |
| `p17` | Cobblemon Official 1.8.4 + VeloCore (3 з 7) | той самий пак (3 з 11) без LanguageReload; + Незер і Енд | ✅ 6 місць |

У всіх сценаріях 0 рядків помилок від VeloCore у журналах клієнта й сервера. Сторонні повідомлення: C2ME на сервері пише про власні клієнтські модулі; у Cobblemon-паку — перший вхід гравця без старих файлів даних Cobblemon, хибна назва блока `minecraft:dirt_block` у процесорі структури одного з модів, невідомі ключі конфігурації JEI, відсутні текстури FancyMenu.

## Генерація світу й збереження

**SURFACE-чанки.** Чанк, згенерований лише до етапу `surface`, детермінований. З VeloCore він збігається з ванільним еталоном у всіх прогонах без модів, що змінюють генерацію. З контентними модами (Biomes O’ Plenty, Terralith тощо) відбитки інші, ніж у ванілі, але однакові з VeloCore і без нього (`s8cont1` = `s8cont1off`, 8/8 разом з біомами). Отже, VeloCore не змінює модову генерацію.

**Гонка C2ME.** У прогонах з C2ME (`s8opt2`, `s8opt6`, `s8opt7r`, `s8c2me2r`) окремі SURFACE-чанки інколи не збігалися з еталоном. Причина не в VeloCore: C2ME у фоновому потоці догенеровує той самий proto-чанк до `carvers`, поки проба обчислює відбиток. Статус змінюється лише наприкінці кроку. Доказ з `s8opt7r`: відбиток чанка `(-400, -400)`, обчислений першим, дорівнює ванільному, а статус одразу після цього вже `carvers`. У чанку `(-448, -400)` блоки ще ванільні, а `OCEAN_FLOOR_WG`, прочитана пізніше, вже змінена печерами. В усіх цих прогонах модулі генерації VeloCore були пропущені (Lithium, ModernFix, C2ME), тож працював лише ванільний і сторонній код. Проба тепер обчислює відбиток двічі й читає статус до й після (`stable`). Для догенерованих або нестабільних чанків вона порівнює лише біоми, які фіксує етап `biomes`. Повторний прогін з тим самим стеком 17 модів (`s8opt8`) це підтвердив: 4 з 8 чанків C2ME змінював під час читання (`stable` = false), 4 стабільні збіглися з ванільним еталоном побітово, біоми всіх 8 — ванільні. На повторному вході C2ME довів усі 8 чанків до `carvers` з незмінними біомами.

**Повні світи (стрес-тест прегенерації).** 8 виділених серверів з Chunky, радіус 1 500 блоків (35 721 повний чанк, 44 521 чанк у файлах), сид 2101202601, порядок ABBA. `tools/RegionCompare.java` порівняв усі `.mca` за станами блоків, біомами й блоковими сутностями.

| Пара | Відмінних блоків | Відмінних біомів | Статуси |
| --- | --- | --- | --- |
| ваніла: вимк. `g3` проти вимк. `g2` (база) | 0,2194% | 0 чанків | однакові |
| ваніла: увімк. `g1` проти вимк. `g2` | 0,2252% | 0 | однакові |
| ваніла: увімк. `g4` проти вимк. `g3` | 0,2201% | 1 чанк, 1 кварта | однакові |
| ваніла: увімк. `g4` проти увімк. `g1` | 0,2222% | 1 чанк, 1 кварта | однакові |
| стек: вимк. `g7` проти вимк. `g6` (база) | 0,2207% | 0 | однакові |
| стек: увімк. `g5` проти вимк. `g6` | 0,2215% | 0 | однакові |
| стек: увімк. `g8` проти увімк. `g5` | 0,2268% | 0 | однакові |

«Стек» — Lithium, FerriteCore, ModernFix (з VeloCore активний лише `aquiferScratch`). Повністю декоровані чанки ванільної гри відрізняються між будь-якими двома запусками приблизно на 0,22% блоків (скалк, руди, мох, ліани, дерева на межах чанків), бо порядок декорування залежить від потоків. Пари з VeloCore лежать у тій самій смузі, що й база «вимк./вимк.». Найчастіші заміни однакові в усіх парах.

Єдина біомна відмінність — кварта (316, -16, -280) у світі `g4`: `plains` замість `river`. Проба `-PbiomeTie` (`s8tie1r`, VeloCore вимкнено) показала, що це точна нічия ванільного пошуку: `river` і `plains` мають однакову відстань `fitness` = 194 481 (наступний біом — 585 106). `Climate.RTree.search` у такому разі залишає результат попереднього пошуку в цьому потоці, тож вибір залежить від порядку генерації. Модуль `climateLookup` зберігає ту саму сувору умову порівняння, а `g1` з VeloCore збігся з обома ванільними світами.

**Збереження.** У кожному прогоні 8 повних чанків мають однаковий SHA-256 до й після збереження. У кожному сценарії справжньої інсталяції й прегенерації сервер зупинявся, а збережений світ запускався повторно без помилок.

## Пам’ять, стабільність і багатопотоковість

**Закриті світи.** Gradle вимагає, щоб після кадрових `System.gc()` світи попередніх входів були недосяжні. Якщо досяжний лише останній закритий світ, `tools/HeapPath.java` шукає власника в знімку купи. У жодному шляху немає класів VeloCore. Знайдені власники:

| Мод | Шлях утримання |
| --- | --- |
| Iris 1.8.14 | `static Iris.pipelineManager` → `IrisRenderingPipeline.customUniforms` → лямбда `WorldInfoUniforms` → `ClientLevel` |
| Better Block Entities 1.3.4 | `static GlobalScope.altRenderDispatcher` → `AltRenderDispatcher.level` |
| Mekanism 10.7.19 | `static Mekanism.playerState` → `PlayerState.world` |
| Chunky 1.4.23 | слухач `EventBus` → `ChunkyNeoForge` → `Chunky` → `NeoForgeServer.server` → `IntegratedServer` |
| C2ME 0.4.0-alpha.0.124 | `static ThreadInstrumentation.threadStateMap` → завершений потік сервера → лямбда `MinecraftServer` → `IntegratedServer` (`s8c2me3`; у `s8c2me1` нічого не утримано) |

Усі вони тримають лише останній світ і відпускають його під час відкриття наступного. Без VeloCore (`s8cont1off`) утримання таке саме.

**Тривалі прогони.**

- `s8long1r`: 8 входів у світ по 45 с без інших модів. Old Gen після кожного входу 468–568 МіБ без тренду. Після примусового GC утримується 0 посилань.
- `s8long2r`: те саме з Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast і Entity Culling. Old Gen після входів 2–8: 405–497 МіБ без тренду, після примусового GC — 0 утриманих посилань.
- Пряма пам’ять росте на ~8 МіБ з кожним відкриттям світу: 11 → 67 МіБ за 8 входів і з VeloCore (`s8long1r`), і без нього (`s8long3`: 11,1 → 67,2 МіБ, Old Gen 472–549 МіБ). Це прямі арени Netty (`PooledByteBufAllocator`), кількість яких обмежена.
- `s8srvlong1` (увімк.), `s8srvlong2r` і `s8srvlong3` (вимк.): 6 000 тіків стрес-сцени (5 хв гри). Мінімум купи після GC за чвертями прогону: 217/213/213/213 МіБ з VeloCore, 208/209/213/210 і 214/207/217/207 МіБ без нього, тобто росту немає. Механіки масштабуються з довжиною прогону (2 304 предмети, 960 злитків), проби — 0 відмінностей. Алокації серверного потоку за 6 000 тіків: 8 166 МіБ з VeloCore проти 11 911 і 11 976 МіБ без нього (−31,6%; на Етапі 5 було −29,4%). Алокації, на відміну від MSPT, не залежать від стану процесора.
- Прегенерація 35 721 чанка на кожному з 8 серверів: без збоїв і без помилок VeloCore, повторний запуск збереженого світу без помилок. Мінімум купи після GC в останній третині прогону: 532 і 562 МіБ (ваніла з VeloCore), 564 і 539 МіБ (без нього), 472 і 409 МіБ (стек з VeloCore), 438 і 462 МіБ (без нього). Різниці, яка вказувала б на витік, немає. Єдине попередження в журналах — `WmiQueryHandler` бібліотеки OSHI (лічильник файлу підкачки Windows).

**Багатопотоковість.** Генерація чанків у NeoForge йде паралельно в пулі робочих потоків. Модулі генерації VeloCore не мають спільного змінного стану. Робочі буфери лежать у `ThreadLocal` (`ChunkPackScratch`, `ClimateBounds`) або в об’єктах одного чанка (водоносний шар, контекст правил поверхні). Межі вузлів `Climate.RTree` записуються один раз у конструкторі й далі лише читаються. Під час прегенерації (12 логічних процесорів, 35 721 чанк × 8 серверів) немає жодної помилки чи винятку, а відмінності світів не більші, ніж у ванілі між двома запусками.

## Додаткова користь VeloCore поряд з іншими оптимізаторами

Серії ABBA виконано підряд на тому самому комп’ютері (Intel i5-12450HX, 16 ГБ, Windows 11). A — типова конфігурація VeloCore, B — той самий набір модів з `tests/config/all-off.toml` (усі модулі вимкнено файлом). Кожен прогін — новий профіль і новий світ.

**Клієнт: Sodium, Lithium, FerriteCore, ModernFix, ImmediatelyFast, Entity Culling (4 + 4 прогони, `s8abA*`, `s8abB*`).** Поряд з цим стеком VeloCore лишає активними лише `aquiferScratch` і `shaderSamplers`, решту 9 модулів пропускає як дублювання.

| Показник | A (VeloCore) | B (вимкнено) | Різниця |
| --- | --- | --- | --- |
| Алокації потоку рендерингу за 45 с | 2 404 МіБ | 2 683 МіБ | **−10,4%** (усі 4 A нижчі за всі 4 B) |
| Усі алокації JVM за 45 с | 3 318 МіБ | 3 592 МіБ | **−7,6%** |
| Алокації рендерингу під час повної перебудови секцій | 62,8 МіБ | 67,6 МіБ | **−7,1%** (без перетину) |
| Повна перебудова секцій | 172,6 мс | 178,9 мс | −3,5% (у межах розкиду B) |
| Час GC | 64,0 мс | 68,8 мс | −6,9% (у межах шуму) |
| FPS (середнє / медіана) | 1 876 / 1 891 | 1 894 / 1 893 | без змін: медіани відрізняються на 0,1%, середнє A знижує один прогін (1 828) |
| 1% найгірших кадрів | 597 FPS | 608 FPS | −1,8%, менше двох стандартних похибок (розкид усередині груп 6–10 FPS) |
| Генерація чанка, завантаження світу | 327,6 мс; 6 216 мс | 328,3 мс; 6 150 мс | −0,2%; +1,1% (у межах розкиду: B 6 016–6 286 мс) |

**Виділений сервер: Lithium, FerriteCore, ModernFix (2 + 2, `s8sab*`).** Активний лише `aquiferScratch`, решта 6 модулів пропускається. MSPT 8,38 проти 8,58 мс (−2,3%, у межах шуму), алокації серверного потоку −0,2%. Ця комбінація не дає вимірюваної додаткової користі, і VeloCore не дублює оптимізації цих модів.

**Виділений сервер: 22 контентні моди (2 + 2, `s8sc*`).** Активні всі 7 серверних модулів. Алокації серверного потоку **1 042 проти 1 442 МіБ (−27,8%)**, час GC 18,5 проти 64,5 мс, MSPT 9,89 проти 10,07 мс (−1,7%, у межах шуму), p99 тіку 16,0 проти 16,2 мс. Механіки однакові: 296 предметів, 96 злитків, 199 перемикань, 164 живі моби; моби, що зрушили з місця, — 163–164 (так само коливається й без VeloCore, напр. `s8srvcont1off`).

**Прегенерація (Chunky, 35 721 чанк, 1 + 1 + 1 + 1).** Ваніла з VeloCore: 496 і 451 с, без нього — 581 і 471 с (середнє −10%, але два прогони без VeloCore відрізняються між собою на 23%, тож висновок про прискорення не робиться). Стек Lithium + FerriteCore + ModernFix: 381 і 361 с з VeloCore, 371 і 361 с без нього (+1,3%, у межах шуму). Пам’ять і результат генерації однакові.

Висновок: поряд з повним стеком Sodium/Lithium/ModernFix VeloCore додає помітне зменшення алокацій на клієнті (`shaderSamplers`) без зміни FPS. На сервері з Lithium і ModernFix додаткової користі немає, бо ці моди вже містять ті самі оптимізації, і VeloCore свідомо їх не дублює. Без Lithium, зокрема в збірках з контентними модами, серверні модули зменшують алокації серверного потоку на чверть.

## Проблеми сторонніх модів (не VeloCore)

| Що | Деталі |
| --- | --- |
| Cobblemon Official 1.8.4 | Клієнт падає з NPE у LanguageReload (`separateTranslations` = null під час `ClientboundUpdateRecipesPacket`). Так само без VeloCore (`p14x`). Без LanguageReload пак працює з VeloCore (`p14b`) |
| Better MC BMC5 v31 | Не запускається на NeoForge 21.1.268 і без VeloCore: критична помилка ін’єкції `PoiMixin` у Moonlight 2.18.18. Після вилучення Moonlight і 5 залежних модів — клієнтські моди на сервері (BetterGrassify, distraction_free_recipes), потім дубльований реєстр `DecoratedPotPattern` у `wetland_whimsy`. Найновіша версія Moonlight на Modrinth — 3.9.6 (не тестувалася) |
| More Culling 1.0.11 | Оголошує `minecraft [1.21,1.21.1)`, тобто формально не 1.21.1, але завантажується й працює |
| C2ME | Може догенерувати proto-чанк, поки інший код його читає (див. «Гонка C2ME»). На виділеному сервері попереджає про власні клієнтські модулі |
| Moonrise, Lithium | Власні реалізації колізій відрізняються від ванілі на межових боксах (див. таблицю сервера). Це їхня поведінка, не наслідок VeloCore |
| Ваніла 1.21.1 | Точні нічиї в пошуку біома (`Climate.RTree`) і порядок декорування роблять повні світи з одним сидом трохи різними між запусками |

## Як повторити

```powershell
.\dev.bat runClient -Pbench=<id> -PcompatMods=sodium,iris -PshaderPack=ComplementaryReimagined_r5.10.1.zip -PvanillaSurface=true
.\dev.bat runServer -PserverBench=<id> -PcompatMods=moonrise-opt
.\dev.bat runServer -PserverBench=<id> -PserverBenchTicks=6000
.\dev.bat runServer -PserverBench=<id> -PbiomeTie=316,-16,-280 -PconfigFile=tests/config/all-off.toml -PexpectDisabled=chunkPacking,surfaceContext,aquiferScratch,climateLookup,brainTick,poiScan,blockCollision
.\dev.bat benchJar -Pbench=<id>
java tools/RegionCompare.java <світ-A>\region <світ-B>\region
```

Ідентифікатори модів для `-PcompatMods` — колонка `Slug` у `compat-mods/manifest.csv`. Сценарії справжніх інсталяцій (інсталятор NeoForge, лаунчер-сумісний запуск, `connectProbe`) і прегенерації описано в [BENCHMARK.md](BENCHMARK.md). Сирі результати — у `results/stage8/`.
