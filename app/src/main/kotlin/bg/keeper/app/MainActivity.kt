package bg.keeper.app

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bg.keeper.app.ui.theme.KeeperTheme

class KeeperApp : Application()

/** M0 shell: one-row bottom navigation (Home, Live, Playback, Cameras, Settings). Screens are filled from M1 on. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { KeeperTheme { KeeperShell() } }
    }
}

private enum class Tab(@StringRes val label: Int, val icon: ImageVector, val milestone: String) {
    HOME(R.string.tab_home, Icons.Filled.Home, "M1"),
    LIVE(R.string.tab_live, Icons.Filled.PlayArrow, "M1"),
    PLAYBACK(R.string.tab_playback, Icons.Filled.DateRange, "M1"),
    CAMERAS(R.string.tab_cameras, Icons.Filled.List, "M2"),
    SETTINGS(R.string.tab_settings, Icons.Filled.Settings, "M2"),
}

@Composable
private fun KeeperShell() {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = t == tab,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(stringResource(t.label)) },
                    )
                }
            }
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text(stringResource(R.string.m0_banner), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.m0_placeholder, tab.milestone), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
