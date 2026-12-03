# Какво НЕ е проверено (M0, 2026-12-03)

Средата на M0 няма Android SDK/NDK, а Google Maven и Maven Central са блокирани от мрежовата политика.

| Нещо | Статус | Как да се провери |
|---|---|---|
| Gradle сборка на целия проект (`:core`, `:transport`, `:app`) | **не е пускана**. Wrapper-ът (Gradle 9.4.1) е генериран офлайн, без да се проверява URL-ът на дистрибуцията | GitHub Actions (`main.yml`) или `./gradlew :core:test :app:assembleDebug` |
| Версиите в `gradle/libs.versions.toml` | AGP 9.2.1, Kotlin 2.3.20, Compose BOM 2026.08.00, Media3 1.9.0, OkHttp 5.4.0 и tor-android 0.4.8.17.2 са сверени с публичните release notes. Останалите са отбелязани `unverified` | първият Gradle sync |
| `:transport` (`Transports.kt`) и `:app` (Compose shell) | **никога не са компилирани** (няма OkHttp/AndroidX в средата) | горното |
| ktlint/detekt | **не са пускани**. Gradle плъгините им са махнати от сборката, за да не я блокират. Ktlint върви като CLI в CI (неблокиращо), detekt е изключен | job `ktlint` в CI |
| APK / AAB / SHA-256 | **няма**, защото няма сборка | M1 |
| Инструментални/UI тестове | няма такива в M0 | M1 |
| Tor, Yggdrasil | няма код, няма мрежов достъп до тях | `docs/transports.md` |
| H.265 (HEVC в MPEG-TS HLS) в ExoPlayer | **непроверено**. Проверено е само, че NVR-ът го произвежда | реален телефон, M1 |
| Възпроизвеждане на експорта (fMP4) в Галерия | непроверено. Проверено е само `ftyp … moof` | реален телефон, M2 |
| Поведение на NVR-а на Raspberry Pi / реални камери | непроверено (тестовете са на x86-64 с `camsim`) | |
| `scripts/contract-test.sh` с `./gradlew` | проверен е само с `TEST_CMD` = `tools/jvm-core-check.sh`, а не с Gradle | първата машина с Gradle достъп |

## Какво Е проверено тук
* `:core`: 43 unit теста + 6 контрактни теста срещу `pinvr 0.6.0` (компилиран от source) и `camsim`. Компилацията е с Kotlin 2.0.21 от локалната Gradle дистрибуция, с `-Werror` (`tools/jvm-core-check.sh`). Отрицателна проверка: с грешна парола контрактните тестове падат (5/6 с `InvalidCredentials`/`RateLimited`), т.е. наистина говорят с NVR-а.
* Договорът на API-то: `tools/probe.py`, 74/74 проверки по LAN (`docs/api-contract.md`).
* ⚠️ Kotlin версията при тези проверки е **2.0.21**, а проектът е настроен за **2.3.20**. Езиковите разлики за този код са малко вероятни, но не са изключени.
