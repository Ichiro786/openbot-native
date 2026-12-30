package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MailTest {
    private val calls = mutableListOf<JsonObject>()
    private fun session(vararg results: String): IntegrationSession {
        val bodies = results.iterator()
        return IntegrationSession(OpenBotRpc { _, payload, _ ->
            calls += payload.jsonObject
            Json.parseToJsonElement("""{"status":200,"body":${bodies.next()}}""")
        }, setOf(MAIL, "email-drafts-v1", "email-suggest-v1", "email-templates-v1"))
    }
    private val account = """{"id":"m","address":"me@home.org","name":"Me","hue":10,"username":"me@home.org","imap":{"host":"imap.home.org","port":993,"security":"tls"},"smtp":{"host":"smtp.home.org","port":465,"security":"tls"},"providerId":null,"savesSent":true,"aliases":["shop@home.org"],"catchAll":false,"state":"ok","errorCode":null}"""
    private val message = """{"ref":{"folderPath":"INBOX","uid":7},"from":{"name":"Ada","address":"ada@x.org"},"to":[{"name":"","address":"shop@home.org"},{"name":"Bo","address":"bo@y.org"}],"cc":[{"name":"","address":"ME@home.org"}],"subject":"Lunch","at":"2026-12-29T10:00:00.000Z","text":"Hi","truncated":false,"unread":true,"starred":false,"outgoing":false,"attachments":[{"name":"a.pdf","size":3,"type":"application/pdf","part":"2"}]}"""

    @Test fun overviewAndThreadAreReadAsTheHostSendsThem() = runTest {
        val peer = session("""{"accounts":[$account],"folders":[{"accountId":"m","path":"INBOX","name":"Inbox","parentPath":null,"role":"inbox","unread":2,"total":9,"selectable":true,"icon":null}],"tags":[],"rules":[{"accountId":"m","address":"ada@x.org","folderPath":"Friends"}]}""", """{"messages":[$message]}""")
        val all = peer.mailOverview()
        assertEquals("inbox", all.folders.single().role)
        assertFalse(all.rules.single().domain)
        val reply = mailReply(all.accounts.single(), peer.mailThread("m", listOf(MailRef("INBOX", 7))), true)
        assertEquals(listOf("ada@x.org"), reply.to)
        // Neither of my own addresses gets a copy, and the answer goes out from the one that was written to.
        assertEquals(listOf("bo@y.org"), reply.cc)
        assertEquals("shop@home.org", reply.from)
        assertEquals("Re: Lunch", reply.subject)
        assertEquals(MailRef("INBOX", 7), reply.replyTo)
    }

    @Test fun sendingNamesOnlyWhatIsSet() = runTest {
        val peer = session("""{"ok":true}""", """{"ok":false,"error":"recipient-refused"}""")
        val draft = MailDraft("m", "me@home.org", listOf("ada@x.org"), emptyList(), emptyList(), "S", "T", null)
        peer.sendMail(draft)
        assertEquals(setOf("accountId", "from", "to", "cc", "subject", "text", "replyTo"), calls.single().record("body").keys)
        val refused = runCatching { peer.sendMail(draft.copy(files = listOf("f"))) }.exceptionOrNull() as MailFailure
        assertEquals("recipient-refused", refused.code)
        assertEquals("f", calls.last().record("body").getValue("attachments").jsonArray.single().jsonPrimitive.content)
    }

    @Test fun aLostAnswerIsNotTreatedAsUnsent() = runTest {
        val peer = IntegrationSession(OpenBotRpc { _, _, _ -> throw java.io.IOException("gone") }, setOf(MAIL))
        val e = runCatching { peer.sendMail(MailDraft("m", "a@b.co", listOf("c@d.co"), emptyList(), emptyList(), "", "", null)) }.exceptionOrNull() as MailFailure
        assertEquals("maybe-sent", e.code)
    }

    @Test fun addressesAndSignatures() {
        assertEquals(listOf("ada@x.org", "bo@y.org"), mailAddresses("Ada <ada@x.org>, bo@y.org; BO@y.org\n"))
        assertTrue(isMailAddress("a.b+c@x.co")); assertFalse(isMailAddress("a b@x.co")); assertFalse(isMailAddress("a@x"))
        val text = signed("Hello", "Me")
        assertEquals("Hello\n\n-- \nMe", text)
        assertEquals("Hello\n\n-- \nWork", resigned(text, "Me", "Work"))
        assertEquals("Hello", resigned(text, "Me", ""))
        assertEquals("Changed", resigned("Changed", "Me", "Work"))
    }
}
