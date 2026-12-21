package io.github.ichiro786.openbotnative.protocol.openbot

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// packages/contracts/src/team-protocol/{sync-collections,sync-logs}.ts
object SyncNames {
    const val CAPABILITY = "sync-v1"
    const val LOG_META_CAPABILITY = "sync-log-meta-v1"
    const val SNAPSHOT = "snapshot"
    const val CHANNELS = "channels.v1"
    const val AGENTS = "agents.v1"
    const val HIDDEN = "hidden-agents.v1"
    const val PINS = "sidebar-pins.v1"
    const val LAYOUT = "sidebar-layout.v1"
    const val NOTIFICATIONS = "notification-levels.v1"
    const val READS = "conversation-reads.v1"
    const val ROUTINES = "routines.v1"
    const val WORKFLOWS = "workflows.v1"
    const val CUSTOMERS = "crm-customers.v1"
    const val QUEUE = "queue.v1"
    const val CONVERSATION_META = "conversation-meta.v1"
    const val CHANNEL_META = "channel-meta.v1"
    const val AGENT_MESSAGES = "agent-messages.v1"
    const val CHANNEL_MESSAGES = "channel-messages.v1"
}

// Neither opaque values nor IDs, versions or cursors belong in diagnostics.
sealed class SyncData {
    final override fun toString(): String = javaClass.simpleName
}

sealed class SyncFrame : SyncData()
data class Control(val message: ClientMessage) : SyncFrame()
data class Event(val sequence: Long, val message: ServerMessage) : SyncFrame()
data class Ack(val throughSequence: Long) : SyncFrame()
data class Reset(val nextSequence: Long) : SyncFrame()

sealed interface ClientMessage
sealed interface ServerMessage
data class KeyVersion(val key: String, val version: String) : SyncData()
data class Upsert(val key: String, val version: String, val value: JsonElement) : SyncData()
data class LogRow(val key: String, val order: String, val value: JsonElement) : SyncData()
data class Reference(val key: String, val value: JsonElement) : SyncData()

data class Subscribe(val collection: String, val have: List<KeyVersion>, val more: Boolean = false) :
    SyncData(), ClientMessage
data class Unsubscribe(val collection: String) : SyncData(), ClientMessage
data class Barrier(val id: String) : SyncData(), ClientMessage, ServerMessage
data class LogSubscribe(val log: String, val after: String?, val limit: Int) : SyncData(), ClientMessage
data class Older(val log: String, val id: String, val before: String, val limit: Int) : SyncData(), ClientMessage
object SnapshotRequest : SyncData(), ClientMessage

data class Changes(
    val collection: String, val upserts: List<Upsert>, val deletes: List<String>, val synced: Boolean,
) : SyncData(), ServerMessage
data class Unavailable(val collection: String) : SyncData(), ServerMessage
data class LogChanges(
    val log: String, val rows: List<LogRow>, val deletes: List<String>, val cursor: String,
    val reset: Boolean, val olderCursor: String?, val synced: Boolean,
    val references: List<Reference>? = null, val meta: JsonObject? = null,
) : SyncData(), ServerMessage
data class Page(
    val log: String, val id: String, val rows: List<LogRow>, val olderCursor: String?, val done: Boolean,
    val references: List<Reference>? = null,
) : SyncData(), ServerMessage
data class RuntimeSnapshot(val snapshot: JsonObject) : SyncData(), ServerMessage
data class Other(val payload: JsonElement) : SyncData(), ServerMessage

data class TeamTyping(val botId: String?, val typing: Boolean) : SyncData(), ClientMessage
data class DirectTyping(val recipientMemberId: String, val typing: Boolean) : SyncData(), ClientMessage
data class WorkflowSpot(val workflowId: String?, val at: JsonObject?, val selected: String?) : SyncData(), ClientMessage
