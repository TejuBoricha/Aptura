package org.aptura.player.ui.library

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aptura.player.theme.ApturaColors
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.components.NoticeBanner

/** Quiet cards above the videos, shown once and never in the way: a crash, reset settings, and limited access. */
internal class LibraryNotices(
    val showCrash: Boolean,
    val onShareCrashDetails: () -> Unit,
    val onDismissCrash: () -> Unit,
    val showSettingsReset: Boolean,
    val onDismissSettingsReset: () -> Unit
)

@Composable
internal fun LibraryNoticeCards(
    state: MediaLibraryUiState.Success,
    notices: LibraryNotices,
    pagePadding: Dp,
    actions: LibraryActions
) {
    // Post-crash prompt (spec/14 §2): quiet, once, never blocks the library.
    if (notices.showCrash) {
        CrashNoticeCard(
            onShareDetails = notices.onShareCrashDetails,
            onDismiss = notices.onDismissCrash,
            modifier = Modifier.padding(horizontal = pagePadding, vertical = 6.dp)
        )
    }

    // Settings reset by corruption notice (DATA-07): quiet, once, never blocks the library.
    if (notices.showSettingsReset) {
        NoticeBanner(
            icon = Icons.Outlined.Info,
            title = "Settings restored",
            message = "A damaged settings file was replaced with default settings. Custom folders and library data were preserved.",
            tint = ApturaColors.AccentPrimary,
            modifier = Modifier.padding(horizontal = pagePadding, vertical = 6.dp)
        ) {
            ApturaTextButton(text = "Dismiss", onClick = notices.onDismissSettingsReset)
        }
    }

    // Limited Storage Mode Banner (SCR-012)
    if (state.isLimitedMode) {
        NoticeBanner(
            icon = Icons.Outlined.Lock,
            title = "Limited access",
            message = "Aptura can only see videos you open or share with it. Allow access to list your whole library.",
            tint = ApturaColors.StatusWarning,
            modifier = Modifier.padding(horizontal = pagePadding, vertical = 6.dp)
        ) {
            ApturaTextButton(text = "Open a file", onClick = actions.onOpenFilePicker)
            ApturaTextButton(text = "Allow access", onClick = actions.onRequestPermission, tone = ApturaTone.Accent)
        }
    } else if (state.isPartialMediaAccess) {
        // Android 14+ READ_MEDIA_VISUAL_USER_SELECTED partial grant (UX-01)
        NoticeBanner(
            icon = Icons.Outlined.Lock,
            title = "Selected videos only",
            message = "Showing only the videos you selected. Pick more videos or allow all videos in settings.",
            tint = ApturaColors.AccentPrimary,
            modifier = Modifier.padding(horizontal = pagePadding, vertical = 6.dp)
        ) {
            ApturaTextButton(text = "Allow all", onClick = actions.onOpenAppSettings)
            ApturaTextButton(text = "Select more", onClick = actions.onRequestPermission, tone = ApturaTone.Accent)
        }
    }
}
