package bot.openbot.nativeapp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.LocalDusk
import bot.openbot.nativeapp.ui.theme.motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Emoji(val glyph: String, val group: String, val name: String)

internal data class EmojiEntry(val emoji: Emoji, val variants: List<Emoji> = emptyList())

internal fun hasSkinTone(glyph: String): Boolean {
    var i = 0
    while (i < glyph.length) {
        val cp = glyph.codePointAt(i)
        if (cp in 0x1F3FB..0x1F3FF) return true
        i += Character.charCount(cp)
    }
    return false
}

internal fun baseEmojiKey(glyph: String): String {
    val sb = StringBuilder(glyph.length)
    var i = 0
    while (i < glyph.length) {
        val cp = glyph.codePointAt(i)
        if (cp !in 0x1F3FB..0x1F3FF && cp != 0xFE0F) {
            sb.appendCodePoint(cp)
        }
        i += Character.charCount(cp)
    }
    return sb.toString()
}

private fun skinToneCount(glyph: String): Int {
    var count = 0
    var i = 0
    while (i < glyph.length) {
        val cp = glyph.codePointAt(i)
        if (cp in 0x1F3FB..0x1F3FF) count++
        i += Character.charCount(cp)
    }
    return count
}

/**
 * Collapses the full Unicode emoji list into base glyphs paired with their single-tone variants.
 * Orphan multi-tone combinations stay searchable via [emojiResults] but do not flood the browsing grid.
 */
internal fun groupEmojiVariants(all: List<Emoji>): List<EmojiEntry> {
    val bases = ArrayList<Emoji>(all.size / 2 + 16)
    val baseIndex = HashMap<String, Int>(all.size / 2 + 16)
    val variantsByKey = HashMap<String, MutableList<Emoji>>()
    for (emoji in all) {
        if (!hasSkinTone(emoji.glyph)) {
            val key = baseEmojiKey(emoji.glyph)
            if (key !in baseIndex) {
                baseIndex[key] = bases.size
                bases.add(emoji)
            }
        } else if (skinToneCount(emoji.glyph) == 1) {
            val key = baseEmojiKey(emoji.glyph)
            variantsByKey.getOrPut(key) { ArrayList(5) }.add(emoji)
        }
    }
    return bases.map { base ->
        val key = baseEmojiKey(base.glyph)
        val tones = variantsByKey[key].orEmpty()
        EmojiEntry(base, tones)
    }
}

internal fun emojiResults(all: List<Emoji>, recent: List<String>, group: String, query: String): List<Emoji> {
    val search = query.trim()
    if (search.isNotEmpty()) {
        val wantsTone = search.contains("skin", true) ||
            search.contains("tone", true) ||
            search.contains("light", true) ||
            search.contains("dark", true) ||
            search.contains("medium", true)
        return all.filter {
            it.glyph == search ||
                ((wantsTone || !hasSkinTone(it.glyph)) &&
                    (it.name.contains(search, true) || it.group.contains(search, true)))
        }
    }
    return when (group) {
        "Recent" -> all.associateBy { it.glyph }.let { index -> recent.mapNotNull(index::get) }
        "All" -> all.filterNot { hasSkinTone(it.glyph) }
        else -> all.filter { it.group == group && !hasSkinTone(it.glyph) }
    }
}

private fun emojiEntriesFor(
    grouped: List<EmojiEntry>,
    all: List<Emoji>,
    recent: List<String>,
    freq: Map<String, Int>,
    group: String,
    query: String,
): List<EmojiEntry> {
    val search = query.trim()
    if (search.isNotEmpty()) {
        val wantsTone = search.contains("skin", true) ||
            search.contains("tone", true) ||
            search.contains("light", true) ||
            search.contains("dark", true) ||
            search.contains("medium", true)
        if (wantsTone) {
            return all.filter {
                it.glyph == search || it.name.contains(search, true) || it.group.contains(search, true)
            }.map { EmojiEntry(it) }
        }
        return grouped.filter { entry ->
            entry.emoji.glyph == search ||
                entry.emoji.name.contains(search, true) ||
                entry.emoji.group.contains(search, true) ||
                entry.variants.any { it.glyph == search }
        }
    }
    return when (group) {
        "Recent" -> {
            val allByGlyph = all.associateBy { it.glyph }
            val variantsByBase = grouped.associate { baseEmojiKey(it.emoji.glyph) to it.variants }
            val ordered = recent.sortedByDescending { glyph -> freq[glyph] ?: 0 }
                .ifEmpty { recent }
            ordered.mapNotNull { glyph ->
                allByGlyph[glyph]?.let { emoji ->
                    EmojiEntry(emoji, if (hasSkinTone(glyph)) emptyList() else variantsByBase[baseEmojiKey(glyph)].orEmpty())
                }
            }
        }
        "All" -> grouped
        else -> grouped.filter { it.emoji.group == group }
    }
}

private fun emojiCategoryLabel(group: String): String = when (group) {
    "Smileys & Emotion" -> "Smileys"
    "People & Body" -> "People"
    "Animals & Nature" -> "Nature"
    "Food & Drink" -> "Food"
    "Travel & Places" -> "Travel"
    else -> group
}

private fun emojiCategoryIcon(group: String): ImageVector = when (group) {
    "Recent" -> Icons.Rounded.Schedule
    "All" -> Icons.Rounded.GridView
    "Smileys & Emotion" -> Icons.Rounded.Mood
    "People & Body" -> Icons.Rounded.WavingHand
    "Animals & Nature" -> Icons.Rounded.Pets
    "Food & Drink" -> Icons.Rounded.Restaurant
    "Travel & Places" -> Icons.Rounded.Flight
    "Activities" -> Icons.Rounded.SportsSoccer
    "Objects" -> Icons.Rounded.Lightbulb
    "Symbols" -> Icons.Rounded.Tag
    "Flags" -> Icons.Rounded.Flag
    else -> Icons.Rounded.Mood
}

private fun loadFreq(raw: String?): Map<String, Int> {
    if (raw.isNullOrBlank()) return emptyMap()
    return raw.split('\n').mapNotNull { line ->
        val idx = line.indexOf('\t')
        if (idx <= 0) null
        else {
            val count = line.substring(idx + 1).toIntOrNull() ?: 0
            if (count > 0) line.substring(0, idx) to count else null
        }
    }.toMap()
}

private fun saveFreq(freq: Map<String, Int>): String =
    freq.entries.sortedByDescending { it.value }.take(64).joinToString("\n") { "${it.key}\t${it.value}" }

@Composable
internal fun EmojiPicker(
    dismiss: () -> Unit,
    selected: String? = null,
    pick: (String) -> Unit,
) {
    val context = LocalContext.current
    val haptic = rememberHaptic()
    val scheme = MaterialTheme.colorScheme
    val m = motion
    val prefs = remember { context.getSharedPreferences("reactions", 0) }
    val recent = remember { prefs.getString("recent", null)?.split(" ")?.filter { it.isNotBlank() }.orEmpty() }
    val freq = remember { loadFreq(prefs.getString("freq", null)) }
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(if (recent.isEmpty()) "All" else "Recent") }
    var toneEntry by remember { mutableStateOf<EmojiEntry?>(null) }

    val loaded by produceState<Pair<List<Emoji>, List<EmojiEntry>>?>(null) {
        value = withContext(Dispatchers.IO) {
            val all = context.assets.open("emoji.tsv").bufferedReader().useLines { lines ->
                lines.mapNotNull { line ->
                    val parts = line.split('\t')
                    if (parts.size < 3) null else Emoji(parts[0], parts[1], parts[2])
                }.toList()
            }
            all to groupEmojiVariants(all)
        }
    }

    val all = loaded?.first.orEmpty()
    val grouped = loaded?.second.orEmpty()
    val groups = remember(grouped) {
        val present = grouped.map { it.emoji.group }.distinct()
        listOf("Recent", "All") + present
    }
    val entries = remember(grouped, all, recent, freq, group, query) {
        emojiEntriesFor(grouped, all, recent, freq, group, query)
    }

    fun choose(glyph: String) {
        haptic(Haptic.TAP)
        toneEntry = null
        val nextRecent = (listOf(glyph) + recent).distinct().take(32)
        val nextFreq = freq.toMutableMap().apply { put(glyph, (get(glyph) ?: 0) + 1) }
        prefs.edit()
            .putString("recent", nextRecent.joinToString(" "))
            .putString("freq", saveFreq(nextFreq))
            .apply()
        pick(glyph)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val maxGridHeight = (LocalConfiguration.current.screenHeightDp * 0.44f).dp.coerceIn(260.dp, 400.dp)
    val chipList = rememberLazyListState()
    val gridState = rememberLazyGridState()

    LaunchedEffect(group, query) {
        gridState.scrollToItem(0)
        val idx = groups.indexOf(group)
        if (idx >= 0 && query.isBlank()) chipList.animateScrollToItem(idx)
    }

    ModalBottomSheet(
        onDismissRequest = {
            toneEntry = null
            dismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = scheme.surfaceContainerLow,
        dragHandle = { BottomSheetDefaults.DragHandle(color = scheme.onSurfaceVariant.copy(alpha = 0.35f)) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .testTag("emoji.sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header with expressive close icon button
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "React",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { haptic(Haptic.TAP); toneEntry = null; dismiss() },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = scheme.surfaceContainerHigh,
                        contentColor = scheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.size(48.dp).testTag("emoji.close"),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", modifier = Modifier.size(20.dp))
                }
            }

            // Expressive search bar
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .heightIn(min = 48.dp)
                    .testTag("emoji.search"),
                shape = RoundedCornerShape(28.dp),
                color = scheme.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        if (query.isEmpty()) {
                            Text(
                                "Search emoji",
                                style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { toneEntry = null; query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Clear search",
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Scrollable category chips with icons
            LazyRow(
                state = chipList,
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().testTag("emoji.categories"),
            ) {
                items(groups, key = { it }) { category ->
                    val isSelected = group == category && query.isBlank()
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            haptic(Haptic.TAP)
                            toneEntry = null
                            group = category
                            query = ""
                        },
                        label = { Text(emojiCategoryLabel(category), maxLines = 1) },
                        leadingIcon = {
                            Icon(
                                emojiCategoryIcon(category),
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = scheme.primaryContainer,
                            selectedLabelColor = scheme.onPrimaryContainer,
                            selectedLeadingIconColor = scheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.testTag("emoji.cat.$category"),
                    )
                }
            }

            // Grid or state
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(maxGridHeight),
            ) {
                when {
                    loaded == null -> Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        LoadingIndicator()
                    }
                    entries.isEmpty() -> Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            if (query.isBlank()) Icons.Rounded.Schedule else Icons.Rounded.Search,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            if (query.isBlank()) "No recent reactions yet" else "No emoji match \"$query\"",
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                        )
                        Text(
                            if (query.isBlank()) "Pick one from All or Smileys to get started." else "Try a shorter keyword or another category.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(52.dp),
                        state = gridState,
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth().testTag("emoji.grid"),
                    ) {
                        items(entries, key = { it.emoji.glyph }) { entry ->
                            val isSelected = selected != null && selected == entry.emoji.glyph
                            val hasTones = entry.variants.isNotEmpty()
                            Box(
                                Modifier
                                    .then(if (m.still) Modifier else Modifier.animateItem(fadeInSpec = m.effectsFast(), placementSpec = m.offset, fadeOutSpec = m.effectsFast()))
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) scheme.primaryContainer else scheme.surfaceContainerLow)
                                    .then(
                                        if (isSelected) Modifier.border(1.5.dp, scheme.primary, CircleShape)
                                        else Modifier,
                                    )
                                    .combinedClickable(
                                        role = Role.Button,
                                        onClickLabel = entry.emoji.name,
                                        onLongClickLabel = if (hasTones) "Choose skin tone" else null,
                                        onClick = { choose(entry.emoji.glyph) },
                                        onLongClick = if (hasTones) ({
                                            haptic(Haptic.LONG)
                                            toneEntry = entry
                                        }) else null,
                                    )
                                    .semantics {
                                        contentDescription = if (hasTones) "${entry.emoji.name}, hold for skin tones" else entry.emoji.name
                                        this.selected = isSelected
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(entry.emoji.glyph, style = MaterialTheme.typography.headlineSmall)
                                if (hasTones) {
                                    Box(
                                        Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(7.dp)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(scheme.onSurfaceVariant.copy(alpha = 0.45f)),
                                    )
                                }
                            }
                        }
                    }
                }

                // Floating M3E skin-tone selector pill shown on long press
                val activeTone = toneEntry
                if (activeTone != null && activeTone.variants.isNotEmpty()) {
                    val popupState = remember(activeTone.emoji.glyph) {
                        MutableTransitionState(m.still).apply { targetState = true }
                    }
                    Popup(
                        alignment = Alignment.Center,
                        offset = IntOffset(0, 0),
                        onDismissRequest = { toneEntry = null },
                        properties = PopupProperties(focusable = true),
                    ) {
                        AnimatedVisibility(
                            visibleState = popupState,
                            enter = fadeIn(m.effectsFast()) + scaleIn(m.spatialFast(), initialScale = 0.86f),
                            exit = fadeOut(m.effectsFast()) + scaleOut(m.spatialFast(), targetScale = 0.86f),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = scheme.surfaceContainerHighest,
                                tonalElevation = 6.dp,
                                shadowElevation = 10.dp,
                                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.padding(horizontal = 16.dp).testTag("emoji.tones"),
                            ) {
                                Row(
                                    Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val choices = listOf(activeTone.emoji) + activeTone.variants
                                    choices.forEach { variant ->
                                        Box(
                                            Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button, onClickLabel = variant.name) {
                                                    choose(variant.glyph)
                                                }
                                                .semantics { contentDescription = variant.name },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(variant.glyph, style = MaterialTheme.typography.headlineSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Subtle hint for tone variants (only visible on People category when not searching)
            if (query.isBlank() && group == "People & Body" && loaded != null) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        "Hold an emoji with a dot to choose a skin tone",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            } else {
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}
