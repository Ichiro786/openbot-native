package bot.openbot.nativeapp.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.ReadyBots
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.settings.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private val categories = listOf("Skills", "Apps", "Connectors", "Bots", "Templates")

internal data class BrowseItem(val category: String, val id: String, val name: String, val detail: String) {
    fun matches(filter: String, query: String) = (filter == "All" || category == filter) &&
        (name.contains(query.trim(), true) || detail.contains(query.trim(), true))
}

@Composable
internal fun BoxScope.BrowseHome(ws: Workspace, state: WorkspaceState, pages: HomePages,
    header: @Composable (Int) -> Unit, browse: (String) -> Unit, openBot: (String) -> Unit) {
    val session by ws.integrations.collectAsStateWithLifecycle()
    val cache by ws.cachedIntegrations.collectAsStateWithLifecycle()
    val peer = session ?: cache
    val revision by ws.integrationRevision.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember(pages.page) { mutableStateOf("All") }
    var expanded by remember { mutableStateOf(false) }
    val artifacts = pages.page == 2
    val options = if (artifacts) listOf("Images", "Files", "Artifacts") else categories
    for (index in 1..2) key(index) {
        if (kotlin.math.abs(index - pages.position) < 1f || pages.page == index) {
            Column(Modifier.fillMaxSize().pageMotion(pages, index)
                // Keep empty header space from dispatching taps to the retained bot list.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .statusBarsPadding()
                .then(if (pages.page != index) Modifier.clearAndSetSemantics {} else Modifier)) {
                header(index)
                if (index == 1) Market(peer, revision, query, filter, browse, openBot)
                else Artifacts(state, session, revision, query, filter) { browse(Routes.ARTIFACTS) }
            }
        }
    }
    if (pages.page != 0) TextField(query, { query = it }, singleLine = true,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().imePadding()
            .padding(horizontal = 16.dp, vertical = 18.dp),
        shape = RoundedCornerShape(32.dp),
        colors = TextFieldDefaults.colors(focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent),
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        placeholder = { Text("Search " + if (filter != "All") filter else if (artifacts) "artifacts" else "marketplace") },
        trailingIcon = {
            Box {
                IconToggleButton(filter != "All", { expanded = true }) { Icon(Icons.Rounded.FilterList, "Filter · $filter") }
                DropdownMenu(expanded, { expanded = false }) {
                    for (option in listOf("All") + options) DropdownMenuItem(
                        text = { Text(option) }, onClick = { filter = option; expanded = false },
                        trailingIcon = { if (filter == option) Icon(Icons.Rounded.Check, null) })
                }
            }
        })
}

@Composable
private fun Market(peer: IntegrationSession?, revision: Long, query: String, filter: String,
    browse: (String) -> Unit, openBot: (String) -> Unit) = key(peer) {
    val market = remember(peer) { peer?.let { Marketplace(it::catalog) } }
    val sections = remember { mutableStateMapOf<String, List<BrowseItem>>() }
    val notices = remember { mutableStateMapOf<String, String>() }
    var template by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<ListingRef?>(null) }
    var agents by remember { mutableStateOf<List<MarketAgent>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(revision, reload) {
        try { agents = peer?.marketplaceAgents() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { agents = null }
    }
    for (category in categories) LaunchedEffect(category, reload) {
        notices.remove(category)
        try {
            sections[category] = when {
                category == "Templates" -> ReadyBots.ALL.map { BrowseItem(category, it.id, it.name, it.title) }
                peer == null || market == null -> throw RpcFailure.Unsupported()
                category == "Connectors" -> connectorLabels.filterKeys(peer::hasConnector).map { (id, name) ->
                    BrowseItem(category, "connector:$id", name, connectorBrands.getValue(id).category)
                }
                category == "Apps" -> peer.plugins().map {
                    BrowseItem(category, it.slug, it.info.string("name"), it.info.string("tagline"))
                }
                else -> {
                    val page = market.page(if (category == "Bots") ListingKind.Agent else ListingKind.Skill)
                    if (page.next != null) notices[category] = "Showing the first page · Browse all"
                    page.rows.map { BrowseItem(category, it.string("id"), it.string("name"), it.string("description")) }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { notices[category] = "Unavailable · Retry" }
    }
    fun open(item: BrowseItem) {
        when (item.category) {
            "Skills" -> selected = ListingRef(ListingKind.Skill, item.id)
            "Bots" -> selected = ListingRef(ListingKind.Agent, item.id)
            "Templates" -> template = item.id
            else -> browse(Routes.pluginDetail(item.id))
        }
    }
    val matches = categories.filter { filter == "All" || filter == it }.associateWith { category ->
        sections[category].orEmpty().filter { it.matches(filter, query) }
    }
    val highlights = matches.values.mapNotNull { it.firstOrNull() }.let { first ->
        if (first.size == 1) matches.values.flatten().take(6) else first
    }
    val extra = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 128.dp)) {
        if (peer?.offline == true) item { SettingRow("Saved catalog", "Reconnect to install") }
        if (highlights.isNotEmpty()) item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(highlights) { entry ->
                    Card({ open(entry) }, Modifier.width(228.dp).height((188 + 72 * extra).dp),
                        shape = RoundedCornerShape(32.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.fillMaxSize().padding(20.dp)) {
                            BrandLogo(entry.id, entry.name, 56.dp)
                            Spacer(Modifier.weight(1f))
                            Text(entry.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(entry.category)
                        }
                    }
                }
            }
        }
        for ((category, rows) in matches) {
            item { SectionLabel(if (category == "Bots") "Bot profiles" else category) }
            val notice = notices[category]
            if (notice != null) item {
                SettingRow(notice, onClick = { if (category in sections) browse(Routes.TEMPLATES) else reload++ })
            }
            if (rows.isEmpty() && notice == null) item {
                SettingRow(if (category in sections) "No matches" else "Loading…")
            }
            items(rows) { entry ->
                SettingRow(entry.name, entry.detail, onClick = { open(entry) }, leading = { BrandLogo(entry.id, entry.name) })
            }
        }
    }
    ReadyBots.ALL.find { it.id == template }?.let { spec ->
        var busy by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        val operation = remember(spec.id) { operationId() }
        AlertDialog(onDismissRequest = { if (!busy) template = null },
            title = { Text(spec.name) },
            text = { Text(problem ?: if (peer == null || peer.offline) "Reconnect to add this template." else spec.description) },
            confirmButton = {
                Button(enabled = !busy && peer?.offline == false, onClick = {
                    if (!busy && peer != null) {
                        busy = true
                        scope.launch {
                            try {
                                val result = peer.editors().create(Identity(spec.name, spec.title, spec.soul),
                                    null, spec.id, null, operation)
                                template = null
                                openBot(result.string("id"))
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { problem = integrationError(e) }
                            finally { busy = false }
                        }
                    }
                }) { Text(if (busy) "Adding…" else "Add bot") }
            }, dismissButton = { TextButton({ template = null }, enabled = !busy) { Text("Cancel") } })
    }
    val ref = selected
    if (peer != null && market != null && ref != null)
        ListingSheet(peer, market, ref, agents, revision, { selected = null }, openBot)
}

@Composable
private fun Artifacts(state: WorkspaceState, session: IntegrationSession?, revision: Long,
    query: String, filter: String, library: () -> Unit) {
    var files by remember(session) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var notice by remember(session) { mutableStateOf<String?>("Loading library…") }
    LaunchedEffect(session, revision) {
        try {
            val usage = session?.editors()?.storage()
            files = usage?.rows("files").orEmpty()
            notice = when {
                usage == null -> "Offline · Showing loaded chats"
                usage.flag("truncated") -> "The server returned a partial file list"
                else -> null
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { files = emptyList(); notice = "Library unavailable · Showing loaded chats" }
    }
    val entries = remember(files, state.bots, state.rooms) {
        fun file(id: String, name: String, mime: String, source: String): BrowseItem {
            val category = when {
                mime.startsWith("image/") || name.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","webp","gif","png") -> "Images"
                source == "generated" -> "Artifacts"
                else -> "Files"
            }
            return BrowseItem(category, id, name, source)
        }
        val messages = state.bots.flatMap { it.messages.orEmpty() } + state.rooms.flatMap { it.messages.orEmpty() }
        val attachments = messages.flatMap { it.attachments }.mapNotNull { a ->
            a.name?.let { file(a.path, it, a.mime, "Chat") }
        }
        (files.mapNotNull { f ->
            val name = f.text("name")
            val id = f.text("id")
            if (name != null && id != null) file(id, name, f.text("mimeType").orEmpty(), f.text("source") ?: "Library") else null
        } + attachments).distinctBy { it.id }
    }
    val matches = entries.filter { it.matches(filter, query) }
    LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 128.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                TextButton(library) { Text("Open library") }
                notice?.let { Text(it) }
                if (matches.isEmpty()) Text(if (query.isBlank() && filter == "All") "No artifacts yet" else "No matches")
            }
        }
        items(matches, key = { it.id }) { entry ->
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Icon(if (entry.category == "Images") Icons.Rounded.Image else Icons.Rounded.Description,
                        entry.category, tint = MaterialTheme.colorScheme.primary)
                    Text(entry.name, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(entry.detail, style = MaterialTheme.typography.labelSmall)
                    if (session != null && !session.offline) SaveDocument(entry.name) { session.download(entry.id) }
                }
            }
        }
    }
}
