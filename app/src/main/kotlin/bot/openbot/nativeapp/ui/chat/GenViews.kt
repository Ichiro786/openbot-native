package bot.openbot.nativeapp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.theme.OpenBotType
import bot.openbot.nativeapp.ui.theme.motion

/** One generative component, drawn natively; a [Gen.Plain] goes back to the markdown renderer. */
@Composable
internal fun GenView(gen: Gen, color: Color, plain: @Composable (Block) -> Unit) {
    when (gen) {
        is Gen.Express -> ExpressView(gen.root, color)
        is Gen.Plain -> plain(gen.block)
        is Gen.Steps -> StepsTimeline(gen.steps, color)
        is Gen.Compare -> CompareCard(gen, color)
        is Gen.Facts -> FactsCard(gen.facts, color)
        is Gen.Diff -> DiffPreview(gen)
        is Gen.LongCode -> FoldedCode(gen)
    }
}

@Composable
private fun GenSurface(tag: String, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(scheme.surfaceContainerLow)
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .animateContentSize(motion.size).testTag(tag),
    ) { content() }
}

/** A status timeline: done steps on a filled node, the first open one marked current, the rail joining them. */
@Composable
private fun StepsTimeline(steps: List<Step>, color: Color) {
    val scheme = MaterialTheme.colorScheme
    val current = steps.indexOfFirst { !it.done }
    val done = steps.count { it.done }
    GenSurface("gen.steps") {
        Text("$done of ${steps.size} done", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            steps.forEachIndexed { index, step ->
                Row(verticalAlignment = Alignment.Top) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val fill = when { step.done -> scheme.primary; index == current -> scheme.tertiaryContainer; else -> Color.Transparent }
                        Box(
                            Modifier.size(20.dp).clip(CircleShape).background(fill)
                                .border(2.dp, if (step.done) scheme.primary else if (index == current) scheme.tertiary else scheme.outline, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (step.done) Icon(Icons.Rounded.Check, "Done", Modifier.size(14.dp), tint = scheme.onPrimary)
                            else if (index == current) Box(Modifier.size(8.dp).background(scheme.tertiary, CircleShape))
                        }
                        if (index < steps.lastIndex) Box(Modifier.width(2.dp).height(18.dp).background(if (step.done) scheme.primary else scheme.outlineVariant))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        inline(step.text, color), style = MaterialTheme.typography.bodyMedium,
                        color = if (step.done) color.copy(alpha = 0.7f) else color,
                        fontWeight = if (index == current) FontWeight.SemiBold else null,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
        }
    }
}

/**
 * A comparison card: the first column names each row, the others are the options compared. Tapping an option's
 * heading marks that column so it reads down the rows; more than five rows fold behind "Show all".
 */
@Composable
private fun CompareCard(gen: Gen.Compare, color: Color) {
    val scheme = MaterialTheme.colorScheme
    var focus by rememberSaveable(gen.header) { mutableStateOf(-1) }
    var all by rememberSaveable(gen.header) { mutableStateOf(false) }
    val rows = if (all || gen.rows.size <= 5) gen.rows else gen.rows.take(5)
    GenSurface("gen.compare") {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
            Column {
                Cell(gen.header[0], color, header = true, width = 120)
                rows.forEach { Cell(it[0], color, header = true, width = 120, muted = true) }
            }
            for (column in 1 until gen.header.size) {
                val marked = focus == column
                Column(
                    Modifier.clip(RoundedCornerShape(14.dp))
                        .background(if (marked) scheme.secondaryContainer else Color.Transparent)
                        .clickable(role = Role.Button, onClickLabel = "Mark ${gen.header[column]}") { focus = if (marked) -1 else column }
                        .testTag("gen.compare.column"),
                ) {
                    val ink = if (marked) scheme.onSecondaryContainer else color
                    Cell(gen.header[column], ink, header = true, width = 140)
                    rows.forEach { Cell(it[column], ink, header = false, width = 140) }
                }
            }
        }
        if (gen.rows.size > 5) Text(
            if (all) "Show fewer" else "Show all ${gen.rows.size} rows",
            style = MaterialTheme.typography.labelLarge, color = scheme.primary,
            modifier = Modifier.clickable(role = Role.Button) { all = !all }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("gen.compare.more"),
        )
    }
}

@Composable
private fun Cell(text: String, color: Color, header: Boolean, width: Int, muted: Boolean = false) {
    Text(
        inline(text, color),
        style = if (header && !muted) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
        color = if (muted) color.copy(alpha = 0.75f) else color,
        maxLines = 4, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.width(width.dp).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

/** "**Label:** value" lists as a two-column facts card. */
@Composable
private fun FactsCard(facts: List<Pair<String, String>>, color: Color) {
    val scheme = MaterialTheme.colorScheme
    GenSurface("gen.facts") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            facts.forEachIndexed { index, (label, value) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 90.dp, max = 130.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(inline(value, color), style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
                }
                if (index < facts.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.5f)))
            }
        }
    }
}

@Composable
private fun FoldHeader(title: String, detail: @Composable () -> Unit, open: Boolean, onToggle: () -> Unit, tag: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) "Collapse" else "Expand", onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        detail()
        Spacer(Modifier.weight(1f))
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = scheme.onSurfaceVariant)
    }
}

/** A unified diff, folded to its counts until opened; added and removed lines on tinted rows. */
@Composable
private fun DiffPreview(gen: Gen.Diff) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable(gen.file, gen.lines.size) { mutableStateOf(gen.lines.size <= 12) }
    val add = Color(0xFF2E7D32)
    GenSurface("gen.diff") {
        FoldHeader(gen.file ?: "Changes", {
            Text("+${gen.added}", style = MaterialTheme.typography.labelMedium, color = add)
            Spacer(Modifier.width(6.dp))
            Text("−${gen.removed}", style = MaterialTheme.typography.labelMedium, color = scheme.error)
        }, open, { open = !open }, "gen.diff.toggle")
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            SelectionContainer {
                Column(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 10.dp)) {
                    gen.lines.forEach { line ->
                        val (bg, ink) = when (line.kind) {
                            DiffKind.Added -> add.copy(alpha = 0.14f) to scheme.onSurface
                            DiffKind.Removed -> scheme.error.copy(alpha = 0.12f) to scheme.onSurface
                            DiffKind.Hunk -> scheme.secondaryContainer.copy(alpha = 0.5f) to scheme.onSecondaryContainer
                            DiffKind.Header -> Color.Transparent to scheme.onSurfaceVariant
                            DiffKind.Context -> Color.Transparent to scheme.onSurface.copy(alpha = 0.8f)
                        }
                        Text(
                            line.text.ifEmpty { " " }, softWrap = false, color = ink,
                            style = TextStyle(fontFamily = OpenBotType.mono, fontSize = MaterialTheme.typography.bodySmall.fontSize, lineHeight = MaterialTheme.typography.bodySmall.lineHeight),
                            modifier = Modifier.background(bg).padding(horizontal = 14.dp, vertical = 1.dp).widthIn(min = 320.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Long code shown to its first lines, opened in place with a spring. */
@Composable
private fun FoldedCode(gen: Gen.LongCode) {
    var open by rememberSaveable(gen.code.hashCode()) { mutableStateOf(false) }
    val shown = if (open) gen.code else gen.code.lines().take(GenUi.FOLD_LINES / 2).joinToString("\n")
    Column(Modifier.fillMaxWidth().animateContentSize(motion.size).testTag("gen.code")) {
        CodeBlock(gen.language, shown, copyText = gen.code)
        Text(
            if (open) "Show less" else "Show all ${gen.lineCount} lines",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable(role = Role.Button) { open = !open }.padding(horizontal = 8.dp, vertical = 8.dp).testTag("gen.code.toggle"),
        )
    }
}

/** The replies a finished answer offers, as tonal chips that send the reply when tapped. */
@Composable
fun ReplyChips(chips: List<String>, onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    if (chips.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    FlowRow(modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("gen.chips"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { chip ->
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(scheme.secondaryContainer)
                    .clickable(role = Role.Button, onClickLabel = "Send") { onSend(chip) }
                    .padding(horizontal = 14.dp, vertical = 8.dp).testTag("gen.chip"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(chip, style = MaterialTheme.typography.labelLarge, color = scheme.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(14.dp), tint = scheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun ExpressView(node: ExpressNode, color: Color) {
    when (node.kind) {
        "Text" -> Text(node.text, color = color)
        "Divider" -> androidx.compose.material3.HorizontalDivider()
        "Card" -> GenSurface("gen.express") { ExpressView(node.children.single(), color) }
        "Column" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            node.children.forEach { ExpressView(it, color) }
        }
        "Row" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            node.children.forEach { Box(Modifier.weight(1f)) { ExpressView(it, color) } }
        }
    }
}
