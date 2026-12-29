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

    @Test fun a2uiOnlySubmitsValidatedTeamAnswers() {
        val row = row("surface", "1", """"turnId":"turn","questionPrompt":{"requestId":"q","resolution":null,
            "questions":[{"id":"fruit","options":[{"label":"Apple"}]}]},
            "uiBlock":{"version":1,"spec":{"type":"a2ui","messages":[{"createSurface":{"surfaceId":"s",
            "components":[{"id":"root","component":"Button","label":"Send","action":{"event":{"name":"submit"}}}]}}]}}""")
        val message = project(listOf(row), active = true).single()
        assertNotNull(message.card?.get("surface"))
        val prompt = checkNotNull(TeamPrompt.from(message.card))
        assertNull(prompt.answer(mapOf("fruit" to listOf("Pear"))))
        assertNotNull(prompt.answer(mapOf("fruit" to listOf("Apple"))))
        assertFalse(checkNotNull(TeamPrompt.from(project(listOf(row)).single().card)).canAnswer)
    }

    @Test fun thoughtsAndToolsFoldIntoTheTranscriptInOrder() {
        val log = listOf(
            row("trace", "1", """"itemType":"commentary","text":"hidden narration","turnId":"turn","trace":{"endedAt":null,"steps":[
                {"id":"thought","kind":"reasoning","text":"Checking the log","startedAt":"2026-12-21T09:00:00Z","endedAt":null},
                {"id":"tool-1","kind":"tool","command":"ls -la","startedAt":"2026-12-21T09:00:00Z","endedAt":null},
                {"id":"tool-2","kind":"tool","toolName":"mcp__github__create_issue","error":"not allowed","failed":true,"startedAt":"2026-12-21T09:00:00Z","endedAt":"2026-12-21T09:00:01Z"}]}"""),
            row("response", "2", """"itemType":"final_answer","text":"Public reply","turnId":"turn""""),
        )
        val messages = project(log, active = true)
        assertEquals(listOf("activity", "activity", "activity", "text"), messages.map { it.kind })
        assertEquals(listOf("running", "running", "failed"), messages.mapNotNull { it.tool?.str("status") })
        assertNull(messages.first().tool?.str("elapsed"))
        assertEquals(listOf("Checking the log", "ls -la", "Error: not allowed"), messages.mapNotNull { it.tool?.str("detail") })
        assertEquals(listOf("Thought", "Shell command", "Create issue · github"), messages.mapNotNull { it.tool?.str("name") })
        assertEquals("1.0 s", messages[2].tool?.str("elapsed"))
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
        val pending = JsonObject(prompt + ("resolution" to JsonNull))
        val strippedBlock = json("""{"version":1,"spec":{"type":"form","title":"API key",
            "fields":[{"id":"key","kind":"text","secret":true,"required":true}]},"state":{"status":"pending"}}""")
        assertFalse(checkNotNull(TeamPrompt.from(TeamPrompt.project(pending, strippedBlock, true))).canAnswer)
    }

    @Test fun formSelectUsesStructuredOptionsBeyondTheWireFallbackAndRejectsFreeText() {
        val prompt = json("""{"requestId":"request","resolution":null,"questions":[
            {"id":"color","header":"Color","question":"Choose a color","isSecret":false,"options":null}]}""")
        val block = json("""{"version":1,"spec":{"type":"form","title":"Paint","fields":[
            {"id":"color","kind":"select","required":true,"options":["A","B","C","D","E","F"]}]},"state":{"status":"pending"}}""")
        val card = checkNotNull(TeamPrompt.from(TeamPrompt.project(prompt, block, true)))
        assertEquals(6, card.fields.single().options.size)
        assertNull(card.answer(mapOf("color" to listOf("G"))))
        assertEquals(json("""{"requestId":"request","answers":{"color":["F"]}}"""),
            card.answer(mapOf("color" to listOf("F"))))
    }

    @Test fun laterUpdatesReplaceCardsAndCannotReadProtectedState() {
        val create = """"itemType":"custom","customEvent":{"name":"a2ui","value":{"createSurface":{"surfaceId":"s",
            "dataModel":{"value":"secret-surface-sentinel"},"components":[{"id":"root","component":"Text","text":{"path":"/value"}}]}}}"""
        val first = row("a", "1", create)
        val update = row("b", "2", """"itemType":"custom","customEvent":{"name":"a2ui","value":{
            "updateDataModel":{"surfaceId":"s","path":"/other","value":"changed"}}}""")
        val delete = row("c", "3", """"itemType":"custom","customEvent":{"name":"a2ui","value":{
            "deleteSurface":{"surfaceId":"s"}}}""")
        assertEquals(1, project(listOf(first, update)).size)
        assertTrue(project(listOf(first, update, delete)).isEmpty())
        val protected = row("a", "1", create + ""","questionPrompt":{"requestId":"p","resolution":null,
            "questions":[{"id":"password","isSecret":true}]}""")
        assertFalse(project(listOf(protected, update)).any { it.raw.toString().contains("secret-surface-sentinel") })
    }


    @Test fun confirmCardWithEditPreviewAndFlavourIsActionable() {
        val prompt = json("""{"requestId":"req-1","resolution":null,"questions":[
            {"id":"action","header":"Save test?","question":"body","isSecret":false,
             "options":[{"label":"Approve test"},{"label":"Edit"},{"label":"Decline test"}]},
            {"id":"flavour","header":"Flavour","question":"Flavour","isSecret":false,
             "options":[{"label":"Vanilla"},{"label":"Chocolate"}]}]}""")
        val block = json("""{"version":1,"spec":{"type":"confirm","title":"Save test?",
            "fields":[{"label":"Recipient","value":"Syed"},{"label":"Flavour","select":"flavour","options":["Vanilla","Chocolate"]}],
            "preview":"**This is a test draft.**",
            "actions":[{"id":"approve","label":"Approve test","style":"primary"},
                       {"id":"edit_preview","label":"Edit"},
                       {"id":"decline","label":"Decline test","style":"danger"}]},
            "state":{"status":"expired"}}""")
        // Live (host pending) overrides the lagging expired block state.
        val card = checkNotNull(TeamPrompt.from(TeamPrompt.project(prompt, block, active = true)))
        assertEquals("pending", card.status)
        assertTrue(card.canAnswer)
        assertEquals("Edit", card.editLabel)
        assertTrue("Decline test" in card.dangerLabels)
        // Flavour is optional; approve alone answers, flavour can be added, edit submits _preview.
        assertNotNull(card.answer(mapOf("action" to listOf("Approve test"))))
        assertNotNull(card.answer(mapOf("action" to listOf("Approve test"), "flavour" to listOf("Vanilla"))))
        val edited = card.answer(mapOf("action" to listOf("Approve test"), "_preview" to listOf("Edited draft")))
        assertEquals("Edited draft", edited?.get("answers")?.jsonObject?.get("_preview")?.jsonArray?.single()?.jsonPrimitive?.content)
        assertNull(card.answer(mapOf("action" to listOf("Approve test"), "flavour" to listOf("Mint"))))
        // Not live: still settled/unanswerable.
        assertFalse(checkNotNull(TeamPrompt.from(TeamPrompt.project(prompt, block, active = false))).canAnswer)
    }

    private fun row(id: String, order: String, fields: String) =
        LogRow(id, order, json("""{"id":"$id","createdAt":"2026-12-21T09:00:00Z","author":"assistant",$fields}"""))

    private fun project(rows: List<LogRow>, active: Boolean = false): List<Message> {
        val chat = ChatKey(TargetKind.AGENT, "a")
        val event = Event(1, LogChanges(chat.logName, rows, emptyList(), "cursor", true, null, true))
        val decoded = (SyncCodec.decode(SyncCodec.encode(event)) as Event).message as LogChanges
        return ServerState(
            collections = mapOf(SyncNames.AGENTS to mapOf("a" to Upsert("a", "1", json("""{"id":"a","name":"A"}""")))),
            chats = mapOf(chat to LogState(decoded.rows.associateBy { it.key })),
            runtime = if (active) json("""{"activeTurns":[{"botId":"a","turnId":"turn"}]}""") else null,
        ).home().bots.single().objects("messages").mapNotNull(Message::from)
    }
}