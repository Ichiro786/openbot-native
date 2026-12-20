package bot.openbot.nativeapp.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test fun streamingReusesClosedBlocksAndHandlesRewrites() {
        val stream = Markdown.Stream()
        val reply = "Intro\n\n~~~kt\nfirst\n\nsecond\n~~~\n\n- [x] a\n\n- [ ] b\n\nend"
        val intro = stream.render("Intro\n\n").first()
        for (length in 7..reply.length) {
            val text = reply.take(length)
            val cut = Markdown.settled(text)
            val actual = stream.render(text)
            assertTrue((intro as Gen.Plain).block === (actual.first() as Gen.Plain).block)
            assertEquals(GenUi.shape(Markdown.blocks(text.take(cut))) +
                Markdown.blocks(text.drop(cut)).map { Gen.Plain(it) }, actual)
        }
        for (text in listOf("Intro\ncontinued", "Aa\n\ntail", "BB\n\ntail", "")) {
            assertEquals(GenUi.shape(Markdown.blocks(text)), stream.render(text))
        }
    }

    @Test
    fun blocksCoverHeadingsListsCodeQuotesTablesAndRules() {
        val source = """
            # Title
            Some *text* here
            that wraps.

            - one
              continued
            - [x] done
            2. second

            ```kotlin
            val a = 1
            ```
            > quoted
            ---
            | a | b |
            |---|---|
            | 1 | 2 |
        """.trimIndent()
        val blocks = Markdown.blocks(source)
        assertEquals(
            listOf(
                Block.Heading(1, "Title"),
                Block.Paragraph("Some *text* here\nthat wraps."),
                Block.Item(false, 0, 0, null, "one continued"),
                Block.Item(false, 0, 0, true, "done"),
                Block.Item(true, 2, 0, null, "second"),
                Block.Code("kotlin", "val a = 1"),
                Block.Quote("quoted"),
                Block.Rule,
                Block.Table(listOf("a", "b"), listOf(listOf("1", "2"))),
            ),
            blocks,
        )
    }

    @Test
    fun unclosedFenceRunsToTheEnd() {
        assertEquals(listOf(Block.Code("", "a\nb")), Markdown.blocks("```\na\nb"))
    }

    @Test
    fun spansHandleEmphasisCodeAndLinks() {
        val spans = Markdown.spans("**bold** and _it_ with `code` see [docs](https://dusk.bot) or https://example.com/x.")
        assertEquals(Span.Text("bold", bold = true), spans[0])
        assertEquals(Span.Text("it", italic = true), spans[2])
        assertEquals(Span.Code("code"), spans[4])
        assertEquals(Span.Link("docs", "https://dusk.bot"), spans[6])
        assertEquals(Span.Link("https://example.com/x", "https://example.com/x"), spans[8])
        assertEquals(Span.Text("."), spans[9])
    }

    @Test
    fun snakeCaseAndUnsafeLinksStayText() {
        assertEquals(listOf(Span.Text("snake_case_name")), Markdown.spans("snake_case_name"))
        val spans = Markdown.spans("[x](javascript:alert(1))")
        assertTrue(spans.none { it is Span.Link })
    }

    @Test
    fun escapesAreLiteral() {
        assertEquals(listOf(Span.Text("*not italic*")), Markdown.spans("\\*not italic\\*"))
    }

    @Test
    fun highlighterKeepsEveryCharacter() {
        val code = "fun main() { // hi\n  val s = \"x\" + 42\n}"
        val tokens = Highlight.tokens(code)
        assertEquals(code, tokens.joinToString("") { it.second })
        assertTrue(tokens.contains(Token.Keyword to "fun"))
        assertTrue(tokens.contains(Token.Comment to "// hi"))
        assertTrue(tokens.contains(Token.Text to "\"x\""))
        assertTrue(tokens.contains(Token.Number to "42"))
    }

    @Test
    fun aReplyParsedInTwoAtItsSettledPointGivesTheSameBlocksAtEveryLength() {
        val reply = listOf(
            "Here is the plan.", "", "1. first", "2. second", "", "```kotlin", "val a = 1", "", "val b = 2", "```", "",
            "> quoted", "> more", "", "| a | b |", "|---|---|", "| 1 | 2 |", "", "- [x] done", "  carried on", "", "~~~", "", "~~~", "", "Done.",
        ).joinToString("\n")
        for (length in 0..reply.length) {
            val text = reply.substring(0, length)
            val cut = Markdown.settled(text)
            assertEquals("at $length", Markdown.blocks(text), Markdown.blocks(text.substring(0, cut)) + Markdown.blocks(text.substring(cut)))
        }
    }

    @Test
    fun aBlankLineInsideAnOpenFenceIsNotSettled() {
        val text = "Intro\n\n```\ncode\n\nmore"
        assertEquals("Intro\n".length, Markdown.settled(text))
    }
}
