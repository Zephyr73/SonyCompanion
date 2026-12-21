package com.sonycompanion.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat

/**
 * Receives commit results from Android's [PackageInstaller] session and forwards
 * user confirmation prompts or structured install status to [AppUpdater].
 */
class UpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                )
                if (confirmIntent != null) {
                    // Clear selectors/URI grants and resolve target before launching installer UI.
                    confirmIntent.selector = null
                    val sanitizedFlags = confirmIntent.flags and URI_GRANT_MASK.inv()
                    confirmIntent.flags = sanitizedFlags or Intent.FLAG_ACTIVITY_NEW_TASK
                    val resolved = confirmIntent.resolveActivity(context.packageManager)
                    if (resolved == null) {
                        AppUpdater.notifyInstallOutcome(
                            UpdateInstallOutcome.Failure(
                                statusCode = status,
                                message = "No system installer could handle confirmation intent.",
                                isConflict = false,
                            ),
                        )
                        return
                    }
                    confirmIntent.component = resolved
                    runCatching { context.startActivity(confirmIntent) }
                        .onSuccess {
                            AppUpdater.notifyInstallOutcome(UpdateInstallOutcome.PendingUserConfirmation)
                        }
                        .onFailure { err ->
                            AppUpdater.notifyInstallOutcome(
                                UpdateInstallOutcome.Failure(
                                    statusCode = status,
                                    message = "Could not open system installer: ${err.message}",
                                    isConflict = false,
                                ),
                            )
                        }
                } else {
                    AppUpdater.notifyInstallOutcome(
                        UpdateInstallOutcome.Failure(
                            statusCode = status,
                            message = "System installer confirmation intent was missing.",
                            isConflict = false,
                        ),
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdater.notifyInstallOutcome(UpdateInstallOutcome.Success)
            }

            else -> {
                val isConflict = status == PackageInstaller.STATUS_FAILURE_CONFLICT ||
                    rawMessage.contains("INCOMPATIBLE", ignoreCase = true) ||
                    rawMessage.contains("signatures", ignoreCase = true)
                val friendly = when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED ->
                        "Installation cancelled."
                    PackageInstaller.STATUS_FAILURE_BLOCKED ->
                        "Installation blocked by device policy or Play Protect."
                    PackageInstaller.STATUS_FAILURE_CONFLICT ->
                        "Package conflict or signature mismatch — uninstall the existing build once before installing this release."
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "APK is incompatible with this device or Android version."
                    PackageInstaller.STATUS_FAILURE_INVALID ->
                        "Downloaded APK is invalid or corrupted."
                    PackageInstaller.STATUS_FAILURE_STORAGE ->
                        "Not enough free storage space to install update."
                    else ->
                        rawMessage.ifBlank { "PackageInstaller failed (code $status)." }
                }
                AppUpdater.notifyInstallOutcome(
                    UpdateInstallOutcome.Failure(
                        statusCode = status,
                        message = friendly,
                        isConflict = isConflict,
                    ),
                )
            }
        }
    }

    private companion object {
        const val URI_GRANT_MASK =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    }
}
