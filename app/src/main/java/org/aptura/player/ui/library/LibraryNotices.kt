package org.aptura.player.ui.library

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aptura.player.R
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
            title = stringResource(R.string.library_settings_restored),
            message = stringResource(R.string.library_a_damaged_settings_file_was_replaced),
            tint = ApturaColors.AccentPrimary,
            modifier = Modifier.padding(horizontal = pagePadding, vertical = 6.dp)
        ) {
            ApturaTextButton(text = stringResource(R.string.common_dismiss), onClick = notices.onDismissSettingsReset)
        }
    }

    // Limited Storage Mode Banner (SCR-012)
    if (state.isLimitedMode) {
        NoticeBanner(
            icon = Icons.Outlined.Lock,
            title = stringResource(R.string.library_limited_access),
            message = stringResource(R.string.library_aptura_can_only_see_videos_you),
            tint = ApturaColors.StatusWarning,
            modifier = Modifier.padding(horizontal = pagePadding, vertical = 6.dp)
        ) {
            ApturaTextButton(text = stringResource(R.string.library_open_a_file), onClick = actions.onOpenFilePicker)
            ApturaTextButton(text = stringResource(R.string.common_allow_access), onClick = actions.onRequestPermission, tone = ApturaTone.Accent)
        }
    } else if (state.isPartialMediaAccess) {
        // Android 14+ READ_MEDIA_VISUAL_USER_SELECTED partial grant (UX-01)
        NoticeBanner(
            icon = Icons.Outlined.Lock,
            title = stringResource(R.string.library_selected_videos_only),
            message = stringResource(R.string.library_showing_only_the_videos_you_selected),
            tint = ApturaColors.AccentPrimary,
            modifier = Modifier.padding(horizontal = pagePadding, vertical = 6.dp)
        ) {
            ApturaTextButton(text = stringResource(R.string.library_allow_all), onClick = actions.onOpenAppSettings)
            ApturaTextButton(text = stringResource(R.string.common_select_more), onClick = actions.onRequestPermission, tone = ApturaTone.Accent)
        }
    }
}
