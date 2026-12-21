package me.rohandacoder.phonewheel.net

import me.rohandacoder.phonewheel.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Parsed phonewheel_update.json (schema_version 1). */
data class UpdateManifest(
    val version: String,
    val commit: String,
    val channel: String,
    val apkName: String,
    val apkSize: Long,
    val apkSha256: String,
)

/**
 * GitHub Releases update client. The manifest lives next to the release
 * assets ("latest" download URL); the Android asset entry is downloaded,
 * SHA-256-verified, and handed to the system installer by the caller.
 * All functions throw [IOException] on network/HTTP problems.
 */
object UpdateClient {
    const val MANIFEST_URL: String = BuildConfig.UPDATE_MANIFEST_URL
    private const val RELEASES_LATEST_BASE =
        "https://github.com/RohanDaCoder/PhoneWheel/releases/latest/download/"

    fun fetchManifest(url: String = MANIFEST_URL): UpdateManifest {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PhoneWheel-Android")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("manifest HTTP $code")
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            return parseManifest(text)
        } finally {
            conn.disconnect()
        }
    }

    fun parseManifest(text: String): UpdateManifest {
        val root = JSONObject(text)
        val schema = root.optInt("schema_version", -1)
        if (schema != 1) throw IOException("unsupported schema_version=$schema")
        val channel = root.optString("channel", "")
        if (channel != "stable") throw IOException("unsupported channel=$channel")
        val android = root.optJSONObject("assets")?.optJSONObject("android")
            ?: throw IOException("manifest has no android asset")
        val name = android.optString("name", "")
        val sha = android.optString("sha256", "")
        if (!name.endsWith(".apk") || name.contains('/') || name.contains('\\')) {
            throw IOException("bad asset name: $name")
        }
        if (!sha.matches(Regex("[0-9a-f]{64}"))) throw IOException("bad sha256 in manifest")
        return UpdateManifest(
            version = root.optString("version", ""),
            commit = root.optString("commit", ""),
            channel = channel,
            apkName = name,
            apkSize = android.optLong("size", -1),
            apkSha256 = sha,
        )
    }

    /** Dot-numeric compare ("1.0" == "1.0.0"); non-numeric suffixes ignored per segment. */
    fun isNewer(available: String, current: String): Boolean {
        val a = segments(available)
        val b = segments(current)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun segments(v: String): List<Int> =
        v.trim().trimStart('v').split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }

    fun apkDownloadUrl(manifest: UpdateManifest): String = RELEASES_LATEST_BASE + manifest.apkName

    /**
     * Downloads the APK to [destDir], verifying size (when known) and
     * SHA-256 against the manifest. [onProgress] receives 0..100.
     * Returns the verified file; throws [IOException] on any mismatch.
     */
    fun downloadApk(manifest: UpdateManifest, destDir: File, onProgress: (Int) -> Unit): File {
        destDir.mkdirs()
        val out = File(destDir, manifest.apkName)
        val conn = (URL(apkDownloadUrl(manifest)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PhoneWheel-Android")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("apk HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: manifest.apkSize
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            conn.inputStream.use { input ->
                FileOutputStream(out).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        fos.write(buf, 0, r)
                        digest.update(buf, 0, r)
                        done += r
                        if (total > 0) onProgress(((done * 100) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
            if (manifest.apkSize > 0 && out.length() != manifest.apkSize) {
                out.delete()
                throw IOException("size mismatch: ${out.length()} != ${manifest.apkSize}")
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(manifest.apkSha256, ignoreCase = true)) {
                out.delete()
                throw IOException("sha256 mismatch")
            }
            onProgress(100)
            return out
        } finally {
            conn.disconnect()
        }
    }
}
