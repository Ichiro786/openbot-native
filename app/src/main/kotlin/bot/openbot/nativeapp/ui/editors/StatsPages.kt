package bot.openbot.nativeapp.ui.editors

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

private fun cost(value: Double?) = value?.takeIf { it > 0 }?.let { if (it < 0.01) "under $0.01" else "$" + "%.2f".format(it) }

/** One bar for each day. The table under it says the same in words. */
@Composable
private fun DayBars(days: List<UsageDay>) {
    val most = days.maxOfOrNull { it.tokens }?.coerceAtLeast(1) ?: 1
    val color = MaterialTheme.colorScheme.primary
    val busiest = days.maxByOrNull { it.tokens }
    Canvas(Modifier.fillMaxWidth().height(120.dp).padding(horizontal = 20.dp).semantics {
        contentDescription = "Tokens a day. " + (busiest?.let { "The most was ${compact(it.tokens)} on ${it.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}." } ?: "")
    }) {
        val step = size.width / days.size.coerceAtLeast(1)
        days.forEachIndexed { index, day ->
            val height = (size.height * day.tokens / most).coerceAtLeast(if (day.tokens > 0) 2f else 0f)
            drawRoundRect(color, Offset(index * step + step * .12f, size.height - height), Size(step * .76f, height), CornerRadius(3.dp.toPx()))
        }
    }
    busiest?.let { Hint("Busiest day: ${it.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))} with ${compact(it.tokens)} tokens") }
}

@Composable
private fun Panel.shares(title: String, rows: List<Pair<String, UsagePart>>) {
    if (rows.isEmpty()) return
    SectionLabel(title)
    records(rows.sortedByDescending { it.second.share }) { (name, part) ->
        SettingRow(name, listOfNotNull("${(part.share * 100).toInt()}%", "${compact(part.tokens)} tokens", cost(part.cost)).joinToString(" · "))
        LinearProgressIndicator({ part.share.toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
    }
}

@Composable
internal fun Panel.usagePage(id: String) {
    var days by remember { mutableIntStateOf(7) }
    ChoiceChips(listOf(1 to "Today", 7 to "7 days", 30 to "30 days", 90 to "90 days", 365 to "Year"), days) { days = it }
    key(days) {
        load({
            val today = LocalDate.now()
            report(id.ifEmpty { null }, today.minusDays(days - 1L), today, ZoneId.systemDefault().id) to agents().associate { it.string("id") to it.string("name") }
        }) { (use, names) ->
            if (use.turns == 0L && use.tokens == 0L) return@load Empty("Nothing yet", "No agent worked in this time.")
            SettingRow("${compact(use.fresh)} tokens", listOfNotNull(cost(use.cost)?.let { "about $it at list prices" }, use.cached.takeIf { it > 0 }?.let { "${compact(it)} more from the cache" }).joinToString(" · ").ifEmpty { null }, Icons.Rounded.DataUsage)
            SettingRow("${use.turns} turns in ${use.sessions} sessions", "${use.asked} messages from people, ${use.answered} from agents", Icons.Rounded.Forum)
            if (use.days.size > 1) DayBars(use.days)
            shares("Models", use.models.map { (provider, part) -> "${part.name} · ${providerNames[provider] ?: provider}" to part })
            shares("Agents", use.agents.map { (names[it.name] ?: if (it.name == "openbot:workflows") "Workflows" else "Deleted agent") to it })
            if (use.skills.isNotEmpty()) {
                SectionLabel("Skills")
                records(use.skills) { (name, loads) -> SettingRow(name, "Used $loads times") }
            }
        }
    }
}

/** The last year, a square for each day, with the words that go with it. */
@Composable
internal fun Panel.activityPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val levels = listOf(scheme.surfaceContainerHighest, scheme.primary.copy(alpha = .3f), scheme.primary.copy(alpha = .5f), scheme.primary.copy(alpha = .75f), scheme.primary)
    load({
        val today = LocalDate.now()
        report(null, today.minusDays(364), today, ZoneId.systemDefault().id) to agents().associate { it.string("id") to it.string("name") }
    }) { (use, names) ->
        val year = remember(use) { ActivityYear(use.days, LocalDate.now()) }
        if (year.active.isEmpty()) return@load Empty("Nothing yet", "Your year fills up as your agents work.")
        val facts = remember(year) { facts(use, year, names) }
        val scroll = rememberScrollState(Int.MAX_VALUE)
        Canvas(Modifier.horizontalScroll(scroll).padding(16.dp).size((53 * 14).dp, (7 * 14).dp).semantics { contentDescription = "Activity of the last year: ${year.active.size} active days" }) {
            grid(year) { week, row, level ->
                val step = 14.dp.toPx()
                drawRoundRect(levels[level], Offset(week * step, row * step), Size(step * .8f, step * .8f), CornerRadius(3.dp.toPx()))
            }
        }
        Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(6.dp), androidx.compose.ui.Alignment.CenterVertically) {
            Text("Less", style = MaterialTheme.typography.labelSmall)
            for (color in levels) Box(Modifier.size(11.dp).background(color, RoundedCornerShape(3.dp)))
            Text("More", style = MaterialTheme.typography.labelSmall)
        }
        for ((label, value) in facts) SettingRow(value, label)
        press("Share as a picture") {
            scope.launch {
                try {
                    val uri = withContext(Dispatchers.IO) { context.activityPicture(year, facts, scheme.primary) }
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { error = "This phone couldn’t make the picture." }
            }
        }
        Hint("The picture shows the squares and the numbers above, and no names of people or chats.")
    }
}

private inline fun grid(year: ActivityYear, draw: (week: Int, row: Int, level: Int) -> Unit) {
    // Weeks begin on Monday, and the first one may be short.
    val lead = year.first.dayOfWeek.value - 1
    for (index in 0..364) draw((index + lead) / 7, (index + lead) % 7, year.level(year.first.plusDays(index.toLong())))
}

private fun facts(use: UsageReport, year: ActivityYear, names: Map<String, String>): List<Pair<String, String>> = listOfNotNull(
    "tokens this year" to compact(use.fresh),
    "active days" to "${year.active.size}",
    "longest streak" to "${year.longest} days",
    ("current streak" to "${year.current} days").takeIf { year.current > 0 },
    year.weekday?.let { "busiest day of the week" to it.getDisplayName(TextStyle.FULL, Locale.getDefault()) },
    use.models.maxByOrNull { it.second.share }?.let { "most used model" to it.second.name },
    use.agents.maxByOrNull { it.share }?.let { names[it.name] }?.let { "busiest agent" to it })

private fun Context.activityPicture(year: ActivityYear, facts: List<Pair<String, String>>, accent: Color): android.net.Uri {
    val bitmap = Bitmap.createBitmap(1200, 630, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(0xFF141218.toInt())
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xFFFFFFFF.toInt()
    paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    paint.textSize = 44f
    canvas.drawText("My year with OpenBot", 60f, 100f, paint)
    val step = 1080f / 53
    grid(year) { week, row, level ->
        paint.color = if (level == 0) 0xFF2B2930.toInt() else accent.copy(alpha = listOf(0f, .3f, .5f, .75f, 1f)[level]).toArgb()
        canvas.drawRoundRect(60 + week * step, 150 + row * step, 60 + week * step + step * .82f, 150 + row * step + step * .82f, 4f, 4f, paint)
    }
    facts.take(6).forEachIndexed { index, (label, value) ->
        val x = 60f + index % 3 * 370
        val y = 390f + index / 3 * 120
        paint.color = 0xFFFFFFFF.toInt(); paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); paint.textSize = 38f
        canvas.drawText(android.text.TextUtils.ellipsize(value, android.text.TextPaint(paint), 340f, android.text.TextUtils.TruncateAt.END).toString(), x, y, paint)
        paint.color = 0xFFCAC4D0.toInt(); paint.typeface = Typeface.SANS_SERIF; paint.textSize = 24f
        canvas.drawText(label, x, y + 36, paint)
    }
    val file = File(File(cacheDir, "exports").apply { mkdirs() }, "openbot-year.png")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return FileProvider.getUriForFile(this, "$packageName.files", file)
}
