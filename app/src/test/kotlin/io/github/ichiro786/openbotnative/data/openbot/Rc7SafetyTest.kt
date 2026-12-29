package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import bot.openbot.nativeapp.data.openbot.TeamDownload
import bot.openbot.nativeapp.protocol.openbot.TeamFileChunk
import org.junit.Assert.*
import org.junit.Test

class Rc7SafetyTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun protectedValuesCannotReachPromptOrTranscript() {
        for (type in listOf("credential", "payment", "form")) {
            val prompt = obj("""{"requestId":"p","resolution":null,"questions":[
                {"id":"pin","header":"private-value","question":"private-value","isSecret":true}]}""")
            val block = obj("""{"version":1,"spec":{"type":"$type","title":"private-value"}}""")
            val projected = TeamPrompt.project(prompt, block, true, obj("""{"text":"private-value"}"""))!!
            assertFalse(projected.toString().contains("private-value"))
            assertNull(TeamPrompt.from(projected)!!.answer(mapOf("pin" to listOf("private-value"))))
        }
    }

    @Test fun isolatedSurfacesUpdateAndDelete() {
        val state = SurfaceStream()
        val create = obj("""{"createSurface":{"surfaceId":"x","dataModel":{"v":"first"},
            "components":[{"component":"Text","id":"root","text":{"path":"/v"}}]}}""")
        val change = obj("""{"updateDataModel":{"surfaceId":"x","path":"/v","value":"second"}}""")
        assertEquals("first", state.apply(create)?.text("text"))
        assertEquals("second", state.apply(change)?.text("text"))
        assertNull(SurfaceStream().apply(change))
        state.apply(obj("""{"deleteSurface":{"surfaceId":"x"}}"""))
        assertNull(state.apply(change))
    }

    @Test fun permissionReviewRequiresCompleteScope() {
        val request = obj("""{"kind":"permissions","permissions":{"fileSystem":{"read":["/work"],"write":[]},"network":false},"truncated":false}""")
        assertTrue(approvalDetails(request)!!.contains("/work"))
        assertNull(approvalDetails(JsonObject(request - "truncated")))
        assertNull(approvalDetails(JsonObject(request + ("permissions" to JsonNull))))
    }

    @Test fun downloadChecksBindingOffsetsAndDigest() {
        val frame = obj("""{"requestId":"r","transferId":"t","size":3,
            "sha256":"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}""")
        val receiver = TeamDownload("r", 3)
        assertThrows(IllegalArgumentException::class.java) { TeamDownload("s", 3).open(frame) }
        assertThrows(IllegalArgumentException::class.java) { TeamDownload("r", 2).open(frame) }
        receiver.open(frame)
        assertThrows(IllegalArgumentException::class.java) { receiver.append(TeamFileChunk("t", 1, byteArrayOf(1))) }
        assertEquals(3, receiver.append(TeamFileChunk("t", 0, "abc".toByteArray())))
        receiver.finish()
        assertTrue(receiver.complete.isCompleted)
        val corrupt = TeamDownload("r", 3)
        corrupt.open(frame)
        corrupt.append(TeamFileChunk("t", 0, "abd".toByteArray()))
        assertThrows(IllegalArgumentException::class.java) { corrupt.finish() }
    }

    @Test fun previewChangesRefreshRegistration() {
        val state = Registration()
        state.prepare(true)
        val token = "t".repeat(32)
        assertTrue(state.start(token, true))
        state.complete(true)
        assertTrue(state.start(token, true, preview = true))
        state.complete(true)
        assertFalse(state.start(token, true, preview = true))
    }

    @Test fun vaultRequiresExactTrustedSchemaAndValidValues() {
        val fields = """[{"id":"website","kind":"text","isSecret":false},
            {"id":"username","kind":"text","isSecret":false},
            {"id":"password","kind":"text","secret":true,"isSecret":true}]"""
        val block = obj("""{"version":1,"blockId":"b","vault":{"kind":"login"},
            "state":{"status":"pending"},"spec":{"type":"form","fields":$fields}}""")
        val questions = obj("""{"questions":$fields}""").objects("questions")
        assertEquals(VaultForm.LOGIN, vaultForm(block, questions))
        assertNull(vaultForm(JsonObject(block - "vault"), questions))
        assertNull(vaultForm(block, questions.dropLast(1)))
        assertNull(vaultForm(block, questions.map { JsonObject(it - "isSecret") }))
        val data = mapOf("website" to "https://example.com", "password" to "fake")
        assertNull(VaultForm.LOGIN.error(data))
        assertNull(VaultForm.LOGIN.error(data + ("website" to "example.com")))
        assertNotNull(VaultForm.LOGIN.error(data + ("website" to "http://untrusted")))
        assertNotNull(VaultForm.LOGIN.error(data + ("extra" to "field")))
        val card = mapOf("number" to "4242424242424242", "expiry" to "12/99")
        assertNull(VaultForm.CARD.error(card))
        assertNotNull(VaultForm.CARD.error(card + ("number" to "4242424242424241")))
        assertNotNull(VaultForm.CARD.error(card + ("expiry" to "13/00")))
        assertNull(VaultForm.CARD.error(card + ("securityCode" to "123")))
        assertNotNull(VaultForm.CARD.error(card + ("securityCode" to "12")))
    }

    @Test fun oneTimeApprovalNeverExpandsScope() {
        val request = obj("""{"requestId":3,"kind":"permissions","truncated":false,"reason":"Use the Example app: read",
            "permissions":{"network":false,"fileSystem":{"read":[],"write":[]}}}""")
        val card = approvalCard(request, true)!!.record("card")
        assertFalse("scope" in approvalAnswer(card, "Allow once"))
        assertFalse("scope" in approvalAnswer(card, "Deny"))
        assertEquals("request", approvalAnswer(card, REQUEST_ALLOW).text("scope"))
        assertThrows(IllegalArgumentException::class.java) {
            approvalAnswer(approvalCard(request, false)!!.record("card"), REQUEST_ALLOW)
        }
    }

    @Test fun untrustedTemplateNeverRendersPaymentValues() {
        val row = obj("""{"event":{"type":"CUSTOM","name":"a2ui","value":{"createSurface":{"surfaceId":"s",
            "components":[{"id":"root","component":"Payment","value":"private-value"}]}}}}""")
        val card = checkNotNull(SurfaceStream().apply(checkNotNull(row.surfaceEvents())))
        assertEquals("Payment", card.text("component"))
        assertFalse(card.toString().contains("private-value"))
    }

    @Test fun privateSaveOnlyUsesAdminVault() = kotlinx.coroutines.test.runTest {
        val calls = mutableListOf<String>()
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val path = payload.jsonObject.string("path")
            calls.add(path)
            val response = when (path) {
                "/v1/me" -> obj("""{"role":"owner","disabled":false}""")
                "/v1/admin/vault/save" -> obj("""{"status":"ready","items":[
                    {"kind":"login","website":"https://example.com","username":"","hasPassword":true}]}""")
                else -> error("Unexpected endpoint")
            }
            buildJsonObject { put("status", 200); put("body", response) }
        })
        peer.savePrivateItem(VaultForm.LOGIN, mapOf("website" to "https://example.com", "password" to "fake"))
        assertEquals(listOf("/v1/me", "/v1/admin/vault/save"), calls)
    }
}
