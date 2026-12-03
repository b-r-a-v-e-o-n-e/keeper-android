# KEEPER NVR v0.6: договор на REST API за Android клиента

> **Източник на истина:** `keeper-v0.6-source.tar.gz` (`src/api/*.rs`, `src/camera`, `src/network`, `src/auth`, `src/security`, `tests/api.rs`).
> **Проверено:** срещу работещ `pinvr 0.6.0`, компилиран от същия код (debug build), с `tests/servers/camsim.py` на x86-64 Linux, **само по LAN** (loopback).
> Скриптът е `tools/probe.py`, а 74/74 проверки минават. Записаните отговори, с изрязани тайни, са в `docs/contract-samples/pinvr-0.6.0-lan.json`.
> **Не е проверено:** нищо през Tor или Yggdrasil (в средата няма `tor`/`yggdrasil` binary и няма достъп до тези мрежи), Raspberry Pi, реални камери.
>
> ⚠️ `dist/pinvr-x86_64` в архива **не е v0.6**. Той отчита `pinvr 0.3.0` и няма `/auth/2fa` (отговаря 405). Контрактните тестове трябва да вървят срещу binary, компилиран от кода (`cargo build`).

Легенда: 🔎 = поведение, което се различава от резюмето в master prompt-а или не е описано там. Всички пътища са под `/api/v1`.

---

## 1. Транспорт и общи правила

| Тема | Договор |
|---|---|
| Порт | `--port`, по подразбиране **17080**. LAN listener-ът се bind-ва на `--bind` (по подразбиране `0.0.0.0`, т.е. само IPv4). |
| Tor | onion virtual port (`network.tor.virtual_port`, по подразбиране 17080) → `127.0.0.1:17081` на NVR-а. URL: `http://<56>.onion:<virtual_port>` |
| Yggdrasil | отделен listener само на `[ygg-адрес]:<port>`, и то само при `if_name=auto` + TUN. URL: `http://[<ygg>]:<port>` |
| TLS | няма. При `--secure-cookies` cookie-то е `Secure` (за reverse proxy). |
| Лимит на тялото | **64 KiB** (`DefaultBodyLimit`). Отговорът при превишаване идва от axum, не е `{"error"}`. |
| Кеширане | всички `/api/*` отговори са с `cache-control: no-store` |
| Грешки | `{"error":"<код>"}`. Пълният списък е в §9. |

### 1.1 Мрежов етикет на заявката (🔎 важно за клиента)
Всяка заявка носи мрежа `lan | tor | yggdrasil` според listener-а, на който е пристигнала.
* **Сесията е вързана за мрежата, в която е създадена** (`session.net != net` → `401 unauthorized`). Сесия от LAN не важи през Tor и обратно. ⇒ **една сесия на профил + транспорт**, а смяната на транспорт изисква нов вход.
* Сесията **не** е вързана за IP. Смяна на Wi-Fi ↔ мобилни данни при същия транспорт не я разваля.
* Политиката по мрежа и роля (`/network/policy`) се проверява на **всяка** заявка. Промяната важи веднага и за отворени сесии (`403 network_denied`).
* През Tor всички клиенти имат **един и същ синтетичен адрес** `fd00:7472::1`.

### 1.2 Origin и CSRF
* `origin_guard`: при не-GET/HEAD/OPTIONS заявка **с** `Origin`, ако хостът от Origin ≠ `Host` → `403 bad_origin`. Без `Origin` проверката се пропуска. ✅ Проверено: OkHttp без `Origin` минава.
* CSRF: всяка не-GET заявка с сесия иска `X-CSRF-Token: <csrf>`, иначе `403 csrf`. Това важи **и за `POST /auth/logout`**.
* Токенът идва от тялото на login/setup/2fa/me (`csrf`) и не се сменя през живота на сесията (проверено: `me.csrf == login.csrf`).

### 1.3 Сесия и cookie
* `Set-Cookie: pinvr_sid=<token>; Path=/; HttpOnly; SameSite=Strict; Max-Age=43200` (12 ч).
* Изтича след 30 мин неактивност или 12 ч абсолютно. Всяка автентикирана заявка (включително HLS сегментите) удължава неактивността.
* `POST /me/password`, промяна на потребител (роля/парола/disabled) и нулиране на 2FA отменят сесиите (вж. §3).

---

## 2. Setup и автентикация

### `GET /setup/status` (публичен)
`{"initialized": bool, "setup_token_required": bool}`. Удобен за тест на достижимост (без сесия).

### `POST /setup/admin` (публичен + setup токен)
Тяло: `{token, username, password, language?: "en"|"bg"}`. При успех връща същото като login (cookie + `{user, csrf}`).
* 🔎 **Позволено само от LAN.** През Tor/Ygg → `403 forbidden`. Съветникът в приложението е само за DIRECT.
* Токенът се показва **само в лога/конзолата на NVR-а** (`pinvr: setup token ...`). API-то не го дава. Потребителят трябва да го прочете от устройството.
* Грешки: `403 bad_setup_token` (брои се към бана), `409 already_initialized`, `400 invalid_username|invalid_password`, `429 rate_limited`.

### `POST /auth/login`
Тяло: `{username, password}`.

| Резултат | Статус | Тяло |
|---|---|---|
| успех без 2FA | 200 + `Set-Cookie` | `{user: User, csrf}` |
| нужен 2FA | 200, **без cookie** | `{need_2fa: true, challenge}` |
| грешни данни | **401** | `{"error":"invalid_credentials"}` 🔎 |
| вярна парола, но мрежата е забранена за ролята | 403 | `network_denied` (не се брои като неуспех) |
| бан на IP или акаунт | 429 + `Retry-After: <s>` | `rate_limited` |

`User = {id, username, role: "admin"|"operator"|"viewer", disabled, theme: "auto"|"dark"|"light", language: "en"|"bg", created_at}`

Валидация: потребителското име е 3–32 знака `[A-Za-z0-9._-]`, а паролата е **10–128** знака (Unicode символи). Login приема username ≤ 64 байта и парола ≤ 1024 байта; по-дълги се броят като неуспех.

### `POST /auth/2fa` (публичен)
Тяло: `{challenge, code}`. `code` е 6 цифри TOTP **или** резервен код (`XXXX-XXXX-XXXX-XXXX`; тиретата и интервалите не са задължителни).
* Успех: cookie + `{user, csrf}`.
* 🔎 Грешен код, изтекло, чуждо или изчерпано предизвикателство → **`401 invalid_code`**, а не 400. Ако IP-то на втората стъпка се различава от това на login, предизвикателството се унищожава.
* Предизвикателството живее 300 s, позволява 5 опита и е **еднократно** (проверено).
* TOTP има защита от повторение: един и същ 30-секунден код не минава два пъти.

### `GET /auth/me`
`{user, csrf, two_factor: bool}`. Валидира сесията. Ако акаунтът междувременно е деактивиран → 401 и сесията се изтрива.

### `POST /auth/logout`
Изисква CSRF. Отговор: `{ok:true}` + изтриващо cookie.

### 2.1 Защита срещу налучкване (`src/security`)
* Политика по подразбиране: `max_failures 5`, `window_secs 600`, `ban_secs [900, 3600, 86400]` (ескалация).
* 🔎 **Петият** неуспешен опит в прозореца вече връща `429` (проверено: 4× `401`, след това `429`, `Retry-After: 899`).
* Като неуспех се броят: грешен login, грешен 2FA код при вход, грешен setup токен, грешна текуща парола при `/me/password`.
* Има и **заключване по акаунт** (кратко, без ескалация). То се пропуска само ако IP-то е в allow списъка.
* Докато IP-то е банирано, и **верните** данни получават 429 (проверено). **Съществуващите сесии продължават да работят** (проверено).
* 🔎 **Tor:** всички Tor клиенти са един адрес. Ако чужд човек знае onion адреса, 5 грешни опита от него банват **всички** Tor потребители за 15 мин → 1 ч → 24 ч. Клиентът трябва да показва ясно „NVR-ът е блокирал Tor входа за X мин“ и да предлага LAN/Ygg. Никакви автоматични повторни опити за вход.

---

## 3. Профил и 2FA

| Метод и път | Роля | Тяло → отговор |
|---|---|---|
| `PATCH /me/preferences` | всеки | `{theme, language}` (и двете задължителни) → `{ok, saved}`. Невалидна стойност → `400 validation` |
| `POST /me/password` | всеки | `{current, new}` → `{ok, revoked_sessions}`. `403 wrong_password` (брои се към бана), `400 invalid_password`. Другите сесии на потребителя се отменят, текущата остава |
| `GET /me/2fa` | всеки | `{enabled, pending, recovery_left}` |
| `POST /me/2fa/setup` | всеки | `{password}` → `{secret, uri, qr_svg}`. `uri` е `otpauth://totp/KEEPER:<user>?secret=…&issuer=KEEPER&algorithm=SHA1&digits=6&period=30`. `409 2fa_enabled`, `403 wrong_password` |
| `POST /me/2fa/enable` | всеки | `{code}` → `{enabled:true, recovery_codes:[10]}`. `400 invalid_code`, `409 2fa_not_started` |
| `POST /me/2fa/disable` | всеки | `{password, code}` → `{enabled:false}`. `400 invalid_code`, `409 2fa_not_enabled` |
| `POST /me/2fa/recovery` | всеки | `{password, code}` → `{recovery_codes:[10]}` |
| `DELETE /users/{id}/2fa` | admin | → `{ok}`. Сесиите на потребителя се отменят (освен текущата, ако е на самия admin) |

🔎 За `enable/disable/recovery` грешният код е **400** `invalid_code`, а за `/auth/2fa` е **401**. Клиентът различава двата случая по пътя.

---

## 4. Потребители, сесии, сигурност (admin)

| Метод и път | Отговор / бележки |
|---|---|
| `GET /users` | `{users:[User + two_factor + cameras: null \| [ids]]}` |
| `POST /users` | `{username, password, role}` → **201** `{user}`. `409 username_taken`, `400 invalid_username\|invalid_password\|validation` |
| `PATCH /users/{id}` | `{role?, disabled?, password?}` → `{user}`. Всяка промяна отменя сесиите на потребителя (вкл. собствените, ако самият admin се променя). `409 last_admin` |
| `DELETE /users/{id}` | `{ok}`. 2FA и правата се изчистват |
| `GET/PUT /users/{id}/access` | `{cameras: null}` = всички камери; `{cameras: [ids]}` (≤ 256, само съществуващи id) → връща записаното |
| `GET /sessions` | `{sessions:[{user_id, username, role, ip, created}]}`. 🔎 **Няма id на сесия и няма endpoint за отменяне на отделна сесия** |
| `GET /security/intrusion` | `{enabled, policy, allow[], block[], snapshot:{active_bans[], recent_attempts[], history[], tracked_ips}, your_ip}` |
| `PUT /security/policy` | `{max_failures 1..100, window_secs 10..86400, ban_secs:[3 × 10..2592000]}` |
| `PUT /security/lists` | `{allow[≤64], block[≤64]}` (IP/CIDR). `400 invalid_ip`, `400 self_lockout` |
| `POST /security/intrusion/ban` | `{ip, minutes 1..10080, reason?}`. Собственият адрес → `400 self_lockout` |
| `POST /security/intrusion/unban` | `{ip}` → `{ok: <дали е имало бан>}` |
| `GET /system/audit` | `{entries:[{ts,user,ip,action,detail}], note:"ram_only"}`. Последните 500 записа, най-новите първи |

---

## 5. Камери

### 5.1 Обект `Camera` (запис)
```
{ id (сървърът го задава), name (1..64), enabled=true, kind: "rtsp"|"mjpeg"|"rtmp"|"hls",
  url, sub_url="", snapshot_url="", username="", password="", rtsp_transport: "auto"|"tcp"|"udp",
  onvif_endpoint="", record=true, segment_secs ∈ {10,30,60,120,300,600} (60), retention_days 0..3650 (7; 0 = завинаги),
  record_mode: "continuous"|"motion"|"schedule",
  schedule: [] | 336 × (0 off | 1 continuous | 2 motion),
  motion: { enabled=false, sensitivity 1..100 (50), min_area 0.05..50 % (0.5), min_duration_ms ≤10000 (500),
            cooldown_s ≤600 (5), pre_s ≤30 (5), post_s ≤300 (10),
            zones ≤16: [{kind:"include"|"exclude", x,y,w,h ∈ 0..1, w,h ≥ 0.005, x+w ≤ 1, y+h ≤ 1}] },
  transcode: { enabled=false, profile: "quality"|"balanced"|"light"|"minimal" ("balanced") } }
```
* В отговорите идва `CameraView`: без `password`, но с `has_password`.
* URL с креденшъли вътре → `400 url_has_credentials` (проверено). Схемите зависят от `kind`.
* 🔎 **`PUT /cameras/{id}` замества целия обект.** Празна `password` при **същото** `username` запазва старата парола. Клиентът винаги праща целия обект, включително `schedule`, `motion` и `transcode`.
* 🔎 **`schedule` е в местното време на NVR-а** (OS часова зона, с лятно часово време), клетка 0 = **понеделник 00:00–00:30**. Редакторът трябва да използва зоната от `GET /system/time` (`local`, `settings.timezone`), а не зоната на телефона.
* Максимум 16 камери (`400 too_many`).

### 5.2 Endpoints
| Метод и път | Роля | Отговор |
|---|---|---|
| `GET /cameras` | всеки | `{cameras:[Item]}`. Видим елемент: `{camera: CameraView, access:true, status: CamStatus\|null, motion: MotionStatus\|null, mode_now}`. Скрит елемент: 🔎 `{camera:{id, name, enabled:true}, access:false}`. Полето `enabled` винаги е `true` и не носи информация |
| `POST /cameras` | admin | **201** `{camera}` |
| `PUT /cameras/{id}` · `DELETE /cameras/{id}` | admin | `{camera}` · `{ok}` |
| `POST /cameras/test` | admin | `Camera` (с `id` на запазена камера, за да се ползва старата парола) → `{main:{ok, info\|error}, sub: … \| null}` |
| `POST /onvif/discover` | admin | `{targets?: ["host[:port]"]}` → `{devices:[…]}` (WS-Discovery, 3 s) |
| `POST /onvif/probe` | admin | `{endpoint\|host, port?, username, password}` → `{ok:true, probe, suggested:{main,sub}}` или `{ok:false, error:"Auth"\|"Connect"\|"Fault", attempts[]}` |
| `GET /recorder/status` | всеки | `{runtime_error, ffmpeg, max_ram_bytes, write_target, cameras:{id: CamStatus}}` (филтрирано по права) |
| `GET /cameras/{id}/motion` | с достъп | `{config, needed, status, mode_now, events[≤20]}` |
| `GET /motion/events[?camera=id]` | всеки | `{events:[{camera, start, end\|null, peak}], note:"ram_only"}` |

`CamStatus = {state: disabled|starting|connecting|online|degraded|offline|auth_failed|unsupported_codec, error, restarts, since, out_time_secs, bitrate_kbps, recording, live, video_codec, browser_playable, transcoding, segments_uploaded, bytes_uploaded, last_upload, last_upload_error, upload_target, ram_buffer_bytes, dropped_segments, gaps, last_gap, no_storage_reason}`

`MotionStatus = {running, score, largest, active, frames, last_frame, keyframes_only, error}`

Достъп до камера без право → `403 no_access`, а непозната камера → `404 not_found`.

---

## 6. Live, snapshot, записи, експорт

### 6.1 Live HLS: `GET /live/{id}/{file}`
* `index.m3u8` (`application/vnd.apple.mpegurl`) и `sNNNNN.ts` (`video/mp2t`). Изискват сесия и достъп до камерата.
* Реален playlist: `EXT-X-VERSION:6`, `TARGETDURATION:2`, `INDEPENDENT-SEGMENTS`, плъзгащ се прозорец от ~6 сегмента по 2 s, **относителни** URI (`s00015.ts`), без `ENDLIST`. Има само H.264 + AAC (при H.264 камера).
* 🔎 **H.265 камера без прекодиране ИМА live поток.** NVR-ът копира HEVC в MPEG-TS HLS (проверено с ffprobe: `hevc`). `status.live=true`, а `browser_playable=false` означава само „браузърът не може да го пусне“. ExoPlayer поддържа HEVC в TS, ако устройството има HEVC декодер. **Плочката трябва първо да опита** и при декодерна грешка да покаже „H.265: няма live на това устройство → включете прекодиране“. Не е проверено на реален телефон.
* 🔎 Ако камерата не е стартирала (няма плейлист) → `404 not_found`. Клиентът го показва като „Свързване…“, ако `status.state` е `starting|connecting`.
* При `transcode.enabled` live е H.264 (`status.transcoding=true`). Записът остава копие на оригинала.

### 6.2 `GET /cameras/{id}/snapshot`
`image/jpeg`, ширина ≤ 1280. Ако има live плейлист, кадърът е от него, иначе директно от камерата. Грешки: `502 no_frame`, `504 storage_timeout` (15 s), `503 ffmpeg_missing`.

### 6.3 Записи
`GET /cameras/{id}/recordings?date=YYYY-MM-DD` → `{date, segments:[{name, path, start, end, size, destination}]}`
* `date` е **UTC ден**, а `start`/`end` са UNIX секунди. Сегмент, започнал преди полунощ UTC, е записан под предишния ден, а `end` може да е след полунощ.
* Дедупликация по `name` през всички разрешени дестинации (подредба primary → backup → archive). Подреждане по `start`.
* За местен ден в зона, различна от UTC, клиентът тегли **двата или трите UTC дни**, които го пресичат, плюс предишния, и филтрира по `end > from && start < to`. Така прави и експортът на NVR-а.

`GET /cameras/{id}/recordings/file?path=<path от списъка>` → `video/mp4`, `Accept-Ranges: bytes`
* `path` трябва да е точно `id/YYYY/MM/DD/HH/<name>.mp4`, иначе `400 invalid_path`.
* 🔎 **Всеки отговор е най-много 32 MiB.** Проверено с файл от 40 MiB: **без** `Range` → `206`, `Content-Range: bytes 0-33554431/41943040`; с `bytes=0-` → същото; с `bytes=33554432-` → останалите 8 MiB.
  ⇒ Плейърът трябва да ползва **DataSource, който следи `Content-Range` и дотегля** следващите парчета (§ „RangeChunkPlanner“ в core). Иначе възпроизвеждането спира на 32 MiB. 60 s запис при 8 Mbit/s е ≈ 60 MB, т.е. проблемът е реален.
* Малки файлове: без Range → `200`. С `bytes=a-b` → `206`. Извън обхвата → `416` с `Content-Range: bytes */<total>`.

`GET /cameras/{id}/activity?date=YYYY-MM-DD` → `{date, step:30, values:[2880 × (null | 0..254)], known}`
* 🔎 Стойността е **максималната оценка на движение** за 30 s, а не битрейт. `null` означава „няма данни“. Лентата „General“ (записано) се строи от списъка `segments`, а не от `activity`.

### 6.4 Експорт
`GET /cameras/{id}/export/plan?from=<unix>&to=<unix>` → `{segments, bytes, covered_secs, requested_secs, gaps:[{from,to}], max_span_secs}`
* `to - from` ≤ 86400 (`PINVR_EXPORT_MAX_SECS`), `from ≥ 2000-01-01`, иначе `400 invalid_range`. Пропуск се отчита, ако е > 2 s.

`GET /cameras/{id}/export?from=&to=` → `200 video/mp4`, `Content-Disposition: attachment; filename="keeper_<камера>_<YYYYMMDD_HHMMSS-HHMMSS>.mp4"`
* Фрагментиран MP4 (`ftyp … moof`, проверено). Без прекодиране; пропуските се прескачат.
* 🔎 **Няма `Content-Length` и няма Range** (поток). ⇒ Няма процент от сървъра, затова прогресът е по `plan.bytes`. **Няма възобновяване**, т.е. „пауза“ = отказ и ново изтегляне.
* 🔎 Най-много 2 паралелни експорта за целия NVR: третият получава **`429 export_busy` без `Retry-After`**. Това не е бан и не бива да се показва като такъв.
* `404 no_recordings`, `503 ffmpeg_missing`.

---

## 7. Хранилища (`/storage/*`)

| Метод и път | Роля | Бележки |
|---|---|---|
| `GET /storage/destinations` | operator | `{destinations:[{destination: View, capabilities, health}]}` |
| `POST /storage/destinations` | admin | **201** `{destination}` (≤ 16) |
| `PUT/DELETE /storage/destinations/{id}` | admin | празни `password`/`private_key`/`ca_pem` запазват старите стойности. Смяна на host/port/протокол изчиства `host_key` |
| `POST /storage/destinations/{id}/test` | admin | `{ok:true, report}` или `{ok:false, failure:{error, message, fingerprint}}` (200 и в двата случая) |
| `GET /storage/destinations/{id}/browse?path=` | admin | `{path, entries:[{name,is_dir,size}] ≤500}` |
| `POST /storage/sftp-fingerprint` | admin | `{host, port?}` → `{fingerprint:"SHA256:…"}`. Нищо не се записва. Админът поставя отпечатъка в `host_key` |
| `GET /storage/status` | всеки | `{configured, online, write_target}` |

`Destination = {name, protocol: dir|nfs|smb|sftp|ftp|ftps|webdav|webdavs, enabled, role: primary|backup|archive, host, port?, path, subdir, username, password, private_key, host_key, tls_verify, ca_pem, ftps_mode: ""|implicit|explicit, version, domain}`. Във View вместо тайните има `has_password`, `has_private_key`, `has_ca`, `insecure`.

`Health = {state, latency_ms, last_success, last_check, free_bytes, error, error_kind, consecutive_failures}`. Грешки на storage операции: `502 storage_auth|storage_connect|host_key_unconfirmed|host_key_mismatch|sd_refused|storage_timeout|invalid_path|storage_io`.

---

## 8. Мрежа и система

### 8.1 Tor, Yggdrasil и политика (`/network/*`)
| Метод и път | Роля | Бележки |
|---|---|---|
| `GET /network/status` | **operator** | `{port, lan_addresses, policy, tor:{settings, status, url, available}, yggdrasil:{settings, status, url, available, health}}` |
| `GET /network/diagnostics` | admin | Tor/Ygg статус + последните 30 реда лог |
| `PUT /network/policy` | admin | `{admin:{lan,tor,yggdrasil}, operator:{…}, viewer:{…}}`. `admin.lan=false` → `400 self_lockout` (проверено) |
| `PUT /network/tor` | admin | `{enabled, virtual_port?}`. `400 tor_missing` |
| `POST /network/tor/rotate` | admin | `{confirm:true}`, иначе `400 confirm_required`. **Onion адресът се сменя** |
| `PUT /network/yggdrasil` | admin | `{enabled, multicast?, if_name?: "auto"\|"none", max_bootstrap? ≤20}`. `400 yggdrasil_missing` |
| `POST /network/yggdrasil/rotate` | admin | `{confirm:true}`. **IPv6 адресът се сменя** |
| `POST /network/yggdrasil/restart` | admin | |
| `POST/PUT /network/yggdrasil/peers` | admin | `{uri, enabled?, priority?, description?}`. `400 invalid_peer`, `409 peer_exists` |
| `POST /network/yggdrasil/peers/remove` | admin | `{uri}` |
| `POST /network/yggdrasil/peers/import` | admin | `{text?, url?: https}` → `{found, added}` |
| `POST /network/yggdrasil/peers/test` | admin | `{results:[{uri, latency_ms, reachable}]}`. QUIC не може да се тества (`null`) |
| `POST /network/identity/backup` | admin | `{kind:"tor"\|"yggdrasil", passphrase}` → `{filename, data}` (шифрован JSON). Клиентът го записва през SAF |
| `POST /network/identity/verify` | admin | `{passphrase, data}` → `{kind, valid, identifier, matches_current}` |
| `POST /network/identity/restore` | admin | `{passphrase, data, confirm:true}`. `403 wrong_passphrase`, `400 bad_backup\|passphrase_too_short` |
| `GET /network/qr?target=tor\|yggdrasil` | **operator** | `image/svg+xml`. `404 no_address`, ако няма адрес (проверено) |

`TorStatus = {state: stopped|starting|bootstrapping|connected|failed, bootstrap 0..100, onion, error, binary, identity_saved, started}`
`YggStatus = {state: stopped|starting|running|failed, address, subnet, public_key, peers:[{remote, up, inbound, address, uptime_secs, last_error}], active_peers, error, binary, identity_saved, tun, started}`
`Peer = {uri, enabled, priority, description, source: "manual"|"bootstrap"}`. Валидни схеми: `tcp|tls|quic|ws|wss`, задължителен порт ≠ 0, ≤ 300 знака.

🔎 Бележки за клиента:
* QR кодът съдържа само URL-а от `tor.url` / `yggdrasil.url`. Приложението може да генерира QR **нативно** от тези полета (по-добро качество от SVG). И двата пътя изискват operator+.
* `tor.status.state=connected` означава само bootstrap 100 % на NVR-а. Достъпността на onion услугата **никога не е проверявана** (и в документацията на NVR-а).
* 🔎 **NVR-ът не приема входящи Yggdrasil peerings** (`Listen: []`). Телефонът не може да се „закачи“ директно за NVR-а. И двата възела трябва да са свързани към общата Yggdrasil мрежа (публични peers) или да се намерят с multicast в една LAN.
* При `if_name=none` NVR-ът е недостъпен през Ygg, макар `state=running`.

### 8.2 Мрежа на устройството (`/system/network*`, admin)
* `GET` → `{tool, can_configure, error, interfaces[], dns[], hostname, config:{interfaces:{name: IfaceCfg}, hostname}, external_manager, dhcp_client, pending: {interface, seconds_left}|null, log[], confirm_secs}`
* `POST /apply` `{interface, config: IfaceCfg}` → `{applied:true, confirm_within_secs}` (по подразбиране **60 s**). `IfaceCfg = {mode: unmanaged|static|dhcp, address?: "IP/prefix", gateway?, dns[≤3], mtu? 576..9000}`.
  Грешки: `409 change_pending`, `404 not_found`, `400 not_configurable|invalid_address|invalid_gateway|invalid_dns|…`, `503 ip_missing|no_dhcp_client`, `403 cannot_configure_network`, `502 network_apply_failed`.
* `POST /confirm` → `{saved:true}` или `409 nothing_pending`. `POST /revert` → `{reverted}`.
* 🔎 Сесията не е вързана за IP. Затова след смяна на адреса **същото cookie и CSRF** работят на новия адрес (стига мрежата да остане LAN). Клиентът изпраща `confirm` към новия адрес със същата сесия. Ако не успее за `confirm_within_secs`, NVR-ът сам връща старите настройки.
* `PUT /hostname` `{hostname}` → `{hostname}`. `400 invalid_hostname`, `403 cannot_set_hostname`.

### 8.3 RTSP re-stream (`/network/restream*`, admin)
`GET` → `{settings:{enabled, bind, port, cameras[], auth_required, username, ha1:""}, has_password, status:{clients[], error, feeds[], listening}, max_clients:16, realm:"KEEPER"}`
`PUT /settings` `{enabled, bind, port, cameras[], auth_required, username, password?}` (празна парола = запази; нова парола ≥ 8 знака; нов username без парола изчиства паролата).

### 8.4 Система
| Метод и път | Роля | Отговор |
|---|---|---|
| `GET /system/status` | всеки | `{metrics:{cpu_cores, cpu_percent, load[3], mem_available_kb, mem_total_kb, swap_*, temperature_c\|null, uptime_secs}, process_uptime_secs, sessions, intrusion:{active_bans}, sd_warnings[]}` |
| `GET /system/about` | всеки | `{host:{arch, model, os, pi_family, pointer_width, version}, port, lan_addresses, uptime_secs, sd_state, components[]}` |
| `GET /system/sd-protection` | operator | подробен доклад (вж. samples) |
| `GET /system/time` | всеки | `{now, local:{abbreviation, dst, utc_offset_secs}, next_change, settings:{timezone, ntp_enabled, servers[], interval_min}, tz_env, tzdata, ntp:{…}, can_set_clock, external_service}` |
| `GET /system/timezones` | всеки | `{zones:[IANA]}` |
| `PUT /system/time/settings` | admin | `Settings` → като `GET /system/time` |
| `POST /system/time/sync` | admin | → като `GET /system/time` |
| `POST /system/time/set` | admin | `{unix, confirm:true}`. `409 ntp_enabled`, `403 cannot_set_clock`, `400 confirm_required\|time_out_of_range` |
| `GET /system/watchdog` | operator | `{checks[{id,state,detail}], events[], hardware, healthy, heartbeat_age_s, last_tick, settings, systemd}` |
| `PUT /system/watchdog/settings` | admin | `{enabled, restart_stalled_cameras, exit_on_runtime_stall, stall_secs, hw_watchdog, hw_timeout_s, temp_warn_c}` |

🔎 `system/about`:
* Версията е в **`host.version`** (`"0.6.0"`), а не на най-горното ниво.
* **Няма стабилен идентификатор на устройството** (няма serial, machine-id или ключ). TOFU за DIRECT може да се закачи само за слаби признаци (`host.*`, `lan_addresses`, onion/ygg адрес, ако е известен). Приложението трябва да го казва честно (master prompt §8).
* Таблицата `components` още показва `tor`/`yggdrasil` като `"planned", "target":"v0.9"`, макар v0.6 да има тези функции. **Да не се използва за откриване на функции.** Наличието на Tor/Ygg се взима от `GET /network/status` (`available`).

---

## 9. Кодове на грешки и поведение на клиента

| Статус | `error` | Значение | Какво прави клиентът |
|---|---|---|---|
| 401 | `unauthorized` | няма сесия, изтекла е или е от друга мрежа | **единственият** случай за безшумен повторен вход (само ако „Запомни паролата“ е включено и не е 2FA акаунт), иначе към екрана за вход |
| 401 | `invalid_credentials` | грешен login | съобщение, без повторен опит |
| 401 | `invalid_code` | грешен или изтекъл 2FA код / предизвикателство | ново въвеждане; ако предизвикателството е изтекло → нов login |
| 403 | `csrf` | липсва или е грешен токен | `GET /auth/me` → нов `csrf` → **един** повторен опит |
| 403 | `bad_origin` | Origin ≠ Host | бъг в клиента (не пращаме Origin) |
| 403 | `network_denied` | ролята няма право на тази мрежа | ясно съобщение + предложение за друг транспорт |
| 403 | `forbidden` | недостатъчна роля | скрий или деактивирай функцията |
| 403 | `no_access` | няма право за камерата | плочка „NO ACCESS“ |
| 403 | `wrong_password`, `bad_setup_token`, `wrong_passphrase`, `cannot_*` | | съобщение |
| 404 | `not_found`, `no_address`, `no_recordings`, `no_identity` | | |
| 409 | `username_taken`, `last_admin`, `already_initialized`, `2fa_enabled`, `2fa_not_started`, `2fa_not_enabled`, `peer_exists`, `change_pending`, `nothing_pending`, `ntp_enabled` | | |
| 400 | `validation`, `invalid_*`, `url_has_credentials`, `too_many`, `self_lockout`, `confirm_required`, `passphrase_too_short`, `bad_backup`, `time_out_of_range`, `not_configurable`, `tor_missing`, `yggdrasil_missing` | | показва се преведено |
| 429 | `rate_limited` + `Retry-After` | бан или лимит | обратно броене, **без** автоматичен вход |
| 429 | `export_busy` (без `Retry-After`) | 2 експорта вече вървят | „Опитайте след малко“, не е бан |
| 5xx | `storage_error`, `internal`, `ffmpeg_missing`, `storage_*`, `no_frame`, `network_apply_failed`, `ip_missing`, `no_dhcp_client` | | |

---

## 10. Разлики спрямо master prompt-а (обобщение)

1. `dist/pinvr-x86_64` е v0.3.0. Контрактните тестове се пускат с binary, компилиран от кода.
2. H.265 **има** live HLS (HEVC/TS). „Няма live“ важи само за браузъри. За Android трябва проверка на устройство.
3. `recordings/file` връща ≤ 32 MiB на отговор (и 206 без Range). Нужен е chunk-ващ DataSource.
4. Експортът няма `Content-Length`, Range и възобновяване. `429 export_busy` е без `Retry-After`.
5. Има три вида 401: `unauthorized`, `invalid_credentials`, `invalid_code`. Безшумен повторен вход само при `unauthorized`.
6. Грешен 2FA код при вход е **401**, не 400.
7. Сесиите са вързани за мрежата (LAN/Tor/Ygg), не за IP.
8. `activity` е оценка на движение (0..254), не битрейт.
9. Графикът е в часовата зона на NVR-а, а понеделник е първият ден.
10. `system/about`: версията е в `host.version`, няма стабилен ID на устройството, а `components` е остарял за Tor/Ygg.
11. Setup на първия админ е възможен само от LAN. Токенът е само в лога на NVR-а.
12. Банът по IP при Tor е общ за всички Tor клиенти. Банът е на 5-ия грешен опит.
13. NVR-ът не приема входящи Yggdrasil peerings: телефонът и NVR-ът трябва да имат обща мрежа/peers.
14. `/sessions` няма id и няма отменяне на отделна сесия.
15. Скритата камера е `{camera:{id,name,enabled:true}, access:false}`.
