package bg.keeper.app.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import bg.keeper.app.LocalNav
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.Field
import bg.keeper.app.ui.LoadView
import bg.keeper.app.ui.MsgView
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.Section
import bg.keeper.app.ui.SwitchRow
import bg.keeper.app.ui.act
import bg.keeper.app.ui.jo
import bg.keeper.app.ui.prim
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.rememberMsg
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.model.Role
import bg.keeper.core.model.arr
import bg.keeper.core.model.bool
import bg.keeper.core.model.long
import bg.keeper.core.model.obj
import bg.keeper.core.model.str
import kotlinx.serialization.json.JsonObject

@Composable
fun StorageScreen(onBack: () -> Unit) {
    val nav = LocalNav.current
    val l = rememberLoad { it.api.getObject("/storage/destinations") }
    val admin = role() == Role.ADMIN
    Page(t("Хранилища", "Storage"), onBack = onBack) {
        LoadView(l) { list ->
            list.arr("destinations").mapNotNull { it as? JsonObject }.forEach { item ->
                val d = item.obj("destination") ?: return@forEach
                val h = item.obj("health")
                Card(Modifier.fillMaxWidth().clickable(enabled = admin) { nav.push { StorageEditScreen(d, onBack = { nav.pop(); l.reload() }) } }) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${d.str("name")} · ${d.str("protocol")} · ${d.str("role")}", style = MaterialTheme.typography.titleMedium)
                        val online = h?.str("state") == "online"
                        Badge((h?.str("state") ?: "?") + (h?.long("free_bytes")?.let { " · " + t("свободно", "free") + " ${it / 1_073_741_824} GiB" } ?: ""), if (online) KeeperColors.ok else KeeperColors.bad)
                        h?.str("error")?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        if (d.bool("enabled") == false) Text(t("изключено", "disabled"))
                    }
                }
            }
            if (admin) Button(onClick = { nav.push { StorageEditScreen(null, onBack = { nav.pop(); l.reload() }) } }) { Text(t("Добави хранилище", "Add storage")) }
        }
    }
}

@Composable
fun StorageEditScreen(existing: JsonObject?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val e = existing ?: JsonObject(emptyMap())
    val id = e.str("id")
    var name by remember { mutableStateOf(e.str("name") ?: "") }
    var protocol by remember { mutableStateOf(e.str("protocol") ?: "sftp") }
    var enabled by remember { mutableStateOf(e.bool("enabled") ?: true) }
    var roleS by remember { mutableStateOf(e.str("role") ?: "primary") }
    var host by remember { mutableStateOf(e.str("host") ?: "") }
    var port by remember { mutableStateOf(e.long("port")?.toString() ?: "") }
    var path by remember { mutableStateOf(e.str("path") ?: "") }
    var subdir by remember { mutableStateOf(e.str("subdir") ?: "") }
    var user by remember { mutableStateOf(e.str("username") ?: "") }
    var pass by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var hostKey by remember { mutableStateOf(e.str("host_key") ?: "") }
    var tlsVerify by remember { mutableStateOf(e.bool("tls_verify") ?: true) }
    var ca by remember { mutableStateOf("") }
    var ftpsMode by remember { mutableStateOf(e.str("ftps_mode") ?: "") }
    var version by remember { mutableStateOf(e.str("version") ?: "") }
    var domain by remember { mutableStateOf(e.str("domain") ?: "") }
    var fingerprint by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<String?>(null) }
    val m = rememberMsg()

    fun body() = jo(
        "name" to name.trim(), "protocol" to protocol, "enabled" to enabled, "role" to roleS, "host" to host.trim(),
        "port" to port.toIntOrNull(), "path" to path.trim(), "subdir" to subdir.trim(), "username" to user, "password" to pass,
        "private_key" to key, "host_key" to hostKey.trim(), "tls_verify" to tlsVerify, "ca_pem" to ca, "ftps_mode" to ftpsMode,
        "version" to version, "domain" to domain,
    )

    Page(if (id == null) t("Ново хранилище", "New storage") else name, onBack = onBack) {
        Section(t("Дестинация", "Destination")) {
            Field(t("Име", "Name"), name, { name = it })
            Choice(t("Протокол", "Protocol"), listOf("dir", "sftp", "ftp", "ftps", "webdav", "webdavs", "nfs", "smb").map { it to it.uppercase() }, protocol) { protocol = it }
            Choice(t("Роля", "Role"), listOf("primary" to t("основно", "primary"), "backup" to t("резервно", "backup"), "archive" to t("архив", "archive")), roleS) { roleS = it }
            SwitchRow(t("Включено", "Enabled"), enabled, { enabled = it })
            if (protocol != "dir") {
                Field(t("Хост", "Host"), host, { host = it })
                Field(t("Порт (празно = по подразбиране)", "Port (empty = default)"), port, { port = it.filter(Char::isDigit) }, number = true)
            }
            Field(
                when (protocol) {
                    "dir" -> t("Абсолютен път", "Absolute path")
                    "nfs" -> t("Export път", "Export path")
                    "smb" -> t("Име на share", "Share name")
                    else -> t("Базова папка", "Base directory")
                },
                path, { path = it },
            )
            if (protocol == "nfs" || protocol == "smb") Field(t("Подпапка", "Subdirectory"), subdir, { subdir = it })
            if (protocol != "dir" && protocol != "nfs") {
                Field(t("Потребител", "User"), user, { user = it })
                Field(if (e.bool("has_password") == true) t("Парола (празно = без промяна)", "Password (empty = unchanged)") else t("Парола", "Password"), pass, { pass = it }, password = true)
            }
            if (protocol == "sftp") {
                Field(if (e.bool("has_private_key") == true) t("Частен ключ (празно = без промяна)", "Private key (empty = unchanged)") else t("Частен ключ (PEM/OpenSSH, по избор)", "Private key (PEM/OpenSSH, optional)"), key, { key = it }, singleLine = false)
                Field(t("Потвърден host key (SHA256:…)", "Confirmed host key (SHA256:…)"), hostKey, { hostKey = it })
                OutlinedButton(onClick = {
                    m.start()
                    scope.act(m.done("")) { fingerprint = it.api.send("POST", "/storage/sftp-fingerprint", jo("host" to host.trim(), "port" to port.toIntOrNull())).str("fingerprint") }
                }) { Text(t("Вземи отпечатъка на сървъра", "Fetch server fingerprint")) }
                fingerprint?.let { fp ->
                    Text(t("Сървърът представя: $fp\nСравнете го по друг канал преди да го приемете.", "The server presents: $fp\nCompare it out of band before accepting."))
                    Button(onClick = { hostKey = fp }) { Text(t("Приемам този отпечатък", "Accept this fingerprint")) }
                }
            }
            if (protocol == "ftps" || protocol == "webdavs") {
                SwitchRow(t("Проверявай сертификата", "Verify certificate"), tlsVerify, { tlsVerify = it })
                Field(if (e.bool("has_ca") == true) t("Допълнителен CA (празно = без промяна)", "Extra CA (empty = unchanged)") else t("Допълнителен CA (PEM)", "Extra CA (PEM)"), ca, { ca = it }, singleLine = false)
            }
            if (protocol == "ftps") Choice("FTPS", listOf("" to "explicit", "implicit" to "implicit"), ftpsMode) { ftpsMode = it }
            if (protocol == "smb" || protocol == "nfs") Field(t("Версия на протокола", "Protocol version"), version, { version = it })
            if (protocol == "smb") Field(t("Домейн", "Domain"), domain, { domain = it })
            if (e.bool("insecure") == true) Badge(t("Некриптирана връзка към хранилището", "Unencrypted connection to the storage"), KeeperColors.warn)
        }
        MsgView(m)
        report?.let { Text(it) }
        ButtonRow {
            Button(onClick = {
                m.start()
                scope.act({ err -> m.done(t("Запазено", "Saved"))(err); if (err == null) onBack() }) {
                    if (id == null) it.api.send("POST", "/storage/destinations", body()) else it.api.send("PUT", "/storage/destinations/$id", body())
                }
            }) { Text(t("Запази", "Save")) }
            if (id != null) {
                OutlinedButton(onClick = {
                    m.start(); report = null
                    scope.act(m.done("")) {
                        val r = it.api.send("POST", "/storage/destinations/$id/test", null)
                        report = if (r.bool("ok") == true) "OK: " + (r.obj("report")?.entries?.joinToString { (k, v) -> "$k=${v.prim() ?: v}" } ?: "")
                        else t("ГРЕШКА: ", "FAILED: ") + (r.obj("failure")?.let { f -> "${f.str("error")} ${f.str("message") ?: ""}" } ?: "")
                    }
                }) { Text(t("Тест", "Test")) }
                DangerButton(t("Изтрий", "Delete"), t("Да изтрия ли дестинацията? Файловете на нея остават.", "Delete this destination? Files on it stay.")) {
                    m.start(); scope.act({ err -> m.done("")(err); if (err == null) onBack() }) { it.api.send("DELETE", "/storage/destinations/$id", null) }
                }
            }
        }
        if (id != null) BrowseSection(id)
    }
}

@Composable
private fun BrowseSection(id: String) {
    var path by remember { mutableStateOf("") }
    val l = rememberLoad(path) { it.api.getObject("/storage/destinations/$id/browse" + bg.keeper.core.api.KeeperApi.query("path" to path)) }
    Section(t("Разглеждане", "Browse") + ": /$path") {
        if (path.isNotEmpty()) OutlinedButton(onClick = { path = path.substringBeforeLast('/', "") }) { Text("..") }
        LoadView(l) { r ->
            r.arr("entries").mapNotNull { it as? JsonObject }.take(200).forEach { en ->
                val dir = en.bool("is_dir") == true
                Text(
                    (if (dir) "📁 " else "") + en.str("name") + (if (!dir) "  ${(en.long("size") ?: 0) / 1024} KiB" else ""),
                    modifier = Modifier.clickable(enabled = dir) { path = (if (path.isEmpty()) "" else "$path/") + en.str("name") },
                )
            }
        }
    }
}
