package bot.openbot.nativeapp.ui.editors

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*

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
        "library" -> libraryPage()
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
                val name = server.label("name", "serverId") ?: "Server"
                SettingRow(name, if (server["published"] == JsonPrimitive(true)) "Open to its members" else "Only on this computer", trailing = {
                    androidx.compose.material3.TextButton({ change("Delete $name for good? Its agents, chats and files are erased from this computer.") { deleteLocal(server.string("serverId")) } }, enabled = !busy) { Text("Delete") }
                })
            }
            snapshot.number("limit")?.let { SettingRow("Server limit", it) }
            var name by remember { mutableStateOf("") }
            field("New local server name", name, 32) { name = it }
            action("Create local server", name.trim().length in 6..32,
                warning = "Create local server ${name.trim()} on this computer?") { createLocal(name) }
            SettingRow("Rent a server from OpenBot", "It runs without a computer of yours", onClick = { open("hosted") })
        }
        else -> Text("Editor unavailable")
    }
}
