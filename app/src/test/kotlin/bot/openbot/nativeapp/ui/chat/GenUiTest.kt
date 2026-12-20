package bot.openbot.nativeapp.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiTest {
    @Test fun expressSupportsNestedForwardReferencesAndRejectsCycles() {
        val source = """root = Card(child=Column([title,Divider(),Row([Text("A"),Text("B")])]))
            title = Text("Header")"""
        val result = GenUi.shape(listOf(Block.Code("a2ui-express", source))).single() as Gen.Express
        assertEquals("Header", result.root.children.single().children.first().text)
        for (bad in listOf("root = Card(root)", "root = Button(", "root = Link(url)", "root = unknown")) {
            assertTrue(GenUi.shape(listOf(Block.Code("a2ui", bad))).single() is Gen.Plain)
        }
    }

    private fun shape(md: String) = GenUi.shape(Markdown.blocks(md))

    @Test fun taskListBecomesTimeline() {
        val gens = shape("- [x] Clone repo\n- [x] Install\n- [ ] Run tests")
        val steps = gens.single() as Gen.Steps
        assertEquals(listOf(true, true, false), steps.steps.map { it.done })
    }

    @Test fun singleTaskStaysPlain() {
        assertTrue(shape("- [ ] Only one").single() is Gen.Plain)
    }

    @Test fun comparisonTable() {
        val gens = shape("| | Pixel | iPhone |\n|---|---|---|\n| Price | 799 | 899 |\n| Battery | 24h | 22h |")
        val compare = gens.single() as Gen.Compare
        assertEquals(3, compare.header.size)
        assertEquals(listOf("Price", "799", "899"), compare.rows[0])
    }

    @Test fun twoColumnTableIsNotAComparison() {
        assertTrue(shape("| a | b |\n|---|---|\n| 1 | 2 |\n| 3 | 4 |").single() is Gen.Plain)
    }

    @Test fun factsCard() {
        val gens = shape("- **Status:** open\n- **Owner:** Rook\n- **Due:** Friday")
        assertEquals(listOf("Status" to "open", "Owner" to "Rook", "Due" to "Friday"), (gens.single() as Gen.Facts).facts)
    }

    @Test fun diffCountsAndFile() {
        val diff = shape("```diff\n--- a/x.kt\n+++ b/x.kt\n@@ -1,2 +1,2 @@\n-old\n+new\n+more\n same\n```").single() as Gen.Diff
        assertEquals("x.kt", diff.file)
        assertEquals(2, diff.added)
        assertEquals(1, diff.removed)
    }

    @Test fun longCodeFolds() {
        val code = (1..30).joinToString("\n") { "line $it" }
        val gen = shape("```kotlin\n$code\n```").single() as Gen.LongCode
        assertEquals(30, gen.lineCount)
    }

    @Test fun partialTableFallsBackToMarkdown() {
        // A table still streaming with one row is not yet a comparison.
        assertTrue(shape("| | A | B |\n|---|---|---|\n| Price | 1 | 2 |").single() is Gen.Plain)
    }

    @Test fun chipsFromClosingOffer() {
        val blocks = Markdown.blocks("Done.\n\nWould you like me to:\n\n- Open a PR\n- Run the tests again")
        assertEquals(listOf("Open a PR", "Run the tests again"), GenUi.chips(blocks))
    }

    @Test fun noChipsForAPlainList() {
        assertTrue(GenUi.chips(Markdown.blocks("Here are the files.\n\n- a.kt\n- b.kt")).isEmpty())
        assertTrue(GenUi.chips(Markdown.blocks("Pick one:\n\n- see https://x.y\n- b")).isEmpty())
    }
}
