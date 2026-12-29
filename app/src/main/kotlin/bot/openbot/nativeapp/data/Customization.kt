package bot.openbot.nativeapp.data

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import kotlin.math.abs

enum class Option(
    val label: String,
    val choices: List<String> = listOf("Off", "On"),
    val motion: Boolean = false,
    val available: Boolean = false,
) {
    Flat("Flat face"),
    Tab("Preview", listOf("Face", "Messages", "Home"), available = true),
    Icon("Launcher icon", listOf("Default", "Monochrome")),
    Wallpaper("Wallpaper"),
    Scene("Background", listOf("None","Scene","Photo","Agent page")),
    Messages("Sent messages", listOf("Theme","Mint","Lilac","Peach"), available = true),
    Bubble("Bubble shape", listOf("Theme","Round","Square"), available = true),
    Thinking("Thinking", listOf("Show","Collapse","Hide"), available = true),
    Subagents("Plans and subagents", listOf("On","Off"), available = true),
    Memory("Memory changes", listOf("On","Off"), available = true),
    Routines("Collapse routines"),
    Visuals("Full visuals", listOf("On","Off")),
    Compact("Compact messages", available = true),
    Swipe("Swipe", listOf("Question","Threads","Browser","Off")),
    Pull("Pull", listOf("Default","Search","Off")),
    Quality("File quality", listOf("Default","Original","Compressed")),
    Automation("Automation", listOf("Default","Ask","Off")),
    Acknowledge("Acknowledgement", listOf("Default","On","Off")),
    Steering("Steering", listOf("Default","Queue","Steer")),
    Springs("ColorOS springs", motion = true, available = true),
    Glass("Glass", motion = true, available = true),
    Stretch("Stretch", motion = true, available = true),
    Zoom("Zoom", motion = true, available = true),
    Sweep("Theme sweep", motion = true, available = true),
    Composer("Composer", listOf("On","Off"), true, true),
    Faces("Faces", listOf("On","Off"), true, true),
    Search("Search", listOf("On","Off"), true, true),
    Reveal("Text reveal", listOf("On","Off"), true, true);

    val default get() = choices.first()
}

internal fun customKey(id: String) = "openbot.custom.${id.length}:$id"
internal val expressions = listOf("Idle","Listening","Thinking","Working","Waiting","Happy","Error","Sleeping")

internal data class Customization(
    val seed: String = "",
    val hue: Int? = null,
    val tint: String? = null,
    val moods: List<String> = emptyList(),
    val size: Int = 100,
    val strength: Int = 55,
    val options: Map<Option,String> = emptyMap(),
    val silhouette: String = "body-lilac",
) {
    init {
        require(seed.length <= 64 && (hue == null || hue in 0..359))
        require(tint == null || tint.matches(Regex("#[0-9a-fA-F]{6}")))
        require(moods.distinct() == moods && moods.all { it in expressions })
        require(options.all { (key,value) -> value in key.choices })
        require(silhouette == "body-lilac")
        OpenBotAppearance(avatarPercent = size, backdropPercent = strength)
    }

    operator fun get(key: Option) = options[key] ?: key.default
    fun animate(key: Option, reduced: Boolean) = !reduced && key.motion && this[key] == "On"

    fun rgb(): Int? {
        tint?.let { return it.drop(1).toInt(16) }
        val h = hue ?: if (seed.isEmpty()) return null else Math.floorMod(seed.hashCode(),360)
        fun channel(offset: Int) = (255 * (abs((h + offset) % 360 - 180) - 60).coerceIn(0,60)) / 60
        return (channel(0) shl 16) or (channel(240) shl 8) or channel(120)
    }

    fun encode() = buildJsonObject {
        put("version",2)
        put("seed",seed)
        hue?.let { put("hue",it) }
        tint?.let { put("tint",it) }
        put("silhouette",silhouette)
        put("size",size)
        put("strength",strength)
        putJsonArray("moods") { moods.forEach { add(it) } }
        putJsonObject("options") { options.forEach { (k,v) -> put(k.name,v) } }
    }.toString()
}

internal fun decodeCustomization(raw: String?): Customization {
    if (raw == null) return Customization()
    return try {
        val json = Json.parseToJsonElement(raw).jsonObject
        when (json.getValue("version").jsonPrimitive.int) {
            1 -> Customization(size = json.getValue("avatarPercent").jsonPrimitive.int,
                strength = json["backdropPercent"]?.jsonPrimitive?.int ?: 55)
            2 -> Customization(
                seed = json.getValue("seed").jsonPrimitive.content,
                hue = json["hue"]?.jsonPrimitive?.int,
                tint = json["tint"]?.jsonPrimitive?.content,
                silhouette = json.getValue("silhouette").jsonPrimitive.content,
                size = json.getValue("size").jsonPrimitive.int,
                strength = json.getValue("strength").jsonPrimitive.int,
                moods = json.getValue("moods").jsonArray.map { it.jsonPrimitive.content },
                options = json.getValue("options").jsonObject.entries.associate { (k,v) -> Option.valueOf(k) to v.jsonPrimitive.content },
            )
            else -> Customization()
        }
    } catch (_: RuntimeException) { Customization() }
}

internal suspend fun saveSetting(write: suspend () -> Unit): Boolean = try {
    write()
    true
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) { false }

internal data class LockState(val unlocked: Boolean = false, val awayAt: Long? = null) {
    fun locked(seconds: Int?, now: Long): Boolean = seconds != null &&
        (!unlocked || awayAt != null && (now < awayAt || now - awayAt >= seconds * 1000L))
}
