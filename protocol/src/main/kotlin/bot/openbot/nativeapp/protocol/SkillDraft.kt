package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder

/**
 * A skill written on the phone: its SKILL.md, built the way the server reads one back (shared/skill-md.ts): a
 * frontmatter block whose single-line `name` and `description` the server checks before it installs it.
 */
object SkillDraft {
    const val NAME_MAX = 64
    const val DESCRIPTION_MAX = 1024
    private val NAME = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")

    /** A skill name from whatever the person typed: lowercase words joined by hyphens. */
    fun slug(title: String): String =
        title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(NAME_MAX).trimEnd('-')

    fun validName(name: String) = name.length <= NAME_MAX && NAME.matches(name)

    /** One line, as the frontmatter reader takes it. */
    fun oneLine(text: String) = text.replace(Regex("\\s+"), " ").trim().take(DESCRIPTION_MAX)

    /** Why the draft can't be saved yet, or null. */
    fun problem(name: String, description: String, body: String): String? = when {
        !validName(name) -> "Name it with lowercase letters, numbers and hyphens."
        oneLine(description).isEmpty() -> "Say in a line when the bot should use it."
        body.isBlank() -> "Write the steps the bot should follow."
        else -> null
    }

    fun markdown(name: String, description: String, body: String): String =
        "---\nname: $name\ndescription: ${oneLine(description)}\n---\n\n${body.trim()}\n"
}

private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

/** POST /api/bots/:id/skill-template: installs a SKILL.md written here, on or off. */
suspend fun WorkspaceClient.writeSkill(botId: String, name: String, description: String, body: String, enabled: Boolean): JsonObject =
    request("POST", "/api/bots/${enc(botId)}/skill-template", buildJsonObject {
        put("name", name)
        put("description", SkillDraft.oneLine(description))
        put("source", "Written on the phone")
        put("text", SkillDraft.markdown(name, description, body))
        put("enabled", enabled)
    }) as? JsonObject ?: JsonObject(emptyMap())

/** POST /api/bots/:id/skills: imports skills from a GitHub or skills.sh URL, or owner/repo. They land off. */
suspend fun WorkspaceClient.importSkills(botId: String, source: String): JsonObject =
    request("POST", "/api/bots/${enc(botId)}/skills", buildJsonObject { put("source", source.trim()) }, timeoutMs = 60_000) as? JsonObject
        ?: JsonObject(emptyMap())

/** DELETE /api/bots/:id/skills/:name. */
suspend fun WorkspaceClient.removeSkill(botId: String, name: String) {
    request("DELETE", "/api/bots/${enc(botId)}/skills/${enc(name)}")
}
