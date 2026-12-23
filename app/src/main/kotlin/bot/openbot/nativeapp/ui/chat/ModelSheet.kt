package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.common.SettingRow
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Settings
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.FilteredModelCatalog
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Instance
import bot.openbot.nativeapp.protocol.ModelCatalog
import bot.openbot.nativeapp.protocol.ModelOption
import bot.openbot.nativeapp.protocol.ModelSelection
import bot.openbot.nativeapp.protocol.ReasoningControl
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.settings.searchHeader
import io.github.ichiro786.openbotnative.data.openbot.IntegrationSession
import io.github.ichiro786.openbotnative.data.openbot.ModelChoice
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import io.github.ichiro786.openbotnative.data.openbot.text
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.glass
import bot.openbot.nativeapp.ui.theme.motion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

internal fun modelStarKey(instanceId: String, modelId: String): String = "$instanceId::$modelId"

/** What the composer's chip says: the model and its active reasoning level (effort or variant), or the engine's default. */
internal fun modelLabel(selection: ModelSelection?, instances: List<Instance>? = null): String {
    val id = selection?.model ?: return "Default"
    val inst = selection.instanceId?.let { iid -> instances?.firstOrNull { it.id == iid } }
    val option = inst?.models?.firstOrNull { it.id == id }
        ?: instances?.firstNotNullOfOrNull { i -> i.models.firstOrNull { it.id == id } }
    val label = option?.label ?: id
    val reasoning = ModelCatalog.shortReasoningLabel(selection.variant ?: selection.effort, option?.variants.orEmpty())
    return listOfNotNull(label, reasoning).joinToString(" · ")
}

private fun providerIconFor(kind: String, providerId: String?): ImageVector {
    val key = (providerId ?: kind).lowercase()
    return when {
        "antigravity" in key || "gemini" in key || "google" in key -> Icons.Rounded.AutoAwesome
        "claude" in key || "anthropic" in key -> Icons.Rounded.Psychology
        "codex" in key || "openai" in key -> Icons.Rounded.Terminal
        "grok" in key || "xai" in key -> Icons.Rounded.Bolt
        "ollama" in key || "local" in key || "lmstudio" in key -> Icons.Rounded.Memory
        "openrouter" in key || "acp" in key -> Icons.Rounded.Hub
        else -> Icons.Rounded.Cloud
    }
}

@Composable
fun ModelChip(
    selection: ModelSelection?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    instances: List<Instance>? = null,
) {
    val haptic = rememberHaptic()
    val scheme = MaterialTheme.colorScheme
    val label = remember(selection, instances) { modelLabel(selection, instances) }
    androidx.compose.material3.IconButton(
        onClick = { haptic(Haptic.TAP); onClick() },
        enabled = enabled,
        modifier = modifier.size(48.dp).testTag("composer.model"),
    ) {
        Icon(Icons.Rounded.Psychology, "Change model, $label", tint = if (enabled) scheme.primary else scheme.onSurfaceVariant)
    }
}

private sealed interface ModelsLoad {
    data object Loading : ModelsLoad
    data class Ready(val all: List<Instance>) : ModelsLoad
    data class Failed(val reason: String) : ModelsLoad
}

/**
 * Hermes-inspired model picker sheet backed strictly by installed/authenticated OpenBot providers
 * and real provider/model capabilities (effort levels and Antigravity/ACP model variants).
 */
@Composable
fun ModelSheet(
    ws: Workspace,
    bot: Bot,
    threadId: String,
    onDismiss: () -> Unit,
    settings: Settings? = null,
    onManageProviders: (() -> Unit)? = null,
) {
    if (ws.isOpenBot) {
        val session by ws.integrations.collectAsStateWithLifecycle()
        val revision by ws.integrationRevision.collectAsStateWithLifecycle()
        key(ws, session, bot.id) { OpenBotModelSheet(session, revision, bot.id, onDismiss, onManageProviders) }
        return
    }
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val dark = LocalOpenBot.current.dark

    var reload by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<ModelsLoad>(ModelsLoad.Loading) }
    var chosen by remember(bot.model) { mutableStateOf(bot.model ?: ModelSelection()) }
    var previousModel by remember(bot.id, threadId) { mutableStateOf<ModelSelection?>(null) }
    val persistedPrevious by remember(settings, ws.saved.place.id, bot.id, threadId) {
        settings?.fastPreviousModel(ws.saved.place.id, bot.id, threadId)
    }?.collectAsStateWithLifecycle(null) ?: remember { mutableStateOf<ModelSelection?>(null) }
    var updateBotDefault by remember { mutableStateOf(true) }
    var search by remember { mutableStateOf("") }

    val sessionVariantMap by ws.modelVariants.collectAsStateWithLifecycle()
    val starred by remember(settings, ws.saved.place.id) {
        settings?.starredModels(ws.saved.place.id)
    }?.collectAsStateWithLifecycle(emptySet()) ?: remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(reload, ws.client) {
        load = ModelsLoad.Loading
        load = try {
            val list = (ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")).instances()
            ModelsLoad.Ready(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = (e as? HttpError)?.answer?.let { (it as? JsonObject)?.str("error") }
            ModelsLoad.Failed(detail ?: if (e is HttpError) "The workspace answered ${e.status}" else e.message ?: "Couldn't load models")
        }
    }

    fun save(next: ModelSelection) {
        haptic(Haptic.CONFIRM)
        val before = chosen
        chosen = next
        scope.launch {
            try {
                ws.client?.setModel(bot.id, threadId, next, updateBotDefault = updateBotDefault)
                    ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                chosen = before
                val detail = (e as? HttpError)?.answer?.let { (it as? JsonObject)?.str("error") }
                snackbar.showSnackbar(detail ?: if (e is HttpError) "The workspace answered ${e.status}" else "Couldn't change the model")
            }
        }
    }

    fun toggleStar(instanceId: String, modelId: String) {
        if (settings == null) return
        haptic(Haptic.TAP)
        scope.launch { settings.toggleStarredModel(ws.saved.place.id, modelStarKey(instanceId, modelId)) }
    }

    GlassSheet(onDismiss, tag = "model.sheet") { sheet ->
        Column(Modifier.fillMaxWidth().imePadding()) {
            // Header row
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 14.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Model", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) {
                        haptic(Haptic.TAP); reload++
                    }.padding(horizontal = 10.dp, vertical = 6.dp).testTag("model.refresh"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp), tint = scheme.primary)
                    Text("Refresh", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                }
                if (onManageProviders != null) {
                    Row(
                        Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) {
                            haptic(Haptic.TAP)
                            sheet.close { onManageProviders() }
                        }.padding(horizontal = 10.dp, vertical = 6.dp).testTag("model.manageProviders"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Rounded.Settings, null, Modifier.size(16.dp), tint = scheme.primary)
                        Text("Providers", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                    }
                }
            }

            when (val m = load) {
                ModelsLoad.Loading -> Row(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalArrangement = Arrangement.Center) { LoadingIndicator() }
                is ModelsLoad.Failed -> Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(m.reason, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                    TextButton(onClick = { reload++ }) { Text("Try again") }
                }
                is ModelsLoad.Ready -> {
                    val catalog: FilteredModelCatalog = remember(m.all, chosen.instanceId) {
                        ModelCatalog.filter(m.all, chosen.instanceId)
                    }
                    val selectedInstance = catalog.ready.firstOrNull { it.id == chosen.instanceId } ?: catalog.selectedIssue
                    val selectedOption = selectedInstance?.models?.firstOrNull { it.id == chosen.model }
                    val liveSessionVariants = sessionVariantMap[threadId]
                        ?.takeIf { it.instanceId == chosen.instanceId && it.model == chosen.model }
                        ?.variants
                    val reasoning = remember(selectedInstance, chosen, liveSessionVariants) {
                        ModelCatalog.reasoningFor(selectedInstance, chosen.model, chosen, liveSessionVariants)
                    }

                    // Collapsible header area: hero card, fast mode bubble, reasoning control, scope toggle & search
                    val list = rememberLazyListState()
                    val q = search.trim()
                    val filteredProviders = remember(catalog.ready, q) { ModelCatalog.search(catalog.ready, q) }
                    val favoritePairs = remember(filteredProviders, starred) {
                        if (starred.isEmpty()) emptyList()
                        else filteredProviders.flatMap { inst ->
                            inst.models.filter { modelStarKey(inst.id, it.id) in starred }.map { inst to it }
                        }
                    }
                    val engine = catalog.ready.find { it.id == chosen.instanceId }
                    val defaultModel = engine?.defaultModel
                    val fast = ModelCatalog.isFast(chosen.copy(model = chosen.model ?: defaultModel))
                    val remembered = previousModel ?: persistedPrevious
                    val alternative = engine?.let { eng ->
                        remembered?.takeIf { old ->
                            fast && old.instanceId == eng.id && eng.usableModels.any {
                                it.id == (old.model ?: eng.defaultModel) && it.provider == selectedOption?.provider
                            }
                        }?.let { old ->
                            val opt = eng.usableModels.firstOrNull { it.id == (old.model ?: eng.defaultModel) }
                            if (opt != null) ModelCatalog.selectModel(old, eng, opt, liveSessionVariants) else old
                        } ?: ModelCatalog.toggleFast(eng, chosen, liveSessionVariants)
                    }
                    val scrolling = searchHeader(list, search) {
                        Column {
                            SelectedModelCard(
                                selection = chosen,
                                instance = selectedInstance,
                                option = selectedOption,
                                issue = catalog.selectedIssue,
                                isStarred = chosen.instanceId != null && chosen.model != null && modelStarKey(chosen.instanceId!!, chosen.model!!) in starred,
                                onToggleStar = if (settings != null && chosen.instanceId != null && chosen.model != null) ({ toggleStar(chosen.instanceId!!, chosen.model!!) }) else null,
                                onManageProviders = onManageProviders?.let { cb -> { sheet.close { cb() } } },
                                dark = dark,
                            )

                            if (reasoning != null || alternative != null) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (reasoning != null) {
                                        ThinkingControl(
                                            reasoning = reasoning,
                                            onSelectEffort = { level ->
                                                if (chosen.effort != level) save(chosen.copy(effort = level, variant = null))
                                            },
                                            onSelectVariant = { variantId ->
                                                if (chosen.variant != variantId) save(chosen.copy(variant = variantId, effort = null))
                                            },
                                            dark = dark,
                                            modifier = Modifier.weight(1f),
                                        )
                                    } else {
                                        Text(
                                            "Fast mode",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = scheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f).padding(start = 4.dp),
                                        )
                                    }
                                    if (alternative != null || fast) {
                                        FastModeBubbleButton(
                                            active = fast,
                                            enabled = alternative != null,
                                            onToggle = {
                                                alternative?.let { next ->
                                                    val restore = if (fast) null else chosen
                                                    previousModel = restore
                                                    scope.launch { settings?.saveFastPreviousModel(ws.saved.place.id, bot.id, threadId, restore) }
                                                    save(next)
                                                }
                                            },
                                        )
                                    }
                                }
                            }

                            // Scope toggle (real backend parameter: updateBotDefault on PATCH /api/bots/:id/tasks/:threadId)
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ScopeChip(
                                    label = "Bot default",
                                    selected = updateBotDefault,
                                    onClick = { haptic(Haptic.TAP); updateBotDefault = true },
                                    dark = dark,
                                )
                                ScopeChip(
                                    label = "This chat only",
                                    selected = !updateBotDefault,
                                    onClick = { haptic(Haptic.TAP); updateBotDefault = false },
                                    dark = dark,
                                )
                            }

                            if (catalog.ready.isNotEmpty()) {
                                SearchField(
                                    query = search,
                                    onQueryChange = { search = it },
                                    dark = dark,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    if (catalog.ready.isEmpty()) {
                        // Clean empty state when zero installed/ready providers exist
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Cloud, null, Modifier.size(32.dp), tint = scheme.onSurfaceVariant)
                            Text("No installed providers ready", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Connect or sign in to an AI provider in Settings to pick models here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                            )
                            if (onManageProviders != null) {
                                TextButton(onClick = { sheet.close { onManageProviders() } }) { Text("Open Provider Settings") }
                            }
                        }
                    } else {
                        if (filteredProviders.isEmpty()) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("No models match \"$q\"", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                                TextButton(onClick = { search = "" }) { Text("Clear search") }
                            }
                        } else {
                            LazyColumn(scrolling.fillMaxWidth().heightIn(max = 380.dp).clipToBounds().padding(bottom = 6.dp), state = list) {
                                if (favoritePairs.isNotEmpty()) {
                                    item(key = "section.favorites") {
                                        Text(
                                            "Favorites",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = scheme.primary,
                                            modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 6.dp, bottom = 4.dp),
                                        )
                                    }
                                    items(favoritePairs, key = { (inst, opt) -> "fav.${inst.id}.${opt.id}" }) { (inst, opt) ->
                                        val isSelected = chosen.instanceId == inst.id && chosen.model == opt.id
                                        ModelRow(
                                            instance = inst,
                                            option = opt,
                                            selected = isSelected,
                                            starred = true,
                                            showProviderBadge = true,
                                            onSelect = {
                                                if (!isSelected) {
                                                    val sv = sessionVariantMap[threadId]?.takeIf { it.instanceId == inst.id && it.model == opt.id }?.variants
                                                    save(ModelCatalog.selectModel(chosen, inst, opt, sv))
                                                }
                                            },
                                            onToggleStar = if (settings != null) ({ toggleStar(inst.id, opt.id) }) else null,
                                        )
                                    }
                                }

                                item(key = "section.all") {
                                    Text(
                                        "All models",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = scheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 2.dp),
                                    )
                                }

                                filteredProviders.forEach { engine ->
                                    item(key = "i.${engine.id}") {
                                        ProviderHeader(engine)
                                    }
                                    items(engine.models, key = { "m.${engine.id}.${it.id}" }) { option ->
                                        val isSelected = chosen.instanceId == engine.id && chosen.model == option.id
                                        val isStarred = modelStarKey(engine.id, option.id) in starred
                                        ModelRow(
                                            instance = engine,
                                            option = option,
                                            selected = isSelected,
                                            starred = isStarred,
                                            showProviderBadge = false,
                                            onSelect = {
                                                if (!isSelected) {
                                                    val sv = sessionVariantMap[threadId]?.takeIf { it.instanceId == engine.id && it.model == option.id }?.variants
                                                    save(ModelCatalog.selectModel(chosen, engine, option, sv))
                                                }
                                            },
                                            onToggleStar = if (settings != null) ({ toggleStar(engine.id, option.id) }) else null,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { sheet.close {} }, modifier = Modifier.testTag("model.done")) { Text("Done") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedModelCard(
    selection: ModelSelection,
    instance: Instance?,
    option: ModelOption?,
    issue: Instance?,
    isStarred: Boolean,
    onToggleStar: (() -> Unit)?,
    onManageProviders: (() -> Unit)?,
    dark: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val cardBg = scheme.surfaceContainerHigh
    val borderColor = if (issue != null) scheme.error.copy(alpha = 0.55f) else scheme.outlineVariant.copy(alpha = 0.45f)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(22.dp)).background(cardBg).border(1.dp, borderColor, RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(scheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (instance != null) providerIconFor(instance.kind, instance.providerId) else Icons.Rounded.AutoAwesome,
                    null,
                    Modifier.size(20.dp),
                    tint = scheme.onPrimaryContainer,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    option?.label ?: selection.model ?: "Workspace default",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = listOfNotNull(
                    instance?.name,
                    instance?.accountSubtitle,
                    option?.provider?.takeIf { !it.equals(instance?.name, ignoreCase = true) },
                ).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onToggleStar != null) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onToggleStar),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isStarred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        if (isStarred) "Unstar model" else "Star model",
                        Modifier.size(20.dp),
                        tint = if (isStarred) scheme.primary else scheme.onSurfaceVariant,
                    )
                }
            }
        }

        val warningText = when {
            issue != null -> ModelCatalog.issueSummary(issue)
            instance?.warningMessage != null -> instance.warningMessage
            instance?.aiTestError != null -> instance.aiTestError
            instance?.modelsUnconfirmed == true -> "Model list may be stale; verify in Providers if needed"
            else -> null
        }
        if (warningText != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (issue != null) scheme.errorContainer.copy(alpha = 0.7f) else scheme.tertiaryContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Rounded.WarningAmber,
                    null,
                    Modifier.size(16.dp),
                    tint = if (issue != null) scheme.onErrorContainer else scheme.onTertiaryContainer,
                )
                Text(
                    warningText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (issue != null) scheme.onErrorContainer else scheme.onTertiaryContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (issue != null && onManageProviders != null) {
                    Text(
                        "Fix",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.error,
                        modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onManageProviders).padding(horizontal = 16.dp, vertical = 18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThinkingControl(
    reasoning: ReasoningControl,
    onSelectEffort: (String?) -> Unit,
    onSelectVariant: (String?) -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val entries: List<Pair<String?, String>> = remember(reasoning) {
        when (reasoning) {
            is ReasoningControl.Effort -> listOf<Pair<String?, String>>(null to "Default") +
                reasoning.levels.map { it to (ModelCatalog.shortReasoningLabel(it) ?: it) }
            is ReasoningControl.Variant -> listOf<Pair<String?, String>>(null to "Default") +
                reasoning.variants.map { it.id to (ModelCatalog.shortReasoningLabel(it.id, reasoning.variants) ?: it.label) }
        }
    }
    val activeKey = when (reasoning) {
        is ReasoningControl.Effort -> reasoning.current
        is ReasoningControl.Variant -> reasoning.current
    }
    val activeLabel = entries.firstOrNull { it.first == activeKey }?.second ?: (activeKey ?: "Default")
    val cardBg = scheme.surfaceContainerHigh

    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp)).background(cardBg).padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("model.efforts"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp), tint = scheme.primary)
            Spacer(Modifier.width(6.dp))
            Text("Thinking", style = MaterialTheme.typography.labelLarge, color = scheme.onSurface, modifier = Modifier.weight(1f))
            Text(activeLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = scheme.primary)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { (key, label) ->
                val selected = activeKey == key
                val bg by animateColorAsState(
                    if (selected) scheme.primary else scheme.surfaceContainerHighest.copy(alpha = if (dark) 0.55f else 0.75f),
                    tween(160),
                    label = "thinkingPill",
                )
                val fg by animateColorAsState(
                    if (selected) scheme.onPrimary else scheme.onSurface,
                    tween(160),
                    label = "thinkingFg",
                )
                Row(
                    Modifier.clip(CircleShape).background(bg)
                        .selectable(selected, role = Role.RadioButton) {
                            when (reasoning) {
                                is ReasoningControl.Effort -> onSelectEffort(key)
                                is ReasoningControl.Variant -> onSelectVariant(key)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag("model.effort.${key ?: "default"}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (selected) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.5f)))
                    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = fg)
                }
            }
        }
    }
}

@Composable
private fun ScopeChip(label: String, selected: Boolean, onClick: () -> Unit, dark: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (selected) scheme.secondaryContainer else scheme.surfaceContainerHighest.copy(alpha = if (dark) 0.45f else 0.7f)
    val fg = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = fg,
        modifier = Modifier.clip(CircleShape).background(bg).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, dark: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("model.search"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Search installed models…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close,
                "Clear search",
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onQueryChange("") }.padding(15.dp),
                tint = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProviderHeader(engine: Instance) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(providerIconFor(engine.kind, engine.providerId), null, Modifier.size(15.dp), tint = scheme.primary)
        Text(engine.name, style = MaterialTheme.typography.labelLarge, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        engine.accountSubtitle?.let { sub ->
            Text("· $sub", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
        Spacer(Modifier.weight(1f))
        Text("${engine.models.size}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun ModelRow(
    instance: Instance,
    option: ModelOption,
    selected: Boolean,
    starred: Boolean,
    showProviderBadge: Boolean,
    onSelect: () -> Unit,
    onToggleStar: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    val supportsThinking = instance.modelVariants && option.variants.isNotEmpty() ||
        (!instance.modelVariants && (if (instance.effortByModel) option.efforts.isNotEmpty() else option.efforts.isNotEmpty() || instance.efforts.isNotEmpty()))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp)
            .testTag("model.pick.${option.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    option.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (supportsThinking) {
                    Icon(Icons.Rounded.Psychology, "Supports thinking", Modifier.size(14.dp), tint = scheme.primary.copy(alpha = 0.8f))
                }
            }
            val sub = buildList {
                if (showProviderBadge) add(instance.name)
                option.provider?.takeIf { !it.equals(instance.name, ignoreCase = true) }?.let { add(it) }
            }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onToggleStar != null) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onToggleStar),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    if (starred) "Remove favorite" else "Add favorite",
                    Modifier.size(18.dp),
                    tint = if (starred) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
        }
        if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = scheme.primary)
    }
}

internal fun formatReasoningLabel(raw: String): String = when (raw.lowercase().trim()) {
    "xhigh", "x_high", "x-high", "extra_high", "extra-high" -> "XHigh"
    "very_high", "very-high", "veryhigh" -> "Very high"
    "off", "none" -> "Off"
    else -> raw.replace('_', ' ').replace('-', ' ').replaceFirstChar { it.uppercase() }
}

/**
 * Isolated M3E expressive reasoning slider:
 * - Tracks continuous Float drag without fighting discrete step rounding or recomposing the model list.
 * - Emits a subtle clock-tick haptic each time the thumb crosses a stop boundary.
 * - Springs smoothly to the nearest stop on release and commits only if the level changed.
 */
@Composable
private fun ReasoningSliderCard(
    levels: List<String>,
    selectedEffort: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val m = motion
    val view = LocalView.current
    val hapticsOn = LocalOpenBot.current.haptics
    val scope = rememberCoroutineScope()
    val maxIndex = (levels.lastIndex).coerceAtLeast(1)
    val initialIndex = remember(levels, selectedEffort) {
        levels.indexOf(selectedEffort).coerceAtLeast(0)
    }

    val sliderAnim = remember(levels) { Animatable(initialIndex.toFloat()) }
    var dragValue by remember(levels) { mutableFloatStateOf(initialIndex.toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var pendingStep by remember(levels) { mutableStateOf<Int?>(null) }
    var lastTickStep by remember(levels) { mutableIntStateOf(initialIndex) }

    LaunchedEffect(initialIndex) {
        val pending = pendingStep
        if (pending != null && initialIndex == pending) {
            pendingStep = null
            return@LaunchedEffect
        }
        if (!isDragging && pending == null) {
            lastTickStep = initialIndex
            if (m.still) {
                sliderAnim.snapTo(initialIndex.toFloat())
                dragValue = initialIndex.toFloat()
            } else {
                sliderAnim.animateTo(initialIndex.toFloat(), m.spatialFast())
                dragValue = sliderAnim.value
            }
        }
    }

    val displayValue = if (isDragging) dragValue else sliderAnim.value
    val activeStep = displayValue.roundToInt().coerceIn(0, levels.lastIndex)
    val activeLabel = formatReasoningLabel(levels[activeStep])
    val interaction = remember { MutableInteractionSource() }
    val dragged by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val interacting = dragged || pressed || isDragging

    fun tick() {
        if (hapticsOn) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun settleTo(targetStep: Int) {
        val clamped = targetStep.coerceIn(0, levels.lastIndex)
        val currentLevel = levels[clamped]
        val changed = currentLevel != selectedEffort
        pendingStep = if (changed) clamped else null
        isDragging = false
        lastTickStep = clamped
        val start = dragValue
        dragValue = clamped.toFloat()
        scope.launch {
            if (m.still) {
                sliderAnim.snapTo(clamped.toFloat())
            } else {
                sliderAnim.snapTo(start)
                sliderAnim.animateTo(clamped.toFloat(), m.spatialFast())
            }
            if (changed) onSelect(currentLevel)
            pendingStep = null
        }
    }

    val handleWidth by animateDpAsState(
        if (interacting) 2.dp else 4.dp,
        m.spatialFast(),
        label = "reasoningHandleW",
    )
    val handleHeight by animateDpAsState(
        if (interacting) 40.dp else 36.dp,
        m.spatialFast(),
        label = "reasoningHandleH",
    )
    val bubbleScale by animateFloatAsState(
        if (interacting) 1.08f else 1f,
        m.spatialFast(),
        label = "reasoningBubbleScale",
    )
    val activeTrackColor = scheme.primary
    val inactiveTrackColor = scheme.secondaryContainer
    val activeStopColor = scheme.onPrimary
    val inactiveStopColor = scheme.onSecondaryContainer.copy(alpha = 0.7f)

    Surface(
        modifier = modifier.fillMaxWidth().testTag("model.reasoning"),
        shape = RoundedCornerShape(22.dp),
        color = scheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp), tint = scheme.primary)
                Text(
                    "Reasoning",
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = if (interacting) scheme.primary else scheme.primaryContainer,
                    modifier = Modifier.graphicsLayer {
                        scaleX = bubbleScale
                        scaleY = bubbleScale
                    },
                ) {
                    AnimatedContent(
                        targetState = activeLabel,
                        transitionSpec = {
                            (fadeIn(m.effectsFast()) + scaleIn(m.spatialFast(), initialScale = 0.85f)) togetherWith
                                (fadeOut(m.effectsFast()) + scaleOut(m.spatialFast(), targetScale = 0.85f))
                        },
                        label = "reasoningLabelMorph",
                    ) { label ->
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (interacting) scheme.onPrimary else scheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            Slider(
                value = displayValue,
                onValueChange = { next ->
                    if (!enabled) return@Slider
                    isDragging = true
                    dragValue = next.coerceIn(0f, maxIndex.toFloat())
                    val step = dragValue.roundToInt().coerceIn(0, levels.lastIndex)
                    if (step != lastTickStep) {
                        lastTickStep = step
                        tick()
                    }
                },
                onValueChangeFinished = {
                    if (enabled) settleTo(dragValue.roundToInt())
                },
                valueRange = 0f..maxIndex.toFloat(),
                enabled = enabled,
                interactionSource = interaction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .semantics { contentDescription = "Reasoning effort, $activeLabel" }
                    .testTag("model.reasoning.slider"),
                thumb = {
                    Box(
                        Modifier.size(width = 16.dp, height = 44.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(width = handleWidth, height = handleHeight)
                                .clip(CircleShape)
                                .background(if (enabled) scheme.primary else scheme.onSurface.copy(alpha = 0.38f)),
                        )
                    }
                },
                track = {
                    val fraction = (displayValue / maxIndex.toFloat()).coerceIn(0f, 1f)
                    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                        val trackH = size.height
                        val radius = CornerRadius(trackH / 2f, trackH / 2f)
                        val gapPx = 6.dp.toPx()
                        val thumbX = fraction * size.width
                        // Active track (left side)
                        val activeEnd = (thumbX - gapPx).coerceAtLeast(0f)
                        if (activeEnd > 0f) {
                            drawRoundRect(
                                color = if (enabled) activeTrackColor else activeTrackColor.copy(alpha = 0.38f),
                                topLeft = Offset.Zero,
                                size = Size(activeEnd, trackH),
                                cornerRadius = radius,
                            )
                        }
                        // Inactive track (right side)
                        val inactiveStart = (thumbX + gapPx).coerceAtMost(size.width)
                        if (inactiveStart < size.width) {
                            drawRoundRect(
                                color = if (enabled) inactiveTrackColor else inactiveTrackColor.copy(alpha = 0.38f),
                                topLeft = Offset(inactiveStart, 0f),
                                size = Size(size.width - inactiveStart, trackH),
                                cornerRadius = radius,
                            )
                        }
                        // Stop indicator dots
                        val dotRadius = 2.dp.toPx()
                        val edgeInset = trackH / 2f
                        val usableW = (size.width - edgeInset * 2f).coerceAtLeast(0f)
                        for (i in levels.indices) {
                            val t = i.toFloat() / maxIndex.toFloat()
                            val cx = edgeInset + t * usableW
                            if (kotlin.math.abs(cx - thumbX) < gapPx + dotRadius) continue
                            val isAct = cx < thumbX
                            drawCircle(
                                color = if (isAct) activeStopColor else inactiveStopColor,
                                radius = dotRadius,
                                center = Offset(cx, trackH / 2f),
                            )
                        }
                    }
                },
            )

            // Tappable stop labels aligned beneath the track
            Row(Modifier.fillMaxWidth()) {
                levels.forEachIndexed { idx, raw ->
                    val isSelected = idx == activeStep
                    val align = when (idx) {
                        0 -> TextAlign.Start
                        levels.lastIndex -> TextAlign.End
                        else -> TextAlign.Center
                    }
                    Text(
                        text = formatReasoningLabel(raw),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                        textAlign = align,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = enabled) {
                                tick()
                                dragValue = idx.toFloat()
                                settleTo(idx)
                            }
                            .padding(vertical = 2.dp, horizontal = 2.dp),
                    )
                }
            }
        }
    }
}

/**
 * Circular flash-icon bubble toggle replacing the rc12 straight Switch for Fast Mode.
 * Off = dim outlined circle with outlined bolt. On = filled primary circle with soft tonal halo & filled bolt.
 */
@Composable
private fun FastModeBubbleButton(
    active: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val m = motion
    val haptic = rememberHaptic()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val bg by animateColorAsState(
        when {
            !enabled -> scheme.surfaceContainerHighest.copy(alpha = 0.5f)
            active -> scheme.primary
            else -> scheme.surfaceContainerHighest
        },
        m.effectsFast(),
        label = "fastBg",
    )
    val fg by animateColorAsState(
        when {
            !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.4f)
            active -> scheme.onPrimary
            else -> scheme.onSurfaceVariant
        },
        m.effectsFast(),
        label = "fastFg",
    )
    val haloAlpha by animateFloatAsState(
        if (active && enabled) 0.24f else 0f,
        m.effects(),
        label = "fastHalo",
    )
    val scale by animateFloatAsState(
        when {
            pressed -> 0.88f
            active && enabled -> 1.04f
            else -> 1f
        },
        m.spatialFast(),
        label = "fastScale",
    )
    val label = if (active) "Fast mode on" else "Fast mode off"

    Box(
        modifier = modifier
            .size(56.dp)
            .drawBehind {
                if (haloAlpha > 0.005f) {
                    drawCircle(
                        color = scheme.primary.copy(alpha = haloAlpha),
                        radius = size.minDimension / 2f,
                    )
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            onClick = {
                haptic(Haptic.TAP)
                onToggle()
            },
            enabled = enabled,
            interactionSource = interaction,
            shape = CircleShape,
            color = bg,
            border = if (active) null else BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier
                .size(48.dp)
                .semantics {
                    contentDescription = label
                    role = Role.Switch
                    toggleableState = if (active) ToggleableState.On else ToggleableState.Off
                }
                .testTag("model.fast"),
        ) {
            Box(contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = active,
                    transitionSpec = {
                        (fadeIn(m.effectsFast()) + scaleIn(m.spatialFast(), initialScale = 0.65f)) togetherWith
                            (fadeOut(m.effectsFast()) + scaleOut(m.spatialFast(), targetScale = 0.65f))
                    },
                    label = "fastIconMorph",
                ) { on ->
                    Icon(
                        imageVector = if (on) Icons.Rounded.Bolt else Icons.Outlined.Bolt,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

// OpenBot changes the agent runtime, which can be queued while a turn is running.
@Composable
internal fun OpenBotModelSheet(session: IntegrationSession?, revision: Long, id: String, onDismiss: () -> Unit,
    onManageProviders: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val m = motion
    var reload by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("model-favourites", 0) }
    var favourites by remember { mutableStateOf(prefs.getStringSet("models", emptySet()).orEmpty().toSet()) }
    var fast by remember { mutableStateOf<Boolean?>(null) }
    var options by remember { mutableStateOf<List<ModelChoice>?>(null) }
    var current by remember { mutableStateOf<ModelChoice?>(null) }
    var queued by remember { mutableStateOf(false) }
    var selected by remember(reload) { mutableStateOf<ModelChoice?>(null) }
    var error by remember(revision, reload) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(revision, reload, saving) {
        if (saving || session == null) return@LaunchedEffect
        try {
            val api = session.editors()
            val models = kotlinx.coroutines.coroutineScope {
                val choices = async { api.models() }
                val agent = api.agents().single { it.text("id") == id }
                fast = null
                val pending = agent["pendingRuntime"] as? JsonObject
                val runtime = pending ?: agent
                current = ModelChoice(runtime.text("provider").orEmpty(), runtime.text("model").orEmpty(),
                    runtime.text("providerAccountId"), runtime.text("reasoningEffort"))
                queued = pending != null
                choices.await()
            }
            options = models
            if (!queued) fast = current?.let { api.fastMode(id, it) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = integrationError(e) }
    }

    GlassSheet(onDismiss, tag = "model.sheet") { sheet ->
        Column(Modifier.fillMaxWidth().imePadding()) {
            // Minimalist top bar (always reachable; controls below collapse on scroll)
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 2.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Bot model",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(
                    onClick = { reload++ },
                    enabled = session != null && !saving,
                    modifier = Modifier.size(48.dp).testTag("model.refresh"),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = scheme.primary)
                }
                if (onManageProviders != null) {
                    TextButton(
                        onClick = { sheet.close { onManageProviders() } },
                        enabled = !saving,
                        modifier = Modifier.testTag("model.manageProviders"),
                    ) { Text("Providers") }
                }
            }
            error?.let {
                Text(
                    it,
                    Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val all = options
            when {
                session == null -> SettingRow("Reconnect to OpenBot to choose a model.")
                all == null -> if (error == null) Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
                all.isEmpty() -> SettingRow("No available models", "Check the provider settings on the server.")
                else -> {
                    val list = rememberLazyListState()
                    val filtered = remember(all, search) {
                        val q = search.trim()
                        if (q.isEmpty()) all
                        else all.filter { it.provider.contains(q, true) || it.model.contains(q, true) }
                    }
                    val active = current
                    val model = all.find { it.provider == active?.provider && it.model == active.model }
                    val levels = model?.levels.orEmpty()
                    val speed = fast
                    val groups = remember(filtered, favourites) {
                        filtered.groupBy { if ("${it.provider}/${it.model}" in favourites) "Favourites" else it.provider }
                            .toSortedMap(compareBy<String> { it != "Favourites" }.thenBy { it })
                    }

                    // Collapsible header: current model card, reasoning slider + fast mode bubble, search field
                    val scrolling = searchHeader(list, search) {
                        Column(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            current?.let { cur ->
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = scheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Box(
                                            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(scheme.primaryContainer),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                providerIconFor(cur.provider, null),
                                                contentDescription = null,
                                                tint = scheme.onPrimaryContainer,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                if (queued) "Queued model" else "Current model",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = scheme.primary,
                                            )
                                            Text(
                                                cur.model,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                cur.provider,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }

                            if (active != null && (levels.size > 1 || speed != null)) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (levels.size > 1) {
                                        ReasoningSliderCard(
                                            levels = levels,
                                            selectedEffort = active.effort ?: model?.effort,
                                            enabled = !saving,
                                            onSelect = { effort ->
                                                val next = active.copy(effort = effort, levels = levels)
                                                saving = true
                                                current = next
                                                scope.launch {
                                                    try { session.editors().setModel(id, next) }
                                                    catch (e: CancellationException) { throw e }
                                                    catch (e: Exception) { current = active; error = integrationError(e) }
                                                    finally { saving = false }
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    } else {
                                        Surface(
                                            shape = RoundedCornerShape(22.dp),
                                            color = scheme.surfaceContainerHigh,
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Row(
                                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(Icons.Rounded.Bolt, null, Modifier.size(18.dp), tint = if (speed == true) scheme.primary else scheme.onSurfaceVariant)
                                                Text(
                                                    if (speed == true) "Fast mode active" else "Fast mode",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = scheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                    if (speed != null) {
                                        FastModeBubbleButton(
                                            active = speed,
                                            enabled = !saving,
                                            onToggle = {
                                                val next = !speed
                                                saving = true
                                                fast = next
                                                scope.launch {
                                                    try { session.editors().setFastMode(id, next) }
                                                    catch (e: CancellationException) { throw e }
                                                    catch (e: Exception) { fast = speed; error = integrationError(e) }
                                                    finally { saving = false }
                                                }
                                            },
                                        )
                                    }
                                }
                            }

                            SearchField(search, { search = it }, LocalOpenBot.current.dark, Modifier.padding(horizontal = 16.dp))
                        }
                    }

                    if (filtered.isEmpty()) {
                        SettingRow("No matching models")
                    } else {
                        LazyColumn(
                            scrolling.fillMaxWidth().heightIn(max = 380.dp).clipToBounds(),
                            state = list,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp),
                        ) {
                            groups.forEach { (group, models) ->
                                item(key = "hdr.$group") {
                                    Row(
                                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (group == "Favourites") {
                                            Icon(Icons.Rounded.Star, null, Modifier.size(15.dp), tint = scheme.primary)
                                        }
                                        Text(
                                            group.replaceFirstChar { it.uppercase() },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (group == "Favourites") scheme.primary else scheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                items(models, key = { "${it.provider}/${it.model}" }) { choice ->
                                    val favKey = "${choice.provider}/${choice.model}"
                                    val starred = favKey in favourites
                                    val chosen = choice == model
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = if (chosen) scheme.secondaryContainer else scheme.surfaceContainerLow,
                                        modifier = Modifier
                                            .then(if (m.still) Modifier else Modifier.animateItem(fadeInSpec = m.effectsFast(), placementSpec = m.offset, fadeOutSpec = m.effectsFast()))
                                            .padding(horizontal = 12.dp, vertical = 2.dp),
                                    ) {
                                        SettingRow(
                                            choice.model,
                                            if (starred) choice.provider else null,
                                            if (chosen) Icons.Rounded.Check else providerIconFor(choice.provider, null),
                                            if (chosen || saving) null else ({ selected = choice }),
                                            Modifier.testTag("model.pick.${choice.model}"),
                                        ) {
                                            IconButton(
                                                onClick = {
                                                    favourites = if (starred) favourites - favKey else favourites + favKey
                                                    prefs.edit().putStringSet("models", favourites).apply()
                                                },
                                                modifier = Modifier.size(48.dp),
                                            ) {
                                                Icon(
                                                    if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                                    if (starred) "Remove ${choice.model} from favourites" else "Favourite ${choice.model}",
                                                    tint = if (starred) scheme.primary else scheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    selected?.let { choice ->
                        GlassDialog(
                            "Change bot model?",
                            "Use ${choice.provider} · ${choice.model} for this bot. OpenBot may queue this change.",
                            onDismiss = { selected = null },
                            confirm = DialogAction("Apply", "model.confirm") {
                                selected = null
                                saving = true
                                error = null
                                scope.launch {
                                    try {
                                        current = choice
                                        session.editors().setModel(id, choice)
                                        sheet.close {}
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { current = active; error = integrationError(e); saving = false }
                                }
                            },
                            dismiss = DialogAction("Cancel") { selected = null },
                        )
                    }
                }
            }
        }
    }
}
