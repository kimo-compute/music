package com.minimalmusic.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

object AppIcons {
    val Search: ImageVector =
        icon(
            "Search",
            "M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z",
        )

    val Settings: ImageVector =
        icon(
            "Settings",
            "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z",
        )

    val Back: ImageVector =
        icon(
            "Back",
            "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z",
        )

    val Close: ImageVector =
        icon(
            "Close",
            "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z",
        )

    val Play: ImageVector =
        icon(
            "Play",
            "M8 5v14l11-7z",
        )

    val Pause: ImageVector =
        icon(
            "Pause",
            "M6 19h4V5H6v14zm8-14v14h4V5h-4z",
        )

    val Next: ImageVector =
        icon(
            "Next",
            "M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z",
        )

    val Previous: ImageVector =
        icon(
            "Previous",
            "M6 6h2v12H6zm3.5 6l8.5 6V6z",
        )

    val Refresh: ImageVector =
        icon(
            "Refresh",
            "M17.65 6.35A7.95 7.95 0 0012 4a8 8 0 100 16 8 8 0 007.73-6h-2.08A6 6 0 1112 6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z",
        )

    val Folder: ImageVector =
        icon(
            "Folder",
            "M10 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z",
        )

    val Download: ImageVector =
        icon(
            "Download",
            "M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z",
        )

    val MusicNote: ImageVector =
        icon(
            "MusicNote",
            "M12 3v10.55A4 4 0 1014 17V7h4V3h-6z",
        )

    val ChevronDown: ImageVector =
        icon(
            "ChevronDown",
            "M7.41 8.59L12 13.17l4.59-4.58L18 10l-6 6-6-6 1.41-1.41z",
        )

    val ChevronRight: ImageVector =
        icon(
            "ChevronRight",
            "M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z",
        )

    val Check: ImageVector =
        icon(
            "Check",
            "M9 16.17L4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z",
        )

    private fun icon(
        name: String,
        pathData: String,
    ): ImageVector =
        ImageVector
            .Builder(
                name = name,
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            ).addPath(
                pathData = PathParser().parsePathString(pathData).toNodes(),
                fill = SolidColor(Color.White),
            ).build()
}
