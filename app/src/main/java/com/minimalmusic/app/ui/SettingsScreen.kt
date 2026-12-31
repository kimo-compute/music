package com.minimalmusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minimalmusic.app.data.AppSettings
import com.minimalmusic.app.ui.theme.Background
import com.minimalmusic.app.ui.theme.Divider
import com.minimalmusic.app.ui.theme.TextPrimary
import com.minimalmusic.app.ui.theme.TextSecondary
import com.minimalmusic.app.ui.theme.TextTertiary

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onClose: () -> Unit,
    onSelectLocalFolder: () -> Unit,
    onSelectDownloadFolder: () -> Unit,
    onRestoreDefaultDownload: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Background)
                .systemBarsPadding(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Back,
                    contentDescription = "Back",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Settings",
                color = TextPrimary,
                fontSize = 17.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            )
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            SettingsSection(
                title = "Local Music Folder",
                value = settings.localFolderName?.takeIf { it.isNotBlank() } ?: "Not selected",
                primaryActionLabel = if (settings.localFolderUri == null) "Select Folder" else "Change Folder",
                onPrimaryAction = onSelectLocalFolder,
            )
            Spacer(Modifier.height(24.dp))
            SectionDivider()
            Spacer(Modifier.height(24.dp))
            SettingsSection(
                title = "Download Folder",
                value = settings.downloadLabel,
                primaryActionLabel = "Change Destination",
                onPrimaryAction = onSelectDownloadFolder,
                secondaryActionLabel = if (settings.downloadFolderUri != null) "Restore Default" else null,
                onSecondaryAction = onRestoreDefaultDownload,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "YouTube downloads are not supported. Authorized downloads are saved to the selected destination.",
                color = TextTertiary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(24.dp))
            SectionDivider()
            Spacer(Modifier.height(24.dp))
            Text(
                text = "Minimal Music",
                color = TextSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Private by design. No accounts, history, or tracking.\nLicensed under GPL-3.0.",
                color = TextTertiary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    value: String,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Text(
        text = title,
        color = TextSecondary,
        fontSize = 13.sp,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = value,
        color = TextPrimary,
        fontSize = 16.sp,
        lineHeight = 21.sp,
    )
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        PillButton(
            text = primaryActionLabel,
            onClick = onPrimaryAction,
        )
        if (secondaryActionLabel != null && onSecondaryAction != null) {
            Spacer(Modifier.width(10.dp))
            PillButton(
                text = secondaryActionLabel,
                onClick = onSecondaryAction,
                filled = false,
            )
        }
    }
}

@Composable
private fun SectionDivider() {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(Divider),
    )
}
