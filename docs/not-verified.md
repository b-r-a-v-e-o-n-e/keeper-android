# Какво е проверено и какво не (M1–M4, 2026-12-03)

Средата, в която е писан кодът, няма Android SDK/NDK. Maven Central, Google Maven и proxy.golang.org са блокирани.

## Проверено
| Нещо | Как |
|---|---|
| `:core` (API клиент, адреси/QR, грешки, модели, ден↔UTC, график, 32 MiB парчета, peers, профили, Tor bootstrap) | 50 unit теста, компилирани с Kotlin 2.0.21 с `-Werror` (`tools/jvm-core-check.sh`) |
| Договорът с NVR-а | `tools/probe.py` 74/74 + 6 контрактни теста срещу `pinvr 0.6.0` по LAN. Отрицателната проверка (грешна парола) пада, както трябва |
| M0 Android скелет | компилиран в GitHub Actions и инсталиран на телефона от потребителя |

## НЕ е проверено (засега)
| Нещо | Статус |
|---|---|
| Android кодът на M1–M4 (`app/`, `transport/`) | **не е компилиран тук**. Първата CI сборка е първата компилация, така че първият кръг вероятно ще изисква поправки |
| Go пакетът `yggmobile` | **не е компилиран тук**: Go модулите са недостъпни. API-тата на yggdrasil-go v0.5.15, yggstack и go-socks5 са сверени ръчно с изходния им код |
| `go.sum` | липсва. CI го генерира с `go mod tidy`, т.е. зависимостите не са заключени с хешове. Добавете го в repository-то след първата успешна сборка |
| tor-android API (`TorService`, `LocalBinder`, `getSocksPort`, `getTorControlConnection`) | сверено с изходния код на библиотеката, без компилация. Пътят на torrc (`getDir("TorService")/torrc`) е взет от кода на TorService |
| Tor и Yggdrasil срещу реален NVR | **не е тествано**. Ръчният тестов план е в `docs/transports.md` |
| H.265 (HEVC в MPEG-TS HLS) в ExoPlayer | непроверено на телефон. При грешка на декодера плочката предлага прекодиране |
| Експорт (fMP4) в Галерия | непроверено |
| Media3 DataSource за >32 MiB записи | логиката е тествана в core (`RangeChunkPlanner`), но `RangeDataSource` не е пускан |
| Мрежови настройки на NVR-а с потвърждение | непроверено (в тестовата среда NVR-ът няма `ip`) |
| Биометрично заключване, FLAG_SECURE, foreground услуги на Android 14+ | непроверено |
| Play политики (`specialUse` foreground service) | обосновката е в манифеста, но не е подавана в Play |

## Отклонения от master prompt-а (съзнателни)
- **DI е ръчен** (обект `Keeper`), а не Hilt/Koin. Така има по-малко стъпки в сборката (без KSP/kapt).
- **Навигацията е малък собствен стек**, а не navigation-compose.
- **Текстовете BG/EN са в кода** (`t("бг", "en")`), а не в `strings.xml`. Смяната на езика в приложението работи без рестарт.
- **Профилите са в JSON файл** в `noBackupFilesDir`, а не в Room/DataStore. Тайните са в Keystore AES-GCM.
- **Оформленията на Live са 1/4/9/16/25/36.** Несиметричните 6/8/10/13/20 от NVR-а още не са направени.
- **Пауза на експорта няма**, защото NVR-ът не поддържа Range за експорт. Възможни са само отказ и ново изтегляне.
- **Yggdrasil multicast (LAN peering) на телефона не е включен**, само ръчни и внесени peers.
- **Вграденият примерен списък с peers е празен**, защото не хардкодваме „истина“. Потребителят добавя или внася peers.

## Changes after the first test on a phone (M4.1)

- QR scanning now uses an in-app CameraX + ZXing scanner. The old zxing-android-embedded scanner activity closed the app on the user's phone; the cause was not identified (no stack trace). The new scanner has not run on a phone yet.
- A crash now leaves a local report (`noBackupFilesDir/last_crash.txt`) that is shown once on the next start, with Copy / Share. Nothing is sent automatically.
- "Tor and Yggdrasil on this phone" (button on the Devices screen and under Settings → Phone) shows Tor's own log (NOTICE/WARN/ERR, SafeLogging on) and errors from TorService, so a failing Tor start can be diagnosed. Why Tor did not connect on the user's phone is not known yet.
- Yggdrasil still has no built-in peers by design; the screen now links to the public peer list.
- The QR crash on the user's phone (Android 14) was `IllegalArgumentException: Can only use lower 16 bits for requestCode`: biometric 1.1.0 pulled the old fragment 1.2.5. Fixed by depending on fragment 1.8.9 directly (not yet run on the phone).
- Tor/Ygg HTTP now goes through our own SOCKS5 client (core/net/Socks5.kt, unit-tested against a local SOCKS server, not yet against real Tor). Tor's SOCKS port has `ExtendedErrors`, so onion failures show as e.g. "onion service descriptor not found".
- The Tor/Yggdrasil screen was reachable only after a successful connection, so Yggdrasil peers could not be added before the first Ygg connect. It is now on the Devices screen, and a transport failure in "Connect"/"Test connection" offers or opens it.
- Yggdrasil from the phone: the user's first attempt ended in `SocketTimeoutException: Read timed out` (peers up, browser on another machine reaches the NVR over Ygg). Likely cause, not proven: the first route lookup right after the node starts. Changes: Ygg timeout 30 → 60 s, one automatic retry of the side-effect-free `setup-status` probe over Tor/Ygg, clearer timeout texts, and a "Test path" button per Yggdrasil NVR on the Tor/Yggdrasil screen.

## UI m4.7 (redesign, not run on a phone)

- New navigation (Devices / Files / Profile), device screen, ruler playback and calendar, light/dark palette and code-drawn icons. Not compiled here (no Android SDK) and not run on a phone; the first CI build is the compile check.
- The calendar marks a day blue when the NVR has recordings for that UTC date (`/recordings?date=`); near midnight the local day can differ. It makes one request per day of the month (one at a time over Tor, four in parallel otherwise).
- "KB/s" counts all bytes the media client receives for this NVR (live, playback, export), not only the shown camera.
- "Audio" unmutes only the selected camera; whether a camera sends audio in HLS was not checked.
- The Files tab lists only files this app created (MediaStore without extra permissions). After a reinstall older files are not listed.
- Not taken over from the reference app because the NVR has no API for it: talk-back (Talk), recording the live view on the phone (Record), PTZ (Console), camera reboot / factory reset / firmware.
- Built-in Yggdrasil peers (`Peers.DEFAULTS`, 11 URIs chosen by the project owner): used until the user edits the peer list; a phone that already has a saved list keeps it and can merge them with "Add the built-in peers". All 11 pass `Peers.isValid` (unit test); whether they are online is not checked by the app.

## m4.8

- Icon set reduced to the symbols seen in the owner's reference screenshots, redrawn in code (not copied). Settings lists have no icons. Not run on a phone.
- Screenshots: FLAG_SECURE is now reference-counted (overlapping secure screens could not leave it on) and Profile has "Allow screenshots everywhere" (off by default). Which screen blocked the user's screenshots was not identified; the secure screens are the add/edit-NVR form (incl. QR scanner), the sign-in dialog, the NVR profile (password/2FA), user editing and the NVR network identity screens.
