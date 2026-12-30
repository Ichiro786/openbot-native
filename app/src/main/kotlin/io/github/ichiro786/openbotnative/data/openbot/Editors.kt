package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import bot.openbot.nativeapp.data.AgentAvatar
import kotlinx.coroutines.CancellationException
import java.net.URLEncoder
import java.time.LocalDate
import java.util.UUID

// packages/contracts/src/team-protocol/current.ts, placements through V9 are implicit in V10.
private const val KEPT = "model-visibility-kept-v1"
private const val CUSTOM_MODELS = "custom-provider-model-settings-v1"
private const val CUSTOM_HARNESS = "custom-provider-harness-choice-v1"
private val baseline = setOf(AGENT_COLORS, CUSTOM_HARNESS,
    "agent-memories-v1", "agent-builtin-memory-v1", "context-reset-v1", "mcp-access-v1",
    "agent-fast-mode-v1", "agent-create-model", "agent-create-operation-v1", "agent-pending-runtime-v1", "agent-instructions-v1",
    "agent-backup-models-v1", "agent-publish-v1", "agent-install-v1", "channel-chats-v1", "channel-delete-v1",
    "agent-admin-v1", "agent-host-settings-v1", "agent-voices-v1",
    "agent-analytics", "host-analytics", "storage-v1", "library-folders-v1", "shared-tables-v1",
    "routines-once-v1", "workflows-v1", "workflows-github-v1", "local-servers-v1",
    "events-v1", "routine-recovery-v1", "routine-run-place-v1", "routine-results-v1", "routine-pause-reasons-v1", "webhook-sender-secret-v1", "webhook-tests-v1",
)
private val extensions = setOf("email-v1", KEPT, CUSTOM_MODELS, "dashboard-v1", "channel-folders-v1", "agent-backup-model-effort-v1",
    "workflows-pause-v1", "routine-calendar-v1",
    "routine-models-v1", "routine-end-times-v1", "routine-check-scripts-v1", "routine-failure-holds-v1", "routine-linked-failures-v1", "routine-quiet-runs-v1")

internal fun malformed(): Nothing = throw RpcFailure.Malformed()
internal fun JsonElement.obj() = this as? JsonObject ?: malformed()
internal fun JsonObject.string(key: String) = text(key) ?: malformed()
internal fun JsonObject.record(key: String) = get(key) as? JsonObject ?: malformed()
internal fun JsonObject.count(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }
    ?.longOrNull?.takeIf { it >= 0 } ?: malformed()
internal fun JsonElement.rows() = (this as? JsonArray)?.map { it.obj() } ?: malformed()
internal fun JsonObject.rows(key: String) = get(key)?.rows() ?: malformed()
internal fun JsonObject.flag(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }
    ?.booleanOrNull ?: malformed()
internal fun JsonObject.checked(id: String? = null, key: String = "id") = apply {
    if (string(key).isBlank() || id != null && text(key) != id) malformed()
}
internal fun segment(id: String): String {
    // Same restricted IDs as Home and Routes. Reject path separators and dot segments.
    require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
    return id
}
internal fun operationId() = UUID.randomUUID().toString()
internal fun ref(key: String, id: String) = buildJsonObject { put(key, segment(id)) }
internal val emptyBody = buildJsonObject {}

internal data class Identity(val name: String, val title: String, val instructions: String) {
    fun validate() {
        require(name.trim().length in 1..80 && title.length <= 120 && instructions.length <= 2000)
    }
}

internal fun modelChoice(row: JsonObject): ModelChoice {
    val levels = (row["supportedReasoningEfforts"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }
        .filter { it.length in 1..32 }.distinct()
    val default = row.text("defaultReasoningEffort")?.takeIf { levels.isEmpty() || it in levels }
    return ModelChoice(row.string("provider"), row.string("id"), effort = default, levels = levels).apply { validate() }
}

internal data class ModelChoice(val provider: String, val model: String, val account: String? = null,
    val effort: String? = null, val levels: List<String> = emptyList()) {
    fun validate() {
        require(provider.matches(Regex("[a-z][a-z0-9-]{0,63}")))
        require(model.matches(Regex("""[A-Za-z0-9][A-Za-z0-9._:/\[\],=-]{0,159}""")))
        require(account == null || account.matches(Regex("default|a[0-9a-f]{16}")))
        require(effort == null || effort.length <= 32 && (levels.isEmpty() || effort in levels))
    }

    fun fields() = buildJsonObject {
        validate()
        put("provider", provider)
        put("model", model)
        account?.let { put("providerAccountId", it) }
        effort?.let { put("reasoningEffort", it) }
    }
}
/** A model that thinks at one fixed effort offers no effort choice. */
internal fun ModelChoice.withoutEffortIn(fixed: Set<Pair<String, String>>) = if (provider to model in fixed) copy(effort = null, levels = emptyList()) else this

internal class ColorSaveFailed(val agentId: String, val color: String?) : java.io.IOException("Agent saved without colour")
/** [switchAt] is the percent of usage left at which agents move on early, 0 at the limit; null when the host has no such choice. */
internal data class Backups(val automatic: Boolean, val order: List<ModelChoice>, val switchAt: Long? = null)
internal const val SWITCH_PERCENT = "agent-backup-switch-percent-v1"
internal data class Usage(val tokens: Long, val sessions: Long, val turns: Long)

internal class Editors private constructor(
    private val rpc: OpenBotRpc, private val supported: Set<String>, private val offered: Set<String>, private val absent: Set<String>, private val active: () -> Boolean,
    private val changed: () -> Unit,
) {
    companion object {
        // ipc-team-host.ts canAdministerServer and provider-aware-codec.ts GET me.
        suspend fun open(rpc: OpenBotRpc, offered: Set<String>, absent: Set<String>,
            changed: () -> Unit = {}, active: () -> Boolean = { true }): Editors {
            val api = Editors(rpc, (baseline + offered.intersect(extensions)) - absent, offered, absent, active, changed)
            api.authorize()
            return api
        }
    }

    fun has(feature: String) = feature in supported || hostHas(feature, offered, absent)
    internal fun need(feature: String) {
        if (!has(feature)) throw RpcFailure.Unsupported()
    }
    private suspend fun authorize(ownerOnly: Boolean = false) {
        val me = call(Route("GET", "/v1/me")).obj()
        if (ownerOnly && me.text("role") != "owner") throw RpcFailure.Unsupported()
        if (me.text("role") !in setOf("owner", "admin") || me["disabled"] != JsonPrimitive(false))
            throw RpcFailure.Unsupported()
    }
    internal suspend fun call(route: Route, body: JsonElement = JsonNull, write: Boolean = false, feature: String? = null, wait: Long = 30_000): JsonElement {
        if (write) authorize()
        if (!active()) throw RpcFailure.Unsupported()
        val value = rpc.http(route, body, capabilities + supported.intersect(extensions + setOf("agent-admin-v1", "agent-host-settings-v1", "agent-voices-v1")) + naming(listOfNotNull(feature)), wait)
        if (!active()) throw RpcFailure.Unsupported()
        if (write) changed()
        return value
    }
    /** A file of an agent's workspace. */
    internal suspend fun workspaceFile(agent: String, path: String): ByteArray {
        if (!active()) throw RpcFailure.Unsupported()
        return rpc.download("/v1/workspace-files?botId=${segment(agent)}&path=${URLEncoder.encode(path, "UTF-8").replace("+", "%20")}", 100 shl 20)
    }
    /** A file answered to a POST, read in one go. */
    internal suspend fun fetch(feature: String, path: String, body: JsonObject, limit: Int): ByteArray {
        need(feature)
        if (!active()) throw RpcFailure.Unsupported()
        return rpc.fetch("/v1/$path", body, limit, naming(listOf(feature)))
    }
    internal suspend fun part(feature: String, path: String, name: String, mime: String, bytes: ByteArray): JsonElement {
        need(feature)
        authorize()
        if (!active()) throw RpcFailure.Unsupported()
        return rpc.part("/v1/$path", name, mime, bytes, naming(listOf(feature)))
    }
    internal suspend fun post(feature: String, path: String, body: JsonObject = emptyBody, write: Boolean = false, wait: Long = 30_000): JsonElement {
        need(feature)
        return call(Route("POST", "/v1/$path"), body, write, feature, wait)
    }

    // apps/mobile/src/features/workspace/context/mobile-workspace-context.tsx and model/workspace-records.ts.
    suspend fun uploadPhoto(id: String, jpeg: ByteArray) {
        val route = Route("PUT", "/v1/agents/${segment(id)}/avatar")
        authorize()
        if (!active()) throw RpcFailure.Unsupported()
        val transfer = rpc.avatarTransfer(jpeg)
        if (!active()) throw RpcFailure.Unsupported()
        rpc.http(route, JsonNull, capabilities, transfer = transfer to "image/jpeg").obj().checked(id).string("avatarUrl")
        if (!active()) throw RpcFailure.Unsupported()
        changed()
    }

    suspend fun agents() = call(Routes.AGENTS).rows().onEach { it.checked().string("name") }
    suspend fun models(): List<ModelChoice> {
        val models = call(Route("GET", "/v1/agents/models")).rows()
        val kept = if (has(KEPT)) post(KEPT, "model-visibility/kept").obj().rows("models")
            .map { it.string("provider") to it.string("id") }.toSet() else emptySet()
        val fixed = fixedEffort()
        return models.filterNot { it.text("listing") == "kept" || (it.string("provider") to it.string("id")) in kept }
            .map(::modelChoice).map { it.withoutEffortIn(fixed) }.distinctBy { it.provider to it.model }
    }

    suspend fun fastMode(id: String, choice: ModelChoice): Boolean? {
        if (!has("agent-fast-mode-v1")) return null
        val rows = post("agent-fast-mode-v1", "agent-fast-mode/models").obj().rows("models")
        if (rows.none { it.text("provider") == choice.provider && it.text("id") == choice.model }) return null
        val settings = post("agent-fast-mode-v1", "agent-fast-mode", ref("agentId", id)).obj()
        return if (settings["fastMode"] == JsonNull) false else settings.flag("fastMode")
    }

    suspend fun setFastMode(id: String, enabled: Boolean) {
        val saved = post("agent-fast-mode-v1", "agent-fast-mode/update", buildJsonObject {
            put("agentId", id)
            put("fastMode", enabled)
        }, true).obj()
        if (saved.flag("fastMode") != enabled) malformed()
    }

    // agent-runtime-fields.tsx groups custom endpoints for display, retaining the real harness on the wire.
    suspend fun providerChoices(): Map<String, List<ModelChoice>> {
        val options = models()
        val custom = when {
            options.none { '/' in it.model && it.provider in setOf("opencode", "pi") } -> emptyList()
            has(CUSTOM_MODELS) -> post(CUSTOM_MODELS, "admin/providers/custom-model-settings/list").rows()
            has(CUSTOM_HARNESS) -> post(CUSTOM_HARNESS, "admin/providers/custom-harness-choice/list").rows()
            else -> emptyList()
        }.associate { it.string("id") to (it.text("harness") ?: "opencode") }
        return options.groupBy {
            if ('/' in it.model && custom[it.model.substringBefore('/')] == it.provider) "custom-endpoint" else it.provider
        }
    }

    suspend fun colors() = if (has(AGENT_COLORS)) post(AGENT_COLORS, "agent-colors").obj().agentColors() else emptyMap()

    suspend fun saveColor(id: String, color: String?) {
        require(color == null || AgentAvatar.validColor.matches(color))
        try {
            val response = post(AGENT_COLORS, "agent-colors/set", buildJsonObject {
                put("agentId", segment(id))
                put("color", color)
            }, true).obj().agentColors()
            if (response[id] != color) malformed()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw ColorSaveFailed(id, color)
        }
    }

    suspend fun create(draft: Identity, model: ModelChoice?, seed: String, hue: Int?, operation: String, color: String? = null): JsonObject {
        draft.validate()
        require(AgentAvatar.validSeed.matches(seed) && (hue == null || hue in AgentAvatar.hues))
        if (color != null) {
            need(AGENT_COLORS)
            require(AgentAvatar.validColor.matches(color))
        }
        if (model != null) need("agent-create-model")
        val body = buildJsonObject {
            put("name", draft.name.trim())
            put("description", draft.instructions)
            put("avatarSeed", seed)
            put("avatarHue", hue)
            put("initialMessage", if (draft.instructions.isBlank()) "Greet me briefly."
                else "Your ongoing role is: ${draft.instructions.trim()}")
            if (has("agent-create-operation-v1")) {
                require(UUID.fromString(operation).version() == 4)
                put("operationId", operation)
            }
            model?.fields()?.forEach { (k, v) -> put(k, v) }
        }
        val created = call(Route("POST", "/v1/agents"), body, true).obj().checked()
        if (color != null) saveColor(created.string("id"), color)
        return created
    }

    suspend fun edit(id: String, draft: Identity, avatar: AgentAvatar? = null, original: AgentAvatar? = null): JsonObject {
        draft.validate()
        if (avatar != null) {
            require(AgentAvatar.validSeed.matches(avatar.seed))
            require(avatar.hue == null || avatar.hue in AgentAvatar.hues)
            if (avatar.color != null) {
                need(AGENT_COLORS)
                require(AgentAvatar.validColor.matches(avatar.color))
            }
        }
        val updated = patch(id, buildJsonObject {
            put("name", draft.name.trim())
            put("title", draft.title)
            put("description", draft.instructions)
            if (avatar != null && avatar.seed != original?.seed) put("avatarSeed", avatar.seed)
            if (avatar != null && avatar.color == null && avatar.hue != original?.hue) put("avatarHue", avatar.hue)
        })
        if (avatar != null && avatar.color != original?.color) saveColor(id, avatar.color)
        return updated
    }
    private suspend fun patch(id: String, fields: JsonObject) =
        call(Route("PATCH", "/v1/agents/${segment(id)}"), JsonObject(ref("agentId", id) + fields), true).obj().checked(id)

    suspend fun setModel(id: String, choice: ModelChoice) {
        if (has("agent-pending-runtime-v1")) {
            post("agent-pending-runtime-v1","agent-pending-runtime/update",
                JsonObject(ref("agentId",id) + choice.fields()),true).obj()
        } else patch(id, choice.fields())
    }
    // host-request-actions.ts duplicateAgent, team-client/src/team-api-requests.ts deleteAgent.
    suspend fun duplicate(id: String, operation: String) =
        call(Route("POST","/v1/agents/${segment(id)}/duplicate"), buildJsonObject {
            put("operationId",operation)
        },true).obj().record("bot").checked()
    suspend fun deleteAgent(id: String) {
        call(Route("DELETE","/v1/agents/${segment(id)}"),write=true)
    }

    suspend fun instructions(id: String, text: String? = null, expected: String? = null): JsonObject {
        val saving = text != null
        val body = buildJsonObject {
            put("agentId",segment(id))
            if (text != null) {
                require(expected != null && expected.length <= 256000 && text.length <= 32000)
                put("text",text)
                put("expected",expected)
            }
        }
        val path = "admin/agents/instructions" + if (saving) "/save" else ""
        return post("agent-instructions-v1",path,body,saving).obj().apply {
            if (string("fileName") !in setOf("AGENTS.md","CLAUDE.md")) malformed()
            string("text")
            flag("exists")
        }
    }
    // agent-backup-models-v1.ts. Preserve account and effort when reordering.
    suspend fun backups(id: String, update: Backups? = null): Backups? {
        val body = buildJsonObject {
            put("agentId",segment(id))
            if (update != null) putJsonObject("backupModels") {
                require(update.order.size <= 8 && update.order.distinct().size == update.order.size)
                if (update.order.any { it.effort != null }) need("agent-backup-model-effort-v1")
                put("automatic",update.automatic)
                put("order",JsonArray(update.order.map { it.fields() }))
                // A host that hears this name drops a percent that isn't sent, so the saved one always goes back.
                if (has(SWITCH_PERCENT)) update.switchAt?.let { require(it in 0..50); put("switchAtPercentLeft", it) }
            }
        }
        val path = "admin/agents/backup-models" + if (update == null) "" else "/update"
        val result = (if (has(SWITCH_PERCENT)) post(SWITCH_PERCENT,path,body,update != null) else post("agent-backup-models-v1",path,body,update != null)).obj()
        if (result["backupModels"] == JsonNull) return null
        val config = result.record("backupModels")
        return Backups(config.flag("automatic"),config.rows("order").map {
            ModelChoice(it.string("provider"),it.string("model"),it.text("providerAccountId"),it.text("reasoningEffort"))
                .apply { validate() }
        }, if (has(SWITCH_PERCENT)) (config["switchAtPercentLeft"] as? JsonPrimitive)?.longOrNull ?: 0 else null)
    }

    // channels-v1.ts and features/channels/screens/channel-form-screen.tsx.
    suspend fun channels(): List<JsonObject> {
        need("channel-chats-v1")
        return call(Routes.CHANNELS).rows().onEach { it.checked().string("name") }
    }
    suspend fun saveChannel(id: String, draft: Identity, members: List<String>, lead: String?, update: Boolean, operation: String): JsonObject {
        draft.validate()
        require(members.size <= 500 && members.distinct() == members && (lead == null || lead in members))
        return post("channel-chats-v1","channels/commands",buildJsonObject {
            put("channelId",segment(id))
            put("type","save")
            put("operationId",operation)
            if (update) put("update",true)
            putJsonObject("draft") {
                put("name",draft.name.trim())
                put("title",draft.title)
                put("instructions",draft.instructions)
                put("members", JsonArray(members.map { ref("agentId",it) }))
                put("leadAgentId",lead)
            }
        },true).obj().checked(id)
    }
    /** Sets the channel's picture, or removes it. */
    internal suspend fun picture(channel: String, jpeg: ByteArray?) {
        need("channel-picture-v1")
        authorize()
        if (!active()) throw RpcFailure.Unsupported()
        val route = Route(if (jpeg == null) "DELETE" else "PUT", "/v1/channels/image?channelId=${segment(channel)}")
        rpc.http(route, JsonNull, naming(listOf("channel-picture-v1")), transfer = jpeg?.let { rpc.avatarTransfer(it) to "image/jpeg" })
        changed()
    }
    /** Changes only what a normal save leaves alone: the icon, and whether the channel's work stays apart. */
    internal suspend fun channelDraft(channel: JsonObject, change: JsonObjectBuilder.() -> Unit) {
        post("channel-picture-v1", "channels/commands", buildJsonObject {
            put("channelId", segment(channel.string("id"))); put("type", "save"); put("operationId", operationId()); put("update", true)
            putJsonObject("draft") {
                put("name", channel.string("name")); put("title", channel.text("title").orEmpty()); put("instructions", channel.text("instructions").orEmpty())
                put("members", JsonArray(channel.rows("members").map { ref("agentId", it.string("agentId")) })); put("leadAgentId", channel.text("leadAgentId"))
                change()
            }
        }, true)
    }
    suspend fun archive(id: String, archive: Boolean) {
        val type = if (archive) "archive" else "restore"
        val result = post("channel-chats-v1","channels/commands",buildJsonObject {
            put("channelId",segment(id))
            put("type",type)
            put("operationId",operationId())
        },true).obj().checked(id)
        if (result.flag("archived") != archive) malformed()
    }
    suspend fun deleteChannel(id: String) {
        need("channel-chats-v1")
        post("channel-delete-v1","channels/delete",ref("channelId",id),true)
    }
    suspend fun memories(id: String) = post("channel-chats-v1","channels/memories",ref("channelId",id))
        .rows().onEach { it.checked(id,"channelId").checked().string("text") }
    suspend fun memory(id: String, memory: String?, text: String?) {
        require(text != null || memory != null)
        val action = when {
            text == null -> "delete"
            memory == null -> "create"
            else -> "update"
        }
        val result = post("channel-chats-v1","channels/memories/$action",buildJsonObject {
            put("channelId",segment(id))
            memory?.let { put("memoryId",segment(it)) }
            text?.let { require(it.isNotBlank() && it.length <= 500); put("text",it) }
        },true)
        if (text != null) result.obj().checked(id,"channelId").checked(memory).string("text")
    }
    suspend fun channelFolders(id: String) = post("channel-folders-v1","admin/channels/folders",ref("channelId",id))
        .obj().rows("folders")
    suspend fun changeFolder(id: String, path: String, add: Boolean) {
        require(path.isNotBlank() && path.length <= 4096)
        val action = if (add) "add" else "remove"
        val result = post("channel-folders-v1","admin/channels/folders/$action",buildJsonObject {
            put("channelId",segment(id))
            put("path",path)
        },true).obj()
        if (result.text("outcome") != (if (add) "added" else "removed")) throw RpcFailure.Unsupported()
    }

    // agent-publish-v1.ts. Never pass skillsError to the UI.
    suspend fun preview(id: String) = post("agent-publish-v1","admin/agents/template-preview",ref("agentId",id))
        .obj().checked(id,"agentId").apply {
            rows("skills")
            rows("routines")
            if (get("skillsError") != JsonNull) throw RpcFailure.Unsupported()
        }
    suspend fun publish(id: String, publish: Boolean) {
        val action = if (publish) "publish" else "unpublish"
        val result = post("agent-publish-v1","admin/agents/template-$action",buildJsonObject {
            put("agentId",segment(id))
            if (publish) put("card",JsonNull)
        },true).obj()
        if (publish) result.checked(key="templateId").string("shareUrl")
    }

    // team-client/src/{agent,host}-analytics.ts and contracts/src/ipc-agent-analytics.ts.
    suspend fun usage(id: String?, start: String, end: String, zone: String): Usage {
        need(if (id == null) "host-analytics" else "agent-analytics")
        require(LocalDate.parse(start) <= LocalDate.parse(end))
        val path = if (id == null) "/v1/analytics" else "/v1/agents/${segment(id)}/analytics"
        val query = "startDate=$start&endDate=$end&timeZone=${URLEncoder.encode(zone,"UTF-8")}"
        val result = call(Route("GET","$path?$query")).obj()
        if (result.text("agentId") != id || result.text("startDate") != start ||
            result.text("endDate") != end || result.text("timeZone") != zone) malformed()
        return with(result.record("totals")) { Usage(count("processedTokens"),count("sessions"),count("turns")) }
    }
    // local-servers-v1.ts targets only the selected online owner computer.
    suspend fun localServers(): JsonObject {
        authorize(ownerOnly = true)
        return post("local-servers-v1","admin/host/local-servers").obj()
    }
    suspend fun createLocal(name: String): JsonObject {
        require(name.trim().length in 6..32)
        authorize(ownerOnly = true)
        return post("local-servers-v1","admin/host/local-servers/create",buildJsonObject {
            put("name",name.trim())
        }).obj().checked(key="serverId").apply { flag("published"); string("name") }
    }

    suspend fun deleteLocal(id: String) {
        authorize(ownerOnly = true)
        post("local-servers-v1", "admin/host/local-servers/delete", buildJsonObject { put("serverId", id) }, true)
    }

    suspend fun tables() = post("shared-tables-v1","admin/shared-tables/list").rows()
    suspend fun deleteTable(name: String) {
        require(name.length in 1..256)
        post("shared-tables-v1","admin/shared-tables/delete",buildJsonObject { put("name",name) },true).obj()
    }
    suspend fun storage() = post("storage-v1","storage/usage",buildJsonObject { put("scope","host") })
        .obj().apply { if (text("scope") != "host" || get("agentId") != JsonNull) malformed() }
    suspend fun folders(): JsonObject {
        need("storage-v1")
        return post("library-folders-v1","library-folders").obj()
    }
    suspend fun renameFolder(id: String, name: String) {
        need("storage-v1")
        require(name.trim().length in 1..80)
        post("library-folders-v1","library-folders/actions",buildJsonObject {
            put("type","rename")
            put("folderId",segment(id))
            put("name",name.trim())
        },true).obj().rows("folders")
    }
}

internal suspend fun Editors.agentMemories(id: String) =
    call(Route("GET", "/v1/agents/${segment(id)}/memories")).rows().onEach { it.checked().string("text") }

internal suspend fun Editors.addAgentMemory(id: String, value: String) {
    require(value.isNotBlank() && value.length <= 500)
    call(Route("POST", "/v1/agents/${segment(id)}/memories"),
        buildJsonObject { put("text", value) }, write = true).obj().checked()
}

internal suspend fun Editors.removeAgentMemory(id: String, memory: String) {
    call(Route("DELETE", "/v1/agents/${segment(id)}/memories/${segment(memory)}"), write = true)
}

internal suspend fun Editors.agentAccess(id: String): JsonObject =
    post("agent-admin-v1", "admin/agents/settings", ref("agentId", id)).obj()

internal suspend fun Editors.computerAccess(id: String): JsonObject =
    post("agent-host-settings-v1", "admin/agents/host-settings", ref("agentId", id)).obj()

internal val liveVoices = listOf("juniper", "maple", "spruce", "ember", "vale", "breeze", "arbor", "sol", "cove", "aube",
    "bubbie", "haetsal", "hanul", "himari", "leher", "miko", "neer", "porto", "rindo", "rio", "rivage", "selva", "sonna", "tinta", "viola")

internal suspend fun Editors.agentVoice(id: String): JsonObject =
    post("agent-voices-v1", "agent-voices").obj().rows("agents").firstOrNull { it.text("agentId") == id } ?: emptyBody

internal suspend fun Editors.setAgentVoice(id: String, voice: String?) {
    require(voice == null || voice in liveVoices)
    post("agent-voices-v1", "agent-voices/set", buildJsonObject {
        putJsonArray("agents") { addJsonObject { put("agentId", segment(id)); put("live", voice) } }
    }, write = true).obj().rows("agents")
}

internal suspend fun Editors.agentSetting(id: String, key: String, value: JsonPrimitive) {
    val host = key in setOf("computerUse", "allowAutomation")
    require(if (key == "access") value.isString && value.content in setOf("workspace", "full")
        else (host || key == "autoApprove") && !value.isString && value.booleanOrNull != null)
    val result = post(if (host) "agent-host-settings-v1" else "agent-admin-v1",
        if (host) "admin/agents/host-settings/update" else "admin/agents/settings/update",
        buildJsonObject { put("agentId", segment(id)); put(key, value) }, write = true)
    if (result.obj()[key] != value) malformed()
}

internal suspend fun Editors.editMemory(id: String, memory: String, text: String) {
    require(text.isNotBlank() && text.length <= 500)
    call(Route("PATCH", "/v1/agents/${segment(id)}/memories/${segment(memory)}"),
        buildJsonObject { put("text", text) }, write = true).obj().checked(memory).checked(id, "agentId")
}

internal suspend fun Editors.selections(id: String): Map<String, JsonObject> {
    val result = mutableMapOf<String, JsonObject>()
    val cursors = mutableSetOf<String?>()
    var after: String? = null
    do {
        if (!cursors.add(after) || cursors.size > 100) malformed()
        val page = post("agent-memories-v1", "agent-memories/selection", buildJsonObject {
            put("agentId", segment(id)); put("after", after)
        }).obj().checked(id, "agentId")
        for (row in page.rows("selections")) {
            row.count("revision")
            row.flag("userControlled")
            if (row.string("inclusion") !in setOf("essential", "searchable")) malformed()
            result[row.string("memoryId")] = row
        }
        after = page.text("nextCursor")
    } while (after != null)
    return result
}

internal suspend fun Editors.inclusion(id: String, memory: String, revision: Long, inclusion: String) {
    require(revision >= 0 && inclusion in setOf("essential", "searchable", "automatic"))
    post("agent-memories-v1", "agent-memories/inclusion", buildJsonObject {
        put("agentId", segment(id))
        putJsonArray("changes") {
            addJsonObject {
                put("memoryId", segment(memory))
                put("expectedRevision", revision)
                put("inclusion", inclusion)
            }
        }
    }, write = true)
}

internal const val GITHUB_ACCESS = "github-agent-access-v1"
/** ipc-mcp-servers.ts GITHUB_CONNECTOR_MCP_SERVER_ID. */
internal const val GITHUB_SERVER = "openbot-github"

internal suspend fun Editors.grant(server: String, revision: Long, access: JsonObject, agent: String, allow: Boolean) {
    val ids = access.getValue("agents").jsonArray
    val bot = JsonPrimitive(segment(agent))
    require(revision >= 0 && (bot in ids) != allow)
    val next = JsonArray(if (allow) ids + bot else ids - bot)
    post(if (has(GITHUB_ACCESS)) GITHUB_ACCESS else "mcp-access-v1", "mcp-access/set", buildJsonObject {
        put("revision", revision)
        put("mcpServerId", segment(server))
        put("access", JsonObject(access + ("agents" to next)))
    }, write = true).obj().count("revision")
}

internal suspend fun Editors.clearContext(id: String) {
    post("context-reset-v1", "agent-context/clear", ref("agentId", id), write = true)
}
