package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** One APK published on this app's GitHub releases, with the checksum file that vouches for it. */
data class AppRelease(
    val version: String,
    val tag: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val sumsUrl: String?,
    val page: String,
    val notes: String,
    val prerelease: Boolean,
)

/**
 * Reads this app's GitHub releases. An APK asset is named `OpenBotNative-<version>-<build type>[-<abi>].apk`; only
 * the build type that is installed can update it (debug and release builds have different package names and signers),
 * and an architecture-specific APK is chosen only when the device supports that ABI.
 */
object Releases {
    const val REPO = "Ichiro786/openbot-native"
    const val API = "https://api.github.com/repos/$REPO/releases?per_page=10"

    private val ApkName = Regex("""^(?:OpenBotNative|openbot-native)-(\d+(?:\.\d+)*(?:-rc\d+)?)-([a-z]+)(?:-(arm64-v8a|armeabi-v7a))?\.apk$""")

    /** The newest published (not draft) release with an APK of [buildType] for one of [abis] (most preferred first). */
    fun newest(releases: JsonArray, buildType: String, abis: List<String> = listOf("arm64-v8a", "armeabi-v7a")): AppRelease? = releases.mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        if (o.bool("draft") == true) return@mapNotNull null
        val assets = o.arr("assets").orEmpty().mapNotNull { it as? JsonObject }
        val candidates = assets.mapNotNull { asset ->
            val name = asset.str("name") ?: return@mapNotNull null
            val match = ApkName.matchEntire(name) ?: return@mapNotNull null
            if (match.groupValues[2] != buildType) return@mapNotNull null
            val abi = match.groupValues[3].ifEmpty { null }
            if (abi != null && abi !in abis) return@mapNotNull null
            Triple(match.groupValues[1], name, asset) to (abi?.let { abis.indexOf(it) } ?: abis.size)
        }
        val apk = candidates.minByOrNull { it.second }?.first ?: return@mapNotNull null
        val url = apk.third.str("browser_download_url") ?: return@mapNotNull null
        AppRelease(
            version = apk.first,
            tag = o.str("tag_name").orEmpty(),
            apkName = apk.second,
            apkUrl = url,
            apkSize = apk.third.long("size") ?: 0L,
            sumsUrl = assets.firstOrNull { it.str("name") == "SHA256SUMS" }?.str("browser_download_url"),
            page = o.str("html_url") ?: "https://github.com/$REPO/releases",
            notes = o.str("body").orEmpty(),
            prerelease = o.bool("prerelease") == true,
        )
    }.maxWithOrNull { a, b -> compare(a.version, b.version) }

    /** Compares dotted versions numerically ("0.10.0" > "0.9.2"). A release candidate comes before its release, and a build type such as "-debug" is ignored. */
    fun compare(a: String, b: String): Int {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        fun candidate(v: String) = Candidate.find(v)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return candidate(a).compareTo(candidate(b))
    }

    private val Candidate = Regex("""-rc(\d+)""")

    /** The SHA-256 that a `sha256sum`-style [sums] file lists for [name], lowercase hex. */
    fun sha256For(sums: String, name: String): String? = sums.lineSequence()
        .map { it.trim().split(Regex("\\s+"), limit = 2) }
        .firstOrNull { it.size == 2 && it[1].removePrefix("*") == name }
        ?.get(0)?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun fetch(http: OkHttpClient, buildType: String, abis: List<String> = listOf("arm64-v8a", "armeabi-v7a")): AppRelease? = withContext(Dispatchers.IO) {
        check(REPO.isNotBlank()) { "Updates are unavailable in this build" }
        val request = Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub answered ${response.code}")
            newest(WireJson.parseToJsonElement(response.body.string()).jsonArray, buildType, abis)
        }
    }

    /**
     * Downloads [release]'s APK to [into], reporting progress 0..1, and checks it against the release's SHA256SUMS.
     * A release without a checksum, or a download that doesn't match it, is refused and deleted.
     */
    suspend fun download(http: OkHttpClient, release: AppRelease, into: File, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val sumsUrl = release.sumsUrl ?: throw IOException("This release has no SHA256SUMS to verify the download")
        val expected = http.newCall(Request.Builder().url(sumsUrl).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Couldn't read SHA256SUMS (${response.code})")
            sha256For(response.body.string(), release.apkName)
        } ?: throw IOException("SHA256SUMS doesn't list ${release.apkName}")
        into.parentFile?.mkdirs()
        http.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download failed (${response.code})")
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: release.apkSize
            body.byteStream().use { input ->
                into.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (sha256(into) != expected) {
            into.delete()
            throw IOException("The download doesn't match its published checksum")
        }
        into
    }
}
