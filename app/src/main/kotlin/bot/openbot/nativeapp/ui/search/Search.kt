package bot.openbot.nativeapp.ui.search

import io.github.ichiro786.openbotnative.data.openbot.searchMessages
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import bot.openbot.nativeapp.ui.theme.tint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.SearchHit
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.whenText
import bot.openbot.nativeapp.ui.theme.glass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.chat.MediaViewer
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.FILE_SEARCH
import io.github.ichiro786.openbotnative.data.openbot.FileHit
import io.github.ichiro786.openbotnative.data.openbot.IntegrationSession
import io.github.ichiro786.openbotnative.data.openbot.searchFiles
import io.github.ichiro786.openbotnative.data.openbot.can

/** Highlights all case-insensitive occurrences of [query] inside [text]. */
fun highlightSearchMatch(text: String, query: String, highlightColor: Color): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        val lowerText = text.lowercase()
        val lowerQ = q.lowercase()
        var idx = lowerText.indexOf(lowerQ)
        while (idx >= 0) {
            addStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold), idx, idx + lowerQ.length)
            idx = lowerText.indexOf(lowerQ, idx + lowerQ.length)
        }
    }
}

private sealed interface Results {
    data object Idle : Results
    data object Searching : Results
    data class Found(val query: String, val hits: List<SearchHit>, val next: String? = null) : Results
    data class Failed(val reason: String) : Results
}

@Composable
fun SearchScreen(
    model: AppModel,
    onBack: () -> Unit,
    open: (SearchHit) -> Unit,
    openBot: (String) -> Unit = {},
    openRoom: (String) -> Unit = {},
    openThread: (String, String) -> Unit = { _, _ -> },
    openPage: (String) -> Unit = {},
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    val state by ws.state.collectAsStateWithLifecycle()
    val recentIds by remember(ws.saved.place.id) { model.settings.recentBots(ws.saved.place.id) }.collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    val session by ws.integrations.collectAsStateWithLifecycle()
    var results by remember(ws) { mutableStateOf<Results>(Results.Idle) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val highlight = MaterialTheme.colorScheme.primary

    LaunchedEffect(Unit) { focus.requestFocus() }
    val names = remember(ws, state.bots) { state.bots.associate { it.id to it.name } }
    var agent by rememberSaveable { mutableStateOf<String?>(null) }
    var files by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(ws, session, query, names, agent) {
        val q = query.trim()
        if (q.length < 2) { results = Results.Idle; return@LaunchedEffect }
        delay(280)
        results = Results.Searching
        results = try {
            if (ws.isOpenBot) {
                val peer = session
                if (peer == null) Results.Failed("Message search will resume when OpenBot reconnects.")
                else peer.searchMessages(q, names, agent).let { Results.Found(q, it.rows, it.next) }
            } else Results.Found(q, checkNotNull(ws.client).search(q))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: HttpError) {
            Results.Failed("Search isn't available here (${e.status})")
        } catch (e: Exception) {
            Results.Failed(if (ws.isOpenBot) integrationError(e) else e.message ?: "Search failed")
        }
    }

    val needle = query.trim().lowercase()
    val localBots = remember(state.bots, needle) {
        if (needle.isEmpty()) emptyList()
        else state.bots.filter { it.name.lowercase().contains(needle) || it.title.lowercase().contains(needle) || it.description.lowercase().contains(needle) }
    }
    val localRooms = remember(state.rooms, needle) {
        if (needle.isEmpty()) emptyList()
        else state.rooms.filter { it.name.lowercase().contains(needle) }
    }
    val recentBots = remember(state.bots, recentIds) {
        recentIds.mapNotNull { id -> state.bots.firstOrNull { it.id == id } }.ifEmpty { state.bots.take(5) }
    }

    Column(Modifier.fillMaxSize().imePadding().testTag("search")) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.testTag("back"))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f).heightIn(min = 48.dp).glass(RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 13.dp)) {
                if (query.isEmpty()) Text("Search bots, rooms, and messages", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                BasicTextField(
                    query, { query = it }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("search.field"),
                )
            }
        }

        if (ws.isOpenBot) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (session?.can(FILE_SEARCH) == true) item { FilterChip(files, { files = !files }, { Text("Files") }) }
            items(state.bots.filterNot { it.hidden }, key = { it.id }) { bot -> FilterChip(agent == bot.id, { agent = if (agent == bot.id) null else bot.id }, { Text(bot.name) }) }
        }
        val pages = if (ws.isOpenBot && needle.length >= 2) searchPages.filter { it.first.contains(needle, true) } else emptyList()
        if (files && session != null) return@Column FileResults(checkNotNull(session), query.trim(), agent, names) { bot, message -> open(SearchHit(bot, null, "AGENT:$bot", message, "", "", 0, JsonObject(emptyMap()))) }

        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            if (pages.isNotEmpty()) {
                item(key = "hdr_pages") { SectionLabel("Go to") }
                items(pages, key = { "page.${it.second}" }) { (title, route) -> SettingRow(title, icon = Icons.Rounded.ArrowOutward, onClick = { openPage(route) }) }
            }
            if (needle.isEmpty() && recentBots.isNotEmpty()) {
                item(key = "hdr_recent") { SectionLabel("Recent bots") }
                items(recentBots, key = { "recent.${it.id}" }) { bot ->
                    Row(
                        Modifier.fillMaxWidth().clickable { openBot(bot.id) }.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BotAvatar(bot.name, bot.body, bot.tint, 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(bot.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (bot.title.isNotBlank()) Text(bot.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (localBots.isNotEmpty()) {
                item(key = "hdr_bots") { SectionLabel("Bots") }
                items(localBots, key = { "bot.${it.id}" }) { bot ->
                    Row(
                        Modifier.fillMaxWidth().clickable { openBot(bot.id) }.padding(horizontal = 20.dp, vertical = 10.dp).testTag("search.bot.${bot.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BotAvatar(bot.name, bot.body, bot.tint, 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(highlightSearchMatch(bot.name, query, highlight), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (bot.title.isNotBlank()) Text(highlightSearchMatch(bot.title, query, highlight), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (localRooms.isNotEmpty()) {
                item(key = "hdr_rooms") { SectionLabel("Rooms") }
                items(localRooms, key = { "room.${it.id}" }) { room ->
                    Row(
                        Modifier.fillMaxWidth().clickable { openRoom(room.id) }.padding(horizontal = 20.dp, vertical = 10.dp).testTag("search.room.${room.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Forum, null, Modifier.padding(8.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(highlightSearchMatch(room.name.ifBlank { "Room" }, query, highlight), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            when (val r = results) {
                Results.Idle -> if (needle.isEmpty() && recentBots.isEmpty()) {
                    item(key = "idle") { Empty("Search", "Find any bot, room, or message.", Modifier.fillMaxWidth()) }
                }
                Results.Searching -> item(key = "searching") { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
                is Results.Failed -> item(key = "failed") { Empty("Couldn't search messages", r.reason, Modifier.fillMaxWidth()) }
                is Results.Found -> {
                    if (r.hits.isEmpty() && localBots.isEmpty() && localRooms.isEmpty()) {
                        item(key = "none") { Empty("Nothing found", "No bot, room, or message mentions “${r.query}”.", Modifier.fillMaxWidth()) }
                    } else if (r.hits.isNotEmpty()) {
                        item(key = "hdr_msgs") { SectionLabel("Messages") }
                        items(r.hits, key = { "${it.threadId}/${it.messageId}" }) { hit ->
                            val bot = hit.botId?.let { id -> state.bots.firstOrNull { it.id == id } }
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    val task = (hit.raw["taskId"] as? JsonPrimitive)?.contentOrNull
                                    val owner = hit.botId
                                    if (task != null && owner != null) openThread(owner, task) else open(hit)
                                }.padding(horizontal = 20.dp, vertical = 12.dp).testTag("search.hit"),
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (bot != null) BotAvatar(bot.name, bot.body, bot.tint, 40.dp)
                                else Icon(Icons.Rounded.Forum, null, Modifier.padding(8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Row {
                                        Text(hit.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(whenText(hit.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    hit.raw["task"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }?.takeIf { it.isNotBlank() && it != "null" }?.let {
                                        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(highlightSearchMatch(hit.snippet, r.query, highlight), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        r.next?.let { next -> item(key = "more") {
                            TextButton({
                                scope.launch {
                                    more = true
                                    try { session?.searchMessages(r.query, names, agent, next)?.let { page -> if (results === r) results = Results.Found(r.query, (r.hits + page.rows).distinctBy { it.threadId to it.messageId }, page.next) } }
                                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { } finally { more = false }
                                }
                            }, Modifier.padding(horizontal = 12.dp), enabled = !more) { Text(if (more) "Loading…" else "Show more") }
                        } }
                    }
                }
            }
        }
    }
}


private val searchPages = listOf("Settings" to Routes.SETTINGS, "Server settings" to Routes.editors("server"), "Members" to Routes.editors("members"), "Usage" to Routes.editors("usage"), "Calendar" to Routes.editors("calendar"), "Dashboard" to Routes.editors("dashboard"), "Mail" to Routes.editors("mail"), "Follow-ups" to Routes.editors("follow-ups"), "Offers" to Routes.editors("offers"),
    "Threads" to Routes.editors("threads"), "Deleted channels" to Routes.editors("deleted-chats"), "Library" to Routes.editors("library"), "Workflows" to Routes.editors("workflows"), "Vault" to Routes.VAULT, "Account" to Routes.ACCOUNT, "Account sessions" to Routes.PHONES,
    "Marketplace" to Routes.TEMPLATES, "Notifications" to Routes.editors("notifications"), "Appearance" to Routes.APPEARANCE, "Tables" to Routes.editors("tables"), "Storage" to Routes.editors("storage"))

@Composable
private fun FileResults(session: IntegrationSession, query: String, agent: String?, names: Map<String, String>, open: (String, String) -> Unit) {
    var page by remember(session, query) { mutableStateOf<io.github.ichiro786.openbotnative.data.openbot.Found<FileHit>?>(null) }
    var problem by remember(session, query) { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun load(cursor: String?) {
        try {
            val next = session.searchFiles(query, cursor)
            page = io.github.ichiro786.openbotnative.data.openbot.Found(page?.rows.orEmpty() + next.rows, next.next)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = integrationError(e) }
    }
    LaunchedEffect(session, query) { delay(280); load(null) }
    viewing?.let { MediaViewer(listOf(it), it) { viewing = null } }
    val rows = page?.rows?.filter { agent == null || it.agent == agent }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        problem?.let { item { Empty("Couldn't search files", it, Modifier.fillMaxWidth()) } }
        if (rows == null && problem == null) item { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
        if (rows?.isEmpty() == true && page?.next == null) item { Empty("No files", if (query.isEmpty()) "Files from your chats show up here." else "No file has “$query” in its name.", Modifier.fillMaxWidth()) }
        items(rows.orEmpty(), key = { it.message + it.file.path }) { hit ->
            SettingRow(hit.file.name.orEmpty().ifEmpty { "File" }, "${names[hit.agent] ?: "Agent"} · ${whenText(hit.at)}", if (hit.file.mime.startsWith("image/")) Icons.Rounded.Image else Icons.Rounded.Description, onClick = { viewing = hit.file },
                trailing = { TextButton({ open(hit.agent, hit.message) }) { Text("In chat") } })
        }
        page?.next?.let { next -> item { TextButton({ scope.launch { busy = true; load(next); busy = false } }, enabled = !busy) { Text(if (busy) "Loading…" else "Show more") } } }
    }
}
