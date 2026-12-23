package com.sonycompanion.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AppUpdater
import com.sonycompanion.app.InterFontFamily
import com.sonycompanion.app.ReleaseInfo
import com.sonycompanion.app.SonyAlphaPalette

/**
 * Concise, user-friendly changelog modal showing key feature changes for an available update
 * with links to the full GitHub Release and complete CHANGELOG.md.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReleaseChangelogDialog(
    release: ReleaseInfo,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = remember(release.releaseNotes) {
        ReleaseNotesFormatter.summarizeForUsers(release.releaseNotes)
    }

    AlphaModal(
        title = "What's New in ${release.tagName}",
        onDismiss = onDismiss,
        modifier = modifier,
        footer = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AlphaButton(
                        text = "GitHub Release",
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        onClick = {
                            val url = release.releaseUrl.ifBlank {
                                AppUpdater.buildReleaseTagUrl(release.tagName)
                            }
                            onOpenUrl(url)
                        },
                    )
                    AlphaButton(
                        text = "Full Changelog",
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        onClick = { onOpenUrl(AppUpdater.buildFullChangelogUrl()) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    AlphaButton(
                        text = "Close",
                        primary = true,
                        onClick = onDismiss,
                    )
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (summary.sections.isNotEmpty()) {
                summary.sections.forEach { section ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AlphaSectionLabel(section.title)
                        val dotColor = if (section.title == "What's New") {
                            SonyAlphaPalette.AlphaOrange
                        } else {
                            SonyAlphaPalette.TextSecondary
                        }
                        section.items.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .size(4.dp)
                                        .background(dotColor),
                                )
                                Text(
                                    text = item,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    fontFamily = InterFontFamily,
                                    color = SonyAlphaPalette.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "No summary notes were included for ${release.tagName}. Open GitHub below for details.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontFamily = InterFontFamily,
                    color = SonyAlphaPalette.TextPrimary,
                )
            }

            Text(
                text = "Showing main feature changes. Open GitHub for full technical notes and version history.",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontFamily = InterFontFamily,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}
