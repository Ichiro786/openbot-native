package bot.openbot.nativeapp.platform

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.RemoteViews
import bot.openbot.nativeapp.MainActivity
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.ui.avatar.Avatars
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*

internal const val ACTION = "io.github.ichiro786.openbotnative."
internal fun Panel.title() = when (this) {
    Panel.NEEDS -> R.string.platform_needs
    Panel.FAVORITES -> R.string.platform_favorites
    Panel.RECENT -> R.string.platform_recent
    Panel.ROUTINES -> R.string.platform_routines
    Panel.NEW -> R.string.platform_new
}

internal fun Context.platformIntent(scope: String?, target: String, task: String? = null) =
    Intent(this, MainActivity::class.java).setAction(ACTION + "OPEN")
        .setData(Uri.Builder().scheme("openbot-panel").authority("local")
            .appendPath(scope ?: "-").appendPath(target).apply { if (task != null) appendPath(task) }.build())

internal fun Context.tap(scope: String?, target: String, task: String? = null): PendingIntent =
    PendingIntent.getActivity(this, 0, platformIntent(scope, target, task), PendingIntent.FLAG_IMMUTABLE)

internal fun Context.widgets() = getSharedPreferences("openbot-widgets", Context.MODE_PRIVATE)

internal fun Context.publishWidgets(scope: String?, state: Projection?, calendar: Boolean) {
    val prefs = widgets()
    val data = buildJsonObject {
        if (scope != null) {
            put("scope", scope)
            put("online", state != null)
            put("calendar", calendar)
            for (panel in Panel.entries - Panel.NEW) putJsonArray(panel.name) {
                state?.rows(panel)?.take(4)?.forEach { row ->
                    addJsonObject {
                        put("name", row.name)
                        put("target", targetId(scope, row.thread))
                        put("time", row.time)
                    }
                }
            }
        }
    }.toString()
    if (prefs.getString("snapshot", null) == data) return
    prefs.edit().putString("snapshot", data).apply()
    val manager = AppWidgetManager.getInstance(this)
    for (provider in listOf(NeedsWidget(), FavoritesWidget(), RecentWidget(), RoutinesWidget(), CustomWidget())) {
        val ids = manager.getAppWidgetIds(ComponentName(this, provider.javaClass))
        if (ids.isNotEmpty()) provider.onUpdate(this, manager, ids)
    }
}

internal fun Panel.empty(calendar: Boolean) = when (this) {
    Panel.NEEDS -> R.string.platform_clear
    Panel.ROUTINES -> if (calendar) R.string.platform_no_runs else R.string.platform_unavailable
    else -> R.string.platform_empty
}

abstract class Widget internal constructor(private val type: Panel?) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = context.widgets()
        val data = runCatching { Json.parseToJsonElement(prefs.getString("snapshot", null)!!).jsonObject }
            .getOrNull() ?: JsonObject(emptyMap())
        val scope = data.text("scope")
        val status = availability(scope, data["online"] == JsonPrimitive(true))
        for (id in ids) {
            val panel = type ?: Panel.entries.find { it.name == prefs.getString("type$id", null) } ?: Panel.NEEDS
            val views = RemoteViews(context.packageName, R.layout.platform_widget)
            views.setImageViewBitmap(R.id.widget_icon, Avatars.renderBitmap(context.resources, null, null))
            views.setTextViewText(R.id.widget_title, context.getString(panel.title()))
            views.setOnClickPendingIntent(R.id.widget_panel, context.tap(scope, panel.name))
            views.removeAllViews(R.id.widget_rows)
            val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            val rows = data.objects(panel.name).take(((height - 66) / 48).coerceIn(1,4))
            fun add(label: String, target: String) {
                val row = RemoteViews(context.packageName, R.layout.platform_row)
                row.setTextViewText(R.id.widget_row, label)
                row.setOnClickPendingIntent(R.id.widget_row, context.tap(scope, target))
                views.addView(R.id.widget_rows, row)
            }
            if (rows.isEmpty()) add(context.getString(when (status) {
                Availability.SIGNED_OUT -> R.string.platform_signed_out
                Availability.OFFLINE -> R.string.platform_offline
                Availability.ONLINE -> panel.empty(data["calendar"] == JsonPrimitive(true))
            }), panel.name)
            for (row in rows) add(row.text("name").orEmpty(), row.text("target") ?: panel.name)
            manager.updateAppWidget(id, views)
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        onUpdate(context, manager, intArrayOf(id))

    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) context.widgets().edit().remove("type$id").apply()
    }
}

class NeedsWidget : Widget(Panel.NEEDS)
class FavoritesWidget : Widget(Panel.FAVORITES)
class RecentWidget : Widget(Panel.RECENT)
class RoutinesWidget : Widget(Panel.ROUTINES)
class CustomWidget : Widget(null)
