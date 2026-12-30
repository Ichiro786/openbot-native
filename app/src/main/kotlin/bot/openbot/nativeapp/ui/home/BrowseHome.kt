package bot.openbot.nativeapp.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.protocol.ReadyBots
import bot.openbot.nativeapp.protocol.long
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.avatar.BloubTileFill
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.mix
import bot.openbot.nativeapp.ui.chat.MediaViewer
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.settings.*
import bot.openbot.nativeapp.ui.theme.LocalHaze
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private val categories = listOf("Skills", "Apps", "Connectors", "Bots", "Templates")

internal data class BrowseItem(val category: String, val id: String, val name: String, val detail: String,
    val body: String? = null, val color: String? = null) {
    fun matches(filter: String, query: String) = (filter == "All" || category == filter) &&
        (name.contains(query.trim(), true) || detail.contains(query.trim(), true))
}

internal fun marketRails(sections: Map<String, List<BrowseItem>>, filter: String, query: String) =
    categories.associateWith { category ->
        sections[category].orEmpty().filter { it.matches(filter, query) }
    }.filterValues { it.isNotEmpty() }

private fun categoryName(category: String) = if (category == "Bots") "Bot profiles" else category

@Composable
internal fun BoxScope.BrowseHome(ws: Workspace, state: WorkspaceState, pages: HomePages, preset: Preset,
    sections: MutableMap<String, List<BrowseItem>>, session: IntegrationSession?, cache: IntegrationSession?,
    header: @Composable (Int) -> Unit, browse: (String) -> Unit, openBot: (String) -> Unit) {
    val peer = session ?: cache
    val revision by ws.integrationRevision.collectAsStateWithLifecycle()
    var overviewQuery by rememberSaveable(pages.page) { mutableStateOf("") }
    var categoryQuery by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable(pages.page) { mutableStateOf("All") }
    var expanded by remember(pages.page) { mutableStateOf(false) }
    var full by rememberSaveable(pages.page) { mutableStateOf<String?>(null) }
    val query = if (full == null) overviewQuery else categoryQuery
    val artifacts = pages.page == 2
    val options = if (artifacts) listOf("Images", "Files", "Artifacts") else categories
    BackHandler(full != null) { full = null }
    val haze = remember { HazeState() }
    for (index in 1..2) key(index) {
        if (kotlin.math.abs(index - pages.position) < 1f || pages.page == index) {
            Column(Modifier.fillMaxSize().pageMotion(pages, index).hazeSource(haze)
                // Keep empty header space from dispatching taps to the retained bot list.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .statusBarsPadding()
                .then(if (pages.page != index) Modifier.clearAndSetSemantics {} else Modifier)) {
                if (index == 1) {
                    val overview = rememberLazyListState()
                    val fullList = key(full) { rememberLazyListState() }
                    val activeList = if (full == null) overview else fullList
                    val scrolling = searchHeader(activeList, query, pinned = pages.popout != null) { header(index) }
                    Market(
                        peer = peer,
                        cache = cache,
                        sections = sections,
                        revision = revision,
                        query = query,
                        filter = filter,
                        full = full,
                        listState = activeList,
                        modifier = scrolling.weight(1f),
                        show = { categoryQuery = overviewQuery; full = it },
                        browse = browse,
                        openBot = openBot,
                        reconnect = ws::retry,
                    )
                } else {
                    val artifactsGrid = rememberLazyGridState()
                    val scrolling = searchHeader(artifactsGrid, query, pinned = pages.popout != null) { header(index) }
                    Artifacts(
                        state = state,
                        session = session,
                        revision = revision,
                        query = query,
                        filter = filter,
                        gridState = artifactsGrid,
                        modifier = scrolling.weight(1f),
                    ) { browse(Routes.ARTIFACTS) }
                }
            }
        }
    }
    if (pages.page != 0) CompositionLocalProvider(LocalHaze provides haze) {
        HomeSearchBar(preset, Modifier.align(Alignment.BottomCenter).imePadding()) {
            val scheme = MaterialTheme.colorScheme
            val style = if (preset == Preset.Ink) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
            val label = full ?: filter.takeUnless { it == "All" } ?: if (artifacts) "artifacts" else "marketplace"
            BasicTextField(query, { if (full == null) overviewQuery = it else categoryQuery = it },
                Modifier.weight(1f).heightIn(min = 48.dp), singleLine = true,
                textStyle = style.copy(color = scheme.onSurface), cursorBrush = SolidColor(scheme.primary),
                decorationBox = { input ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Search ${categoryName(label)}", style = style,
                            color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        input()
                    }
                })
            Box {
                IconToggleButton(filter != "All" || full != null, { expanded = true }) {
                    Icon(Icons.Rounded.FilterList, "Filter by type, ${full ?: filter}")
                }
                DropdownMenu(expanded, { expanded = false }) {
                    for (option in listOf("All") + options) FilterChip(
                        selected = (full ?: filter) == option,
                        onClick = { filter = option; full = null; expanded = false },
                        label = { Text(categoryName(option)) }, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

private suspend fun IntegrationSession.loadSection(category: String, publish: (List<BrowseItem>) -> Unit): Boolean {
    when (category) {
        "Connectors" -> publish(connectorLabels.filterKeys(::hasConnector).map { (id, name) ->
            BrowseItem(category, "connector:$id", name, connectorBrands.getValue(id).category)
        })
        "Apps" -> publish(plugins().map {
            BrowseItem(category, it.slug, it.info.string("name"), it.info.string("tagline"))
        })
        else -> {
            val kind = if (category == "Bots") ListingKind.Agent else ListingKind.Skill
            val market = Marketplace(this::catalog)
            val rows = linkedMapOf<String, BrowseItem>()
            return market.browse(kind) { page ->
                for (row in page) {
                    val id = row.string("id")
                    val avatar = if (kind == ListingKind.Agent) row.avatar() else null
                    rows[id] = BrowseItem(category, id, row.string("name"), row.string("description"),
                        avatar?.body, avatar?.hex)
                }
                publish(rows.values.toList())
            }
        }
    }
    return false
}

@Composable
private fun Market(
    peer: IntegrationSession?,
    cache: IntegrationSession?,
    sections: MutableMap<String, List<BrowseItem>>,
    revision: Long,
    query: String,
    filter: String,
    full: String?,
    listState: LazyListState,
    modifier: Modifier,
    show: (String?) -> Unit,
    browse: (String) -> Unit,
    openBot: (String) -> Unit,
    reconnect: () -> Unit,
) {
    val market = remember(peer) { peer?.let { Marketplace(it::catalog) } }
    val notices = remember { mutableStateMapOf<String, String>() }
    val loading = remember { mutableStateMapOf<String, Boolean>() }
    var template by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<ListingRef?>(null) }
    var agents by remember(peer) { mutableStateOf<List<MarketAgent>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(peer, revision, reload) {
        try { agents = peer?.marketplaceAgents() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { agents = null }
    }
    for (category in categories) key(category) {
        LaunchedEffect(peer, cache, reload) {
            notices.remove(category)
            if (category == "Templates") {
                sections[category] = ReadyBots.ALL.map { BrowseItem(category, it.id, it.name, it.title, it.body, it.color) }
                return@LaunchedEffect
            }
            loading[category] = true
            try {
                if (category !in sections && cache != null && peer != cache) {
                    try { cache.loadSection(category) { sections[category] = it } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* A cache miss still gets a live read. */ }
                }
                var latest = emptyList<BrowseItem>()
                val incomplete = (peer ?: throw RpcFailure.Unsupported()).loadSection(category) {
                    latest = it
                    if (it.size >= sections[category].orEmpty().size) sections[category] = it
                }
                sections[category] = latest
                if (incomplete) notices[category] = "Some listings could not be read"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                notices[category] = if (peer == null || peer.offline) "Offline · Catalog incomplete"
                    else integrationError(e)
            } finally { loading[category] = false }
        }
    }
    fun open(item: BrowseItem) {
        when (item.category) {
            "Skills" -> selected = ListingRef(ListingKind.Skill, item.id)
            "Bots" -> selected = ListingRef(ListingKind.Agent, item.id)
            "Templates" -> template = item.id
            else -> browse(Routes.pluginDetail(item.id))
        }
    }
    val matches = remember(sections, query, filter) {
        derivedStateOf { marketRails(sections, filter, query) }
    }.value
    val scrolls = (categories + "Highlights").associateWith { key(it) { rememberLazyListState() } }
    val refresh: () -> Unit = {
        if (peer == null || peer.offline) reconnect()
        reload++
    }
    val visible = categories.filter { if (full != null) it == full else filter == "All" || it == filter }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 112.dp
    LazyColumn(modifier.fillMaxWidth(), state = listState,
        contentPadding = PaddingValues(bottom = bottom)) {
        if (full != null) item {
            TextButton({ show(null) }) { Text("Back to Marketplace") }
        }
        if (peer == null || peer.offline) item {
            SettingRow("Offline", "Reconnect to refresh and install", onClick = refresh)
        }
        if (full == null && matches.isNotEmpty()) item("Highlights") {
            val first = matches.values.map { it.first() }
            val highlights = if (first.size == 1) matches.values.first().take(6) else first
            MarketRail(highlights, scrolls.getValue("Highlights"), true, ::open)
        }
        for (category in visible) {
            val rows = matches[category].orEmpty()
            val notice = notices[category]
            if (rows.isEmpty() && notice == null && loading[category] != true && visible.size > 1) continue
            item(category) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 24.dp)
                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${categoryName(category)} · ${rows.size}", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    if (full == null && rows.isNotEmpty()) TextButton({ show(category) }) { Text("View all") }
                }
                if (notice != null) SettingRow(notice, "Retry", onClick = refresh)
                if (loading[category] == true && rows.isEmpty()) Loading(Modifier.fillMaxWidth().padding(16.dp))
                if (full == null && rows.isNotEmpty()) MarketRail(rows, scrolls.getValue(category), false, ::open)
            }
            if (full != null) items(rows, key = { "listing:${it.id}" }) { entry ->
                MarketCard(entry, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), false, ::open)
            }
        }
        if (visible.all { matches[it] == null && it in sections && loading[it] != true && it !in notices }) item {
            SettingRow(if (query.isBlank()) "No listings yet" else "No matches", "Refresh", onClick = refresh)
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
    if (peer != null && market != null && ref != null) key(peer) {
        ListingSheet(peer, market, ref, agents, revision, { selected = null }, openBot)
    }
}

@Composable
private fun Artifacts(
    state: WorkspaceState,
    session: IntegrationSession?,
    revision: Long,
    query: String,
    filter: String,
    gridState: LazyGridState,
    modifier: Modifier,
    library: () -> Unit,
) {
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
    val details = remember(files) { files.associateBy { it.text("id") } }
    var viewing by remember(session) { mutableStateOf<Attachment?>(null) }
    fun attachment(entry: BrowseItem) = Attachment("openbot", entry.id, details[entry.id]?.text("mimeType").orEmpty(), entry.name, details[entry.id]?.long("size"))
    viewing?.let { file -> MediaViewer(remember(file) { matches.filter { it.category == "Images" }.map(::attachment).takeIf { file in it } ?: listOf(file) }, file) { viewing = null } }
    LazyVerticalGrid(GridCells.Adaptive(112.dp), modifier.fillMaxWidth(), state = gridState,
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
                    if (session != null && !session.offline) TextButton({ viewing = attachment(entry) }) { Text("Open") }
                }
            }
        }
    }
}

@Composable
private fun MarketRail(rows: List<BrowseItem>, state: LazyListState, highlights: Boolean, open: (BrowseItem) -> Unit) {
    val extra = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
    val size = if (highlights) Modifier.width(228.dp).height((188 + 72 * extra).dp)
        else Modifier.width(184.dp).height((184 + 96 * extra).dp)
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        flingBehavior = if (highlights) rememberSnapFlingBehavior(state)
            else androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(rows, key = { "${it.category}:${it.id}" }) { MarketCard(it, size, highlights, open) }
    }
}

@Composable
private fun MarketCard(entry: BrowseItem, modifier: Modifier, highlight: Boolean, open: (BrowseItem) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Card({ open(entry) }, modifier, shape = if (highlight) MaterialTheme.shapes.extraLarge else MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (highlight) scheme.secondaryContainer else scheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(if (highlight) 20.dp else 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                MarketLogo(entry, if (highlight) 64.dp else 56.dp)
                Icon(Icons.Rounded.ChevronRight, "View details")
            }
            if (highlight) Spacer(Modifier.weight(1f)) else Spacer(Modifier.height(12.dp))
            Text(entry.name, style = if (highlight) type.headlineSmall else type.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (highlight) categoryName(entry.category) else entry.detail, style = type.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MarketLogo(entry: BrowseItem, size: androidx.compose.ui.unit.Dp) {
    if (entry.body != null) {
        val tint = BotColors.of(entry.color)
        val ground = mix(tint, Color(0xFF0B0B0C), .28f)
        Box(Modifier.size(size).background(ground, CircleShape), contentAlignment = Alignment.Center) {
            PixelSprite(entry.body, tint, Modifier.size(size * BloubTileFill), static = true)
        }
        return
    }
    for (brand in listOf(entry.id, entry.name.lowercase().replace(" ", "-"))) {
        if (brand.brandKey() in connectorBrands || bundledBrandBitmap(brand) != null) {
            BrandLogo(brand, entry.name, size)
            return
        }
    }
    Icon(if (entry.category == "Skills") Icons.Rounded.AutoAwesome else Icons.Rounded.Apps,
        null, Modifier.size(size), tint = MaterialTheme.colorScheme.primary)
}
