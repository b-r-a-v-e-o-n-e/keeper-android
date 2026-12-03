# KEEPER за Android: етап M0

Нативен Android клиент (Kotlin, Jetpack Compose) за KEEPER NVR v0.6. Тук е **M0 (основа)**: договорът на API-то е изваден от кода на NVR-а и проверен срещу работещ NVR. Има и тествано платформено-независимо ядро, както и скелет на Android проекта.

| Път | Съдържание |
|---|---|
| `docs/api-contract.md` | **договорът с NVR-а**: всички endpoints, полета, грешки и 15 разлики спрямо master prompt-а |
| `docs/contract-samples/pinvr-0.6.0-lan.json` | реални отговори на `pinvr 0.6.0`, с изрязани тайни |
| `core/` | `KeeperApi` (вход, 2FA, CSRF, повторен вход, грешки), парсер на QR/адреси, модели, UTC↔местен ден, график 7×48, 32 MiB парчета, ограничения на потоците, експорт |
| `core/src/contractTest` | тестове срещу жив NVR |
| `transport/` | OkHttp engine за всеки транспорт (DIRECT; Tor/Ygg идват в M3/M4) |
| `app/` | Compose shell с долна навигация, тема на KEEPER, BG/EN, `allowBackup=false`, network security config |
| `scripts/contract-test.sh`, `scripts/nvr-fixture.py` | стартират временен `pinvr` + `camsim` и пускат контрактните тестове |
| `tools/probe.py` | скриптът, с който е проверен договорът |
| `tools/jvm-core-check.sh` | компилира и тества `:core` без Gradle (за среди без Maven) |
| `docs/architecture.md`, `docs/transports.md`, `docs/not-verified.md` | |

## Компилиране
**GitHub:** качете проекта в repository. `.github/workflows/ci.yml` пуска `:core:test` и `:app:assembleDebug` и качва debug APK-тата (по ABI) с SHA-256 като artifact `keeper-debug-apk`. Ktlint върви като отделна, неблокираща задача.

**Локално:**
```bash
./gradlew :core:test                        # unit тестове (wrapper → Gradle 9.4.1)
./gradlew :app:assembleDebug                # нужен е Android SDK; платформа 37 се тегли от AGP
scripts/contract-test.sh /path/to/pinvr     # компилира pinvr v0.6 от кода и пуска контрактните тестове (нужни: Rust, ffmpeg, python3)
```

⚠️ `dist/pinvr-x86_64` в архива на NVR-а е **v0.3.0**. Контрактните тестове го отказват. Използвайте binary, компилиран от кода.

## Честен статус
Вижте `docs/not-verified.md`. Накратко: `:core` е компилиран и тестван (49/49, от които 6 срещу жив NVR). Android модулите и Gradle сборката **не са пускани** в тази среда.
