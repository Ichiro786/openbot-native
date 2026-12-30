package bot.openbot.nativeapp.ui.editors

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.avatar.channelIcons
import bot.openbot.nativeapp.ui.chat.ChartCard
import bot.openbot.nativeapp.ui.chat.MarkdownText
import bot.openbot.nativeapp.ui.chat.Sparkline
import bot.openbot.nativeapp.ui.chat.chartColors
import bot.openbot.nativeapp.ui.chat.goodText
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

/** The board as it was last read. The cards and the pages come from two calls, and either can be missing on an older host. */
internal class Board(val cards: Dashboard?, val pages: DashPages?)

private suspend fun IntegrationSession.board() = Board(if (can(DASHBOARD)) dashboard() else null, if (can(DASHBOARD_PAGES)) dashPages() else null)

@Composable
internal fun DashboardScreen(ws: Workspace, peer: IntegrationSession, start: String, revision: Long, navigate: (String) -> Unit) {
    val desk = rememberDesk<Board>(peer)
    val state by ws.state.collectAsStateWithLifecycle()
    // A page's id, or `:tab` for the cards of one tab, or `:` for the cards without one.
    var chosen by rememberSaveable { mutableStateOf(start) }
    var menu by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(peer, revision) { if (desk.value != null) delay(300); desk.read { peer.board() } }
    val board = desk.value
    if (board == null) { if (desk.problem == null) SettingsSkeleton(4) else Problem(desk) { peer.board() }; return }
    val cards = board.cards?.cards.orEmpty(); val pages = board.pages?.pages.orEmpty(); val tabs = board.cards?.tabs.orEmpty()
    if (cards.isEmpty() && pages.isEmpty() && tabs.isEmpty()) {
        Empty("Nothing on the dashboard yet", "Ask an agent for one in its chat, for example: put my open tasks on the dashboard.", Modifier.fillMaxWidth())
        return
    }
    val loose = cards.any { it.tab == null || tabs.none { tab -> tab.first == it.tab } }
    val places = pages.map { it.id to it.title } + (if (loose) listOf(":" to "Cards") else emptyList()) + tabs.map { ":" + it.first to it.second }
    val open = places.firstOrNull { it.first == chosen }?.first ?: board.pages?.main?.takeIf { main -> pages.any { it.id == main } } ?: places.firstOrNull { it.first == ":" }?.first ?: places.first().first
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            for ((id, name) in places) FilterChip(id == open, { if (id == open) menu = id else chosen = id }, { Text(name, maxLines = 1) },
                leadingIcon = pages.find { it.id == id }?.icon?.let(channelIcons::get)?.let { icon -> { Icon(icon, null, Modifier.size(18.dp)) } },
                trailingIcon = if (id == open && id != ":") ({ Icon(Icons.Rounded.MoreVert, "Change $name", Modifier.size(18.dp)) }) else null)
            if (peer.can("dashboard-card-tabs-v1")) AssistChip({ menu = "+" }, { Text("Tab") }, leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) })
        }
        desk.problem?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error) }
        if (desk.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        val page = pages.find { it.id == open }
        if (page != null) key(page.id) { PageView(ws, peer, page, state.bots.find { it.id == page.agent }?.name ?: "the agent", { id -> if (pages.any { it.id == id }) chosen = id }, navigate) }
        else key(open) {
            val shown = cards.filter { card -> if (open == ":") tabs.none { it.first == card.tab } else ":" + card.tab == open }
            CardGrid(ws, peer, desk, shown, tabs, navigate)
        }
    }
    val wanted = menu ?: return
    val page = pages.find { it.id == wanted }
    if (wanted == "+") TextDialog("New tab", "", "Name", 40, { menu = null }, "Add") { name ->
        menu = null
        desk.act { peer.changeDashboard("add-tab") { put("tabId", "tab-" + java.util.UUID.randomUUID().toString().take(12)); put("name", name.trim()) }; peer.board() }
    } else if (page != null) PageMenu(peer, desk, page, board.pages!!) { menu = null }
    else tabs.find { ":" + it.first == wanted }?.let { TabMenu(peer, desk, it, tabs, cards.count { card -> card.tab == it.first }) { menu = null } } ?: run { menu = null }
}

@Composable
private fun <T> Problem(desk: Desk<T>, again: suspend () -> T) = Empty("The dashboard couldn’t be read", desk.problem.orEmpty(), Modifier.fillMaxWidth()) { FilledTonalButton({ desk.act(again) }, enabled = !desk.busy) { Text("Try again") } }

@Composable
private fun TabMenu(peer: IntegrationSession, desk: Desk<Board>, tab: Pair<String, String>, tabs: List<Pair<String, String>>, cards: Int, close: () -> Unit) {
    var step by remember { mutableStateOf("") }
    fun act(type: String, body: JsonObjectBuilder.() -> Unit = {}) { close(); desk.act { peer.changeDashboard(type) { put("tabId", tab.first); body() }; peer.board() } }
    when (step) {
        "name" -> TextDialog("Rename the tab", tab.second, "Name", 40, close, "Save") { act("rename-tab") { put("name", it.trim()) } }
        "remove" -> AskDialog("Remove the tab ${tab.second}?", if (cards == 0) "It holds no cards." else "Its cards stay on the dashboard, under Cards.", "Remove", close) { act("remove-tab") }
        else -> GlassSheet(close, "dashboard.tab") { _ ->
            val at = tabs.indexOf(tab)
            SettingRow("Rename", null, Icons.Rounded.Edit, onClick = { step = "name" })
            if (at > 0) SettingRow("Move left", null, Icons.Rounded.ChevronLeft, onClick = { act("move-tab") { put("beforeTabId", tabs[at - 1].first) } })
            if (at < tabs.lastIndex) SettingRow("Move right", null, Icons.Rounded.ChevronRight, onClick = { act("move-tab") { put("beforeTabId", tabs.getOrNull(at + 2)?.first) } })
            SettingRow("Remove the tab", null, Icons.Rounded.Delete, onClick = { step = "remove" })
        }
    }
}

// Cards

@Composable
private fun CardGrid(ws: Workspace, peer: IntegrationSession, desk: Desk<Board>, cards: List<DashCard>, tabs: List<Pair<String, String>>, navigate: (String) -> Unit) {
    var menu by remember { mutableStateOf<String?>(null) }
    // A phone has room for two columns: a card of one column takes half, any other takes the whole width.
    val lines = remember(cards) { buildList<List<DashCard>> { for (card in cards) { val last = lastOrNull(); if (card.cols == 1 && last?.size == 1 && last[0].cols == 1) { removeAt(lastIndex); add(last + card) } else add(listOf(card)) } } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
        if (cards.isEmpty()) Hint("No cards here yet. A card’s menu can move it to this tab.")
        for (line in lines) key(line[0].id) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (card in line) DashCardView(ws, peer, card, Modifier.weight(1f), navigate) { menu = card.id }
            if (line.size == 1 && line[0].cols == 1) Spacer(Modifier.weight(1f))
        } }
    }
    val card = cards.find { it.id == menu } ?: return
    CardMenu(ws, peer, desk, card, cards, tabs, navigate) { menu = null }
}

@Composable
private fun DashCardView(ws: Workspace, peer: IntegrationSession, card: DashCard, modifier: Modifier, navigate: (String) -> Unit, menu: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val state by ws.state.collectAsStateWithLifecycle()
    var ask by remember(card.id) { mutableStateOf<CardButton?>(null) }
    val body = card.body
    Surface(modifier, RoundedCornerShape(24.dp), scheme.surfaceContainer) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, bottom = 14.dp), Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(card.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                IconButton(menu, Modifier.size(44.dp)) { Icon(Icons.Rounded.MoreVert, "Change ${card.title}", Modifier.size(18.dp), tint = scheme.onSurfaceVariant) }
            }
            Column(Modifier.padding(end = 8.dp), Arrangement.spacedBy(8.dp)) {
                when (body) {
                    is CardBody.Chart -> body.spec?.let { ChartCard(it) } ?: MarkdownText("```\n${body.source}\n```", scheme.onSurface)
                    is CardBody.Text -> MarkdownText(body.text, scheme.onSurface)
                    is CardBody.Numbers -> body.items.forEach { (value, label) -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    } }
                    is CardBody.Stat -> StatBody(body)
                }
                // The words on a button and the message it sends can differ, so the message shows before it goes.
                if (card.buttons.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (button in card.buttons) if (button.primary) Button({ ask = button }) { Text(button.label) } else FilledTonalButton({ ask = button }) { Text(button.label) }
                }
                card.failure?.let { Text("Not refreshed: ${refreshFailures[it] ?: "its program failed."}", style = MaterialTheme.typography.labelMedium, color = scheme.error) }
                    ?: card.updated?.let { Text(moment(it), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant) }
            }
        }
    }
    val button = ask ?: return
    val bot = state.bots.find { it.id == card.agent }
    AskDialog(button.label, if (bot == null) "The agent of this card can’t be reached any more." else "This sends to ${bot.name}: “${button.message.take(600)}”", if (bot == null) "OK" else "Send", { ask = null }, destructive = false) {
        ask = null
        if (bot != null) { ws.send(bot.id, null, bot.threadId, button.message); navigate(Routes.chat(bot.id)) }
    }
}

@Composable
private fun StatBody(body: CardBody.Stat) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(body.value, Modifier.weight(1f, false), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (body.ring && body.progress != null) CircularProgressIndicator({ (body.progress / body.most.coerceAtLeast(1e-9)).coerceIn(0.0, 1.0).toFloat() }, Modifier.size(36.dp), color = chartColors()[0])
    }
    body.change?.let { Text(when (body.direction) { "up" -> "▲ "; "down" -> "▼ "; else -> "" } + it, style = MaterialTheme.typography.labelLarge, color = when (body.good) { true -> goodText(); false -> scheme.error; null -> scheme.onSurfaceVariant }) }
    body.caption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
    if (!body.ring && body.progress != null) LinearProgressIndicator({ (body.progress / body.most.coerceAtLeast(1e-9)).coerceIn(0.0, 1.0).toFloat() }, Modifier.fillMaxWidth(), color = chartColors()[0])
    if (body.trend.isNotEmpty()) {
        Sparkline(body.trend, Modifier.fillMaxWidth().height(36.dp), body.spark == "bar", body.spark == "area")
        if (body.labels.size > 1) Row { Text(body.labels.first(), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant); Text(body.labels.last(), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant) }
    }
}

@Composable
private fun CardMenu(ws: Workspace, peer: IntegrationSession, desk: Desk<Board>, card: DashCard, cards: List<DashCard>, tabs: List<Pair<String, String>>, navigate: (String) -> Unit, close: () -> Unit) {
    var step by remember { mutableStateOf("") }
    val state by ws.state.collectAsStateWithLifecycle()
    val at = cards.indexOf(card)
    fun act(type: String, body: JsonObjectBuilder.() -> Unit = {}) { close(); desk.act { peer.changeDashboard(type) { put("cardId", card.id); body() }; peer.board() } }
    if (step == "remove") return AskDialog("Remove ${card.title}?", "The card goes from the dashboard for everyone on this server. Its agent can put it back.", "Remove", close) { act("remove") }
    GlassSheet(close, "dashboard.card") { _ ->
        if (step == "tab") {
            Text("Move to", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleMedium)
            for ((id, name) in listOf<Pair<String?, String>>(null to "Cards") + tabs) SettingRow(name, if (id == card.tab) "It is here now" else null, onClick = { act("place") { put("tabId", id) } })
        } else {
        if (card.every != null && peer.can("dashboard-refresh-v1")) SettingRow("Refresh now", "By itself every ${span(card.every)}", Icons.Rounded.Refresh, onClick = {
            close()
            desk.act { val ok = peer.refreshCard(card.id); val board = peer.board(); if (!ok) throw RpcFailure.Http(409, "${card.title} couldn’t be refreshed. ${board.cards?.cards?.find { it.id == card.id }?.failure?.let(refreshFailures::get).orEmpty()}".trim()); board }
        })
        state.bots.find { it.id == card.agent }?.let { bot -> SettingRow("Open the chat with ${bot.name}", card.request?.let { "You asked: ${it.take(100)}" }, Icons.Rounded.Forum, onClick = { close(); navigate(Routes.chat(bot.id)) }) }
        if (at > 0) SettingRow("Move up", null, Icons.Rounded.KeyboardArrowUp, onClick = { act("move") { put("beforeCardId", cards[at - 1].id) } })
        if (at < cards.lastIndex) SettingRow("Move down", null, Icons.Rounded.KeyboardArrowDown, onClick = { act("move") { put("beforeCardId", cards.getOrNull(at + 2)?.id) } })
        SettingRow("Width", COLUMNS_HINT, Icons.Rounded.WidthNormal, trailing = {
            Row { for (cols in 1..4) TextButton({ act("resize") { put("cols", cols); put("rows", card.rows) } }, enabled = cols != card.cols) { Text("$cols") } }
        })
        if (tabs.isNotEmpty() && peer.can("dashboard-card-tabs-v1")) SettingRow("Move to a tab", null, Icons.Rounded.Tab, onClick = { step = "tab" })
        SettingRow("Remove", null, Icons.Rounded.Delete, onClick = { step = "remove" })
        }
    }
}
private const val COLUMNS_HINT = "Out of four columns. On a phone, 1 is half the screen."
private fun span(seconds: Long) = when { seconds % 86_400 == 0L -> "${seconds / 86_400} d"; seconds % 3_600 == 0L -> "${seconds / 3_600} h"; seconds % 60 == 0L -> "${seconds / 60} min"; else -> "$seconds s" }

// Pages

@Composable
private fun PageMenu(peer: IntegrationSession, desk: Desk<Board>, page: DashPage, all: DashPages, close: () -> Unit) {
    var step by remember { mutableStateOf("") }
    val context = LocalContext.current
    fun act(type: String, wait: Long = 30_000, body: JsonObjectBuilder.() -> Unit = {}) { close(); desk.act { peer.changePage(type, page.id, wait, body); peer.board() } }
    // The host refuses the change when the page is no longer the one shown here, so nothing unseen gets published.
    fun publish(password: JsonElement?) = act("publish", 120_000) { put("expectedUpdatedAt", page.updated); put("expectedPublishedAt", page.published); if (password != null) put("password", password) }
    when (step) {
        "remove" -> AskDialog("Remove ${page.title}?", "The page goes from the dashboard for everyone on this server." + if (page.link != null) " Its public link stops working." else "", "Remove", close) { act("remove") }
        "publish" -> AskDialog(if (page.link == null) "Publish ${page.title}?" else "Update the public page?", "Anyone with the link can see the page as it is now" + if (page.locked) ", once they enter its password." else ". They need no account.", if (page.link == null) "Publish" else "Update", close, destructive = false) { publish(null) }
        "lock" -> TextDialog(if (page.locked) "Change the password" else if (page.link == null) "Publish with a password" else "Add a password", "", "Password", 128, close, if (page.link == null) "Publish" else "Save",
            note = "Anyone who has the link needs it to see the page. The page is published as it is now.") { publish(JsonPrimitive(it)) }
        "unlock" -> AskDialog("Take the password off?", "Anyone with the link can then see the page.", "Take it off", close) { publish(JsonNull) }
        "unpublish" -> AskDialog("Stop the public page?", "Its link stops working. The page stays on this server.", "Stop", close) { act("unpublish", 120_000) }
        "icon" -> GlassDialog("Icon", close, DialogAction("No icon") { act("set-icon") { put("icon", JsonNull) } }, DialogAction("Cancel", onClick = close), scrollBody = true) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for ((name, picture) in channelIcons) FilledIconToggleButton(name == page.icon, { act("set-icon") { put("icon", name) } }) { Icon(picture, name) } }
        }
        else -> GlassSheet(close, "dashboard.page") { _ ->
            page.link?.let { link ->
                SettingRow("Copy the public link", when { page.outdated -> "The public page is older than this one"; page.locked -> "It asks for a password"; else -> "Anyone with the link can see it" }, Icons.Rounded.Link, onClick = { copySecret(context, "Public link", link); close() })
                SettingRow("Open the public page", null, Icons.Rounded.OpenInBrowser, onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }; close() })
            }
            if (all.canPublish) {
                if (page.link == null) SettingRow("Publish", "A link that anyone can open", Icons.Rounded.Public, onClick = { step = "publish" })
                else if (page.outdated) SettingRow("Update the public page", null, Icons.Rounded.Sync, onClick = { step = "publish" })
                SettingRow(if (page.locked) "Change the password" else if (page.link == null) "Publish with a password" else "Add a password", null, Icons.Rounded.Lock, onClick = { step = "lock" })
                if (page.locked) SettingRow("Take the password off", null, Icons.Rounded.LockOpen, onClick = { step = "unlock" })
            }
            if (page.link != null) SettingRow("Stop the public page", null, Icons.Rounded.PublicOff, onClick = { step = "unpublish" })
            if (page.id != all.main) SettingRow("Open this page first", null, Icons.Rounded.Home, onClick = { act("set-main") })
            SettingRow("Change the icon", null, Icons.Rounded.EmojiSymbols, onClick = { step = "icon" })
            SettingRow("Remove", null, Icons.Rounded.Delete, onClick = { step = "remove" })
        }
    }
}

@Composable
private fun PageView(ws: Workspace, peer: IntegrationSession, summary: DashPage, agent: String, openPage: (String) -> Unit, navigate: (String) -> Unit) {
    val desk = rememberDesk<List<DashPage>>(peer)
    val state by ws.state.collectAsStateWithLifecycle()
    LaunchedEffect(peer, summary.id, summary.updated) { desk.read { listOfNotNull(peer.dashPage(summary.id)) } }
    val read = desk.value
    if (read == null) { if (desk.problem == null) SettingsSkeleton(4) else Problem(desk) { listOfNotNull(peer.dashPage(summary.id)) }; return }
    val page = read.firstOrNull() ?: return Empty("This page is gone", "An agent or another member removed it.", Modifier.fillMaxWidth())
    // Answers belong to the text they were given on. When the page changes, the old ones go.
    var choices by remember(page.id, page.updated) { mutableStateOf(emptyList<PageChoice>()) }
    var words by rememberSaveable(page.id) { mutableStateOf("") }
    var sent by remember(page.id) { mutableStateOf(false) }
    val bot = state.bots.find { it.id == page.agent }
    val outer = LocalUriHandler.current
    val links = remember(page, outer) { object : UriHandler {
        override fun openUri(uri: String) {
            val action = pageAction(uri)
            when {
                action != null -> { sent = false; choices = if (choices.any { it.action == action }) choices.filter { it.action != action } else choices + pageChoice(page.markdown.orEmpty(), action) }
                uri.startsWith("dashboard:") -> openPage(uri.removePrefix("dashboard:"))
                uri.startsWith("https://") || uri.startsWith("http://") || uri.startsWith("mailto:") -> outer.openUri(uri)
            }
        }
    } }
    Column(Modifier.fillMaxSize().imePadding()) {
        if (page.html != null) HtmlBoard(page, Modifier.weight(1f)) { words = listOf(words, it).filter(String::isNotBlank).joinToString("\n"); sent = false }
        else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            CompositionLocalProvider(LocalUriHandler provides links) { MarkdownText(page.markdown.orEmpty(), MaterialTheme.colorScheme.onSurface) }
            val facts = listOfNotNull("By $agent", page.updated.millis()?.let { "changed ${moment(it)}" }, page.next?.let { "next ${moment(it)}" }, page.sources.takeIf { it.isNotEmpty() }?.let { "from ${it.joinToString()}" })
            Text(facts.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (bot != null) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(12.dp).navigationBarsPadding(), Arrangement.spacedBy(6.dp)) {
                if (choices.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (choice in choices) InputChip(true, { choices = choices - choice }, { Text(listOf(choice.label, choice.subject.take(30)).filter(String::isNotEmpty).joinToString(": ")) }, trailingIcon = { Icon(Icons.Rounded.Close, "Remove", Modifier.size(16.dp)) })
                }
                if (sent) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sent to ${bot.name}. The page changes when it answers.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton({ navigate(Routes.chat(bot.id)) }) { Text("Open the chat") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(words, { words = it.take(4_000); sent = false }, Modifier.weight(1f).testTag("dashboard.ask"), placeholder = { Text("Ask ${bot.name} about this page") }, maxLines = 4, shape = RoundedCornerShape(24.dp))
                    Spacer(Modifier.width(8.dp))
                    FilledIconButton({ ws.send(bot.id, null, bot.threadId, pageRequest(page, choices, words)); words = ""; choices = emptyList(); sent = true }, enabled = words.isNotBlank() || choices.isNotEmpty()) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
                }
            }
        }
    }
}

private const val BRIDGE = "<script>addEventListener('message',e=>{const d=e.data;if(e.source===window&&d&&d.jsonrpc==='2.0'&&typeof d.method==='string'&&d.id!==undefined&&window.openbotPage)openbotPage.postMessage(JSON.stringify(d));});</script>"
private val PAGE_STYLE = "<meta name=viewport content='width=device-width,initial-scale=1'><meta name=referrer content=no-referrer><meta http-equiv=Content-Security-Policy content=\"form-action 'none'\">"

/**
 * A page that an agent wrote as HTML. It shows still and offline first: its scripts and anything from the web run only once
 * the person starts them. Even then it has no storage, no files, and no way to send without the person's tap.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun HtmlBoard(page: DashPage, modifier: Modifier, say: (String) -> Unit) {
    val context = LocalContext.current
    var run by rememberSaveable(page.id) { mutableStateOf(false) }
    var leaving by remember { mutableStateOf<Uri?>(null) }
    var gone by remember(page.id, page.updated) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val dark = LocalOpenBot.current.dark
    val hear by rememberUpdatedState(say)
    if (!run) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Shown without its scripts and web content.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        FilledTonalButton({ run = true }) { Text("Run the page") }
    }
    if (gone) return Empty("The page stopped", "It used more than this phone can give it.", modifier.fillMaxWidth()) { FilledTonalButton({ gone = false }) { Text("Load it again") } }
    val css = "<style>:root{color-scheme:${if (dark) "dark" else "light"}}body{margin:12px 16px;font-family:sans-serif;color:${hex(scheme.onSurface.toArgb())};background:${hex(scheme.background.toArgb())};overflow-wrap:break-word}img{max-width:100%}</style>"
    Box(modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(18.dp)).background(scheme.background)) { key(page.id, page.updated, run, dark) {
        AndroidView({ viewer ->
            var touched = 0L
            fun tapped() = android.os.SystemClock.uptimeMillis() - touched < 1_000
            WebView(viewer).apply {
                settings.apply {
                    javaScriptEnabled = run; domStorageEnabled = false; allowFileAccess = false; allowContentAccess = false; blockNetworkLoads = !run
                    setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false; builtInZoomControls = true; displayZoomControls = false
                }
                setBackgroundColor(scheme.background.toArgb())
                setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) touched = android.os.SystemClock.uptimeMillis(); false }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean { if (tapped()) leaving = request.url; return true }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (request.url.scheme == "data" || request.url.scheme == "blob" || run && request.url.scheme == "https") null
                        else WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { gone = true; return true }
                }
                if (run && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) WebViewCompat.addWebMessageListener(this, "openbotPage", setOf("*")) { view, message, _, main, _ ->
                    val asked = runCatching { Json.parseToJsonElement(message.data.orEmpty().take(200_000)).jsonObject }.getOrNull()
                    val id = asked?.get("id") as? JsonPrimitive; val given = asked?.get("params") as? JsonObject
                    if (main && id != null && given != null) {
                        var done = tapped()
                        if (done) when (asked.text("method")) {
                            "ui/open-link" -> given.text("url")?.let { leaving = Uri.parse(it) } ?: run { done = false }
                            "ui/message" -> (given["content"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("text") }.joinToString("\n").take(4_000).takeIf(String::isNotBlank)?.let { hear(it) } ?: run { done = false }
                            else -> done = false
                        }
                        val answer = buildJsonObject { put("jsonrpc", "2.0"); put("id", id); if (done) putJsonObject("result") {} else putJsonObject("error") { put("code", -32000); put("message", "Refused") } }
                        view.evaluateJavascript("window.postMessage($answer,'*')", null)
                    }
                }
                loadDataWithBaseURL(null, "<!doctype html>$PAGE_STYLE$css${if (run) BRIDGE else ""}${page.html}", "text/html", "utf-8", null)
            }
        }, Modifier.fillMaxSize(), onRelease = { it.stopLoading(); it.destroy() })
    } }
    leaving?.let { link -> AskDialog("Open this link?", link.toString().take(500), "Open", { leaving = null }, destructive = false) {
        leaving = null
        if (link.scheme in setOf("http", "https", "mailto", "tel")) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link)) }
    } }
}
private fun hex(color: Int) = "#%06X".format(0xFFFFFF and color)
