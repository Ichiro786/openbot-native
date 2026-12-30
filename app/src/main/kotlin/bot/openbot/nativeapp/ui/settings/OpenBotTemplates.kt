package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.protocol.ReadyBots
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private val categories = listOf("all", "productivity", "documents", "design", "research", "data-analytics", "automation", "coding", "other")

@Composable
internal fun OpenBotTemplates(
    session: IntegrationSession, revision: Long, installUrl: String?, openBot: (String) -> Unit,
    market: Marketplace = remember(session) { Marketplace(session::catalog) },
    skills: Boolean = false,
) {
    var tab by remember(installUrl) { mutableIntStateOf(if (installUrl == null) 0 else 2) }
    var link by remember(installUrl) { mutableStateOf(installUrl.orEmpty()) }
    var selected by remember(installUrl) { mutableStateOf(installUrl?.let(::templateLink)) }
    var reload by remember { mutableIntStateOf(0) }
    var agents by remember { mutableStateOf<List<MarketAgent>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revision, reload, session) {
        failure = null
        if (agents == null && !session.offline) {
            try { agents = session.cached?.marketplaceAgents() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
        try { agents = session.marketplaceAgents() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { agents = null; failure = integrationError(e) }
    }
    Column(Modifier.fillMaxSize().testTag("templates")) {
        if (tab != 0) TemplateTabs(tab) { tab = it }
        failure?.let { SettingRow(it, "Tap to refresh installed bots", onClick = { reload++ }) }
        when (tab) {
            0 -> ExploreTemplates(
                session = session,
                market = market,
                agents = agents.orEmpty(),
                openBot = openBot,
                skills = skills,
                tabs = { TemplateTabs(tab) { tab = it } },
            ) { selected = it }
            1 -> Column(Modifier.verticalScroll(rememberScrollState()).testTag("templates.org")) {
                SectionLabel("Organization packages")
                SettingRow("Shared templates", "Use Import to open a shared template link.")
                SectionLabel("Server bots and skills")
                agents?.let { rows ->
                    if (rows.isEmpty()) SettingRow("No bots on this server")
                    else SkillManager(session, rows, revision, openBot)
                } ?: if (failure == null) Loading(Modifier.fillMaxWidth()) else Unit
            }
            else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp).testTag("templates.import"),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val ref = templateLink(link.trim())
                val github = githubSkillLink(link.trim())
                var preview by remember(link) { mutableStateOf(false) }
                OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth().testTag("templates.import.link"),
                    label = { Text("OpenBot link or GitHub skill URL") }, singleLine = true,
                    isError = link.isNotBlank() && ref == null && !github)
                Button({ if (github) preview = true else selected = ref }, Modifier.testTag("templates.import.preview"),
                    enabled = ref != null || github) { Text("Preview") }
                if (preview) key(link) { GithubSkills(session, link.trim(), agents, revision, openBot) }
                Text("Use an OpenBot template or marketplace link, or a GitHub repository containing skills. OpenBot team packages are unsupported.")
                Text("ZIP imports need a binary upload channel that this app does not yet support. Use the official OpenBot app for archives.")
            }
        }
    }
    selected?.let { ref ->
        ListingSheet(session, market, ref, agents, revision, { selected = null }, openBot)
    }
}

@Composable
private fun ColumnScope.ExploreTemplates(
    session: IntegrationSession,
    market: Marketplace,
    agents: List<MarketAgent>,
    openBot: (String) -> Unit,
    skills: Boolean,
    tabs: @Composable () -> Unit,
    preview: (ListingRef) -> Unit,
) {
    var kind by remember { mutableStateOf<ListingKind?>(if (skills) ListingKind.Skill else ListingKind.Agent) }
    var query by remember { mutableStateOf("") }
    var category by remember(kind) { mutableStateOf("all") }
    var reload by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    LaunchedEffect(kind, category) { list.scrollToItem(0) }
    val scrolling = searchHeader(list, query) {
        Column {
            tabs()
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((type, label) in listOf(ListingKind.Agent to "Bots", ListingKind.Skill to "Skills", null to "Ready bots")) {
                    FilterChip(kind == type, { kind = type }, { Text(label) })
                }
            }
            OutlinedTextField(
                query,
                { query = it },
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("templates.search"),
                placeholder = { Text("Search templates") },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = {
                    Row {
                        if (query.isNotEmpty()) {
                            IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear search") }
                        }
                        IconButton({ reload++ }) { Icon(Icons.Rounded.Refresh, "Refresh") }
                    }
                },
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(if (kind == null) ReadyBots.CATEGORIES else categories) { value ->
                    FilterChip(category == value, { category = value }, {
                        Text(if (value == "data-analytics") "Data & Analytics" else value.replaceFirstChar { it.uppercase() })
                    }, Modifier.testTag("templates.cat.$value"))
                }
            }
        }
    }

    val type = kind
    if (type == null) {
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val ready = ReadyBots.filter(query, category)
        error?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn(scrolling.weight(1f).clipToBounds(), state = list, contentPadding = contentPadding) {
            if (ready.isEmpty()) item { SettingRow("No matching ready bots") }
            items(ready, key = { it.id }) { spec ->
                ReadyBotRow(spec, busy == spec.id) {
                    if (busy != null) return@ReadyBotRow
                    busy = spec.id
                    error = null
                    scope.launch {
                        try {
                            val created = session.editors().create(Identity(spec.name, spec.title, spec.soul),
                                null, spec.id, null, operationId())
                            openBot(created.string("id"))
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = integrationError(e) }
                        finally { busy = null }
                    }
                }
            }
        }
        return
    }

    key(type, query.trim(), category, reload) {
        var listings by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
        var next by remember { mutableStateOf<String?>(null) }
        var request by remember { mutableIntStateOf(0) }
        var busy by remember { mutableStateOf(true) }
        var failure by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(request, session) {
            busy = true
            failure = null
            val group = category.takeUnless { it == "all" }
            val cursor = next.takeIf { request > 0 }
            if (listings.isEmpty() && !session.offline) {
                try {
                    val cache = session.cached
                    if (cache != null) {
                        val saved = Marketplace(cache::catalog).page(type, query, group, cursor)
                        listings = saved.rows
                        next = saved.next
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { }
            }
            try {
                if (query.isNotBlank() && cursor == null) delay(220)
                val page = market.page(type, query, group, cursor)
                listings = ((if (cursor == null) emptyList() else listings) + page.rows).distinctBy { it.string("id") }
                next = page.next
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = integrationError(e) }
            finally { busy = false }
        }
        LazyColumn(
            scrolling.weight(1f).clipToBounds().testTag("templates.explore"),
            state = list,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (type == ListingKind.Agent) item {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    SettingRow("Community bots", "Preview a bot to see its instructions and install it.")
                }
            }
            items(listings, key = { it.string("id") }) { row ->
                val id = row.string("id")
                val added = if (type == ListingKind.Agent) agents.find { it.listing == id } else null
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    SettingRow(
                        row.string("name"),
                        row.string("description").take(180),
                        if (type == ListingKind.Agent) Icons.Rounded.SmartToy else Icons.Rounded.AutoAwesome,
                        onClick = { preview(ListingRef(type, id)) },
                        modifier = Modifier.testTag("template.bot.$id"),
                    ) {
                        if (added != null) Text(if ((added.version ?: 0) < row.count("version")) "Update" else "Added")
                    }
                }
            }
            item {
                when {
                    busy && listings.isEmpty() -> SettingsSkeleton(3)
                    failure != null -> SettingRow("Retry", failure, onClick = { request++ })
                    next != null -> SettingRow("Load more", onClick = { request++ })
                    listings.isEmpty() -> Empty("No matches", "Try a different search or category.") {
                        FilledTonalButton({ query = ""; category = "all"; reload++ }) { Text("Show all") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ListingSheet(session: IntegrationSession, market: Marketplace, ref: ListingRef, agents: List<MarketAgent>?,
    revision: Long, close: () -> Unit, openBot: (String) -> Unit) {
    var detail by remember(ref) { mutableStateOf<JsonObject?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    LaunchedEffect(ref, reload) {
        failure = null
        try { detail = market.detail(ref) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = integrationError(e) }
    }
    ModalBottomSheet(onDismissRequest = { if (!saving) close() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val listing = detail
            if (listing == null && failure == null) Loading(Modifier.fillMaxWidth())
            if (listing != null) {
                Text(listing.string("name"), style = MaterialTheme.typography.headlineSmall)
                Text(listOfNotNull(listing.string("creatorName"), listing.text("category"),
                    listing["version"]?.let { "v$it" }).joinToString(" · "), color = MaterialTheme.colorScheme.primary)
                Text(listing.string("description"))
                if (ref.kind == ListingKind.Skill) {
                    if (!agents.isNullOrEmpty()) SkillManager(session, agents, revision, openBot, listing)
                    else Text(if (agents == null) "Installed bots unavailable." else "Add a bot before installing skills.")
                    Text("Instructions", style = MaterialTheme.typography.titleMedium)
                    Text(listing.string("instructions"))
                } else {
                    listing.rows("skills").forEach { Text("Skill · " + it.string("name")) }
                    listing.rows("routines").forEach {
                        Text((if (it.flag("active")) "Active routine · " else "Paused routine · ") + it.string("name"))
                        Text(it.string("instruction"), style = MaterialTheme.typography.bodySmall)
                    }
                    val existing = agents?.find { ref.kind == ListingKind.Agent && it.listing == ref.id }
                    val current = existing != null && (existing.version ?: 0) >= listing.count("version")
                    val operation = if (existing == null) "agent-install-v1" else "agent-update-v1"
                    when {
                        current -> Button({ close(); openBot(checkNotNull(existing).id) }) { Text("Open bot") }
                        ref.kind == ListingKind.Agent && agents == null -> Text("Waiting for installed bots. Check the server before adding.")
                        operation in session.absent -> Text("This server does not support this operation.")
                        else -> Button({
                            if (!saving) {
                                saving = true
                                failure = null
                                scope.launch {
                                    try {
                                        val id = session.addListing(ref.kind, listing, existing?.id)
                                        haptic(Haptic.CONFIRM)
                                        close()
                                        openBot(id)
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { failure = integrationError(e) }
                                    finally { saving = false }
                                }
                            }
                        }, enabled = !saving, modifier = Modifier.testTag("templates.import.confirm")) {
                            Text(if (saving) "Saving…" else if (existing == null) "Add bot" else "Update " + existing.name)
                        }
                    }
                }
            }
            failure?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton({ reload++ }) { Text("Refresh listing") }
            }
        }
    }
}

@Composable
internal fun SkillManager(session: IntegrationSession, agents: List<MarketAgent>, revision: Long,
    openBot: (String) -> Unit, listing: JsonObject? = null, create: (() -> Unit)? = null, browse: (() -> Unit)? = null) {
    var selected by remember { mutableStateOf<String?>(null) }
    val agent = agents.find { it.id == selected } ?: agents.first()
    var skills by remember(agent.id) { mutableStateOf<AgentSkills?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var failure by remember(agent.id) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    fun change(block: suspend () -> Unit) {
        if (saving) return
        saving = true
        failure = null
        scope.launch {
            try { block(); reload++; haptic(Haptic.CONFIRM) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = integrationError(e) }
            finally { saving = false }
        }
    }
    if (browse != null) {
        create?.let { SettingRow("Make a new skill", "${agent.name} asks what it should do, and writes it", Icons.Rounded.Add, it) }
        SettingRow("Browse skills", "Find playbooks for ${agent.name}", Icons.Rounded.AutoAwesome, browse)
    } else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(agents) { row ->
            FilterChip(agent == row, { selected = row.id }, { Text(row.name) }, enabled = !saving)
        }
    }
    LaunchedEffect(session, agent.id, revision, reload) {
        failure = null
        try { skills = session.agentSkills(agent.id) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { skills = null; failure = integrationError(e) }
    }
    failure?.let { SettingRow("Refresh skills", it, onClick = { reload++ }) }
    val installed = skills
    if (installed == null) {
        if (failure == null) SettingsSkeleton(2)
        return
    }
    val shown = installed.installed.filter { listing == null || it.string("skillId") == listing.string("id") }
    if (!installed.manage) SettingRow("Read only", "Administrators on supported servers can manage skills.")
    if (listing != null && installed.manage) {
        val current = shown.firstOrNull()
        val modified = current?.text("state") == "modified"
        if (current == null || (current.text("origin") != "workspace" &&
            (current.count("installedVersion") < listing.count("version") || current.text("state") == "needs-repair"))) {
            val install: () -> Unit = {
                change { session.installSkill(agent.id, listing.string("id"), listing.string("versionId"), modified) }
            }
            Button({
                if (modified) confirm = "Replace local changes to this skill?" to install else install()
            }, enabled = !saving) { Text(if (current == null) "Install on " + agent.name else "Update skill") }
        }
    } else if (shown.isEmpty()) {
        Empty("No installed skills", "Skills give ${agent.name} reusable instructions for specific tasks.",
            Modifier.fillMaxWidth().padding(16.dp)) {
            FilledTonalButton({ reload++ }, enabled = !saving) { Text("Refresh") }
        }
    }
    for (skill in shown) key(skill.string("skillId")) {
        val id = skill.string("skillId")
        val modified = skill.string("state") == "modified"
        val enabled = skill["enabled"] != JsonPrimitive(false)
        SettingRow(skill.string("name"), listOfNotNull("v${skill.count("installedVersion")} · ${skill.string("state")}",
            skill.text("description"), if (enabled) null else "Disabled").joinToString("\n"), Icons.Rounded.AutoAwesome) {
            if (installed.manage && skill.text("origin") != "workspace") {
                Switch(enabled, { on -> change { session.enableSkill(agent.id, id, on) } }, enabled = !saving && !session.offline)
            }
        }
        if (installed.manage && skill.text("origin") != "workspace") FlowRow(
            Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (listing == null && skill.string("state") != "installed") TextButton({
                val repair: () -> Unit = { change { session.installSkill(agent.id, id, null, modified) } }
                if (modified) confirm = "Replace local edits to ${skill.string("name")}?" to repair else repair()
            }, enabled = !saving) {
                Text(if (skill.count("availableVersion") > skill.count("installedVersion")) "Update" else "Repair")
            }
            if (skill.text("origin") != "managed" && !id.startsWith("home:") && id != "openbot-site-hosting") TextButton({
                val warning = if (modified) " Local edits will be lost." else ""
                confirm = "Remove ${skill.string("name")} from ${agent.name}?$warning" to {
                    change { session.removeSkill(agent.id, id, modified) }
                }
            }, enabled = !saving) { Text("Remove") }
            if (listing != null && enabled && skill.string("state") != "needs-repair" &&
                skill.count("installedVersion") >= listing.count("version"))
                TextButton({ openBot(agent.id) }, enabled = !saving) { Text("Open chat") }
        }
    }
    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
    confirm?.let { (message, submit) ->
        GlassDialog("Confirm change", message, { confirm = null },
            DialogAction("Continue") { confirm = null; submit() },
            DialogAction("Cancel") { confirm = null })
    }
}

@Composable
private fun GithubSkills(session: IntegrationSession, link: String, agents: List<MarketAgent>?, revision: Long,
    openBot: (String) -> Unit) {
    var skills by remember { mutableStateOf<List<JsonObject>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        failure = null
        try { skills = session.githubSkills(link) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = integrationError(e) }
    }
    val rows = skills
    if (rows == null) {
        failure?.let { SettingRow("Retry GitHub preview", it, onClick = { retry++ }) } ?: Loading(Modifier.fillMaxWidth())
    } else if (rows.isEmpty()) Text("No skills found.")
    else {
        var selected by remember { mutableIntStateOf(0) }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows.size) { index ->
                FilterChip(selected == index, { selected = index }, { Text(rows[index].string("name")) })
            }
        }
        val skill = rows[selected]
        Text("Commit " + skill.string("versionId"), style = MaterialTheme.typography.labelMedium)
        Text(skill.string("description"))
        Text(skill.string("instructions"))
        if (!agents.isNullOrEmpty()) key(selected) { SkillManager(session, agents, revision, openBot, skill) }
        else Text("A bot on this server is required to install skills.")
    }
}
