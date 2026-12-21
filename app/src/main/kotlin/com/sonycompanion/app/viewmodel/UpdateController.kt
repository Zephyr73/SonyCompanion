package com.sonycompanion.app.viewmodel

import com.sonycompanion.app.ApkInstallCompatibility
import com.sonycompanion.app.AppUpdateUiState
import com.sonycompanion.app.AppUpdater
import com.sonycompanion.app.BuildConfig
import com.sonycompanion.app.ReleaseInfo
import com.sonycompanion.app.UpdateInstallOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Manages GitHub Releases update checking, APK download, signature verification, and install flow.
 */
internal class UpdateController(
    private val host: CameraSessionHost,
) {
    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    init {
        host.scope.launch {
            AppUpdater.installOutcomes.collect { outcome ->
                when (outcome) {
                    UpdateInstallOutcome.PendingUserConfirmation -> {
                        _state.update { it.copy(statusText = "Confirm update installation in Android prompt…") }
                    }
                    UpdateInstallOutcome.Success -> {
                        _state.update { it.copy(statusText = "Update installed successfully.") }
                    }
                    is UpdateInstallOutcome.Failure -> {
                        _state.update {
                            it.copy(
                                signatureMismatchHint = if (outcome.isConflict) outcome.message else it.signatureMismatchHint,
                                statusText = outcome.message,
                            )
                        }
                    }
                }
            }
        }
    }

    fun checkForUpdates() {
        if (_state.value.isChecking || _state.value.isDownloading) return
        host.scope.launch {
            _state.update {
                it.copy(
                    isChecking = true,
                    needsInstallPermission = false,
                    signatureMismatchHint = null,
                    statusText = "Checking GitHub Releases…",
                )
            }
            AppUpdater.checkLatestRelease(dispatchers = host.dispatchers)
                .onSuccess { release ->
                    val current = BuildConfig.VERSION_NAME
                    if (AppUpdater.isNewerVersion(release.versionName, current)) {
                        _state.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = release,
                                downloadedApkPath = null,
                                statusText = "Update available: ${release.tagName}",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = null,
                                downloadedApkPath = null,
                                statusText = "Up to date (v$current)",
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            isChecking = false,
                            statusText = "Update check failed: ${err.message}",
                        )
                    }
                }
        }
    }

    fun downloadAndInstallUpdate() {
        val snapshot = _state.value
        val release = snapshot.availableRelease ?: return
        if (snapshot.isDownloading) return

        val existingFile = snapshot.downloadedApkPath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0L }
        if (existingFile != null) {
            host.scope.launch {
                launchVerifiedUpdateInstall(existingFile, release)
            }
            return
        }

        host.scope.launch {
            _state.update {
                it.copy(
                    isDownloading = true,
                    downloadPercent = 0,
                    needsInstallPermission = false,
                    signatureMismatchHint = null,
                    statusText = "Downloading ${release.apkName}…",
                )
            }
            AppUpdater.downloadApk(
                context = host.app,
                release = release,
                dispatchers = host.dispatchers,
                onProgress = { pct ->
                    _state.update {
                        it.copy(
                            downloadPercent = pct,
                            statusText = if (pct != null) "Downloading ${release.tagName} ($pct%)…" else "Downloading ${release.tagName}…",
                        )
                    }
                },
            ).onSuccess { apkFile ->
                _state.update {
                    it.copy(
                        isDownloading = false,
                        downloadPercent = 100,
                        downloadedApkPath = apkFile.absolutePath,
                    )
                }
                launchVerifiedUpdateInstall(apkFile, release)
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isDownloading = false,
                        downloadPercent = null,
                        statusText = "Download failed: ${err.message}",
                    )
                }
            }
        }
    }

    fun recheckInstallPermissionAndRetry() {
        val snapshot = _state.value
        val release = snapshot.availableRelease ?: return
        val apkFile = snapshot.downloadedApkPath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0L } ?: return
        if (!AppUpdater.canRequestPackageInstalls(host.app)) return
        host.scope.launch {
            launchVerifiedUpdateInstall(apkFile, release)
        }
    }

    fun savePendingUpdateToDownloads() {
        val snapshot = _state.value
        val release = snapshot.availableRelease ?: return
        val apkFile = snapshot.downloadedApkPath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0L } ?: return
        host.scope.launch {
            AppUpdater.saveApkToDownloads(host.app, apkFile, release.apkName, dispatchers = host.dispatchers)
                .onSuccess {
                    host.showStatusBanner("Saved ${release.apkName} to Downloads.")
                }
                .onFailure { err ->
                    host.showStatusBanner("Could not save APK: ${err.message}")
                }
        }
    }

    private suspend fun launchVerifiedUpdateInstall(apkFile: File, release: ReleaseInfo) {
        when (val compat = AppUpdater.inspectApkCompatibility(host.app, apkFile)) {
            is ApkInstallCompatibility.SignatureMismatch -> {
                val hint = "Signing key mismatch: this installed build uses a different certificate than ${release.tagName} " +
                    "(common when switching from an unsigned/local debug build to a signed GitHub Release). " +
                    "Export Creative Looks JSON, save this APK to Downloads, uninstall SonyCompanion once, then open the saved APK to install. " +
                    "Future releases will update in-place."
                _state.update {
                    it.copy(
                        needsInstallPermission = false,
                        signatureMismatchHint = hint,
                        statusText = "Signature mismatch (${compat.installedCertSha256.take(8)}… vs ${compat.updateCertSha256.take(8)}…)",
                    )
                }
                return
            }

            is ApkInstallCompatibility.VersionDowngrade -> {
                _state.update {
                    it.copy(
                        needsInstallPermission = false,
                        signatureMismatchHint = null,
                        statusText = "Update version (${compat.updateVersionCode}) is older than installed (${compat.installedVersionCode}).",
                    )
                }
                return
            }

            is ApkInstallCompatibility.InvalidPackage -> {
                _state.update {
                    it.copy(
                        needsInstallPermission = false,
                        signatureMismatchHint = null,
                        statusText = compat.reason,
                    )
                }
                return
            }

            ApkInstallCompatibility.Compatible -> Unit
        }

        if (!AppUpdater.canRequestPackageInstalls(host.app)) {
            _state.update {
                it.copy(
                    needsInstallPermission = true,
                    signatureMismatchHint = null,
                    statusText = "Allow 'Install unknown apps' for SonyCompanion, then tap Install.",
                )
            }
            return
        }

        _state.update {
            it.copy(
                needsInstallPermission = false,
                signatureMismatchHint = null,
                statusText = "Preparing installer for ${release.tagName}…",
            )
        }
        AppUpdater.installApkWithPackageInstaller(host.app, apkFile, dispatchers = host.dispatchers)
            .onFailure { err ->
                // Fallback to ACTION_VIEW if a device OEM restricts PackageInstaller session API
                AppUpdater.launchLegacyFileProviderInstaller(host.app, apkFile)
                    .onFailure { fallbackErr ->
                        _state.update {
                            it.copy(statusText = "Installer error: ${err.message ?: fallbackErr.message}")
                        }
                    }
            }
    }
}
