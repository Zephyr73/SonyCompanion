package com.sonycompanion.app

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.model.runCatchingCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long = -1L,
    val releaseNotes: String = "",
    val sha256Url: String? = null,
    val releaseUrl: String = "",
)

sealed interface ApkInstallCompatibility {
    data object Compatible : ApkInstallCompatibility

    data class SignatureMismatch(
        val installedCertSha256: String,
        val updateCertSha256: String,
    ) : ApkInstallCompatibility

    data class VersionDowngrade(
        val installedVersionCode: Long,
        val updateVersionCode: Long,
    ) : ApkInstallCompatibility

    data class InvalidPackage(val reason: String) : ApkInstallCompatibility
}

sealed interface UpdateInstallOutcome {
    data object PendingUserConfirmation : UpdateInstallOutcome
    data object Success : UpdateInstallOutcome
    data class Failure(
        val statusCode: Int,
        val message: String,
        val isConflict: Boolean,
    ) : UpdateInstallOutcome
}

/**
 * Checks GitHub Releases for newer SonyCompanion APKs, verifies download integrity and
 * signing compatibility, and installs updates via Android [PackageInstaller].
 */
object AppUpdater {

    private val _installOutcomes = MutableSharedFlow<UpdateInstallOutcome>(extraBufferCapacity = 8)
    val installOutcomes: SharedFlow<UpdateInstallOutcome> = _installOutcomes.asSharedFlow()

    internal fun notifyInstallOutcome(outcome: UpdateInstallOutcome) {
        _installOutcomes.tryEmit(outcome)
    }

    suspend fun checkLatestRelease(
        repoSlug: String = BuildConfig.GITHUB_OWNER_REPO,
        dispatchers: AppDispatchers = AppDispatchers.default(),
    ): Result<ReleaseInfo> = withContext(dispatchers.io) {
        runCatchingCancellable {
            val apiUrl = "https://api.github.com/repos/$repoSlug/releases/latest"
            val conn = (URL(apiUrl).openConnection() as HttpsURLConnection).apply {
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
                parseReleaseJson(body, repoSlug)
            } finally {
                conn.disconnect()
            }
        }
    }

    internal fun parseReleaseJson(
        body: String,
        repoSlug: String = BuildConfig.GITHUB_OWNER_REPO,
    ): ReleaseInfo {
        val root = Json.parseToJsonElement(body).jsonObject
        val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (tag.isEmpty()) error("Release tag missing")
        val version = tag.removePrefix("v").removePrefix("V")
        val releaseNotes = root["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawHtmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val releaseUrl = rawHtmlUrl.takeIf { isTrustedGithubUrl(it) } ?: buildReleaseTagUrl(tag, repoSlug)

        val assets = root["assets"]?.jsonArray ?: error("No release assets found")
        var apkName: String? = null
        var apkUrl: String? = null
        var apkSize = -1L
        var sha256Url: String? = null
        for (element in assets) {
            val asset = element.jsonObject
            val name = asset["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (name.endsWith(".apk", ignoreCase = true) && isTrustedGithubUrl(url) && apkUrl == null) {
                apkName = name
                apkUrl = url
                apkSize = asset["size"]?.jsonPrimitive?.longOrNull ?: -1L
            } else if (name.endsWith(".apk.sha256", ignoreCase = true) && isTrustedGithubUrl(url) && sha256Url == null) {
                sha256Url = url
            }
        }
        if (apkName == null || apkUrl == null) {
            error("No APK attached to release $tag")
        }
        return ReleaseInfo(
            tagName = tag,
            versionName = version,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = apkSize,
            releaseNotes = releaseNotes,
            sha256Url = sha256Url,
            releaseUrl = releaseUrl,
        )
    }

    fun buildReleaseTagUrl(
        tagName: String,
        repoSlug: String = BuildConfig.GITHUB_OWNER_REPO,
    ): String {
        val encodedTag = URLEncoder.encode(tagName.trim(), Charsets.UTF_8.name())
        return "https://github.com/$repoSlug/releases/tag/$encodedTag"
    }

    fun buildFullChangelogUrl(repoSlug: String = BuildConfig.GITHUB_OWNER_REPO): String =
        "https://github.com/$repoSlug/blob/main/CHANGELOG.md"

    fun buildOpenUrlIntent(url: String): Intent? {
        if (!isTrustedGithubUrl(url)) return null
        return Intent(Intent.ACTION_VIEW, url.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
        val r = parseSemver(remote)
        val c = parseSemver(current)
        for (i in 0 until 3) {
            if (r[i] != c[i]) return r[i] > c[i]
        }
        return false
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        dispatchers: AppDispatchers = AppDispatchers.default(),
        onProgress: (percent: Int?) -> Unit,
    ): Result<File> = withContext(dispatchers.io) {
        runCatchingCancellable {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeVer = release.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
            val partFile = File(updatesDir, "SonyCompanion-$safeVer.apk.part")
            val finalFile = File(updatesDir, "SonyCompanion-$safeVer.apk")
            partFile.delete()

            val expectedSha = release.sha256Url?.let { fetchExpectedSha256(it) }
            val digest = MessageDigest.getInstance("SHA-256")
            val conn = openHttpsWithRedirects(release.apkUrl)
            try {
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
                var downloaded = 0L
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    partFile.outputStream().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            if (read > 0) {
                                output.write(buf, 0, read)
                                digest.update(buf, 0, read)
                                downloaded += read
                                if (total > 0L) {
                                    onProgress(((downloaded * 100) / total).toInt().coerceIn(0, 100))
                                } else {
                                    onProgress(null)
                                }
                            }
                        }
                    }
                }
                if (downloaded <= 0L) {
                    error("Downloaded APK is empty")
                }
                if (release.apkSizeBytes > 0L && downloaded != release.apkSizeBytes) {
                    error("Incomplete download ($downloaded / ${release.apkSizeBytes} bytes)")
                }
                if (expectedSha != null) {
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        error("APK SHA-256 checksum mismatch (expected $expectedSha, got $actualSha)")
                    }
                }
            } catch (t: Throwable) {
                partFile.delete()
                throw t
            } finally {
                conn.disconnect()
            }

            // APKs are ZIP archives and must start with PK\x03\x04.
            val magic = ByteArray(4)
            val magicLen = partFile.inputStream().use { it.read(magic) }
            if (magicLen < 4 ||
                magic[0] != 0x50.toByte() ||
                magic[1] != 0x4B.toByte() ||
                magic[2] != 0x03.toByte() ||
                magic[3] != 0x04.toByte()
            ) {
                partFile.delete()
                error("Downloaded file is not a valid APK archive")
            }

            // Clean older cached APKs only after the new file is verified on disk.
            updatesDir.listFiles()?.forEach { existing ->
                if (existing != partFile) existing.delete()
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            finalFile
        }
    }

    fun inspectApkCompatibility(context: Context, apkFile: File): ApkInstallCompatibility {
        val pm = context.packageManager
        val archiveInfo = getArchiveSigningPackageInfo(pm, apkFile)
            ?: return ApkInstallCompatibility.InvalidPackage("Android could not parse the downloaded APK.")

        if (archiveInfo.packageName != context.packageName) {
            return ApkInstallCompatibility.InvalidPackage(
                "Package ID mismatch (${archiveInfo.packageName} vs ${context.packageName}).",
            )
        }

        val installedInfo = getInstalledSigningPackageInfo(pm, context.packageName)
            ?: return ApkInstallCompatibility.Compatible

        val installedVer = installedInfo.longVersionCode
        val updateVer = archiveInfo.longVersionCode
        if (updateVer < installedVer) {
            return ApkInstallCompatibility.VersionDowngrade(installedVer, updateVer)
        }

        val installedDigests = extractCertSha256Set(installedInfo)
        val updateDigests = extractCertSha256Set(archiveInfo)
        if (installedDigests.isNotEmpty() && updateDigests.isNotEmpty() &&
            installedDigests.intersect(updateDigests).isEmpty()
        ) {
            return ApkInstallCompatibility.SignatureMismatch(
                installedCertSha256 = installedDigests.first(),
                updateCertSha256 = updateDigests.first(),
            )
        }

        return ApkInstallCompatibility.Compatible
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun buildUnknownSourcesSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri(),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildUninstallCurrentIntent(context: Context): Intent =
        Intent(
            Intent.ACTION_DELETE,
            "package:${context.packageName}".toUri(),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    suspend fun installApkWithPackageInstaller(
        context: Context,
        apkFile: File,
        dispatchers: AppDispatchers = AppDispatchers.default(),
    ): Result<Unit> = withContext(dispatchers.io) {
        runCatchingCancellable {
            if (!apkFile.exists() || apkFile.length() <= 0L) {
                error("Update APK missing on disk")
            }
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
                session.openWrite("base.apk", 0L, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 32 * 1024)
                    }
                    session.fsync(out)
                }
                val callbackIntent = Intent(context, UpdateInstallReceiver::class.java)
                val pending = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                session.commit(pending.intentSender)
            } catch (t: Throwable) {
                runCatching { session.abandon() }
                throw t
            } finally {
                runCatching { session.close() }
            }
        }
    }

    fun launchLegacyFileProviderInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }

    suspend fun saveApkToDownloads(
        context: Context,
        apkFile: File,
        displayName: String,
        dispatchers: AppDispatchers = AppDispatchers.default(),
    ): Result<Uri> = withContext(dispatchers.io) {
            runCatchingCancellable {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: error("Failed to create entry in Downloads")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        apkFile.inputStream().use { input ->
                            input.copyTo(out, bufferSize = 32 * 1024)
                        }
                    } ?: error("Unable to open Downloads output stream")
                    val done = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(uri, done, null, null)
                    uri
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            }
        }

    private fun getArchiveSigningPackageInfo(pm: PackageManager, apkFile: File): PackageInfo? {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }

    private fun getInstalledSigningPackageInfo(pm: PackageManager, packageName: String): PackageInfo? {
        return runCatching {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull()
    }

    private fun extractCertSha256Set(info: PackageInfo): Set<String> {
        val sigInfo = info.signingInfo ?: return emptySet()
        val sigs = if (sigInfo.hasMultipleSigners()) {
            sigInfo.apkContentsSigners
        } else {
            sigInfo.signingCertificateHistory ?: sigInfo.apkContentsSigners
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString(":") { "%02X".format(it) }
        }.toSet()
    }

    private fun fetchExpectedSha256(shaUrl: String): String? {
        val conn = openHttpsWithRedirects(shaUrl)
        return try {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            extractSha256Hex(text)
        } finally {
            conn.disconnect()
        }
    }

    internal fun extractSha256Hex(checksumText: String): String? =
        Regex("\\b([0-9a-fA-F]{64})\\b").find(checksumText)?.groupValues?.getOrNull(1)?.lowercase()

    private fun openHttpsWithRedirects(startUrl: String, maxHops: Int = 5): HttpsURLConnection {
        var currentUrl = startUrl
        repeat(maxHops) {
            if (!isTrustedGithubUrl(currentUrl)) {
                error("Refusing untrusted or non-HTTPS update URL")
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
                currentUrl = URI(currentUrl).resolve(loc).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                error("Download failed with HTTP $code")
            }
        }
        error("Too many redirects while downloading APK")
    }

    internal fun isTrustedGithubUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "github.com" || host.endsWith(".githubusercontent.com")
    }

    internal fun parseSemver(version: String): IntArray {
        val parts = version.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-')
            .split('.')
        return IntArray(3) { idx ->
            parts.getOrNull(idx)?.toIntOrNull() ?: 0
        }
    }
}
