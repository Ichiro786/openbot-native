package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ComputerHelpTest {
    @Test fun frameCarriesTheAsk() {
        val frame = Frame.parse(Json.parseToJsonElement("""{"kind":"computer-control","botId":"b","held":false,"helpReason":"Sign in to GitHub","help":{"botId":"b","threadId":"t","messageId":"m","site":"github.com","place":"browser"}}""").jsonObject)
        frame as Frame.ComputerControl
        assertEquals("b", frame.botId)
        assertTrue(frame.state.needsYou)
        assertEquals("m", frame.state.help!!.messageId)
        assertTrue(frame.state.help!!.inBrowser)
        assertEquals("Rook needs you to sign in to github.com", helpLine("Rook", frame.state.help, frame.state.helpReason))
    }

    @Test fun heldIsNotAnAsk() {
        val state = ComputerControlState.from(Json.parseToJsonElement("""{"held":true,"helpReason":null}""").jsonObject)
        assertFalse(state.needsYou)
        assertTrue(state.held)
    }

    @Test fun snapshotMap() {
        val all = ComputerControlState.parseAll(Json.parseToJsonElement("""{"a":{"held":false,"helpReason":"Pass the check","help":{"botId":"a","threadId":"t","messageId":"m","site":"x.com","place":"vm","check":true}}}""").jsonObject)
        assertEquals("Rook needs you to pass a check on x.com", helpLine("Rook", all["a"]!!.help, null))
        assertFalse(all["a"]!!.help!!.inBrowser)
    }
}
