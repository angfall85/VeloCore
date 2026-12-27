# Скрипти Етапу 9 · встановлення й видалення, підсумкове порівняння

Скрипт `lifecycle.ps1` використовує ті самі встановлені сервер і клієнт NeoForge 21.1.268, що й [скрипти Етапу 8](../stage8/README.md) (`%VELOCORE_HOME%\stage8\server-base`, `client-base`). Кожен прогін створює новий каталог у `%VELOCORE_HOME%\stage9\…`. Системні налаштування не змінюються. Змінні середовища задавайте лише для поточного сеансу:

```powershell
$env:VELOCORE_HOME=(Resolve-Path ..\..\work).Path
$env:JAVA_HOME='<шлях до Temurin 21>\'
```

| Скрипт | Що робить |
| --- | --- |
| `lifecycle.ps1 -Name <id> -VeloJar <випускний JAR>` | Перевіряє встановлення VeloCore в наявний світ і видалення з нього. Виділений сервер і клієнт: спершу обидва без VeloCore (світ створюється), потім обидва з VeloCore, потім знову без нього. Далі той самий світ відкривається в одиночній грі з VeloCore і без нього. Кожна фаза завершується як у гравця: сервер — командою `stop`, клієнт — закриттям вікна, тож світ зберігається штатно. Після кожної фази записуються копія світу, рядки помилок, рядки з `velocore`, вміст `level.dat` і порівняння регіонів з попередньою фазою (`tools/RegionCompare.java`). Результат — `lifecycle.json`. Параметри `-NeoVersion`, `-ServerBase` і `-ClientBase` вибирають іншу інсталяцію NeoForge, `-World <тека>` починає з уже збереженого світу (лише фази одиночної гри), `-Xmx` задає пам’ять. |
| `perf-sum.ps1 [-Csv <файл>]` | Зводить підсумкове порівняння чотирьох конфігурацій: A — NeoForge (VeloCore встановлено, усі модулі вимкнено, жоден Mixin не застосовується), B — NeoForge + VeloCore, C — NeoForge + оптимізаційні моди (VeloCore вимкнено), D — C + VeloCore. Читає `run/bench-s9c<конфігурація><n>/fresh.json` і `run/server-bench-s9s<конфігурація><n>/server-tick.json` (по 4 прогони, порядок ABCD DCBA BADC CDAB) і виводить середнє ± стандартне відхилення та відносні різниці B/A, C/A, D/C, D/A; `*` позначає різницю, більшу за дві стандартні похибки. |

Прогони порівняння запускаються послідовно скриптом `tools/stage8/run-matrix.ps1` з планом, де кожен рядок — `id|runClient або runServer|властивості Gradle`. Конфігурації A і C використовують `-PconfigFile=tests/config/all-off.toml` і `-PexpectDisabled=` з усіма 11 модулями; C і D — `-PcompatMods=sodium,lithium,ferrite-core,modernfix,immediatelyfast,entityculling` на клієнті та `lithium,ferrite-core,modernfix` на сервері.

Клієнт запускається через `tools/stage8/prod-client.ps1`. Для одиночної гри цей скрипт отримав параметр `-QuickPlaySingle <тека світу>` (аргумент лаунчера `--quickPlaySingleplayer`).
