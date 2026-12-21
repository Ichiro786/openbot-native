package bot.openbot.nativeapp.ui.editors

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.ZoneId

private fun JsonObject.label(vararg keys: String) = keys.firstNotNullOfOrNull { text(it) }
private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.content

@Composable
internal fun Panel.serverPage(page: String, id: String) {
    when (page) {
        "usage" -> usagePage(id)
        "dashboard" -> load({ dashboard() }) { cards ->
            if (!api.has("dashboard-v1")) Text("Dashboard is not offered by this host.")
            records(cards) { card ->
                SettingRow(card.label("title", "name", "kind", "type") ?: "Card",
                    card.label("subtitle", "description", "value", "text"))
            }
        }
        "library" -> load({ folders() }) { snapshot ->
            val rows = runCatching { snapshot.rows("folders") }.getOrDefault(emptyList())
            records(rows) { folder ->
                var name by remember { mutableStateOf(folder.text("name").orEmpty()) }
                field("Folder name", name, 80) { name = it }
                val folderId = folder.text("id")
                if (folderId != null) action("Rename folder", name.isNotBlank() && name != folder.text("name")) {
                    renameFolder(folderId, name)
                }
            }
            load({ storage() }) { usage ->
                SectionLabel("Storage")
                SettingRow("Host storage", usage.number("usedBytes")?.let { "$it bytes used" }
                    ?: usage.label("summary", "text"))
            }
        }
        "tables" -> load({ tables() }) { rows ->
            records(rows) { table ->
                val name = table.text("name").orEmpty()
                SettingRow(name, table.number("rowCount")?.let { "$it rows" })
                if (name.isNotEmpty()) action("Delete table",
                    warning = "Permanently delete shared table $name and its rows?") { deleteTable(name) }
            }
        }
        "local-servers" -> load({ localServers() }) { snapshot ->
            Text("Local servers run on this selected online owner computer.",
                style = MaterialTheme.typography.bodyMedium)
            val rows = runCatching { snapshot.rows("servers") }.getOrDefault(emptyList())
            records(rows) { server ->
                SettingRow(server.label("name", "serverId") ?: "Server",
                    if (server["published"] == JsonPrimitive(true)) "Published" else "Not published")
            }
            snapshot.number("limit")?.let { SettingRow("Server limit", it) }
            var name by remember { mutableStateOf("") }
            field("New local server name", name, 32) { name = it }
            action("Create local server", name.trim().length in 6..32,
                warning = "Create local server ${name.trim()} on this computer?") { createLocal(name) }
            SectionLabel("Hosted servers")
            Text("Hosted plans, offers and setup use the account service and its purchase flow, " +
                "which this build does not bind yet. Joining with an invite link stays in pairing.",
                style = MaterialTheme.typography.bodyMedium)
        }
        else -> Text("Editor unavailable")
    }
}

@Composable
private fun Panel.usagePage(id: String) {
    var days by remember { mutableIntStateOf(7) }
    for (option in listOf(1, 7, 30)) {
        SettingRow("Last $option day${if (option == 1) "" else "s"}",
            if (days == option) "Selected" else null, onClick = { days = option })
    }
    key(days) {
        load({
            val end = LocalDate.now()
            usage(id.ifEmpty { null }, end.minusDays(days - 1L).toString(), end.toString(),
                ZoneId.systemDefault().id)
        }) { usage ->
            SettingRow("Processed tokens", usage.tokens.toString())
            SettingRow("Sessions", usage.sessions.toString())
            SettingRow("Turns", usage.turns.toString())
        }
    }
}
