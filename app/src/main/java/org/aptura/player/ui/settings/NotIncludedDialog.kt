package org.aptura.player.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.ui.components.ApturaDialog

/** Says plainly what Aptura leaves out and what to do instead (launch audit ADD-06 and ADD-07, DEC-028). */
@Composable
internal fun NotIncludedDialog(onDismiss: () -> Unit) {
    ApturaDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_network_drives_casting_and_tv),
        message = NOT_INCLUDED_TEXT,
        confirmLabel = stringResource(R.string.common_got_it),
        onConfirm = onDismiss,
        dismissLabel = null
    )
}

internal val NOT_INCLUDED_TEXT: String get() = AppText.get(R.string.settings_not_included_text)
