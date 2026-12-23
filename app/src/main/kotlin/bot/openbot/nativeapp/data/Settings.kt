package bot.openbot.nativeapp.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import bot.openbot.nativeapp.protocol.HomeLayout
import bot.openbot.nativeapp.protocol.ModelSelection
import bot.openbot.nativeapp.protocol.SyncedVoiceInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** A design family. It names the app's colours (theme), the home screen's layout and the conversation's layout, each set on its own. */
enum class Preset(val label: String) { Amoled("AMOLED Pixel"), Tonal("Tonal Expressive"), Ink("Quiet Ink") }

/** The app's colours: one of the three families, or the phone's own (Material You on Android 12+, the system's light or dark). */
enum class AppTheme(val label: String, val family: Preset) {
    Amoled("AMOLED Pixel", Preset.Amoled), Tonal("Tonal Expressive", Preset.Tonal), Ink("Quiet Ink", Preset.Ink), System("System", Preset.Tonal);
    companion object { fun of(preset: Preset) = entries.first { it.family == preset && it != System } }
}

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark"), Black("Black") }

data class Appearance(
    val theme: AppTheme = AppTheme.Amoled,
    val home: Preset = Preset.Amoled,
    val chat: Preset = Preset.Amoled,
    val mode: ThemeMode = ThemeMode.Black,
    val materialYou: Boolean = true,
    val skin: String? = null,
    val textScale: Float = 1f,
    val haptics: Boolean = true,
    val reducedMotion: Boolean = false,
    /** Experimental. The classic plush coat is the default. */
    val proceduralFur: Boolean = false,
    /** Clean mode: tool steps between messages are hidden, leaving only what was said. */
    val hideTools: Boolean = false,
    val hideMessageFooter: Boolean = false,
    val openBot: OpenBotAppearance = OpenBotAppearance(),
)


data class Phase3Prefs(
    val voiceSpeed: Float = 1f,
    val voiceLanguage: String = "",
    val voiceAutoRead: Boolean = false,
    val voiceCleanup: Boolean = false,
    val voiceInlineDictation: Boolean = false,
    val restoreLastChat: Boolean = false,
    val dragTimestamps: Boolean = false,
    val sentFeedback: List<String> = emptyList(),
)

private val Context.store: DataStore<Preferences> by preferencesDataStore(
    "settings",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {
        androidx.datastore.preferences.core.emptyPreferences()
    },
)

private object K {
    /** One key held all three choices before they split; it stays as each one's fallback, so an update keeps the look. */
    val preset = stringPreferencesKey("appearance.preset")
    val theme = stringPreferencesKey("appearance.theme")
    val home = stringPreferencesKey("appearance.home")
    val chat = stringPreferencesKey("appearance.chat")
    val mode = stringPreferencesKey("appearance.mode")
    val materialYou = booleanPreferencesKey("appearance.materialYou")
    val skin = stringPreferencesKey("appearance.skin")
    val textScale = floatPreferencesKey("appearance.textScale")
    val haptics = booleanPreferencesKey("appearance.haptics")
    val reducedMotion = booleanPreferencesKey("appearance.reducedMotion")
    val proceduralFur = booleanPreferencesKey("appearance.proceduralFur")
    /**
     * rc18 only, and never read. True asked for the classic coat, which is now the default. False or absent meant the
     * procedural coat, which rc18 gave everyone, so it is not an opt-in.
     */
    val classicFur = booleanPreferencesKey("appearance.classicFur")
    val hideTools = booleanPreferencesKey("appearance.hideTools")
    val hideMessageFooter = booleanPreferencesKey("appearance.hideMessageFooter")
    val notifyAsked = booleanPreferencesKey("notifications.asked")
    fun draft(thread: String) = stringPreferencesKey("draft.$thread")
    fun wakeOnOpen(placeId: String) = booleanPreferencesKey("wake.open.$placeId")
    fun pinnedRooms(placeId: String) = stringPreferencesKey("home.pinnedRooms.$placeId")
    fun order(placeId: String) = stringPreferencesKey("home.order.$placeId")
    fun collapsedFolders(placeId: String) = stringPreferencesKey("home.collapsed.$placeId")
    fun folderOrder(placeId: String) = stringPreferencesKey("home.folderOrder.$placeId")
    fun folderOrderSynced(placeId: String) = stringPreferencesKey("home.folderOrder.synced.$placeId")
    fun recentBots(placeId: String) = stringPreferencesKey("home.recentBots.$placeId")
    fun lastChat(placeId: String) = stringPreferencesKey("home.lastChat.$placeId")
    fun starredModels(placeId: String) = stringPreferencesKey("model.starred.$placeId")
    fun fastPrevious(placeId: String, botId: String, threadId: String) =
        stringPreferencesKey("model.fastPrevious.$placeId.$botId.$threadId")
    val voiceSpeed = floatPreferencesKey("p3.voiceSpeed")
    val voiceLanguage = stringPreferencesKey("p3.voiceLanguage")
    val voiceAutoRead = booleanPreferencesKey("p3.voiceAutoRead")
    val voiceCleanup = booleanPreferencesKey("p3.voiceCleanup")
    val voiceInlineDictation = booleanPreferencesKey("p3.voiceInlineDictation")
    val restoreLastChat = booleanPreferencesKey("p3.restoreLastChat")
    val dragTimestamps = booleanPreferencesKey("p3.dragTimestamps")
    val sentFeedback = stringPreferencesKey("p3.sentFeedback")
    val voiceInputSynced = stringPreferencesKey("p3.voiceInputSynced")
}

internal fun readAppearance(p: Preferences): Appearance {
    val defaults = Appearance()
    val before = p[K.preset]?.let { v -> Preset.entries.firstOrNull { it.name == v } }
    fun style(key: Preferences.Key<String>) = p[key]?.let { v -> Preset.entries.firstOrNull { it.name == v } }
    return Appearance(
        theme = p[K.theme]?.let { v -> AppTheme.entries.firstOrNull { it.name == v } } ?: before?.let(AppTheme::of) ?: defaults.theme,
        home = style(K.home) ?: before ?: defaults.home,
        chat = style(K.chat) ?: before ?: defaults.chat,
        mode = p[K.mode]?.let { v -> ThemeMode.entries.firstOrNull { it.name == v } } ?: defaults.mode,
        materialYou = p[K.materialYou] ?: defaults.materialYou,
        skin = p[K.skin]?.takeIf { it.isNotEmpty() },
        textScale = p[K.textScale] ?: defaults.textScale,
        haptics = p[K.haptics] ?: defaults.haptics,
        reducedMotion = p[K.reducedMotion] ?: defaults.reducedMotion,
        proceduralFur = p[K.proceduralFur] ?: defaults.proceduralFur,
        hideTools = p[K.hideTools] ?: defaults.hideTools,
        hideMessageFooter = p[K.hideMessageFooter] ?: defaults.hideMessageFooter,
    )
}

internal fun writeProceduralFur(p: MutablePreferences, value: Boolean) {
    p[K.proceduralFur] = value
    p.remove(K.classicFur)
}

/** Appearance and drafts. Only keys the user sets are written, so a new version's defaults never overwrite a choice. */
class Settings(private val context: Context) {
    internal fun customization(id: String) = context.store.data.map {
        decodeCustomization(it[stringPreferencesKey(customKey(id))])
    }

    internal suspend fun customize(id: String, change: (Customization) -> Customization) {
        val key = stringPreferencesKey(customKey(id))
        context.store.edit { it[key] = change(decodeCustomization(it[key])).encode() }
    }

    private fun shareKey(place: String) = androidx.datastore.preferences.core.stringSetPreferencesKey("share.$place")
    fun shareBots(place: String) = context.store.data.map { it[shareKey(place)] }
    suspend fun setShareBot(place: String, id: String, selected: Boolean, defaults: Set<String> = emptySet()) {
        context.store.edit {
            val key = shareKey(place)
            val ids = it[key] ?: defaults
            it[key] = if (selected) ids + id else ids - id
        }
    }

    val appearance: Flow<Appearance> = context.store.data.map(::readAppearance)

    suspend fun setTheme(value: AppTheme) = context.store.edit { it[K.theme] = value.name }
    suspend fun setHome(value: Preset) = context.store.edit { it[K.home] = value.name }
    suspend fun setChat(value: Preset) = context.store.edit { it[K.chat] = value.name }
    suspend fun setMode(value: ThemeMode) = context.store.edit { it[K.mode] = value.name }
    suspend fun setMaterialYou(value: Boolean) = context.store.edit { it[K.materialYou] = value }
    suspend fun setSkin(value: String?) = context.store.edit { it[K.skin] = value.orEmpty() }
    suspend fun setTextScale(value: Float) = context.store.edit { it[K.textScale] = value }
    suspend fun setHaptics(value: Boolean) = context.store.edit { it[K.haptics] = value }
    suspend fun setReducedMotion(value: Boolean) = context.store.edit { it[K.reducedMotion] = value }
    suspend fun setProceduralFur(value: Boolean) = context.store.edit { writeProceduralFur(it, value) }
    suspend fun setHideTools(value: Boolean) = context.store.edit { it[K.hideTools] = value }
    suspend fun setHideMessageFooter(value: Boolean) = context.store.edit { it[K.hideMessageFooter] = value }

    suspend fun notificationsAsked(): Boolean = context.store.data.first()[K.notifyAsked] == true
    suspend fun markNotificationsAsked() = context.store.edit { it[K.notifyAsked] = true }

    /** Whether opening OpenBot wakes this place when it's a sleeping Cloud; a message always wakes it. */
    fun wakeOnOpen(placeId: String): Flow<Boolean> = context.store.data.map { it[K.wakeOnOpen(placeId)] ?: true }
    suspend fun setWakeOnOpen(placeId: String, on: Boolean) = context.store.edit { it[K.wakeOnOpen(placeId)] = on }
    suspend fun forgetPlace(placeId: String) = context.store.edit {
        it.remove(shareKey(placeId))
        it.remove(K.wakeOnOpen(placeId))
        it.remove(K.pinnedRooms(placeId))
        it.remove(K.order(placeId))
        it.remove(K.collapsedFolders(placeId))
        it.remove(K.folderOrder(placeId))
        it.remove(K.folderOrderSynced(placeId))
        it.remove(K.recentBots(placeId))
        it.remove(K.lastChat(placeId))
        it.remove(K.starredModels(placeId))
        it.asMap().keys.filter { key -> key.name.startsWith("model.fastPrevious.$placeId.") }
            .forEach { key -> it.remove(stringPreferencesKey(key.name)) }
        it.remove(stringPreferencesKey(customKey(placeId)))
        val prefix = "draft.${placeId.length}:$placeId|"
        it.asMap().keys.filter { key -> key.name.startsWith(prefix) }.forEach { key -> it.remove(stringPreferencesKey(key.name)) }
    }

    fun homeLayout(placeId: String): Flow<HomeLayout> = context.store.data.map { p ->
        fun ids(key: Preferences.Key<String>) = p[key].orEmpty().split('\n').filter { it.isNotEmpty() }
        HomeLayout(ids(K.pinnedRooms(placeId)).toSet(), ids(K.order(placeId)))
    }
    suspend fun setHomeLayout(placeId: String, layout: HomeLayout) = context.store.edit {
        it[K.pinnedRooms(placeId)] = layout.pinnedRooms.joinToString("\n")
        it[K.order(placeId)] = layout.order.joinToString("\n")
    }

    suspend fun draft(key: String, legacyThread: String? = null): String {
        val current = context.store.data.first()
        current[K.draft(key)]?.let { return it }
        if (legacyThread == null || current[K.draft(legacyThread)] == null) return ""
        // Claim the old thread-only draft once, only when its workspace is unambiguous.
        return context.store.edit { prefs ->
            prefs.remove(K.draft(legacyThread))?.let { prefs[K.draft(key)] = it }
        }[K.draft(key)].orEmpty()
    }
    suspend fun saveDraft(thread: String, text: String) = context.store.edit {
        if (text.isBlank()) it.remove(K.draft(thread)) else it[K.draft(thread)] = text
    }

    val phase3: Flow<Phase3Prefs> = context.store.data.map { p ->
        Phase3Prefs(
            voiceSpeed = p[K.voiceSpeed] ?: 1f,
            voiceLanguage = p[K.voiceLanguage].orEmpty(),
            voiceAutoRead = p[K.voiceAutoRead] ?: false,
            voiceCleanup = p[K.voiceCleanup] ?: false,
            voiceInlineDictation = p[K.voiceInlineDictation] ?: false,
            restoreLastChat = p[K.restoreLastChat] ?: false,
            dragTimestamps = p[K.dragTimestamps] ?: false,
            sentFeedback = p[K.sentFeedback].orEmpty().split("\n").filter { it.isNotBlank() },
        )
    }

    suspend fun setVoiceSpeed(value: Float) = context.store.edit { it[K.voiceSpeed] = value.coerceIn(0.5f, 2.0f) }
    suspend fun setVoiceLanguage(value: String) = context.store.edit { it[K.voiceLanguage] = value.trim() }
    suspend fun setVoiceAutoRead(on: Boolean) = context.store.edit { it[K.voiceAutoRead] = on }
    suspend fun setVoiceCleanup(on: Boolean) = context.store.edit { it[K.voiceCleanup] = on }
    suspend fun setVoiceInlineDictation(on: Boolean) = context.store.edit { it[K.voiceInlineDictation] = on }
    suspend fun voiceInputSynced(): SyncedVoiceInput? = context.store.data.first()[K.voiceInputSynced]?.let {
        runCatching { SyncedVoiceInput.from(bot.openbot.nativeapp.protocol.WireJson.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject) }.getOrNull()
    }
    suspend fun applySyncedVoiceInput(value: SyncedVoiceInput) = context.store.edit {
        it[K.voiceInputSynced] = value.toJson().toString()
        it[K.voiceLanguage] = value.language
        it[K.voiceCleanup] = value.cleanupOn
        it[K.voiceInlineDictation] = value.engine == "system"
    }
    suspend fun setRestoreLastChat(on: Boolean) = context.store.edit { it[K.restoreLastChat] = on }
    suspend fun setDragTimestamps(on: Boolean) = context.store.edit { it[K.dragTimestamps] = on }
    suspend fun recordFeedback(entry: String) = context.store.edit { p ->
        val list = p[K.sentFeedback].orEmpty().split("\n").filter { it.isNotBlank() }.toMutableList()
        list.add(0, entry.replace("\n", " ").take(200))
        p[K.sentFeedback] = list.take(25).joinToString("\n")
    }

    fun collapsedFolders(placeId: String): Flow<Set<String>> = context.store.data.map { p ->
        p[K.collapsedFolders(placeId)].orEmpty().split("\n").filter { it.isNotBlank() }.toSet()
    }
    suspend fun toggleFolderCollapsed(placeId: String, folder: String) = context.store.edit { p ->
        val cur = p[K.collapsedFolders(placeId)].orEmpty().split("\n").filter { it.isNotBlank() }.toMutableSet()
        if (!cur.add(folder)) cur.remove(folder)
        p[K.collapsedFolders(placeId)] = cur.joinToString("\n")
    }

    /** The folders' order on this phone's home, as the workspace's synced preference last had it or as it was dragged here. */
    fun folderOrder(placeId: String): Flow<List<String>> = context.store.data.map { p ->
        p[K.folderOrder(placeId)].orEmpty().split("\n").filter { it.isNotBlank() }
    }
    suspend fun saveFolderOrder(placeId: String, names: List<String>) = context.store.edit { p ->
        p[K.folderOrder(placeId)] = names.filter { it.isNotBlank() && '\n' !in it }.joinToString("\n")
    }
    /** The synced value this phone last read or wrote, so a write keeps the desktop's own groups where they were. */
    suspend fun folderOrderSynced(placeId: String): String? = context.store.data.first()[K.folderOrderSynced(placeId)]
    suspend fun saveFolderOrderSynced(placeId: String, value: String?) = context.store.edit { p ->
        if (value == null) p.remove(K.folderOrderSynced(placeId)) else p[K.folderOrderSynced(placeId)] = value
    }

    fun recentBots(placeId: String): Flow<List<String>> = context.store.data.map { p ->
        p[K.recentBots(placeId)].orEmpty().split("\n").filter { it.isNotBlank() }
    }
    suspend fun recordRecentBot(placeId: String, botId: String) = context.store.edit { p ->
        val cur = p[K.recentBots(placeId)].orEmpty().split("\n").filter { it.isNotBlank() && it != botId }.toMutableList()
        cur.add(0, botId)
        p[K.recentBots(placeId)] = cur.take(8).joinToString("\n")
    }

    suspend fun lastChat(placeId: String): String? = context.store.data.first()[K.lastChat(placeId)]?.takeIf { it.isNotBlank() }
    suspend fun saveLastChat(placeId: String, target: String) = context.store.edit { it[K.lastChat(placeId)] = target }

    fun starredModels(placeId: String): Flow<Set<String>> = context.store.data.map { p ->
        p[K.starredModels(placeId)].orEmpty().split("\n").filter { it.isNotBlank() }.toSet()
    }
    suspend fun toggleStarredModel(placeId: String, modelKey: String) = context.store.edit { p ->
        val cur = p[K.starredModels(placeId)].orEmpty().split("\n").filter { it.isNotBlank() }.toMutableSet()
        if (!cur.add(modelKey)) cur.remove(modelKey)
        p[K.starredModels(placeId)] = cur.joinToString("\n")
    }

    /** The model Fast model replaced, per bot/thread, so toggling off restores it even after reopening the sheet. */
    fun fastPreviousModel(placeId: String, botId: String, threadId: String): Flow<ModelSelection?> =
        context.store.data.map { p ->
            p[K.fastPrevious(placeId, botId, threadId)]?.split("\n")?.takeIf { it.size == 4 }?.let { f ->
                ModelSelection(f[0].ifEmpty { null }, f[1].ifEmpty { null }, f[2].ifEmpty { null }, f[3].ifEmpty { null })
            }
        }

    suspend fun saveFastPreviousModel(placeId: String, botId: String, threadId: String, selection: ModelSelection?) =
        context.store.edit { p ->
            val key = K.fastPrevious(placeId, botId, threadId)
            if (selection == null) p.remove(key)
            else p[key] = listOf(selection.instanceId, selection.model, selection.effort, selection.variant)
                .joinToString("\n") { it.orEmpty().replace("\n", "") }
        }
}

