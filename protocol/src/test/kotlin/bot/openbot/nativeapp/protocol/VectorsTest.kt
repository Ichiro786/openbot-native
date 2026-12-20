package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VectorsTest {
    private val v: JsonObject = WireJson.parseToJsonElement(javaClass.getResource("/vectors.json")!!.readText()).jsonObject

    @Test fun lookupIdMatchesTheWebApp() {
        assertEquals(v.str("lookupId"), Links.lookupId(v.str("code")!!))
    }

    @Test fun typedCodeLookupOpens() {
        val payload = assertNotNull(Links.openLookup(v.str("code")!!, v.str("sealedLookup")!!))
        assertEquals("Studio Mac", payload.workspace.name)
        assertEquals("s3cr3t-grant-value", payload.grant.secret)
        assertNull(Links.openLookup("ZZZZZZZZZZZZ", v.str("sealedLookup")!!))
    }

    @Test fun routesMatchSharedValidation() {
        val expected = v.arr("routes")!!
        val payload = assertNotNull(Links.parseMobileLink(v.str("link")!!))
        val ours = WireJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(Route.serializer()), payload.via) as JsonArray
        assertEquals(expected.toString(), ours.toString())
    }

    @Test fun universalLinks() {
        v.obj("universal")!!.forEach { (from, to) -> assertEquals((to as kotlinx.serialization.json.JsonPrimitive).content, Links.appLinkFromUniversal(from)) }
    }

    @Test fun deviceChannelKeyAgreesWithWebCrypto() {
        val x = v.obj("x25519")!!
        assertEquals(x.str("key"), Codec.base64url(Codec.deviceChannelKey(x.str("phonePriv")!!, x.str("agentPub")!!, x.str("channel")!!)))
    }

    @Test fun relayFrameOpens() {
        val f = v.obj("frame")!!
        val sealedAt = WireJson.parseToJsonElement(String(Codec.unseal(Codec.unbase64(f.str("key")!!), "${f.str("channel")}|to-app", f.str("sealed")!!))).jsonObject.long("ts")!!
        val rfc = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
        RelayClock.note(rfc.format(java.time.Instant.ofEpochMilli(sealedAt).atZone(java.time.ZoneOffset.UTC)))
        try { openFrames(f) } finally { RelayClock.note(rfc.format(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC))) }
    }

    @Test fun staleFramesAreRefused() {
        val f = v.obj("frame")!!
        RelayClock.note(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)))
        val sealedAt = WireJson.parseToJsonElement(String(Codec.unseal(Codec.unbase64(f.str("key")!!), "${f.str("channel")}|to-app", f.str("sealed")!!))).jsonObject.long("ts")!!
        org.junit.Assume.assumeTrue(System.currentTimeMillis() - sealedAt > FrameGuard.SKEW_MS)
        assertNull(RelayFrames.open(Codec.unbase64(f.str("key")!!), f.str("channel")!!, "to-app", f.str("sealed")!!, FrameGuard()))
    }

    private fun openFrames(f: JsonObject) {
        val frame = assertNotNull(RelayFrames.open(Codec.unbase64(f.str("key")!!), f.str("channel")!!, "to-app", f.str("sealed")!!, FrameGuard()))
        assertEquals("head", frame.str("t"))
        kotlin.test.assertFails("a frame for the other direction does not open") { RelayFrames.open(Codec.unbase64(f.str("key")!!), f.str("channel")!!, "to-vps", f.str("sealed")!!, FrameGuard()) }
        val guard = FrameGuard()
        assertNotNull(RelayFrames.open(Codec.unbase64(f.str("key")!!), f.str("channel")!!, "to-app", f.str("sealed")!!, guard))
        assertNull(RelayFrames.open(Codec.unbase64(f.str("key")!!), f.str("channel")!!, "to-app", f.str("sealed")!!, guard), "a replayed frame is refused")
    }

    @Test fun hkdfMatches() {
        val h = v.obj("hkdf")!!
        assertEquals(h.str("out"), Codec.base64url(Codec.hkdf(h.str("ikm")!!.toByteArray(), h.str("salt")!!, h.str("info")!!, h.long("length")!!.toInt())))
    }

    @Test fun ownRelayKeysAgree() {
        val a = Codec.createRelaySecrets()
        val b = Codec.createRelaySecrets()
        assertTrue(Codec.deviceChannelKey(a.priv, b.pub, "abcdefgh23").contentEquals(Codec.deviceChannelKey(b.priv, a.pub, "abcdefgh23")))
    }

    @Test fun scannedInputs() {
        assertIs<Scanned.Pair>(Links.readScanned(v.str("link")!!))
        assertEquals(Scanned.Code("AB3DEF7HJK9M"), Links.readScanned("ab3d-ef7h-jk9m"))
        assertEquals(Scanned.Code("AB3DEF7HJK9M", "https://box.example.org"), Links.readScanned("box.example.org AB3DEF7HJK9M"))
        assertEquals(Scanned.Code("AB3DEF7HJK9M", "https://box.example.org"), Links.readScanned("https://box.example.org/pair#code=AB3D-EF7H-JK9M"))
        assertEquals(Scanned.Store, Links.readScanned("https://play.google.com/store/apps/details?id=x"))
        assertNull(Links.readScanned("hello"))
    }
}
