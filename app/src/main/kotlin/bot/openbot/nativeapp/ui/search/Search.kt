package bot.openbot.nativeapp.ui.search

import io.github.ichiro786.openbotnative.data.openbot.searchMessages
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import bot.openbot.nativeapp.ui.theme.tint
import androidx.compose.foundation.clickable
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
    data class Found(val query: String, val hits: List<SearchHit>) : Results
    data class Failed(val reason: String) : Results
}

@Composable
fun SearchScreen(
    model: AppModel,
    onBack: () -> Unit,
    open: (SearchHit) -> Unit,
    openBot: (String) -> Unit = {},
    openRoom: (String) -> Unit = {},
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
    LaunchedEffect(ws, session, query, names) {
        val q = query.trim()
        if (q.length < 2) { results = Results.Idle; return@LaunchedEffect }
        delay(280)
        results = Results.Searching
        results = try {
            if (ws.isOpenBot) {
                val peer = session
                if (peer == null) Results.Failed("Message search will resume when OpenBot reconnects.")
                else Results.Found(q, peer.searchMessages(q, names))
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

        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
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
                                Modifier.fillMaxWidth().clickable { open(hit) }.padding(horizontal = 20.dp, vertical = 12.dp).testTag("search.hit"),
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
                    }
                }
            }
        }
    }
}
