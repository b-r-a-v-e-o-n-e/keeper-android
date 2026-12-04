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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import bg.keeper.app.LocalNav
import bg.keeper.app.devices.Checked
import bg.keeper.app.t
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.Field
import bg.keeper.app.ui.KV
import bg.keeper.app.ui.LoadView
import bg.keeper.app.ui.MsgView
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.SecureScreen
import bg.keeper.app.ui.Section
import bg.keeper.app.ui.SwitchRow
import bg.keeper.app.ui.act
import bg.keeper.app.ui.jo
import bg.keeper.app.ui.prim
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.rememberMsg
import bg.keeper.core.model.Decode
import bg.keeper.core.model.arr
import bg.keeper.core.model.bool
import bg.keeper.core.model.long
import bg.keeper.core.model.obj
import bg.keeper.core.model.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

private val ROLES get() = listOf("viewer" to t("Наблюдател", "Viewer"), "operator" to t("Оператор", "Operator"), "admin" to t("Администратор", "Administrator"))

@Composable
fun UsersScreen(onBack: () -> Unit) {
    SecureScreen()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val l = rememberLoad { it.api.getObject("/users") to it.api.getObject("/sessions") }
    var newName by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var newRole by remember { mutableStateOf("viewer") }
    val m = rememberMsg()
    Page(t("Потребители", "Users"), onBack = onBack) {
        LoadView(l) { (users, sessions) ->
            users.arr("users").mapNotNull { it as? JsonObject }.forEach { u ->
                Card(Modifier.fillMaxWidth().clickable { nav.push { UserEditScreen(u, onBack = { nav.pop(); l.reload() }) } }) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${u.str("username")} · ${u.str("role")}", style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull(
                                if (u.bool("disabled") == true) t("деактивиран", "disabled") else null,
                                if (u.bool("two_factor") == true) "2FA" else null,
                                if (u["cameras"] is JsonArray) t("ограничени камери", "restricted cameras") else null,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            Section(t("Нов потребител", "New user")) {
                Field(t("Име (3–32: букви, цифри . _ -)", "Name (3-32: letters, digits . _ -)"), newName, { newName = it })
                Field(t("Парола (10–128)", "Password (10-128)"), newPw, { newPw = it }, password = true)
                Choice(t("Роля", "Role"), ROLES, newRole) { newRole = it }
                Button(onClick = {
                    m.start()
                    scope.act({ e -> m.done(t("Създаден", "Created"))(e); if (e == null) { newName = ""; newPw = ""; l.reload() } }) {
                        it.api.send("POST", "/users", jo("username" to newName.trim(), "password" to newPw, "role" to newRole))
                    }
                }) { Text(t("Създай", "Create")) }
                MsgView(m)
            }
            Section(t("Активни сесии", "Active sessions")) {
                sessions.arr("sessions").mapNotNull { it as? JsonObject }.forEach { s ->
                    KV("${s.str("username")} (${s.str("role")})", "${s.str("ip")} · ${fmtDate(s.long("created"))}")
                }
                Text(t("NVR v0.6 не позволява прекратяване на отделна сесия; смяна на парола/роля прекратява сесиите на потребителя.", "NVR v0.6 cannot end a single session; changing a password/role ends that user's sessions."), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun UserEditScreen(u: JsonObject, onBack: () -> Unit) {
    SecureScreen()
    val scope = rememberCoroutineScope()
    val id = u.long("id") ?: return
    var roleS by remember { mutableStateOf(u.str("role") ?: "viewer") }
    var disabled by remember { mutableStateOf(u.bool("disabled") ?: false) }
    var pw by remember { mutableStateOf("") }
    val camsL = rememberLoad { Decode.cameras(it.api.getObject("/cameras")) }
    val initial = (u["cameras"] as? JsonArray)?.mapNotNull { it.prim() }
    var all by remember { mutableStateOf(initial == null) }
    val sel = remember { mutableStateListOf<String>().apply { addAll(initial.orEmpty()) } }
    val m = rememberMsg()
    Page(u.str("username") ?: "", onBack = onBack) {
        Section(t("Акаунт", "Account")) {
            Choice(t("Роля", "Role"), ROLES, roleS) { roleS = it }
            SwitchRow(t("Деактивиран", "Disabled"), disabled, { disabled = it })
            Field(t("Нова парола (празно = без промяна)", "New password (empty = unchanged)"), pw, { pw = it }, password = true)
            Button(onClick = {
                m.start()
                scope.act(m.done(t("Запазено; сесиите на потребителя са прекратени", "Saved; the user's sessions were ended"))) {
                    val body = if (pw.isEmpty()) jo("role" to roleS, "disabled" to disabled) else jo("role" to roleS, "disabled" to disabled, "password" to pw)
                    it.api.send("PATCH", "/users/$id", body)
                }
            }) { Text(t("Запази", "Save")) }
        }
        Section(t("Достъп до камери", "Camera access")) {
            SwitchRow(t("Всички камери", "All cameras"), all, { all = it })
            if (!all) LoadView(camsL) { cams -> cams.forEach { c -> Checked(c.name, c.id in sel) { on -> if (on) sel.add(c.id) else sel.remove(c.id) } } }
            OutlinedButton(onClick = {
                m.start()
                scope.act(m.done(t("Правата са запазени", "Access saved"))) { it.api.send("PUT", "/users/$id/access", jo("cameras" to (if (all) null else sel.toList()))) }
            }) { Text(t("Запази правата", "Save access")) }
        }
        MsgView(m)
        ButtonRow {
            if (u.bool("two_factor") == true) DangerButton(t("Нулирай 2FA", "Reset 2FA"), t("Потребителят ще влиза само с парола, докато не настрои 2FA отново.", "The user will sign in with the password only until 2FA is set up again.")) {
                m.start(); scope.act(m.done(t("2FA е нулирана", "2FA reset"))) { it.api.send("DELETE", "/users/$id/2fa", null) }
            }
            DangerButton(t("Изтрий", "Delete"), t("Да изтрия ли потребителя?", "Delete this user?")) {
                m.start(); scope.act({ e -> m.done("")(e); if (e == null) onBack() }) { it.api.send("DELETE", "/users/$id", null) }
            }
        }
    }
}

/** Intrusion protection: bans, recent attempts, policy, allow/block lists, manual ban/unban. */
@Composable
fun SecurityScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val l = rememberLoad { it.api.getObject("/security/intrusion") }
    val m = rememberMsg()
    Page(t("Защита от проникване", "Intrusion protection"), onBack = onBack) {
        LoadView(l) { s ->
            val p = s.obj("policy") ?: JsonObject(emptyMap())
            var maxF by remember { mutableStateOf((p.long("max_failures") ?: 5).toString()) }
            var window by remember { mutableStateOf((p.long("window_secs") ?: 600).toString()) }
            val bans = p.arr("ban_secs").mapNotNull { it.prim() }
            var ban1 by remember { mutableStateOf(bans.getOrElse(0) { "900" }) }
            var ban2 by remember { mutableStateOf(bans.getOrElse(1) { "3600" }) }
            var ban3 by remember { mutableStateOf(bans.getOrElse(2) { "86400" }) }
            var allow by remember { mutableStateOf(s.arr("allow").mapNotNull { it.prim() }.joinToString("\n")) }
            var block by remember { mutableStateOf(s.arr("block").mapNotNull { it.prim() }.joinToString("\n")) }
            var banIp by remember { mutableStateOf("") }
            var banMin by remember { mutableStateOf("60") }
            KV(t("Вашият адрес според NVR-а", "Your address as seen by the NVR"), s.str("your_ip"))
            Text(t("През Tor всички клиенти имат един адрес (fd00:7472::1): бан на него спира целия Tor достъп.", "Over Tor every client has one address (fd00:7472::1): banning it stops all Tor access."), style = MaterialTheme.typography.bodySmall)
            val snap = s.obj("snapshot")
            Section(t("Активни банове", "Active bans")) {
                val active = snap?.arr("active_bans")?.mapNotNull { it as? JsonObject }.orEmpty()
                if (active.isEmpty()) Text("—")
                active.forEach { b ->
                    val ip = b.str("ip") ?: ""
                    KV(ip, b.entries.filter { it.key != "ip" }.joinToString { "${it.key}=${it.value.prim() ?: it.value}" })
                    TextButton(onClick = { m.start(); scope.act({ e -> m.done(t("Разбанен", "Unbanned"))(e); l.reload() }) { it.api.send("POST", "/security/intrusion/unban", jo("ip" to ip)) } }) { Text(t("Разбан", "Unban")) }
                }
                Field(t("IP за бан", "IP to ban"), banIp, { banIp = it })
                Field(t("Минути (1–10080)", "Minutes (1-10080)"), banMin, { banMin = it.filter(Char::isDigit) }, number = true)
                OutlinedButton(onClick = {
                    m.start(); scope.act({ e -> m.done(t("Баннат", "Banned"))(e); l.reload() }) { it.api.send("POST", "/security/intrusion/ban", jo("ip" to banIp.trim(), "minutes" to (banMin.toIntOrNull() ?: 60), "reason" to "manual (app)")) }
                }) { Text(t("Бан", "Ban")) }
            }
            Section(t("Последни опити", "Recent attempts")) {
                snap?.arr("recent_attempts")?.mapNotNull { it as? JsonObject }?.takeLast(20)?.reversed()?.forEach { a ->
                    Text("${fmtDate(a.long("ts"))} ${a.str("ip")} ${a.str("username")} ${if (a.bool("ok") == true) "OK" else "FAIL"}", style = MaterialTheme.typography.bodySmall)
                }
            }
            Section(t("Политика", "Policy")) {
                Field(t("Макс. неуспехи", "Max failures"), maxF, { maxF = it.filter(Char::isDigit) }, number = true)
                Field(t("Прозорец (s)", "Window (s)"), window, { window = it.filter(Char::isDigit) }, number = true)
                Field(t("Бан 1 (s)", "Ban 1 (s)"), ban1, { ban1 = it.filter(Char::isDigit) }, number = true)
                Field(t("Бан 2 (s)", "Ban 2 (s)"), ban2, { ban2 = it.filter(Char::isDigit) }, number = true)
                Field(t("Бан 3+ (s)", "Ban 3+ (s)"), ban3, { ban3 = it.filter(Char::isDigit) }, number = true)
                Button(onClick = {
                    m.start(); scope.act({ e -> m.done(t("Запазено", "Saved"))(e); l.reload() }) {
                        it.api.send("PUT", "/security/policy", jo("max_failures" to (maxF.toIntOrNull() ?: 5), "window_secs" to (window.toLongOrNull() ?: 600), "ban_secs" to listOf(ban1, ban2, ban3).map { b -> b.toLongOrNull() ?: 900 }))
                    }
                }) { Text(t("Запази политиката", "Save policy")) }
            }
            Section(t("Списъци (IP/CIDR, по един на ред)", "Lists (IP/CIDR, one per line)")) {
                Field(t("Разрешени (никога не се банват)", "Allow (never banned)"), allow, { allow = it }, singleLine = false)
                Field(t("Блокирани", "Block"), block, { block = it }, singleLine = false)
                Button(onClick = {
                    m.start(); scope.act({ e -> m.done(t("Запазено", "Saved"))(e); l.reload() }) {
                        it.api.send("PUT", "/security/lists", jo("allow" to allow.lines().map { x -> x.trim() }.filter { x -> x.isNotEmpty() }, "block" to block.lines().map { x -> x.trim() }.filter { x -> x.isNotEmpty() }))
                    }
                }) { Text(t("Запази списъците", "Save lists")) }
            }
            MsgView(m)
        }
    }
}
