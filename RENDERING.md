# Рендеринг VeloCore · технічні рішення Етапу 6

[Дані вимірювань](TEST_REPORT.md) · [Відтворення](BENCHMARK.md) · [Порівняння CSV](results/stage6/comparison.csv) · [JFR за цілями CSV](results/stage6/jfr-targets.csv)

## Як обрано цілі

Цілі взято з JFR-профілю Етапу 4 (`profileF`) у тій самій сцені. Етапи 3–5 залишаються ввімкненими. Кожна ціль має підтверджену вагу в профілі. Жодна з них не змінює зображення, не змінює механіки й не повторює оптимізацію Sodium, ModernFix чи FerriteCore.

| Джерело алокацій (`profileF`) | Фаза | Вага JFR | Модуль |
| --- | --- | ---: | --- |
| `CubicSampler.gaussianSampleVec3` → `Vec3.add` / `fromRGB24` / `multiply` з `getSkyColor` і `FogRenderer.setupColor` | статичне вікно 2 | ~263 МіБ із ~520 МіБ потоку рендерингу та інших клієнтських потоків | `skyColor` |
| `ShaderInstance.setDefaultUniforms`: `"Sampler" + i` (12 рядків на кожен виклик малювання) | вікна 1 і 2 | ~35–40 МіБ на вікно | `shaderSamplers` |
| `WeightedBakedModel.getQuads` → `WeightedRandom.getWeightedItem` (`ArrayList$Itr`, 2 × `Optional`, лямбда) | побудова мешів | ~1,17 ГіБ під час першого завантаження | `modelVariants` |

Небо й туман змішуються щокадру тричі: `getSkyColor` викликається з `renderSky` і з `FogRenderer.setupColor`, а туман має власне змішування. Кожен виклик робить 216 вибірок (6 × 6 × 6 квартів). Для кожної вибірки ванільний код створює від 2 до 3 об’єктів `Vec3`. JIT прибирає лише частину з них.

## skyColor

- Два клієнтські `@WrapOperation` обгортають виклик `CubicSampler.gaussianSampleVec3` тільки в `ClientLevel.getSkyColor` і `FogRenderer.setupColor`. Решта викликів `CubicSampler` і сам клас не змінюються.
- `BiomeBlendSampler` повторює ванільне ядро `{0, 1, 4, 6, 4, 1, 0}`, `Mth.floor`, `Mth.lerp`, порядок підсумовування й завершальне `scale(1 / Σw)`. Сума зберігається у примітивах. Кожна операція з плаваючою комою та сама, що у ванілі (`x + f.x · w`), тому результат збігається бітово.
- В обох місцях fetcher у межах одного виклику залежить лише від біому кварта. Для неба це `fromRGB24(skyColor)`, для туману `effects().getBrightnessDependentFogColor(fromRGB24(fogColor), b)` зі сталим `b`. Тому оригінальний fetcher викликається один раз для кожного окремого `Holder<Biome>` (за ідентичністю, до 16 ключів). Сторонні зміни всередині fetcher-а зберігаються, бо викликається саме він. У тестовому світі на 147 позиціях 127 008 ванільних викликів fetcher-а скоротилися до 876.
- Стан не зберігається між викликами: масиви мемоізації живуть лише в межах одного виклику. Тому ні кешу між кадрами, ні затримки зміни кольору, ні спільного стану між потоками немає.
- **Сумісність.** Sodium 0.6 для 1.21.1 має власні `@Redirect` саме цих двох викликів (`sky/ClientLevelMixin`, `sky/FogRendererMixin`, `FastCubicSampler`). Тому за наявності `sodium` або `embeddium` модуль не застосовується, щоб не дублювати оптимізацію й уникнути конфлікту ін’єкцій.

## shaderSamplers

- `@ModifyConstant` на межі циклу `12` у `ShaderInstance.setDefaultUniforms`. Межу циклу читають один раз перед першою ітерацією. Обробник викликає ті самі `RenderSystem.getShaderTexture(i)` і `setSampler(name, id)` у тому самому порядку зі сталими рядками `Sampler0..11` та повертає `0`, тож тіло ванільного циклу не виконується. Віртуальний виклик `setSampler` зберігається для підкласів.
- Якщо константу не знайдено (`require = 0`), ванільний цикл лишається без змін. Якщо інший мод змінив межу на значення понад 12, для зайвих індексів будується ванільне ім’я.
- **Сумісність (уточнено аудитом).** Embeddium має ту саму оптимізацію (`makeSamplerIds`), тому за наявності `embeddium` модуль не застосовується. Його також пропущено за `iris` і `oculus`: вони перехоплюють `ShaderInstance.apply`. Sodium лише кешує розташування uniform-ів у `apply`, тож з ним модуль активний і доповнює його. ImmediatelyFast не змінює `ShaderInstance`, тому пропуск за `immediatelyfast` знято після запусків `cImmFast2` і `cStackNoIris` ([COMPATIBILITY.md](COMPATIBILITY.md)).

## modelVariants

- `@Inject(HEAD, cancellable)` у `WeightedBakedModel.getQuads(..., ModelData, RenderType)` та `getRenderTypes` (перевантаження NeoForge). Варіант вибирається індексним циклом без ітератора, `Optional` і лямбди. Як і у ванілі, виконується один виклик `random.nextLong()` та обчислюється `Math.abs((int) value) % totalWeight`. Ваги віднімаються в тому самому порядку, а `null` перетворюється на ту саму порожню відповідь (`Collections.emptyList()` або `ChunkRenderTypeSet.none()`). Тому стан `RandomSource`, вибраний варіант і квади ідентичні ванільним.
- Модель викликається для кожного блока до 7 разів на кожен тип рендерингу під час побудови мешів на фонових потоках. Метод не має стану й безпечний для потоків.
- **Сумісність (виправлено аудитом).** Твердження Етапу 6 про те, що Sodium не має Mixin для `WeightedBakedModel`, було хибним. Статичний аналіз JAR виявив, що Sodium 0.8.15 (вкладений JAR) і Embeddium 1.0.15 перезаписують `getQuads` і `getRenderTypes`. Тепер модуль автоматично пропускається за наявності `sodium` або `embeddium`. ModernFix і FerriteCore цей клас не змінюють. Fabric Renderer API у складі Iris лише додає `emitBlockQuads`, а Iris однаково потребує Sodium.

## Розглянуті й відкладені варіанти

| Варіант | Причина відкладення |
| --- | --- |
| Повторне використання `float[]`, `BitSet`, `AmbientOcclusionFace` у `ModelBlockRenderer.tesselateWithAO` (~0,37 ГіБ під час завантаження) | Потребує `ThreadLocal` і захисту від повторного входу. Sodium замінює цей шлях повністю. Варто виміряти окремо. |
| `Block.shouldRenderFace` → `BlockStatePairKey` (~0,23 ГіБ під час завантаження) | Потрібна інша структура кешу оклюзії. Високий ризик зміни поведінки. |
| `ClientLevel.doAnimateTick` (лямбда `ifPresent`, ~33 МіБ на вікно) | Довелося б копіювати ванільну логіку частинок разом зі споживанням `random`. Це крихко для модів частинок. |
| `PoseStack.pushPose` на кожен блок у `SectionCompiler` | Зміна стеку трансформацій зачіпає чужі рендерери блоків. |
| Кеш `getSkyColor` між двома викликами в межах кадру | Це семантичний кеш, а модуль `skyColor` уже прибирає більшість витрат. |

## Вимкнення

`-Dvelocore.skyColor=false`, `-Dvelocore.shaderSamplers=false`, `-Dvelocore.modelVariants=false` (або `-P…=false` / `-Pstage6=false` у Gradle) відхиляють відповідні Mixin-и до завантаження цільових класів. Модулі Етапів 3–5 від цього не залежать.
