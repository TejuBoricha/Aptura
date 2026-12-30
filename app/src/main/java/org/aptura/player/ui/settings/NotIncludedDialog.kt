package org.aptura.player.ui.settings

import androidx.compose.runtime.Composable
import org.aptura.player.ui.components.ApturaDialog

/** Says plainly what Aptura leaves out and what to do instead (launch audit ADD-06 and ADD-07, DEC-028). */
@Composable
internal fun NotIncludedDialog(onDismiss: () -> Unit) {
    ApturaDialog(
        onDismissRequest = onDismiss,
        title = "Network drives, casting and TV",
        message = NOT_INCLUDED_TEXT,
        confirmLabel = "Got it",
        onConfirm = onDismiss,
        dismissLabel = null
    )
}

internal const val NOT_INCLUDED_TEXT =
    "Aptura has no internet permission, so it can't connect to a network drive or cast to a TV by itself.\n\n" +
        "Network drive: install an app that adds the drive to Android's file picker. Then use Open a file in Aptura and " +
        "choose the video there. How smoothly it plays depends on that app and your network.\n\n" +
        "TV: use your phone's own screen sharing, or a USB-C to HDMI cable if your phone supports video output. " +
        "There is no Android TV version."
