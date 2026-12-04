# Транспорти: Tor и Yggdrasil

> Статус към M4: **кодът е написан, но не е компилиран и не е тестван срещу NVR** (вж. `not-verified.md`).
> * Tor: `app/.../net/Stacks.kt` (`TorStack`), библиотека `info.guardianproject:tor-android` + `jtorctl`. Собственият torrc задава `SocksPort 127.0.0.1:auto`. „Готов“ означава SOCKS порт и bootstrap 100 %.
> * Yggdrasil: `yggmobile/yggmobile.go` (yggdrasil-go core + yggstack netstack + go-socks5 на 127.0.0.1:0). SOCKS-ът пропуска само CONNECT към 200::/7 и резолвира само IP литерали. `YggStack` в Kotlin счита възела за „готов“ при отворен SOCKS порт и поне 1 свързан peer.
> * И двата стека работят в foreground услуга (`NetService`, тип `specialUse`) с действие „Спри“.

## Изисквания от страна на NVR-а (от кода на v0.6, вж. api-contract §1, §8)
* Tor: onion v3, virtual port по подразбиране 17080. Всички Tor клиенти се виждат като `fd00:7472::1`, затова банът за налучкване важи за всички тях наведнъж.
* Yggdrasil: NVR-ът слуша само на собствения си ygg адрес (при `if_name=auto` + TUN) и **не приема входящи peerings** (`Listen: []`). Телефонният възел трябва да стигне NVR-а през общата мрежа: публични peers и от двете страни или multicast в една LAN.
* Сесията е вързана за мрежата: вход през Tor създава Tor сесия.

## Tor (M3)
* Кандидат: Guardian Project **tor-android**. На Maven Central е `info.guardianproject:tor-android`, налична версия `0.4.8.17.2`, лиценз **BSD-3-Clause**. README-то на проекта описва ABI `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`, а сборката е с tor 0.4.8.21. Проверено от публичните страници, не от сборка.
* Конфигурация: собствен torrc в private storage, `SocksPort 127.0.0.1:auto` (случаен порт, само loopback), `ControlPort` само ако е нужен за bootstrap %/NEWNYM, с cookie автентикация. Целта се подава неразрешена (socks5h). OkHttp го прави сам при `Proxy.Type.SOCKS`.
* Foreground service: типът за Android 14+ се избира в M3. Кандидат е `dataSync` или `specialUse` с обосновка за Play; трябва да се провери кой е приемлив.
* Алтернатива за оценка: Arti (Rust). Решението е в M3 след измерване на размера на APK и на bootstrap времето.
* Ограничения в UI: по подразбиране 1 live поток (макс. 2), предупреждение за обем, препоръка за профил „Лек/Минимален“.

## Yggdrasil (M4)
* Цел: възел вътре в приложението, **без `VpnService`**. Подход: `yggdrasil-go` core + userspace netstack (gVisor), изложен като loopback SOCKS5, по модела на **yggstack**. Yggstack описва SOCKS5 прокси и TCP forwarder без TUN.
* Доказателство за осъществимост (чуждо, непроверено от нас): приложението „Ygg Proxy“ (`net.homodian.yggproxy`, F-Droid, ноември 2026) пуска SOCKS5/HTTP прокси към Yggdrasil без VPN и без root. Използва foreground service, Yggdrasil core 0.5.14 и netstack, производен от yggstack.
* Лиценз: в описанието на Ygg Proxy Yggdrasil core е отбелязан като **LGPLv3 with linking exception**. Изключението трябва да се потвърди от `LICENSE` на `yggdrasil-go` в M4. Ако е налице, статичното свързване в AAR не задължава кода на приложението. Ако не е, трябва да се осигури възможност за повторно свързване (master prompt §5.2).
* Сборка: `gomobile bind` → AAR за трите ABI. Go toolchain има в средата, но Android NDK/SDK няма, затова сборката на AAR е за машина с NDK.
* Peers: ръчен списък + импорт + TCP тест, като на NVR-а. Логиката (`valid_peer_uri`, `parse_peer_list`, `select_peers`) е проста и може да се пренесе в core 1:1. Примерният списък е маркиран „пример“.
* Резервен вариант: официалното Yggdrasil Android приложение (VpnService) само като **изрично** външно изискване, с доклад за блокера.

## Ръчен тестов план (за реално устройство, M3/M4)
1. NVR с включен Tor: `GET /network/status` → `tor.status.state=connected`, `bootstrap=100`. Сканиране на QR от уеб интерфейса.
2. Телефон на мобилни данни (без LAN): Tor bootstrap % се вижда в приложението → вход → Home → 1 live плочка. Измерват се: време до първи кадър, латентност на live, KB/s, батерия за 10 мин.
3. 5 грешни пароли през Tor → `429` с обратно броене, без автоматични опити. Входът през LAN трябва да работи.
4. Yggdrasil: NVR с `if_name=auto`, 3 публични peers. Телефонът с други 3 публични peers → вход през ygg адреса. Повтаря се т. 2.
5. Смяна на транспорт за същия профил → нов вход (сесията е вързана за мрежата).
