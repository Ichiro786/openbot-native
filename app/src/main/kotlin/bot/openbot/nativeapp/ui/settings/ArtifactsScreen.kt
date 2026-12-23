package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.ListedArtifact
import bot.openbot.nativeapp.protocol.safeArtifactUrl
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.whenText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private enum class ArtifactWhoFilter(val label: String) {
    ALL("All"),
    BOTS("By bots"),
    YOU("By you"),
    SHARED("Shared"),
}

private enum class ArtifactKindFilter(val label: String) {
    ALL("All"),
    APP("Apps"),
    DOC("Docs"),
}

private sealed interface ArtifactsLoad {
    data object Loading : ArtifactsLoad
    data class Ready(val artifacts: List<ListedArtifact>) : ArtifactsLoad
    data class SignInRequired(val reason: String) : ArtifactsLoad
    data class Failed(val reason: String) : ArtifactsLoad
}

/**
 * Owner/admin read-only Artifact library (`GET /api/artifacts`).
 * Shows kind, share level, role, version, and opens previews in-app.
 */
@Composable
fun ArtifactsScreen(
    model: AppModel,
    onBack: () -> Unit,
    openArtifact: (url: String, title: String) -> Unit,
    openAccount: () -> Unit,
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    val snackbar = LocalSnackbar.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var reloadCount by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<ArtifactsLoad>(ArtifactsLoad.Loading) }
    var query by rememberSaveable { mutableStateOf("") }
    var who by rememberSaveable { mutableStateOf(ArtifactWhoFilter.ALL) }
    var kind by rememberSaveable { mutableStateOf(ArtifactKindFilter.ALL) }

    LaunchedEffect(reloadCount, ws.client) {
        val client = ws.client
        if (client == null) {
            state = ArtifactsLoad.Failed("${ws.saved.shown} isn't connected")
            return@LaunchedEffect
        }
        state = ArtifactsLoad.Loading
        state = try {
            val res = client.artifacts(fresh = reloadCount > 0)
            when {
                res.ok -> ArtifactsLoad.Ready(res.artifacts)
                res.reason == "sign_in" -> ArtifactsLoad.SignInRequired("Sign in to your OpenBot account on this workspace to browse artifacts.")
                else -> ArtifactsLoad.Failed(
                    when (res.reason) {
                        "unavailable" -> "Artifact library is temporarily unavailable."
                        "forbidden" -> "Only the workspace owner or an admin can browse the artifact library."
                        else -> res.reason ?: "Couldn't load artifacts."
                    },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpError) {
            val msg = (e.answer as? JsonObject)?.str("error") ?: when (e.status) {
                401, 403 -> "Only the workspace owner or an admin can browse the artifact library."
                else -> "The workspace returned ${e.status}"
            }
            ArtifactsLoad.Failed(msg)
        } catch (e: Exception) {
            ArtifactsLoad.Failed(e.message ?: "Couldn't load artifacts")
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding()
            .testTag("artifacts"),
    ) {
        GlassTopBar("Artifacts", onBack, subtitle = ws.saved.shown) {
            GlassIconButton(
                Icons.Rounded.Refresh,
                "Refresh artifacts",
                { reloadCount++ },
                Modifier.testTag("artifacts.refresh"),
            )
        }
        WorkspaceBanner(ws)

        when (val load = state) {
            ArtifactsLoad.Loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            is ArtifactsLoad.SignInRequired -> Empty("Sign in required", load.reason, Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = openAccount) { Text("Account") }
                    TextButton(onClick = { reloadCount++ }) { Text("Try again") }
                }
            }
            is ArtifactsLoad.Failed -> Empty("Artifacts unavailable", load.reason, Modifier.fillMaxWidth()) {
                TextButton(onClick = { reloadCount++ }) { Text("Try again") }
            }
            is ArtifactsLoad.Ready -> {
                if (load.artifacts.isEmpty()) {
                    Empty("No artifacts yet", "Documents and apps created by your bots will appear here.", Modifier.fillMaxWidth())
                } else {
                    val list = rememberLazyListState()
                    LaunchedEffect(who, kind) { list.scrollToItem(0) }
                    val scrolling = searchHeader(list, query) {
                        Column {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("artifacts.search"),
                                singleLine = true,
                                shape = RoundedCornerShape(24.dp),
                                label = { Text("Search artifacts") },
                                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                                trailingIcon = if (query.isEmpty()) null else ({
                                    TextButton(onClick = { query = "" }) { Text("Clear") }
                                }),
                            )

                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 20.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ArtifactWhoFilter.entries.forEach { option ->
                                    FilterChip(
                                        selected = who == option,
                                        onClick = { who = option },
                                        label = { Text(option.label) },
                                    )
                                }
                                ArtifactKindFilter.entries.filter { it != ArtifactKindFilter.ALL }.forEach { option ->
                                    FilterChip(
                                        selected = kind == option,
                                        onClick = { kind = if (kind == option) ArtifactKindFilter.ALL else option },
                                        label = { Text(option.label) },
                                    )
                                }
                            }
                        }
                    }

                    val trimmed = query.trim().lowercase()
                    val filtered = remember(load.artifacts, who, kind, trimmed) {
                        load.artifacts
                            .filter { a ->
                                val whoMatch = when (who) {
                                    ArtifactWhoFilter.ALL -> true
                                    ArtifactWhoFilter.BOTS -> a.isOwner && a.isByBot
                                    ArtifactWhoFilter.YOU -> a.isOwner && !a.isByBot
                                    ArtifactWhoFilter.SHARED -> !a.isOwner
                                }
                                val kindMatch = when (kind) {
                                    ArtifactKindFilter.ALL -> true
                                    ArtifactKindFilter.APP -> a.kind == "app"
                                    ArtifactKindFilter.DOC -> a.kind == "doc"
                                }
                                val queryMatch = trimmed.isEmpty() ||
                                    a.title.lowercase().contains(trimmed) ||
                                    (a.createdByBotName?.lowercase()?.contains(trimmed) == true)
                                whoMatch && kindMatch && queryMatch
                            }
                            .sortedByDescending { it.updatedAt }
                    }

                    if (filtered.isEmpty()) {
                        Empty("No matching artifacts", "Try adjusting your search or filters.", Modifier.fillMaxWidth()) {
                            TextButton(onClick = { query = ""; who = ArtifactWhoFilter.ALL; kind = ArtifactKindFilter.ALL }) {
                                Text("Clear filters")
                            }
                        }
                    } else {
                        LazyColumn(scrolling.weight(1f).testTag("artifacts.list"), state = list) {
                            items(filtered, key = { it.id }) { item ->
                                ListedArtifactRow(item) {
                                    val url = safeArtifactUrl(item.url)
                                    if (url != null) openArtifact(url, item.title)
                                    else scope.launch { snackbar.showSnackbar("Preview link unavailable") }
                                }
                            }
                            item { Spacer(Modifier.height(24.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListedArtifactRow(item: ListedArtifact, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shareIcon = when (item.shareLevel) {
        "public" -> Icons.Rounded.Public
        "link" -> Icons.Rounded.Link
        "invited" -> Icons.Rounded.Group
        else -> Icons.Rounded.Lock
    }
    val shareText = when (item.shareLevel) {
        "public" -> "Public"
        "link" -> "Link"
        "invited" -> "Invited"
        else -> "Private"
    }
    val byLine = when {
        !item.isOwner -> item.ownerName?.let { "From $it" } ?: "Shared with you"
        item.isByBot && !item.createdByBotName.isNullOrBlank() -> "${item.createdByBotName} made it"
        else -> "You made it"
    }
    val roleSuffix = if (!item.isOwner && item.role.isNotBlank()) " · ${item.role}" else ""
    val age = item.updatedAt.takeIf { it > 0L }?.let { " · ${whenText(it)}" }.orEmpty()

    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Open ${item.title}", onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("artifacts.row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(scheme.surfaceContainerHigh, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (item.kind == "app") Icons.Rounded.WebAsset else Icons.Rounded.Article,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.state == "under_review" || item.state == "taken_down") {
                    Text(
                        if (item.state == "under_review") "Review" else "Removed",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(scheme.surfaceContainerHigh)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                "$byLine$roleSuffix$age",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(shareIcon, contentDescription = shareText, modifier = Modifier.size(13.dp), tint = scheme.onSurfaceVariant)
                Text(shareText, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            Text("v${item.head}", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
    }
}
