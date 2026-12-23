package bot.openbot.nativeapp.platform

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.ui.avatar.PlushFace
import bot.openbot.nativeapp.ui.avatar.PlushMascot
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import io.github.ichiro786.openbotnative.data.openbot.Panel
import io.github.ichiro786.openbotnative.data.openbot.Tile
import java.text.DateFormat
import java.util.Date

@Composable
private fun Picker(title: Int, close: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(onDismissRequest = close, icon = { PlushMascot(PlushFace.Wide, Modifier.size(56.dp)) },
        title = { Text(stringResource(title)) }, text = content,
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.platform_close)) } })
}

@Composable
internal fun PanelDialog(panel: Panel, state: PanelState, close: () -> Unit, open: (Tile) -> Unit) {
    Picker(panel.title(), close) {
        val rows = state.view?.rows(panel)
        if (rows.isNullOrEmpty()) {
            Text(stringResource(if (rows == null) R.string.platform_offline else panel.empty(state.calendar)))
        } else LazyColumn(Modifier.heightIn(max = 400.dp)) {
            items(rows) { row ->
                FilledTonalButton(onClick = { open(row) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (panel == Panel.ROUTINES) row.name + " · " +
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(row.time))
                    else row.name)
                }
            }
        }
    }
}

class WidgetConfig : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val manager = AppWidgetManager.getInstance(this)
        if (manager.getAppWidgetInfo(id)?.provider != ComponentName(this, CustomWidget::class.java)) {
            finish()
            return
        }
        setContent {
            OpenBotTheme(Appearance()) {
                Picker(R.string.platform_custom, { finish() }) {
                    LazyColumn {
                        items(Panel.entries - Panel.NEW) { panel ->
                            FilledTonalButton(modifier = Modifier.fillMaxWidth(), onClick = {
                                widgets().edit().putString("type$id", panel.name).apply()
                                CustomWidget().onUpdate(this@WidgetConfig, manager, intArrayOf(id))
                                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                                finish()
                            }) { Text(stringResource(panel.title())) }
                        }
                    }
                }
            }
        }
    }
}
