package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleasesTest {
    @Test fun candidateUpgrades043() {
        assertTrue(Releases.compare("0.5.0", "0.4.3") > 0)
        val rc = Releases.newest(list(release("v0.5.0", "openbot-native-0.5.0-release.apk")), "release")
        assertEquals("0.5.0", rc?.version)
        assertTrue(rc?.sumsUrl != null)
    }

    private fun release(tag: String, apk: String, draft: Boolean = false, sums: Boolean = true) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":true,"html_url":"https://example.test/$tag","body":"notes $tag",
         "assets":[{"name":"$apk","size":42,"browser_download_url":"https://example.test/$tag/$apk"}
         ${if (sums) """,{"name":"SHA256SUMS","browser_download_url":"https://example.test/$tag/SHA256SUMS"}""" else ""}]}
    """

    private fun list(vararg items: String) = WireJson.parseToJsonElement("[${items.joinToString(",")}]").jsonArray

    @Test fun picksTheNewestOfTheInstalledBuildType() {
        val releases = list(
            release("v0.0.1", "openbot-native-0.4.3-debug.apk"),
            release("v0.0.3", "openbot-native-0.10.0-release.apk"),
            release("v0.0.2", "openbot-native-0.5.0-debug.apk"),
        )
        val newest = Releases.newest(releases, "debug")!!
        assertEquals("0.5.0", newest.version)
        assertEquals("openbot-native-0.5.0-debug.apk", newest.apkName)
        assertEquals("https://example.test/v0.0.2/SHA256SUMS", newest.sumsUrl)
        assertEquals("0.10.0", Releases.newest(releases, "release")!!.version)
    }

    @Test fun picksTheDeviceArchitecture() {
        val both = list(release("v1.0.0", "openbot-native-1.0.0-release-armeabi-v7a.apk"))
        // A release carrying both architectures: build a two-asset release by hand.
        val json = WireJson.parseToJsonElement("""[{"tag_name":"v1.0.0","draft":false,"prerelease":false,
            "html_url":"https://example.test/v1.0.0","body":"notes","assets":[
            {"name":"openbot-native-1.0.0-release-armeabi-v7a.apk","size":1,"browser_download_url":"https://example.test/v7a"},
            {"name":"openbot-native-1.0.0-release-arm64-v8a.apk","size":2,"browser_download_url":"https://example.test/v8a"},
            {"name":"SHA256SUMS","browser_download_url":"https://example.test/SHA256SUMS"}]}]""").jsonArray
        assertEquals("openbot-native-1.0.0-release-arm64-v8a.apk",
            Releases.newest(json, "release", listOf("arm64-v8a", "armeabi-v7a"))!!.apkName)
        assertEquals("openbot-native-1.0.0-release-armeabi-v7a.apk",
            Releases.newest(json, "release", listOf("armeabi-v7a"))!!.apkName)
        assertEquals("1.0.0", Releases.newest(both, "release", listOf("armeabi-v7a"))!!.version)
    }

    @Test fun skipsDraftsAndForeignAssets() {
        val releases = list(release("v1", "openbot-native-9.0.0-debug.apk", draft = true), release("v2", "other.apk"))
        assertNull(Releases.newest(releases, "debug"))
    }

    @Test fun ordersReleaseCandidates() {
        assertTrue(Releases.compare("1.3.0-rc22", "1.3.0-rc9") > 0)
        assertTrue(Releases.compare("1.3.0", "1.3.0-rc22") > 0)
        assertTrue(Releases.compare("1.3.1-rc1", "1.3.0") > 0)
        assertEquals(0, Releases.compare("1.3.0-rc22", "1.3.0-rc22-debug"))
        val releases = list(release("rc22", "OpenBotNative-1.3.0-rc22-release-arm64-v8a.apk"), release("rc23", "OpenBotNative-1.3.0-rc23-release-arm64-v8a.apk"))
        assertEquals("1.3.0-rc23", Releases.newest(releases, "release")?.version)
    }

    @Test fun comparesVersionsNumerically() {
        assertTrue(Releases.compare("0.10.0", "0.9.9") > 0)
        assertEquals(0, Releases.compare("0.4.3", "0.4.3-debug"))
        assertEquals(0, Releases.compare("1.0", "1.0.0"))
        assertTrue(Releases.compare("0.4.3", "0.4.4") < 0)
    }

    @Test fun readsChecksumLines() {
        val hash = "a".repeat(64)
        val sums = "${"b".repeat(64)}  other.apk\n$hash *openbot-native-0.4.3-debug.apk\n"
        assertEquals(hash, Releases.sha256For(sums, "openbot-native-0.4.3-debug.apk"))
        assertNull(Releases.sha256For(sums, "missing.apk"))
        assertNull(Releases.sha256For("short  x.apk", "x.apk"))
    }
}
