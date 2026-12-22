package com.sonycompanion.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.SonyAlphaPalette

/**
 * Shared modal warning shown when an action requires an active Wi-Fi or USB camera link.
 */
@Composable
internal fun CameraConnectionRequiredModal(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onGoToConnect: (() -> Unit)? = null,
    primaryActionLabel: String = "Go to Connect",
    dismissLabel: String = "Cancel",
) {
    AlphaModal(
        title = title,
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onGoToConnect != null) {
                    AlphaTextLink(text = dismissLabel, onClick = onDismiss)
                    Spacer(modifier = Modifier.width(8.dp))
                    AlphaButton(text = primaryActionLabel, primary = true, onClick = onGoToConnect)
                } else {
                    AlphaButton(text = primaryActionLabel, primary = true, onClick = onDismiss)
                }
            }
        },
    ) {
        Text(
            text = message,
            fontSize = 13.sp,
            color = SonyAlphaPalette.TextPrimary,
            modifier = Modifier.padding(16.dp),
        )
    }
}
