package bg.keeper.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.draw.clip
import bg.keeper.app.ui.theme.LocalKeeper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import bg.keeper.app.net.Connection
import bg.keeper.app.net.Connector
import bg.keeper.app.net.text
import bg.keeper.app.t
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.api.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------------------------------------ async helpers

sealed class Load<out T> {
    data object Loading : Load<Nothing>()
    data class Ok<T>(val value: T) : Load<T>()
    data class Err(val message: String) : Load<Nothing>()
}

class Loader<T>(val state: MutableState<Load<T>>, private val reloadCounter: MutableState<Int>) {
    val value: Load<T> get() = state.value
    fun reload() {
        reloadCounter.value++
    }
}

/** Loads [block] on the IO dispatcher with the active connection; re-runs on [reload]. */
@Composable
fun <T> rememberLoad(vararg keys: Any?, block: (Connection) -> T): Loader<T> {
    val state = remember { mutableStateOf<Load<T>>(Load.Loading) }
    val counter = remember { mutableIntStateOf(0) }
    val c = Connector.active.value
    LaunchedEffect(c, counter.intValue, *keys) {
        if (c == null) return@LaunchedEffect
        if (state.value !is Load.Ok) state.value = Load.Loading
        state.value = try {
            Load.Ok(withContext(Dispatchers.IO) { block(c) })
        } catch (e: ApiException) {
            Load.Err(e.text())
        } catch (e: Exception) {
            Load.Err(e.message ?: e.javaClass.simpleName)
        }
    }
    return remember(state, counter) {
        @Suppress("UNCHECKED_CAST")
        Loader(state, counter as MutableState<Int>)
    }
}

/** Runs an action against the NVR and reports the result through [onDone] (null = success). */
fun CoroutineScope.act(onDone: (String?) -> Unit, block: (Connection) -> Unit) {
    val c = Connector.active.value ?: return onDone(t("Няма връзка", "Not connected"))
    launch {
        val err = try {
            withContext(Dispatchers.IO) { block(c) }
            null
        } catch (e: ApiException) {
            e.text()
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
        onDone(err)
    }
}

// ------------------------------------------------------------------------------------------------ layout helpers

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: (() -> Unit)?, actions: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = { KTopBar(title, onBack, actions) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { inner ->
        Column(
            Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/** Centered title bar like the reference app: back chevron left, actions right. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KTopBar(title: String, onBack: (() -> Unit)?, actions: @Composable () -> Unit = {}, navigation: (@Composable () -> Unit)? = null) {
    val x = LocalKeeper.current
    CenterAlignedTopAppBar(
        title = { Text(title, maxLines = 1, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
            when {
                navigation != null -> navigation()
                onBack != null -> IconButton(onClick = onBack) { KIcon(KI.BACK, MaterialTheme.colorScheme.onSurface) }
            }
        },
        actions = { actions() },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
            containerColor = if (x.dark) MaterialTheme.colorScheme.background else x.card,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    )
}

/** Round outlined action with a label under it (Talk / Audio / Snapshot … row of the reference app). */
@Composable
fun RoundAction(icon: KI, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, active: Boolean = false) {
    val col = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(52.dp).clip(CircleShape).border(1.3.dp, col, CircleShape),
            contentAlignment = Alignment.Center,
        ) { KIcon(icon, col, size = 26.dp) }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = col, maxLines = 1)
    }
}

/** Square cell of the function grid (1 CH / 4 CH / PlayBack …). */
@Composable
fun GridCell(icon: KI, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, enabled: Boolean = true) {
    val x = LocalKeeper.current
    val col = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier.border(0.5.dp, x.divider).background(x.card).clickable(enabled = enabled, onClick = onClick).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KIcon(icon, col, size = 34.dp)
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (selected) col else MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/** Settings list row: icon, label, optional value, chevron. */
@Composable
fun ListRow(label: String, icon: KI? = null, value: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    val x = LocalKeeper.current
    Column(Modifier.fillMaxWidth().background(x.card).clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                KIcon(icon, if (danger) MaterialTheme.colorScheme.error else x.iconTint, size = 24.dp)
                Spacer(Modifier.width(14.dp))
            }
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (value != null) Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            KIcon(KI.CHEVRON, MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(x.divider))
    }
}

/** Group of [ListRow]s on one card. */
@Composable
fun ListGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)), content = content)
    }
}

/** Rounded status label ("Online" pill). */
@Composable
fun StatusPill(text: String, color: Color) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** Three-way segmented choice (theme: auto / light / dark). */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp)) {
        options.forEach { (v, label) ->
            val on = v == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { onSelect(v) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
        }
    }
}

@Composable
fun <T> LoadView(l: Loader<T>, content: @Composable (T) -> Unit) {
    when (val v = l.value) {
        Load.Loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Load.Err -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ErrorText(v.message)
            OutlinedButton(onClick = { l.reload() }) { Text(t("Опитай пак", "Retry")) }
        }
        is Load.Ok -> content(v.value)
    }
}

@Composable
fun ErrorText(msg: String?) {
    if (!msg.isNullOrBlank()) Text(msg, color = MaterialTheme.colorScheme.error)
}

@Composable
fun InfoText(msg: String?) {
    if (!msg.isNullOrBlank()) Text(msg, color = KeeperColors.ok)
}

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val x = LocalKeeper.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(x.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
fun KV(k: String, v: String?) {
    Row(Modifier.fillMaxWidth()) {
        Text(k, Modifier.weight(0.45f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(v ?: "—", Modifier.weight(0.55f))
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, password: Boolean = false, number: Boolean = false, singleLine: Boolean = true, enabled: Boolean = true) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        enabled = enabled,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                password -> KeyboardType.Password
                number -> KeyboardType.Number
                else -> KeyboardType.Text
            },
            autoCorrectEnabled = false,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, format: (Float) -> String, onChange: (Float) -> Unit) {
    Column {
        Text("$label: ${format(value)}")
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

/** Drop-down choice built from stable APIs only (OutlinedTextField + DropdownMenu). */
@Composable
fun <T> Choice(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == selected }?.second ?: selected.toString(),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { Text("▾") },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.matchParentSize().clickable { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (v, text) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(v); open = false })
            }
        }
    }
}

@Composable
fun ButtonRow(content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
fun Confirm(title: String, text: String, confirm: String = t("Потвърди", "Confirm"), onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { Button(onClick = { onConfirm(); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Отказ", "Cancel")) } },
    )
}

@Composable
fun Badge(text: String, color: Color) {
    Text(text, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
}

@Composable
fun Gap() = Spacer(Modifier.width(8.dp))

/** Status / result line used under action buttons. */
class Msg {
    var err by mutableStateOf<String?>(null)
    var ok by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    fun done(okText: String): (String?) -> Unit = { e ->
        busy = false
        err = e
        ok = if (e == null) okText else null
    }

    fun start() {
        busy = true; err = null; ok = null
    }
}

@Composable
fun rememberMsg() = remember { Msg() }

@Composable
fun MsgView(m: Msg) {
    if (m.busy) CircularProgressIndicator()
    ErrorText(m.err)
    InfoText(m.ok)
}

@Composable
fun rememberScope() = rememberCoroutineScope()

/** Marks the current screen as secret (FLAG_SECURE) while it is shown. */
@Composable
fun SecureScreen() {
    val flag = bg.keeper.app.LocalSecure.current
    androidx.compose.runtime.DisposableEffect(flag) {
        flag?.push()
        onDispose { flag?.pop() }
    }
}
