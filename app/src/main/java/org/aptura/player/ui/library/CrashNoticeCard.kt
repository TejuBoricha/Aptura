package org.aptura.player.ui.library

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.theme.ApturaColors
import org.aptura.player.ui.components.ApturaTextButton
import org.aptura.player.ui.components.ApturaTone
import org.aptura.player.ui.components.NoticeBanner

/**
 * The quiet post-crash prompt (spec/14 §2). Shown once after a crash; "Share details" opens the user's own share sheet
 * with the redacted report — nothing is sent by the app — and "Not now" simply stops the prompt.
 */
@Composable
fun CrashNoticeCard(
    onShareDetails: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    NoticeBanner(
        icon = Icons.Outlined.ReportProblem,
        title = stringResource(R.string.library_aptura_closed_unexpectedly_last_time),
        message = stringResource(R.string.library_a_crash_report_is_saved_on),
        tint = ApturaColors.StatusWarning,
        modifier = modifier
    ) {
        ApturaTextButton(text = stringResource(R.string.library_not_now), onClick = onDismiss)
        ApturaTextButton(text = stringResource(R.string.library_share_details), onClick = onShareDetails, tone = ApturaTone.Accent)
    }
}
