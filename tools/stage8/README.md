# Скрипти Етапу 8 · справжні інсталяції та стрес-тести

Скрипти запускають справжній сервер NeoForge і клієнт поза Gradle. Кожен сценарій створює новий каталог у `%VELOCORE_HOME%\stage8\…`, тож тестові світи ізольовані. Системні налаштування не змінюються. Перед запуском задайте змінні лише для поточного сеансу, як для `dev.bat`:

```powershell
$env:VELOCORE_HOME=(Resolve-Path ..\..\work).Path
$env:JAVA_HOME='<шлях до Temurin 21>\'
```

## Підготовка (один раз)

1. Завантажте офіційний `neoforge-21.1.268-installer.jar` з maven.neoforged.net і звірте SHA-256/SHA-1 з maven.
2. Сервер: `java -jar neoforge-21.1.268-installer.jar --install-server %VELOCORE_HOME%\stage8\server-base`.
3. Клієнт: створіть `%VELOCORE_HOME%\stage8\client-base\launcher_profiles.json` (`{"profiles":{}}`) і виконайте `--install-client` у цей каталог. Бібліотеки ванільної гри, які зазвичай завантажує лаунчер, завантажує `prod-libs.ps1 -ClientDir <client-base>` з перевіркою SHA-1. Ресурси гри (`assets`) беруться з кешу NeoForm Gradle.
4. Покладіть у `%VELOCORE_HOME%\stage8\jars\` випускний JAR (`.\dev.bat build` → `build/libs/velocore-0.1.0-alpha.jar`) і тестовий JAR (`.\dev.bat benchJar -Pbench=<id>`).
5. Модпаки: `install-mrpack.ps1 -Pack <файл.mrpack> -Dest <тека> -Side client|server -Cache <кеш>`. Скрипт завантажує файли лише з `cdn.modrinth.com` і перевіряє SHA-512.

## Скрипти

| Скрипт | Що робить |
| --- | --- |
| `prod-client.ps1` | Запускає клієнт так само, як офіційний лаунчер: аргументи й бібліотеки з JSON версій, офлайн-акаунт, `@argfile` для довгого classpath. `-NeoVersion` вибирає збірку NeoForge (типово 21.1.268). |
| `prod-scenario.ps1` | Один сценарій клієнт ↔ сервер: новий екземпляр, моди й конфігурації обох сторін, запуск сервера, клієнт з `connectProbe` (або без VeloCore), зупинка, повторний запуск збереженого світу, підрахунок помилок. Результат — `scenario.json`. |
| `prod-matrix.ps1` | Набір сценаріїв `p2`–`p17`, вибір через `-Only p15-content-dims,p16-moonrise`. `-Release` і `-Bench` — інші JAR (типово 0.3.0-beta). |
| `pregen.ps1` | Сервер з Chunky прегенеровує світ заданого радіуса з журналом GC (`-Xlog:gc`), перезапускає його й записує `pregen.json`: час, купа після GC за третинами, помилки, розмір регіонів. |
| `stress-run.ps1` | 8 прогонів `pregen.ps1` у порядку ABBA (ваніла й стек Lithium + FerriteCore + ModernFix, з VeloCore і без нього). |
| `run-matrix.ps1` | Послідовно виконує рядки плану `id|runClient/runServer|властивості Gradle` і записує CSV з кодом виходу й причиною збою. |
| `abba-sum.ps1` | Зведення клієнтської й серверних серій ABBA. |

Світи порівнює `tools/RegionCompare.java`, власників утримуваних світів шукає `tools/HeapPath.java` (див. [BENCHMARK.md](../../BENCHMARK.md)).
