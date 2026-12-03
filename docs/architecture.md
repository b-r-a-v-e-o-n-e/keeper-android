# Архитектура (M0)

```
:app        Android, Jetpack Compose, Material 3 ─ UI, ViewModels, Media3 (M1+)
  │
:transport  Android library ─ OkHttpClient за всеки (профил, транспорт): DIRECT сега; Tor (M3), Yggdrasil (M4)
  │                           OkHttpEngine : core.HttpEngine
:core       чист Kotlin/JVM ─ KeeperApi, адреси/QR, грешки, модели, плейбек/график/медийна логика
```

**Защо `:core` е чист JVM модул.** Цялата логика, която може да се сгреши мълчаливо (CSRF, кога е позволен повторен вход, UTC↔местен ден, 32 MiB парчета, 7×48 график в зоната на NVR-а, ограничения на потоците), се тества без Android. Пуска се и **срещу истински `pinvr` binary** (`scripts/contract-test.sh`). Ползват се само `java.*` API, налични на Android от minSdk 26.

## Ключови решения

| Решение | Защо |
|---|---|
| `HttpEngine` вместо директен OkHttp в core | един шев: OkHttp за всеки транспорт на Android, `java.net.http` в контрактните тестове |
| Cookie-то **не** е в cookie jar на OkHttp, а в `SessionState` (RAM) | една сесия на профил и транспорт (NVR-ът връзва сесията за мрежата). Изтриването е тривиално. Media3 получава `Cookie` от същото място |
| Ръчно декодиране от `JsonObject` (kotlinx.serialization-json) вместо генерирани `@Serializable` | непознатите полета се игнорират по конструкция; липсващите получават стойностите по подразбиране на NVR-а изрично; работи и в JVM контрактните тестове. Цената е повече ръчен код. Ако растежът на моделите го оправдае, генерираните сериализатори са опция (няма ограничение от NVR-а) |
| Безшумен повторен вход само при `401 unauthorized`, само с изрично запомнена парола, никога за 2FA акаунти, най-много веднъж | NVR-ът бани IP-то на 5-ия неуспех, а през Tor банът е общ за всички Tor потребители |
| Без redirect, без `Origin`, без логове на заглавия и тела | `origin_guard` на NVR-а. Redirect би изпратил cookie-то към чужд хост |
| `minSdk 26` | `java.time` без desugaring (UTC/DST логиката), notification channels за foreground услугите, по-малко клонове в кода. Tor-android поддържа и по-стари версии, така че не е ограничение |
| `targetSdk 36`, `compileSdk 37` | Play иска API 36 от 2026-08-31. Compose BOM 2026.08 иска compileSdk 37. Target 37 след тест на Android 17 |
| AGP 9 с вграден Kotlin (без `kotlin-android` плъгин) | изискване на AGP 9 |
| ABI split (`arm64-v8a`, `armeabi-v7a`, `x86_64`) | Tor и Go/Yggdrasil носят native код за всеки ABI |

## Поток на заявка

```
UI → ViewModel → KeeperApi.call()
      ├─ Cookie: pinvr_sid=…  (+ X-CSRF-Token за не-GET)
      ├─ HttpEngine(OkHttp на транспорта) → DIRECT | SOCKS5(loopback) → Tor/Ygg
      ├─ 403 csrf          → GET /auth/me → повтори веднъж
      ├─ 401 unauthorized  → (запомнена парола && без 2FA) ? login + повтори веднъж : към входа
      └─ друго             → ApiFailure (docs/api-contract.md §9)
```

## Какво предстои по етапи (master prompt §13)
* **M1:** профили (Room/DataStore + Keystore), ръчно добавяне и QR (CameraX + ML Kit/ZXing → `NvrAddressParser`), вход/2FA, Home, Live (Media3 HLS с OkHttp DataSource + cookie; плочка първо опитва HEVC), Playback (DataSource, който следва `Content-Range` през `RangeChunkPlanner`), snapshot.
* **M2:** администрация по `docs/api-contract.md` §4–8.
* **M3/M4:** вж. `docs/transports.md`.
