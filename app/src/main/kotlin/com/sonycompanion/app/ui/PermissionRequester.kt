package com.sonycompanion.app.ui

import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.AppPermissions
import com.sonycompanion.app.SonyAlphaPalette

@Stable
internal class PermissionFlowHandle(
    val launch: () -> Unit,
)

/**
 * Shared 3-state runtime permission flow handler:
 * 1. Check `checkSelfPermission` → run [onGranted] immediately when granted.
 * 2. Check `shouldShowRequestPermissionRationale` → show pre-launch rationale dialog before prompting.
 * 3. Launch system permission prompt; on denial, redirect permanently-denied states to App Settings.
 */
@Composable
internal fun rememberPermissionFlow(
    permissions: List<String>,
    title: String,
    rationaleMessage: String,
    requireAll: Boolean = true,
    onGranted: () -> Unit,
    onDeniedFeedback: (() -> Unit)? = null,
): PermissionFlowHandle {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val latestOnGranted by rememberUpdatedState(onGranted)
    val latestOnDenied by rememberUpdatedState(onDeniedFeedback)

    var showRationaleDialog by rememberSaveable { mutableStateOf(false) }
    var showDeniedDialog by rememberSaveable { mutableStateOf(false) }
    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val check = { perm: String ->
            results[perm] == true ||
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        val satisfied = if (requireAll) permissions.all(check) else permissions.any(check)
        if (satisfied) {
            latestOnGranted()
        } else {
            val missing = permissions.filter { perm ->
                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
            }
            permanentlyDenied = activity != null && missing.any { perm ->
                !activity.shouldShowRequestPermissionRationale(perm)
            }
            showDeniedDialog = true
            latestOnDenied?.invoke()
        }
    }

    if (showRationaleDialog) {
        AlphaModal(
            title = title,
            onDismiss = { showRationaleDialog = false },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaTextLink(text = "Cancel", onClick = { showRationaleDialog = false })
                    Spacer(modifier = Modifier.width(8.dp))
                    AlphaButton(
                        text = "Continue",
                        primary = true,
                        onClick = {
                            showRationaleDialog = false
                            launcher.launch(permissions.toTypedArray())
                        },
                    )
                }
            },
        ) {
            Text(
                text = rationaleMessage,
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }

    if (showDeniedDialog) {
        AlphaModal(
            title = title,
            onDismiss = { showDeniedDialog = false },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (permanentlyDenied) {
                        AlphaTextLink(text = "Cancel", onClick = { showDeniedDialog = false })
                        Spacer(modifier = Modifier.width(8.dp))
                        AlphaButton(
                            text = "Open Settings",
                            primary = true,
                            onClick = {
                                showDeniedDialog = false
                                context.startActivity(AppPermissions.buildAppSettingsIntent(context))
                            },
                        )
                    } else {
                        AlphaButton(
                            text = "OK",
                            primary = true,
                            onClick = { showDeniedDialog = false },
                        )
                    }
                }
            },
        ) {
            Text(
                text = rationaleMessage,
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }

    return remember(permissions, requireAll) {
        PermissionFlowHandle(
            launch = {
                if (permissions.isEmpty()) {
                    latestOnGranted()
                    return@PermissionFlowHandle
                }
                val isAlreadySatisfied = if (requireAll) {
                    permissions.all {
                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                    }
                } else {
                    permissions.any {
                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                    }
                }
                if (isAlreadySatisfied) {
                    latestOnGranted()
                    return@PermissionFlowHandle
                }
                val missing = permissions.filter { perm ->
                    ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
                }
                if (activity != null && missing.any { activity.shouldShowRequestPermissionRationale(it) }) {
                    showRationaleDialog = true
                } else {
                    launcher.launch(missing.toTypedArray())
                }
            },
        )
    }
}
