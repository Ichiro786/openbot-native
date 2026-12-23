package bot.openbot.nativeapp.protocol

import org.junit.Test

class PairInputTest {
    private val raw = java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    @Test fun ordinaryTextIsNotAPairingCode() {
        check(Links.readScanned("Buy bread and milk") == null)
        check(Links.readScanned("host ABC-DEFGH-IJKL") == null)
        check(Links.readScanned("host ABCD–EFGH IJKL") == Scanned.Code("ABCDEFGHIJKL", "https://host"))
    }

    @Test fun input() {
        check(Links.insertedText(raw, 2, 6, raw.replaceRange(2, 6, "x")) == "x")
        check(Links.insertedText(raw, 5, 5, raw.removeRange(4, 5)).isEmpty())
        check(Links.insertedText(raw, 4, 4, raw.removeRange(4, 5)).isEmpty())
        check(Links.insertedText(raw, 3, 3, raw.replaceRange(3, 3, raw)) == raw)
        for (separator in listOf("", "-", "–", " ", "\n")) {
            val parsed = Links.readScanned(raw.chunked(4).joinToString(separator))
            check(parsed is Scanned.Code && parsed.code == raw.uppercase() && raw.uppercase() !in parsed.toString())
        }
        val host = "test.trycloudflare.com"
        for (address in listOf(host, "$host/", "https://$host/pair", "$host:443/pair/")) {
            check(Links.serverOrigin(address) == "https://$host")
            check((Links.readScanned("$address $raw") as? Scanned.Code)?.origin == "https://$host")
        }
        for (address in listOf("http://host", "user@host", "bad_host", "host:", "host:0", "host:99999", "host/path", "host?x")) {
            check(Links.serverOrigin(address) == null)
            check(Links.readScanned("$address $raw") == null)
            check(Links.readScanned("https://$address/pair#code=$raw") == null)
        }
        check((Links.readScanned("https://$host/pair#code=$raw") as? Scanned.Code)?.code == raw.uppercase())
        for (bad in listOf("junk", " ".repeat(16384) + raw, "ß" + raw.take(10), "openbot-native://signin",
            "openbot-native://open", "openbot-native://install", "openbot-native://slack", "openbot-native://auth")) {
            val value = Links.readScanned(bad)
            check(value !is Scanned.Code && value !is Scanned.Pair)
        }
    }

    @Test fun payload() {
        val json = """{"v":2,"workspace":{"name":"Test","kind":"mac"},"grant":{"id":"$raw","secret":"$raw","expiresAt":1},"via":[{"kind":"https","url":"https://example.org"}]}"""
        val encoded = Codec.base64url(json.toByteArray())
        for (prefix in listOf("openbot-native://pair?", "https://github.com/Ichiro786/openbot-native#")) {
            val value = Links.readScanned("${prefix}m=$encoded")
            check(value is Scanned.Pair)
            for (one in listOf(value, value.payload, value.payload.grant, Scanned.SignIn("", raw, false), Route.Relay("", "", raw, raw))) {
                check(raw !in one.toString())
            }
        }
        check(Links.parsePayload(WireJson.parseToJsonElement(json.replace("example.org", "example.org:99999"))) == null)
    }
}
