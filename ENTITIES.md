# VeloCore · Етап 5 (сутності та ігрові тіки)

Цей документ описує профілювання серверних тіків, реалізовані оптимізації Етапу 5, свідомо відхилені ідеї та сумісність із Lithium й іншими оптимізаційними модами.

> **Аудит від 19 грудня 2026 року.** У прогонах Етапів 5 і 6 `BlockCollisionsMixin` не застосовувався: `@Shadow endOfData` посилався на метод, успадкований з `AbstractIterator`. Тому цифри Етапу 5 для `BlockCollisions` відображають лише ефект `CollisionGetterMixin`. Під час аудиту Mixin виправлено й перевірено на рівність з ваніллю. Також переписано `brainTick`, щоб точно зберігати ванільну семантику під час зміни `Activity` в межах тіку. Нові вимірювання — у [TEST_REPORT.md](TEST_REPORT.md).

## Методологія та базове JFR-профілювання

Для об’єктивної оцінки навантаження на `Server thread` створено окремий сценарій виділеного сервера (`ServerTickBenchmark`, не входить до фінального JAR):
- **164 активних моби:** 48 жителів (`Villager` із `Brain`, сенсорами POI та робочими станціями `Composter`/`Barrel`), 24 корови, 24 вівці, 32 зомбі, 32 скелети, 4 залізні големи;
- **64 воронки:** 4 ланцюжки по 16 воронок між скринями-джерелами та скринями-приймачами;
- **32 активні печі**, що плавлять сире залізо на вугіллі;
- **120 предметів (`ItemEntity`)** 20 різних типів (навантаження на `ItemEntity.tick`, пошук об’єднання та колізії);
- **16 поршнів** із редстоун-годинником на 2 зустрічних обсерверах.

Базовий JFR-профіль (`srvBaseJfr` і парний `srvOffJfr`) показав три головні джерела навантаження й алокацій на `Server thread`:
1. **ШІ на основі `Brain` та `GateBehavior`** (`436,9 МіБ` у `srvOffJfr`, зокрема `Brain.startEachNonRunningBehavior` — `121,3 МіБ`, `GateBehavior.tickOrStop` — `64,7 МіБ`, `Brain.getRunningBehaviors` — `54,3 МіБ`, `GateBehavior.doStop` — `18,5 МіБ`).
2. **Колізії з блоками (`BlockCollisions` / `CollisionGetter`)** (`225,3 МіБ` у `BlockCollisions`, `98,2 МіБ` у `CollisionGetter.findSupportingBlock`, `52,6 МіБ` у `CollisionGetter.noCollision`), які також формують основну частку навантаження `ItemEntity.tick` (`120,6 МіБ`).
3. **Пошук POI (`PoiManager.getInChunk`)** (`55,0 МіБ` через 5-етапний `Stream`-конвеєр, `SectionPos` і автобоксинг `Integer`).

## Реалізовані модулі

Кожен модуль вмикається за замовчуванням і вимикається окремо через `-Dvelocore.<модуль>=false` (або `-P<модуль>=false` / пакетно `-Pstage5=false` у Gradle). Жоден модуль не обмежує кількість сутностей, не змінює частоту тіків, поведінку ШІ, редстоун чи роботу ферм.

### 1. `brainTick` (`BrainMixin`, `GateBehaviorMixin`, `ShufflingListAccessor`)
- **Проблема:** на кожному тіку кожного моба з `Brain` (жителі, пігліни, кози, жаби, аксолотлі тощо) `Brain.getRunningBehaviors()` створював новий `ObjectArrayList`, а `startEachNonRunningBehavior()`, `tickEachRunningBehavior()` і `stopAll()` проходили по трирівневій вкладеній структурі `TreeMap<Integer, Map<Activity, Set<BehaviorControl>>>` із купою ітераторів `LinkedHashMap`/`LinkedHashSet`. У `GateBehavior.tickOrStop()` і `doStop()` створювалися два `Stream`-конвеєри на кожен тік.
- **Рішення:**
  - `BrainMixin` + `BehaviorScan` (Етап 10) проходять живу карту поведінок у ванільному порядку (`TreeMap` пріоритетів → `Map` активностей → `Set` поведінок) без ітераторів: `forEach` карт і `toArray` у багаторазові масиви. Між проходами вміст карти не запам’ятовується, тож зміни, які інший мод робить просто в ній (наприклад, `BrainUtils.addBehaviour` зі SmartBrainLib), діють одразу, як у ванілі. Кожну групу прочитано лише тоді, коли до неї дійшла черга. До `0.1.1-beta` тут був кеш, який скидався лише у двох ванільних методах і таких змін не бачив.
  - `startEachNonRunningBehavior` перевіряє `activeActivities.contains(...)` для кожної групи безпосередньо, як і ваніль. Тому зміна активності посеред проходу (наприклад, поведінкою, що перемикає розклад) діє так само, як у ванілі.
  - `tickEachRunningBehavior` і `stopAll` спершу знімають знімок поведінок зі статусом `RUNNING` у багаторазовий масив мозку, а потім обробляють саме цей знімок. Це відповідає ванільному `getRunningBehaviors()`, який теж створює окремий список. Повторний вхід (поведінка зупиняє мозок під час тіку) отримує тимчасовий масив. Масив очищується в `finally` і не тримає посилань на поведінки.
  - Попередня версія кешувала й активні поведінки та скидала кеш у `setActiveActivity`. Через це в рідкісному випадку зміни активності під час `startEachNonRunningBehavior` вона могла запустити не ту поведінку, що ваніль. Під час аудиту цю схему замінено.
  - У `GateBehaviorMixin` через `ShufflingListAccessor` стріми в `tickOrStop` та `doStop` замінено на індексні цикли. `tickOrStop` спершу тікає всі поведінки зі статусом `RUNNING`, а потім окремим проходом визначає, чи лишилася хоч одна запущеною. Це ванільна послідовність `forEach` → `noneMatch`.
- **Результат (JFR `srvOffJfr` → `srvOnJfr`):** `Brain` `436,9 → 206,8 МіБ` (**−52,7%**), `GateBehavior` `119,6 → 36,3 МіБ` (**−69,6%**), `Brain.getRunningBehaviors` — **0 подій** (`54,3 → 0 МіБ`).
- **Після переписування (аудит, JFR лише вікна, `a7s5OffJfr` → `a7s5OnJfr`):** `Brain` `211,2 → 58,2 МіБ`, `GateBehavior` `89,3 → 17,4 МіБ`, `getRunningBehaviors` `37,0 → 0`. Решта алокацій `Brain` — ванільні `Optional` у `getMemory`. Масиви знімків VeloCore перевикористовуються і в профілі не з’являються.

### 2. `poiScan` (`PoiManagerMixin`)
- **Проблема:** `PoiManager.getInChunk` будував 5-етапний `IntStream.range(...).boxed().map(...).filter(...).flatMap(...)` із виділенням `SectionPos`, `Integer` та проміжних об’єктів `ReferencePipeline` на кожен чанк у радіусі пошуку жителів.
- **Рішення:** примітивний цикл по секціях `minSection..maxSection` із `SectionPos.asLong(x, y, z)` без боксингу. Для порожніх чанків повертається `Stream.empty()`, для 1 непорожньої секції — її потік напряму без `flatMap`, для 2+ секцій — лінивий `flatMap` лише по фактично знайдених секціях.
- **Результат (JFR):** `PoiManager.getInChunk` `55,0 → 24,0 МіБ` (**−56,4%**).

### 3. `blockCollision` (`BlockCollisionsMixin`, `CollisionGetterMixin`, `CollisionSupport`)
- **Проблема:** `BlockCollisions.<init>` щоразу алокував `Shapes.create(box)` (`DoubleArrayList` + `ArrayVoxelShape`), навіть якщо всі блоки навколо — повітря або повні кубічні блоки (`Shapes.block()`). `CollisionGetter.findSupportingBlock`, `noBlockCollision` і `noCollision` створювали об’єкт `BlockCollisions`, `Cursor3D`, `VoxelShape.move()` (`ArrayVoxelShape` + `OffsetDoubleList`) для кожного блока — це було головним джерелом алокацій як для мобів, так і для `ItemEntity.tick`.
- **Рішення:**
  - `BlockCollisionsMixin` (тепер успадковує `AbstractIterator`, щоб `endOfData()` був доступний) не створює `Shapes.create(box)` у конструкторі. Форма бокса створюється лише тоді, коли трапляється неповний блок, який справді може перетнути бокс. Перед `VoxelShape.move()` блок відкидається, якщо його форма порожня або точно не може перетнути бокс: бокс не перетинає клітинку блока, а межі форми лежать у `[0, 1]`. У такому разі ванільне `Shapes.joinIsNotEmpty(..., AND)` гарантовано повертає `false`, бо додавання IEEE 754 монотонне. Колишню умову на основі `hasLargeCollisionShape()` прибрано: вона спиралася на контракт, який моди можуть порушити.
  - Відкладене створення вмикається лише тоді, коли аудит підтвердив, що єдиного читача поля (`computeNext`) справді замінено.
  - **Чужий код (Етап 10).** Самоперевірка під час запуску шукає у фінальному байткоді методи, додані міксинами інших модів (`ForeignCode`). Якщо такий код є в `BlockCollisions`, ітератор і запити працюють ванільно; якщо лише в `getBlockCollisions`, `noCollision`, `noBlockCollision`, `findSupportingBlock` чи `borderCollision` — ванільно працюють запити. Клас світу з власним `getBlockCollisions` (підклас `Level` або метод, доданий у `Level`) теж отримує ванільні запити (`VanillaCollisions`, одна перевірка на клас). Про кожен такий випадок є рядок у журналі. До `0.1.1-beta` швидкі шляхи обходили такі зміни.
  - `CollisionGetterMixin` + `CollisionSupport` додають без-алокаційні швидкі шляхи для `Level.findSupportingBlock`, `noBlockCollision` і `noCollision` із точним збереженням ванільного порядку вибору найближчого опорного блоку (включно з `BlockPos.compareTo` при рівній відстані, що перевірено в `verifyTicks`), кешуванням останнього чанка (`getChunkForCollisions`) та єдиною алокацією фінального `BlockPos` на виході `findSupportingBlock`.
- **Результат Етапу 5 (JFR):** `BlockCollisions` `225,3 → 107,5 МіБ` (**−52,3%**), `CollisionGetter.findSupportingBlock` `98,2 → 8,0 МіБ` (**−91,9%**), `CollisionGetter.noCollision` `52,6 → 20,0 МіБ` (**−62,0%**), `ItemEntity.tick` `120,6 → 67,4 МіБ` (**−44,1%**). *Уточнення аудиту:* у тому прогоні `BlockCollisionsMixin` не застосовувався, тож це ефект лише `CollisionGetterMixin`.
- **Результат після виправлення (аудит, JFR лише виміряного вікна, `a7bcOffJfr` → `a7s5OnJfr`):** `BlockCollisions` `190,3 → 76,2 МіБ` (−60%), `findSupportingBlock` `67,8 → 17,3 МіБ`, `noCollision` `29,0 → 20,4 МіБ`. ABBA 3 + 3: алокації `Server thread` −13,4%, GC 2 → 1 за 600 тіків, пікові тіки `45,0 → 27,0 мс`. Середній MSPT −1,3%, що лежить у межах розкиду. Еквівалентність підтверджено `collisionProbe` (0 розбіжностей на 48 000 порівнянь, контрольний мутант 10 484).

## Свідомо відхилені ідеї

- **Воронки (`HopperBlockEntity`) та печі (`AbstractFurnaceBlockEntity`):** у JFR на 64 воронках і 32 активних печах `HopperBlockEntity` дав лише ~1 CPU-вибірку (~4 МіБ), а печі < 1 вибірки. Складне кешування інвентарів високого ризику легко ламає кастомні `IItemHandler` модів NeoForge та дублює відповідні оптимізації Lithium. Не чіпаємо.
- **Навігація (`WalkNodeEvaluator.checkNeighbourBlocks`):** в NeoForge цей метод викликає хуки `getAdjacentBlockPathType` для блоків і рідин, якими користуються сторонні моди. Пропуск або агресивне кешування порушили б сумісність із модовими блоками. Не чіпаємо.
- **Обмеження мобів / пропуск тіків ШІ / заморожування сутностей:** категорично відкинуто, оскільки це змінює ванільну поведінку та ферми.

## Сумісність із Lithium та іншими модами

| Модуль VeloCore | Взаємодія з іншими модами | Дія `ModuleSelector` |
| --- | --- | --- |
| `brainTick` | Lithium (`ai.task.launch`, `replace_streams`) перезаписує `startEachNonRunningBehavior`, `getRunningBehaviors` і `GateBehavior.tickOrStop`/`doStop` | Автоматично пропускається за наявності моду `lithium`. Раніше модуль лишався активним і дублював оптимізацію Lithium (виявлено статичним аналізом під час аудиту). |
| `poiScan` | Lithium перезаписує `PoiManager.getInChunk` | Автоматично пропускається за наявності моду `lithium`. |
| `blockCollision` | Lithium додає власний `noCollision` і змінює колізії сутностей. Moonrise дає `Level` власні `noCollision`, `findSupportingBlock` і `collidesWithSuffocatingBlock` (Етап 8) | Автоматично пропускається за наявності `lithium` або `moonrise`. |

Запуски разом з Lithium, FerriteCore і ModernFix на виділеному сервері та клієнті описано в [COMPATIBILITY.md](COMPATIBILITY.md).
