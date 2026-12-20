package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderFastTest {
    @Test fun providerParsesEditableFields() {
        val o = WireJson.parseToJsonElement(
            """{"instanceId":"claude-work","displayName":"Work","driverKind":"claudeAgent","access":"subscription",
            "snapshot":{"state":"available","version":"2.0","update":{"title":"2.1"}},
            "cli":"/opt/claude","cliDefault":"claude","claudeAccount":{"configDir":"~/.claude-work"},
            "models":{"options":[{"id":"a"}]}}""").jsonObject
        val p = requireNotNull(Provider.from(o))
        assertTrue(p.isClaude); assertEquals("/opt/claude", p.cli)
        assertEquals("~/.claude-work", p.configDir); assertEquals("2.1", p.update)
        assertFalse(p.toolsEditable)
    }

    @Test fun providerEditJsonOnlyChangedFields() {
        val json = ProviderEdit(displayName = "Work 2", tools = false, clearReplyWait = true).toJson()
        assertEquals("Work 2", json.str("displayName"))
        assertEquals(false, json.bool("tools"))
        assertTrue(json["replyWaitMinutes"] is kotlinx.serialization.json.JsonNull)
        assertNull(json["cli"])
        assertTrue(ProviderEdit().empty)
    }

    @Test fun fastRankingPrefersSameFamily() {
        val models = listOf(
            ModelOption("gpt-5", "GPT-5", "openai"),
            ModelOption("other-mini", "Other Mini", "openai"),
            ModelOption("gpt-5-mini", "GPT-5 Mini", "openai"),
            ModelOption("gpt-5-nano", "GPT-5 Nano", "openai"),
        )
        val inst = Instance("t", "T", "codex", true, null, "gpt-5", models, emptyList())
        val fast = ModelCatalog.toggleFast(inst, ModelSelection("t", "gpt-5", effort = "high"))
        assertEquals("gpt-5-mini", fast?.model)
        // Unsupported effort is dropped for the fast target.
        assertNull(fast?.effort)
    }

    @Test fun fastDisabledReasonSpecific() {
        val models = listOf(ModelOption("full", "Full", "p"))
        val inst = Instance("t", "T", "x", true, null, "full", models, emptyList())
        assertEquals("No fast model from p",
            ModelCatalog.fastDisabledReason(inst, ModelSelection("t", "full")))
        assertNotNull(ModelCatalog.fastDisabledReason(null, ModelSelection()))
        val custom = Instance("t", "T", "x", true, null, "c",
            listOf(ModelOption("c", "C", "p", custom = true)), emptyList())
        assertEquals("Custom models have no fast alternative",
            ModelCatalog.fastDisabledReason(custom, ModelSelection("t", "c")))
    }
}
