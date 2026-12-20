package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WidgetPressTest {
    @Test fun otherStaysInItsFormAndClearsOnReselection() {
        val typed = mapOf("size" to " custom ")
        val edits = mapOf("size" to "")
        assertEquals(JsonPrimitive("custom"), WidgetPress.other(root, "pick", edits, typed)?.get("size"))
        assertNull(WidgetPress.other(root, "go", edits, typed))
        assertNull(WidgetPress.other(root, "cancel", edits, typed))
        assertNull(WidgetPress.other(root, "pick", mapOf("size" to "s"), typed))
    }

    private val root = Json.parseToJsonElement("""
        {"type":"Card","id":"root","children":[
          {"type":"Form","id":"f1","onSubmitAction":{"type":"submit"},"children":[
            {"type":"Input","id":"i","name":"city"},
            {"type":"Checkbox","id":"c","name":"remind","label":"Remind me"},
            {"type":"Button","id":"go","label":"Go","submit":true}
          ]},
          {"type":"Form","id":"f2","onSubmitAction":{"type":"submit"},"children":[
            {"type":"Select","id":"s","name":"size","allowOther":true,"options":[{"label":"S","value":"s"}]},
            {"type":"Button","id":"pick","label":"Pick","submit":true}
          ]},
          {"type":"ListView","id":"lv","children":[{"type":"ListViewItem","id":"li","onClickAction":{"type":"x"},"children":[{"type":"Text","id":"t","value":"Charts and table"}]}]}
        ]}
    """).jsonObject

    @Test fun onlyTheFormOfThePressedButtonIsSent() {
        val edited = mapOf("city" to "Pune", "remind" to "true", "size" to "s")
        val sent = WidgetPress.values(root, "go", edited)!!
        assertEquals(setOf("city", "remind"), sent.keys)
        assertEquals(JsonPrimitive(true), sent["remind"], "a toggle is a boolean, not the text \"true\"")
        assertEquals(JsonPrimitive("Pune"), sent["city"])
        assertEquals(setOf("size"), WidgetPress.values(root, "pick", edited)!!.keys)
    }

    @Test fun confirmCollectsTheWholeWidgetAndCancelNothing() {
        assertEquals(setOf("city", "remind", "size"), WidgetPress.values(root, "confirm", mapOf("city" to "a", "remind" to "false", "size" to "s"))!!.keys)
        assertNull(WidgetPress.values(root, "cancel", mapOf("city" to "a")))
        assertNull(WidgetPress.values(root, "go", emptyMap()))
    }

    @Test fun listItemIsPressedAsItsText() {
        assertEquals("Charts and table", WidgetPress.firstText(WidgetPress.path(root, "li")!!.last()))
    }
}
