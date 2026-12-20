package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Snapshot
import bot.openbot.nativeapp.protocol.WireJson
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Measures, on the JVM, the work a chat open does on the main thread before its first frame: reading the kept workspace,
 * building its transcript timeline, and parsing each visible reply's markdown into generative blocks. JVM numbers are not
 * a phone's, but the cold/warm ratio shows what a first use costs. Run with `-Pchatcost` to print the table:
 * `./gradlew :app:testDebugUnitTest --tests '*ChatOpenCostTest' -Pchatcost`.
 */
class ChatOpenCostTest {
    companion object {
        val REPLY = """
            Here's what I found in the repo:

            ## Summary
            - [x] Parsed the **config** and the `routes`
            - [x] Checked [the docs](https://example.com/docs)
            - [ ] Run the *migration*

            | Option | Speed | Size |
            |---|---|---|
            | A | fast | 13 MB |
            | B | slow | 9 MB |

            ```kotlin
            fun main() {
                println("hello")
            }
            ```

            **Cost:** about 2 hours
            **Risk:** low
            **Owner:** you

            Would you like me to:
            1. Open a PR
            2. Write tests
        """.trimIndent()

        /** A workspace like a busy person's: [bots] bots with [messages] messages each, as `/api/bots?messages=40` answers. */
        fun workspaceJson(bots: Int, messages: Int): String = buildString {
            append("""{"bots":[""")
            repeat(bots) { b ->
                if (b > 0) append(',')
                append("""{"id":"bot$b","name":"Bot $b","color":"blue","threadId":"t$b","tasks":[{"threadId":"t$b","title":"Work","updatedAt":$b}],"messages":[""")
                repeat(messages) { m ->
                    if (m > 0) append(',')
                    val role = if (m % 2 == 0) "user" else "bot"
                    val text = if (role == "user") "Can you check item $m?" else REPLY
                    append("""{"id":"m$b-$m","role":"$role","kind":"text","at":${1_700_000_000_000L + m * 60_000L},"text":${WireJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(text))}}""")
                }
                append("]}")
            }
            append("""],"groups":[],"sections":[]}""")
        }

        private fun nanos(block: () -> Unit): Long { val t = System.nanoTime(); block(); return System.nanoTime() - t }

        /** First call (class loading, regex compilation, cold code) and the median of later calls, in microseconds. */
        fun measure(block: () -> Unit): Pair<Long, Long> {
            val cold = nanos(block) / 1000
            repeat(30) { block() }
            val warm = List(51) { nanos(block) }.sorted()[25] / 1000
            return cold to warm
        }
    }

    @Test fun chatOpenWorkIsMeasuredAndCorrect() {
        val json = workspaceJson(bots = 20, messages = 40)
        // One live `bot` frame (Workspace.apply Frame.BotChanged): a bot with its 40 messages, as the workspace sends it.
        val botJson = WireJson.parseToJsonElement(json).jsonObject["bots"]!!.jsonArray[0].jsonObject
        val botFrame = measure { bot.openbot.nativeapp.protocol.Bot.from(botJson, null) }
        var snapshot: Snapshot? = null
        val parse = measure { snapshot = Snapshot.from(WireJson.parseToJsonElement(json).jsonObject) }
        val bot = snapshot!!.bots.first()
        assertEquals(20, snapshot!!.bots.size)
        assertEquals(40, bot.messages!!.size)

        val timeline = measure { timeline(bot.messages!!) }
        // The first frame of a chat composes about one screen of rows: count the replies among the newest 8 messages.
        val visible = bot.messages!!.takeLast(8).filter { !it.isUser }
        val replies = measure { visible.forEach { GenUi.shape(Markdown.blocks(it.text)) } }
        val one = measure { GenUi.shape(Markdown.blocks(REPLY)) }
        assertTrue(GenUi.shape(Markdown.blocks(REPLY)).isNotEmpty())

        // After the background prewarm, a chat open finds the timeline (same list instance) and the reply shapes cached.
        ChatWarmup.clear()
        kotlinx.coroutines.runBlocking { ChatWarmup.prewarm(WorkspaceState(loaded = true, bots = snapshot!!.bots)) }
        assertTrue(ChatWarmup.cachedReplies > 0)
        val warmedTimeline = measure { ChatWarmup.timeline(bot.messages!!) }
        val warmedReplies = measure { visible.forEach { ChatWarmup.shape(it.text) } }
        assertTrue(ChatWarmup.timeline(bot.messages!!) === ChatWarmup.timeline(bot.messages!!))

        if (System.getProperty("chatcost") != null) {
            println("CHATCOST after prewarm: timeline ${warmedTimeline.first} us (first lookup), replies ${warmedReplies.first} us (first lookup)")
            println("CHATCOST one bot frame (Bot.from, 40 msgs): cold ${botFrame.first} us, warm ${botFrame.second} us")
            println("CHATCOST json=${json.length / 1024}KB")
            println("CHATCOST snapshot parse (20 bots x 40 msgs): cold ${parse.first} us, warm ${parse.second} us")
            println("CHATCOST timeline (40 msgs): cold ${timeline.first} us, warm ${timeline.second} us")
            println("CHATCOST markdown+genui for ${visible.size} visible replies: cold ${replies.first} us, warm ${replies.second} us")
            println("CHATCOST markdown+genui one reply: cold ${one.first} us, warm ${one.second} us")
        }
    }
}
