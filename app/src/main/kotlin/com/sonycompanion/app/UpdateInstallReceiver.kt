package com.sonycompanion.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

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
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
}
