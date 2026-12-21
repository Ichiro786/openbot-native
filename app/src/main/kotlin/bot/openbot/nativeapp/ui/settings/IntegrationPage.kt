package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.IntegrationSession

@Composable
internal fun IntegrationPage(ws: Workspace, title: String, onBack: () -> Unit, showCache: Boolean = false,
    content: @Composable (IntegrationSession, Long) -> Unit) {
    val session by ws.integrations.collectAsStateWithLifecycle()
    val cache by ws.cachedIntegrations.collectAsStateWithLifecycle()
    val peer = session ?: cache.takeIf { showCache }
    if (peer == null) {
        val state by ws.state.collectAsStateWithLifecycle()
        val link = state.link
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            GlassTopBar(title, onBack, subtitle = ws.saved.shown)
            Text(if (link is Link.Offline) "Server unavailable" else "Waiting for server",
                Modifier.padding(horizontal = androidx.compose.ui.unit.Dp(20f), vertical = androidx.compose.ui.unit.Dp(8f)))
            if (link is Link.Offline) TextButton(onClick = ws::retry) { Text("Retry") }
        }
    } else key(ws) {
        val revision by ws.integrationRevision.collectAsStateWithLifecycle()
        var resume by remember { mutableLongStateOf(-1) }
        LifecycleResumeEffect(peer) {
            resume++
            onPauseOrDispose {}
        }
        var connectionChange by remember { mutableLongStateOf(0L) }
        LaunchedEffect(peer) { connectionChange++ }
        content(peer, revision + resume.coerceAtLeast(0) + connectionChange)
    }
}
