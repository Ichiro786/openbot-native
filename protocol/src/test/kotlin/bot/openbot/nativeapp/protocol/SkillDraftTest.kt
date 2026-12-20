package bot.openbot.nativeapp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkillDraftTest {
    @Test fun slugs() {
        assertEquals("weekly-sales-report", SkillDraft.slug("  Weekly Sales: Report! "))
        assertEquals("", SkillDraft.slug("!!!"))
        assertTrue(SkillDraft.slug("a".repeat(100)).length <= SkillDraft.NAME_MAX)
    }

    @Test fun markdownHasOneLineFrontmatter() {
        val md = SkillDraft.markdown("deploy", "Use when\nshipping   the app", "  1. Build\n2. Ship  ")
        assertEquals("---\nname: deploy\ndescription: Use when shipping the app\n---\n\n1. Build\n2. Ship\n", md)
    }

    @Test fun problems() {
        assertNotNull(SkillDraft.problem("Bad Name", "d", "b"))
        assertNotNull(SkillDraft.problem("ok", " ", "b"))
        assertNotNull(SkillDraft.problem("ok", "d", " "))
        assertNull(SkillDraft.problem("ok-1", "d", "b"))
    }
}
