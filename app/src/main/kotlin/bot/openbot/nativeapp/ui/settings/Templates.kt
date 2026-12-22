package bot.openbot.nativeapp.ui.settings

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.OrgLibraryListing
import bot.openbot.nativeapp.protocol.ReadyBotSpec
import bot.openbot.nativeapp.protocol.ReadyBots
import bot.openbot.nativeapp.protocol.TeamCatalogEntry
import bot.openbot.nativeapp.protocol.TeamImportParser
import bot.openbot.nativeapp.protocol.addOrgLibraryPackage
import bot.openbot.nativeapp.protocol.addReadyBot
import bot.openbot.nativeapp.protocol.importTeam
import bot.openbot.nativeapp.protocol.orgLibrary
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.teamLibraryCatalog
import bot.openbot.nativeapp.protocol.teamLibraryGithub
import bot.openbot.nativeapp.protocol.teamLibraryTeam
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.rememberHaptic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

private fun templateError(e: Exception, what: String): String = when {
    e is HttpError -> (e.answer as? JsonObject)?.str("error") ?: if (e.status == 403) "Only the workspace owner can import $what." else "The workspace answered ${e.status}"
    else -> e.message ?: "Couldn't load $what"
}

private fun readyCategoryLabel(cat: String): String = when (cat) {
    "all" -> "All"
    else -> cat.replaceFirstChar { it.uppercase() }
}

@Composable
fun TemplatesScreen(
    model: AppModel,
    onBack: () -> Unit,
    openBot: (String) -> Unit,
    installUrl: String? = null,
    skills: Boolean = false,
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) {
        IntegrationPage(ws, "Bot templates", onBack, showCache = true) { session, revision ->
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                GlassTopBar("Bot templates", onBack, subtitle = ws.saved.shown)
                OpenBotTemplates(session, revision, installUrl, openBot, skills = skills)
            }
        }
        return
    }
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }

    var tab by remember(installUrl) { mutableIntStateOf(if (installUrl == null) 0 else 2) } // 0=Explore, 1=Organization, 2=Import
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("all") }
    var busyId by remember { mutableStateOf<String?>(null) }

    var catalogReload by remember { mutableIntStateOf(0) }
    var communityTeams by remember { mutableStateOf<List<TeamCatalogEntry>>(emptyList()) }
    var communityError by remember { mutableStateOf<String?>(null) }

    var orgReload by remember { mutableIntStateOf(0) }
    var orgLoading by remember { mutableStateOf(false) }
    var orgListing by remember { mutableStateOf<OrgLibraryListing?>(null) }
    var orgError by remember { mutableStateOf<String?>(null) }

    var githubUrl by remember(installUrl) { mutableStateOf(installUrl.orEmpty()) }
    var pendingManifest by remember { mutableStateOf<JsonObject?>(null) }
    var pendingSource by remember { mutableStateOf<String?>(null) }
    var importBusy by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(catalogReload, ws.client) {
        communityError = null
        try {
            communityTeams = checkNotNull(ws.client) { "Workspace disconnected" }.teamLibraryCatalog()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            communityError = templateError(e, "community teams")
        }
    }

    LaunchedEffect(tab, orgReload, ws.client) {
        if (tab != 1) return@LaunchedEffect
        orgLoading = true
        orgError = null
        try {
            orgListing = checkNotNull(ws.client) { "Workspace disconnected" }.orgLibrary()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            orgError = templateError(e, "organization library")
        } finally {
            orgLoading = false
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importError = null
        pendingManifest = null
        importBusy = true
        scope.launch {
            try {
                val fileName = withContext(Dispatchers.IO) {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                } ?: uri.lastPathSegment.orEmpty()
                pendingManifest = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { TeamImportParser.parse(it, fileName) }
                        ?: error("Could not read selected file")
                }
                pendingSource = fileName.ifBlank { "Selected file" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                importError = e.message ?: "Could not parse backup file"
            } finally { importBusy = false }
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("templates")) {
        GlassTopBar("Bot templates", onBack, subtitle = ws.saved.shown)
        WorkspaceBanner(ws)
        if (tab != 0) TemplateTabs(tab) { tab = it }

        when (tab) {
            0 -> {
                val list = rememberLazyListState()
                LaunchedEffect(category) { list.scrollToItem(0) }
                val scrolling = searchHeader(list, query) {
                    Column {
                        TemplateTabs(tab) { tab = it }
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag("templates.search"),
                            placeholder = { Text("Search ready bots & teams") },
                            leadingIcon = { Icon(Icons.Rounded.Search, null) },
                            trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") } }) else null,
                            singleLine = true,
                            shape = RoundedCornerShape(20.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(ReadyBots.CATEGORIES, key = { it }) { cat ->
                                FilterChip(
                                    selected = category == cat,
                                    onClick = { category = cat },
                                    label = { Text(readyCategoryLabel(cat)) },
                                    modifier = Modifier.testTag("templates.cat.$cat"),
                                )
                            }
                        }
                    }
                }
                val filteredBots = remember(query, category) { ReadyBots.filter(query, category) }
                val needle = query.trim().lowercase()
                val filteredTeams = remember(communityTeams, needle) {
                    if (needle.isEmpty()) communityTeams
                    else communityTeams.filter { it.name.lowercase().contains(needle) || it.description.lowercase().contains(needle) }
                }

                LazyColumn(scrolling.weight(1f).testTag("templates.explore"), state = list) {
                    item(key = "hdr_ready") { SectionLabel("Ready bots") }
                    if (filteredBots.isEmpty()) {
                        item(key = "empty_ready") {
                            Empty("No matching ready bots", "Try another search or category.", Modifier.fillMaxWidth())
                        }
                    } else {
                        items(filteredBots, key = { "rb.${it.id}" }) { spec ->
                            ReadyBotRow(
                                spec = spec,
                                busy = busyId == spec.id,
                                onAdd = {
                                    if (busyId != null) return@ReadyBotRow
                                    busyId = spec.id
                                    haptic(Haptic.CONFIRM)
                                    scope.launch {
                                        try {
                                            val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                                            val created = client.addReadyBot(spec)
                                            if (created != null) {
                                                ws.adoptImported(listOf(created))
                                                toast("Added ${created.name}")
                                                openBot(created.id)
                                            } else {
                                                toast("Couldn't create ${spec.name}")
                                            }
                                        } catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { toast(templateError(e, spec.name)) }
                                        finally { busyId = null }
                                    }
                                },
                            )
                        }
                    }

                    if (filteredTeams.isNotEmpty() || communityError != null) {
                        item(key = "hdr_teams") { SectionLabel("Community teams") }
                        if (communityError != null) {
                            item(key = "teams_err") {
                                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                                    Text(communityError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    TextButton(onClick = { catalogReload++ }) { Text("Try again") }
                                }
                            }
                        } else {
                            items(filteredTeams, key = { "ct.${it.id}" }) { team ->
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                                        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(team.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (team.description.isNotBlank()) {
                                            Text(team.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (team.memberCount > 0) {
                                            Text("${team.memberCount} bot${if (team.memberCount == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    FilledTonalButton(
                                        enabled = busyId == null,
                                        onClick = {
                                            busyId = "team:${team.id}"
                                            haptic(Haptic.CONFIRM)
                                            scope.launch {
                                                try {
                                                    val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                                                    val manifest = client.teamLibraryTeam(team.id)
                                                    val res = client.importTeam(manifest)
                                                    ws.adoptImported(res.bots, res.groups)
                                                    toast("Added ${team.name} (${res.bots.size} bots)")
                                                    res.bots.firstOrNull()?.let { openBot(it.id) }
                                                } catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { toast(templateError(e, team.name)) }
                                                finally { busyId = null }
                                            }
                                        },
                                    ) { Text(if (busyId == "team:${team.id}") "Adding…" else "Add") }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(28.dp)) }
                }
            }

            1 -> {
                when {
                    orgLoading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
                    orgError != null -> Empty("Organization library unavailable", orgError!!, Modifier.fillMaxWidth()) {
                        TextButton(onClick = { orgReload++ }) { Text("Try again") }
                    }
                    orgListing?.packages.isNullOrEmpty() -> Empty(
                        "No organization packages",
                        "Shared bot packages published by your organization will appear here.",
                        Modifier.fillMaxWidth(),
                    )
                    else -> {
                        val listing = orgListing!!
                        LazyColumn(Modifier.weight(1f).testTag("templates.org")) {
                            listing.orgName?.let { item(key = "org_hdr") { SectionLabel(it) } }
                            items(listing.packages, key = { it.packageId }) { pkg ->
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                                        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pkg.name, style = MaterialTheme.typography.titleMedium)
                                        val desc = pkg.tagline.ifBlank { pkg.summary }
                                        if (desc.isNotBlank()) Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (pkg.memberCount > 0) Text("${pkg.memberCount} bot${if (pkg.memberCount == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    FilledTonalButton(
                                        enabled = busyId == null,
                                        onClick = {
                                            busyId = "org:${pkg.packageId}"
                                            haptic(Haptic.CONFIRM)
                                            scope.launch {
                                                try {
                                                    val client = ws.client ?: throw IllegalStateException("Not connected")
                                                    val res = client.addOrgLibraryPackage(pkg.packageId)
                                                    ws.adoptImported(res.bots, res.groups)
                                                    toast("Added ${pkg.name}")
                                                    orgReload++
                                                    res.bots.firstOrNull()?.let { openBot(it.id) }
                                                } catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { toast(templateError(e, pkg.name)) }
                                                finally { busyId = null }
                                            }
                                        },
                                    ) { Text(if (busyId == "org:${pkg.packageId}") "Adding…" else if (pkg.added) "Add again" else "Add") }
                                }
                            }
                            item { Spacer(Modifier.height(28.dp)) }
                        }
                    }
                }
            }

            else -> {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp).testTag("templates.import"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SectionLabel("Import from file")
                    Text("Select a .json or .zip DuskBot team backup or preset package (8 MB including expanded contents).", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        enabled = !importBusy,
                        onClick = { filePicker.launch(arrayOf("application/json", "application/zip", "application/octet-stream", "*/*")) },
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("templates.import.pickFile"),
                    ) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Choose .json or .zip file")
                    }

                    SectionLabel("Import from GitHub")
                    OutlinedTextField(
                        value = githubUrl,
                        onValueChange = { githubUrl = it; importError = null },
                        modifier = Modifier.fillMaxWidth().testTag("templates.import.githubUrl"),
                        label = { Text("GitHub repository or file URL") },
                        placeholder = { Text("https://github.com/owner/repo") },
                        leadingIcon = { Icon(Icons.Rounded.Link, null) },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                    )
                    FilledTonalButton(
                        enabled = !importBusy && githubUrl.isNotBlank(),
                        onClick = {
                            importBusy = true; importError = null
                            scope.launch {
                                try {
                                    val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                                    pendingManifest = client.teamLibraryGithub(githubUrl)
                                    pendingSource = githubUrl.trim()
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { importError = templateError(e, "GitHub template") }
                                finally { importBusy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("templates.import.loadGithub"),
                    ) { Text(if (importBusy) "Loading…" else "Load from GitHub") }

                    importError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

                    pendingManifest?.let { manifest ->
                        val (name, count) = remember(manifest) { TeamImportParser.previewSummary(manifest) }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Ready to import", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOfNotNull(
                                    pendingSource,
                                    if (count > 0) "$count bot${if (count == 1) "" else "s"}" else null,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !importBusy,
                                    onClick = {
                                        importBusy = true; importError = null
                                        haptic(Haptic.CONFIRM)
                                        scope.launch {
                                            try {
                                                val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                                                val res = client.importTeam(manifest, mode = "add")
                                                ws.adoptImported(res.bots, res.groups)
                                                pendingManifest = null
                                                pendingSource = null
                                                toast("Imported ${res.bots.size} bot${if (res.bots.size == 1) "" else "s"}")
                                                res.bots.firstOrNull()?.let { openBot(it.id) }
                                            } catch (e: CancellationException) { throw e }
                                            catch (e: Exception) { importError = templateError(e, "team backup") }
                                            finally { importBusy = false }
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("templates.import.confirm"),
                                ) { Text(if (importBusy) "Importing…" else "Import team") }
                                TextButton(enabled = !importBusy, onClick = { pendingManifest = null; pendingSource = null }) { Text("Cancel") }
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
internal fun ReadyBotRow(spec: ReadyBotSpec, busy: Boolean, onAdd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(14.dp).testTag("template.bot.${spec.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BotAvatar(spec.name, spec.body, spec.color, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(spec.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(spec.title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(spec.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(enabled = !busy, onClick = onAdd, modifier = Modifier.testTag("template.add.${spec.id}")) {
            if (busy) Text("Adding…") else {
                Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add")
            }
        }
    }
}

@Composable
internal fun TemplateTabs(tab: Int, select: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        listOf("Explore", "Team", "Import").forEachIndexed { idx, label ->
            SegmentedButton(
                selected = tab == idx,
                onClick = { select(idx) },
                shape = SegmentedButtonDefaults.itemShape(idx, 3),
                modifier = Modifier.testTag("templates.tab.$idx"),
            ) { Text(label, maxLines = 1) }
        }
    }
}
