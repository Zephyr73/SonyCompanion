package com.sonycompanion.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val apkName: String,
    val apkUrl: String,
)

/**
 * Checks GitHub Releases for newer SonyCompanion APKs and downloads/launches the installer.
 */
object AppUpdater {

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/Zephyr73/SonyCompanion/releases/latest"

    suspend fun checkLatestRelease(): Result<ReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SonyCompanion-Android")
            }
            try {
                val code = conn.responseCode
                if (code == 404) {
                    error("No public GitHub release found (404). Make sure the repository is public and a release is published.")
                }
                if (code !in 200..299) {
                    error("GitHub API returned HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(body)
                val tag = root.optString("tag_name").trim()
                if (tag.isEmpty()) error("Release tag missing")
                val version = tag.removePrefix("v").removePrefix("V")

                val assets = root.optJSONArray("assets") ?: error("No release assets found")
                var apkName: String? = null
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    val url = asset.optString("browser_download_url")
                    if (name.endsWith(".apk", ignoreCase = true) && isTrustedGithubUrl(url)) {
                        apkName = name
                        apkUrl = url
                        break
                    }
                }
                if (apkName == null || apkUrl == null) {
                    error("No APK attached to release $tag")
                }
                ReleaseInfo(
                    tagName = tag,
                    versionName = version,
                    apkName = apkName,
                    apkUrl = apkUrl,
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
        val r = parseSemver(remote)
        val c = parseSemver(current)
        for (i in 0 until 3) {
            if (r[i] != c[i]) return r[i] > c[i]
        }
        return false
    }

    suspend fun downloadAndInstall(
        context: Context,
        release: ReleaseInfo,
        onProgress: (percent: Int?) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean previous cached APKs so cache stays small.
            updatesDir.listFiles()?.forEach { it.delete() }
            val outFile = File(updatesDir, "SonyCompanion-${release.versionName}.apk")

            val conn = openHttpsWithRedirects(release.apkUrl)
            try {
                val total = conn.contentLengthLong
                var downloaded = 0L
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                onProgress(((downloaded * 100) / total).toInt().coerceIn(0, 100))
                            } else {
                                onProgress(null)
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            withContext(Dispatchers.Main) {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    outFile,
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
            }
        }
    }

    private fun openHttpsWithRedirects(startUrl: String, maxHops: Int = 5): HttpsURLConnection {
        var currentUrl = startUrl
        repeat(maxHops) {
            if (!currentUrl.startsWith("https://", ignoreCase = true)) {
                error("Refusing non-HTTPS update URL")
            }
            val conn = (URL(currentUrl).openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "SonyCompanion-Android")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("Redirect without Location header")
                currentUrl = loc
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                error("Download failed with HTTP $code")
            }
        }
        error("Too many redirects while downloading APK")
    }

    private fun isTrustedGithubUrl(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "github.com" || host.endsWith(".githubusercontent.com")
    }

    private fun parseSemver(version: String): IntArray {
        val parts = version.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-')
            .split('.')
        return IntArray(3) { idx ->
            parts.getOrNull(idx)?.toIntOrNull() ?: 0
        }
    }
}
