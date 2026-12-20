package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardKindsTest {
    private fun card(text: String) = WireJson.parseToJsonElement(text).jsonObject

    @Test fun plainQuestionAndPermission() {
        assertEquals(CardKind.Question, CardKind.of(card("""{"title":"Pick","subtitle":"","options":["A","B"]}""")))
        assertEquals(CardKind.Permission, CardKind.of(card("""{"title":"Run","subtitle":"","options":["Allow","Deny"],"tool":"Bash"}""")))
    }

    @Test fun purchaseWinsOverSend() {
        val facts = CardFacts.of(card("""{"title":"Buy","subtitle":"","options":[],"outboundRequest":{"tool":"t","app":"Shop","purchase":true,"calls":[{"app":"Shop","label":"Order 2 tickets"}]}}"""))
        assertEquals(CardKind.Purchase, facts.kind)
        assertEquals(listOf("Order 2 tickets"), facts.lines)
        assertTrue(facts.warnings.isNotEmpty())
    }

    @Test fun skillCarriesPreviewAndWarnings() {
        val facts = CardFacts.of(card("""{"title":"t","subtitle":"","options":[],"requestId":"r1","skillRequest":{"action":"create","name":"deploy","gist":"How to deploy","warnings":["Runs shell"],"preview":"# deploy"}}"""))
        assertEquals(CardKind.Skill, facts.kind)
        assertEquals("Create · deploy", facts.lines.first())
        assertEquals("# deploy", facts.preview)
        assertEquals(listOf("Runs shell"), facts.warnings)
        assertFalse(facts.undoable)
    }

    @Test fun autoAppliedReviewSkillIsUndoable() {
        val facts = CardFacts.of(card("""{"title":"t","subtitle":"","options":[],"requestId":"r1","answered":"allow","autoApplied":true,"skillRequest":{"action":"update","name":"x","gist":"","warnings":[],"learnedBy":"review"}}"""))
        assertTrue(facts.autoApplied); assertTrue(facts.undoable); assertFalse(facts.undone)
    }

    @Test fun heldCardIsNotAReceipt() {
        val facts = CardFacts.of(card("""{"title":"t","subtitle":"","options":[],"answered":"allow","autoApplied":true,"held":"guard"}"""))
        assertFalse(facts.autoApplied)
        assertEquals(listOf("guard"), facts.warnings)
    }

    @Test fun modelAndMcpLines() {
        val model = CardFacts.of(card("""{"title":"t","subtitle":"","options":[],"modelRequest":{"targetName":"Scout","reason":"Faster","selection":{"instanceId":"i","model":"fast-1","effort":"low"},"before":{"instanceId":"i","model":"big-2"}}}"""))
        assertEquals("Scout: big-2 → fast-1 (low)", model.lines[0])
        val mcp = CardFacts.of(card("""{"title":"t","subtitle":"","options":[],"mcpRequest":{"action":"enable","name":"github","result":{"state":"applied","text":"Added github"}}}"""))
        assertEquals("Add · github", mcp.lines[0]); assertEquals("Added github", mcp.result)
    }
}
