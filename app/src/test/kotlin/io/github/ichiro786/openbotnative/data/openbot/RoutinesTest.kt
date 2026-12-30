package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class RoutinesTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val calls = mutableListOf<JsonObject>()
    private val owner = RoutineOwner("agent", "a")

    private suspend fun editors(offered: Set<String> = setOf("routine-models-v1", "routine-end-times-v1", "routine-failure-holds-v1"), answers: Map<String, String>) =
        Editors.open(OpenBotRpc { _, payload, _ ->
            val path = payload.jsonObject.text("path").orEmpty()
            if (path != "/v1/me") calls += payload.jsonObject
            buildJsonObject {
                put("status", 200)
                put("body", Json.parseToJsonElement(if (path == "/v1/me") """{"role":"owner","disabled":false}""" else answers.getValue(path)))
            }
        }, offered, emptySet())

    @Test fun everyScheduleHasWords() {
        val texts = mapOf(
            """{"kind":"hourly","minute":5}""" to "Every hour at :05",
            """{"kind":"weekdays","time":"08:30"}""" to "Monday to Friday at 08:30",
            """{"kind":"weekly","weekday":0,"time":"08:30"}""" to "Every Sunday at 08:30",
            """{"kind":"monthly","day":31,"time":"08:30"}""" to "Day 31 of every month at 08:30",
            """{"kind":"interval","amount":1,"unit":"hours","anchorAt":"2026-12-21T09:00:00Z"}""" to "Every hour",
            """{"kind":"custom","expression":"0 9 * * *"}""" to "Cron: 0 9 * * *",
            """{"kind":"once","date":"2027-01-05","time":"08:30"}""" to "Once on Jan 5, 2027 at 08:30",
            """{"kind":"advanced","months":[1,2],"days":{"kind":"days-of-week","days":[1,3]},"time":{"kind":"at-time","time":"10:00"}}""" to "Monday, Wednesday at 10:00 in months 1, 2",
        )
        for ((schedule, text) in texts) assertEquals(text, json(schedule).scheduleText(Locale.US))
        for (bad in listOf("""{"kind":"weekly","weekday":7,"time":"08:30"}""", """{"kind":"interval","amount":2,"unit":"minutes","anchorAt":"2026-12-21T09:00:00Z"}""",
            """{"kind":"daily","time":"24:00"}""", """{"kind":"monthly","day":null,"time":"08:00"}"""))
            assertFalse(bad, json(bad).validSchedule())
    }

    private val listed = """{"id":"r","agentId":"a","name":"Check","instruction":"Look","active":true,"timezone":"UTC","createdAt":"","updatedAt":"",
        "trigger":{"id":"t","routineId":"r","schedule":{"kind":"daily","time":"09:00"},"nextRunAt":"2027-01-01T09:00:00Z"}}"""
    private val hook = """{"id":"h","owner":{"kind":"agent","id":"a"},"name":"Hook","instruction":"Do","active":false,"timezone":"UTC","createdAt":"","updatedAt":"",
        "trigger":{"kind":"webhook","url":"https://example.org/hook","eventType":"push","filters":[{"pointer":"/ref","value":"main"}]}}"""

    @Test fun rowsJoinWhatTheHostKeepsApart() = runTest {
        val api = editors(answers = mapOf(
            "/v1/agents/a/routines" to "[$listed]", "/v1/routines-once/list" to """{"routines":[]}""",
            "/v1/admin/routine-recovery/routines/list" to "[$hook]",
            "/v1/routine-models" to """{"routines":[{"routineId":"r","model":{"provider":"codex","model":"gpt-5"}}]}""",
            "/v1/routine-end-times" to """{"routines":[{"routineId":"r","endsAt":"2027-02-01T00:00:00Z"}]}""",
            "/v1/routine-run-places" to """{"routines":[{"routineId":"r","runIn":"thread"}]}""",
            "/v1/routine-failure-holds" to """{"routines":[{"routineId":"r","state":"paused","kind":"sign-in","failures":4,"nextAt":null}]}""",
            "/v1/routine-pause-reasons" to """{"routines":[]}"""))
        val rows = api.routineRows(owner)
        val daily = rows.first()
        assertEquals("gpt-5", daily.draft.model?.model)
        assertEquals("Paused after 4 failures, because the model needs a new sign-in", daily.hold?.words())
        assertTrue(daily.draft.inThread == true && daily.next!! > 0 && daily.draft.endsAt != null)
        assertEquals("main", rows.last().draft.webhook!!.filters.single().jsonObject.text("value"))
    }

    @Test fun savingAWebhookReturnsItsSecretOnce() = runTest {
        val api = editors(answers = mapOf("/v1/admin/routine-recovery/routines/save" to """{"routine":$hook,"secret":"s3cret","urlToken":"tok"}"""))
        val (id, secret) = api.saveRoutine(owner, null, RoutineDraft("Hook", "Do", webhook = Webhook(null, " push ", JsonArray(emptyList()))))
        assertEquals("h", id)
        assertEquals("s3cret", secret?.secret)
        assertEquals(json("""{"kind":"webhook","eventType":"push","filters":[]}"""), calls.single().record("body").record("trigger"))
    }

    @Test fun onlyChangedPartsAreSavedBesideTheRoutine() = runTest {
        val api = editors(answers = mapOf("/v1/admin/routine-recovery/routines/save" to """{"routine":$listed,"secret":null}""", "/v1/routine-models/set" to """{"model":null}"""))
        val draft = RoutineDraft("Check", "Look", schedule = json("""{"kind":"weekly","weekday":1,"time":"09:00"}"""), model = ModelChoice("codex", "gpt-5"), catchUp = true)
        api.saveRoutine(owner, RoutineRow("r", draft, null), draft.copy(model = null))
        assertEquals(listOf("/v1/admin/routine-recovery/routines/save", "/v1/routine-models/set"), calls.map { it.text("path") })
        assertEquals("run-once", calls.first().record("body").text("missedPolicy"))
        assertEquals(JsonNull, calls.last().record("body")["model"])
    }

    @Test fun aOneTimeRoutineCanBecomeAWeeklyOne() = runTest {
        val api = editors(answers = mapOf("/v1/routines-once/update" to """{"routine":$listed}"""))
        val once = RoutineRow("r", RoutineDraft("Check", "Look", schedule = schedule("09:00", "2027-01-05")), null)
        api.saveRoutine(owner, once, once.draft.copy(schedule = json("""{"kind":"weekly","weekday":1,"time":"09:00"}""")))
        assertEquals("weekly", calls.single().record("body").record("schedule").text("kind"))
        // Before routines-once-timezone-v1 the host keeps its own zone on update, so none is sent.
        assertNull(calls.single().record("body")["timezone"])
    }

    @Test fun calendarTimesAreGaps() {
        val entries = json("""{"routines":[{"id":"r","name":"Check","owner":{"kind":"agent","agentId":"a"}}],
            "history":[{"routineId":"r","ids":["1","2"],"times":[1000,500],"statuses":["succeeded","failed"]}],"scheduled":[{"routineId":"r","times":[9000]}]}""").calendarEntries(mapOf("a" to "Nova"))
        assertEquals(listOf(1000L, 1500L, 9000L), entries.map { it.at })
        assertEquals(listOf("succeeded", "failed", null), entries.map { it.status })
        assertEquals("Nova", entries.first().owner)
    }

    @Test fun aHostWithZonesMovesAOneTimeRoutine() = runTest {
        val api = editors(setOf("routines-once-timezone-v1"), mapOf("/v1/routines-once/update" to """{"routine":$listed}"""))
        val once = RoutineRow("r", RoutineDraft("Check", "Look", schedule = schedule("09:00", "2027-01-05")), null)
        api.saveRoutine(owner, once, once.draft.copy(zone = "Asia/Kolkata"))
        assertEquals("Asia/Kolkata", calls.single().record("body").text("timezone"))
    }
}
