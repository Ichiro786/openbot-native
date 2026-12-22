package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.chat.Entry
import bot.openbot.nativeapp.ui.chat.timeline
import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConversationUiTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun toolStepsUseOnlyPublicMetadataAndFoldIntoTheTranscript() {
        val log = listOf(
            row("trace", "1", """"itemType":"commentary","text":"hidden thinking","turnId":"turn","trace":{"endedAt":null,"steps":[
                {"id":"thought","kind":"reasoning","text":"hidden trace","startedAt":"2026-12-21T09:00:00Z","endedAt":null},
                {"id":"tool-1","kind":"tool","command":"hidden arguments","startedAt":"2026-12-21T09:00:00Z","endedAt":null},
                {"id":"tool-2","kind":"tool","error":"hidden result","failed":true,"startedAt":"2026-12-21T09:00:00Z","endedAt":"2026-12-21T09:00:01Z"}]}"""),
            row("response", "2", """"itemType":"final_answer","text":"Public reply","turnId":"turn"""".trim()),
        )
        val messages = project(log, active = true)
        assertEquals(listOf("activity", "activity", "text"), messages.map { it.kind })
        assertEquals(listOf("running", "failed"), messages.mapNotNull { it.tool?.str("status") })
        assertTrue(timeline(messages).first() is Entry.Steps)
        assertFalse(messages.toString().contains("hidden"))
        assertEquals("stopped", project(log).first().tool?.str("status"))
    }

    @Test fun promptReplaysFromTheLogAndSerializesSelectedLabelsUsingTheHostRequestId() {
        val prompt = row("q", "1", """"text":"Raw fallback","itemType":"question_prompt","turnId":"turn",
          "questionPrompt":{"requestId":17,"resolution":null,"questions":[
            {"id":"choice","header":"Pick fruit","question":"Pick fruit","isSecret":false,"options":null}]},
          "uiBlock":{"version":1,"spec":{"type":"choice","title":"Pick fruit","multiple":true,
            "options":[{"id":"apple","label":"Apple"},{"id":"pear","label":"Pear"}]},
            "state":{"status":"pending"}}""")
        val projected = project(listOf(prompt), active = true).single()
        val card = checkNotNull(TeamPrompt.from(projected.card))
        assertEquals("Pick fruit", card.title)
        assertTrue(card.canAnswer)
        assertEquals(json("""{"requestId":17,"answers":{"choice":["Apple\nPear"]}}"""),
            card.answer(mapOf("choice" to listOf("Apple", "Pear"))))
        assertNull(card.answer(mapOf("choice" to listOf("Other"))))
        assertFalse(checkNotNull(TeamPrompt.from(project(listOf(prompt)).single().card)).canAnswer)
        assertFalse(projected.raw.toString().contains("Raw fallback"))
    }

    @Test fun completedAndSensitivePromptsCannotBeAnsweredFromThePhone() {
        val prompt = json("""{"requestId":"prompt","resolution":{"status":"answered","responses":{"key":{"answers":["hidden answer"]}}},
            "questions":[{"id":"key","header":"Key","question":"Enter a key","isSecret":true,"options":null}]}""")
        val card = checkNotNull(TeamPrompt.project(prompt, null, true))
        assertFalse(card.toString().contains("hidden answer"))
        assertNull(TeamPrompt.from(card)?.answer(mapOf("key" to listOf("abc"))))
    }

    private fun row(id: String, order: String, fields: String) =
        LogRow(id, order, json("""{"id":"$id","createdAt":"2026-12-21T09:00:00Z","author":"assistant",$fields}"""))

    private fun project(rows: List<LogRow>, active: Boolean = false): List<Message> {
        val chat = ChatKey(TargetKind.AGENT, "a")
        return ServerState(
            collections = mapOf(SyncNames.AGENTS to mapOf("a" to Upsert("a", "1", json("""{"id":"a","name":"A"}""")))),
            chats = mapOf(chat to LogState(rows.associateBy { it.key })),
            runtime = if (active) json("""{"activeTurns":[{"botId":"a","turnId":"turn"}]}""") else null,
        ).home().bots.single().objects("messages").mapNotNull(Message::from)
    }
}
