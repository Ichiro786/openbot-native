package bot.openbot.nativeapp.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class TableCopyTest {
    private val table = Block.Table(listOf("Name", "Note"), listOf(listOf("**Ada**", "Says \"hi\", twice"), listOf("[Site](https://a.b/c)", "a|b"), listOf("only one")))

    @Test fun `markdown keeps the marks and the shape`() = assertEquals(
        "| Name | Note |\n| --- | --- |\n| **Ada** | Says \"hi\", twice |\n| [Site](https://a.b/c) | a\\|b |\n| only one |  |", tableMarkdown(table))

    @Test fun `a spreadsheet gets the words only`() = assertEquals("Name,Note\nAda,\"Says \"\"hi\"\", twice\"\nSite,a|b\nonly one", tableCsv(table))

    @Test fun `stars and underscores that are not marks stay`() = assertEquals("2 * 3 * 4,snake_case_name", tableCsv(Block.Table(listOf("2 * 3 * 4", "snake_case_name"), emptyList())))
}
