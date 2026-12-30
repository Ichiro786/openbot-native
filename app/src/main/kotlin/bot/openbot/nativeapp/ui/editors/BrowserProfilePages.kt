package bot.openbot.nativeapp.ui.editors

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*

/** Each profile is a browser of its own: its own sign-ins, cookies and way to the web. */
@Composable
internal fun Panel.browserProfilesPage() = load({ browserSetup() to agents().associate { it.string("id") to it.string("name") } }) { (setup, names) ->
    var profile by remember { mutableStateOf<BrowserProfile?>(null) }
    var proxy by remember { mutableStateOf<BrowserProxy?>(null) }
    var step by remember { mutableStateOf("") }
    val shut = { profile = null; proxy = null; step = "" }
    fun who(ids: List<String>) = ids.mapNotNull(names::get).joinToString().ifEmpty { "No agents" }
    Hint("Agents with the same profile share its sign-ins. Choose an agent’s profile in the agent’s Advanced settings.")
    SettingRow("Shared browser", who(setup.shared), Icons.Rounded.Language)
    records(setup.profiles) { row ->
        val way = setup.proxies.find { row.id in it.profiles }
        SettingRow(row.name, listOfNotNull(who(row.agents), way?.let { "through ${it.title}" }, row.tabs.takeIf { it > 0 }?.let { "$it open tabs" }).joinToString(" · "), Icons.Rounded.Language, onClick = { profile = row })
    }
    SettingRow("New profile", null, Icons.Rounded.Add, onClick = { step = "new" })
    if (api.has(BROWSER_PROXIES)) {
        SectionLabel("Proxies")
        Hint("A proxy is another computer that a profile’s pages go through, for example to appear in another country.")
        records(setup.proxies) { row ->
            SettingRow(row.title, listOfNotNull(row.failure, if (row.online) null else "Offline", if (row.profiles.isEmpty()) "Not used" else setup.profiles.filter { it.id in row.profiles }.joinToString { it.name }).joinToString(" · "), Icons.Rounded.VpnLock, onClick = { proxy = row })
        }
        SettingRow("New proxy", null, Icons.Rounded.Add, onClick = { step = "proxy" })
    }
    val at = profile; val by = proxy
    when {
        step == "new" -> TextDialog("New browser profile", "", "Name", 60, shut, "Add") { change { addBrowserProfile(it) } }
        step == "proxy" -> TextDialog("New proxy", "", "Address", 2_048, shut, "Add", note = "Like socks5://name:password@host:1080, or host:port for an HTTP proxy.") { change { saveProxy(it) } }
        at != null && step == "name" -> TextDialog("Rename the profile", at.name, "Name", 60, shut) { change { renameBrowserProfile(at.id, it) } }
        at != null && step == "way" -> GlassSheet(shut, "browser.profile.proxy") { sheet ->
            for ((id, title) in listOf<Pair<String?, String>>(null to "Straight from the server") + setup.proxies.map { it.id to it.title })
                SettingRow(title, if (setup.proxies.find { at.id in it.profiles }?.id == id) "In use" else null, onClick = { sheet.close { shut(); change { useProxy(at.id, id) } } })
        }
        at != null -> GlassSheet(shut, "browser.profile") { sheet ->
            SettingRow("Rename", at.name, onClick = { step = "name" })
            if (api.has(BROWSER_PROXIES)) SettingRow("How it reaches the web", setup.proxies.find { at.id in it.profiles }?.title ?: "Straight from the server", onClick = { step = "way" })
            SettingRow("Clear its data", "Signs it out everywhere", onClick = { sheet.close { shut(); change("Clear the cookies and saved data of ${at.name}? Its agents are signed out of every site.") { clearBrowserProfile(at.id) } } })
            SettingRow("Delete", "Its agents go back to the shared browser", onClick = { sheet.close { shut(); change("Delete ${at.name} and everything saved in it? ${who(at.agents)} will use the shared browser.") { deleteBrowserProfile(at.id) } } })
        }
        by != null && step == "edit" -> TextDialog("Change the proxy", by.address.orEmpty(), "Address", 2_048, shut, note = if (by.hasPassword) "The server keeps the password it has unless you type a new one, like name:password@host." else null) { text ->
            val keep = by.hasPassword && !Regex("//[^/@]*:[^/@]*@").containsMatchIn(text)
            change { saveProxy(text, by, keep) }
        }
        by != null -> GlassSheet(shut, "browser.proxy") { sheet ->
            by.failure?.let { Hint(it) }
            if (by.address != null) SettingRow("Change the address", by.title, onClick = { step = "edit" })
            SettingRow("Delete", null, onClick = { sheet.close { shut(); change("Delete the proxy ${by.title}?" + if (by.profiles.isEmpty()) "" else " The profiles that use it go straight to the web, so sites see the server’s own address.") { deleteProxy(by) } } })
        }
    }
}

@Composable
internal fun Panel.agentBrowserRows(id: String) = load({ agentBrowser(id) to browserSetup().profiles }) { (chosen, profiles) ->
    SectionLabel("Browser")
    PickRow("Browser profile", listOf("shared" to "Shared with other agents", "agent" to "Only this agent’s") + profiles.map { it.id to it.name }, chosen, "Decides which sign-ins it has") {
        change("Use another browser profile? The agent’s open tabs close.") { setAgentBrowser(id, it) }
    }
    if (chosen == "agent") TextButton({ change("Clear this agent’s browser data? It is signed out of every site.") { clearAgentBrowser(id) } }, enabled = !busy) { Text("Clear its browser data") }
}
