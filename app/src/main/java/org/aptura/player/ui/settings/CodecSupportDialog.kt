package org.aptura.player.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aptura.player.R
import org.aptura.player.core.media.CodecSupportEntry
import org.aptura.player.core.media.CodecSupportReport
import org.aptura.player.core.platform.AppText
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaDialog

/**
 * Honest capability sheet: what this device can decode, and why video is platform-only.
 * The report is copyable because it is the first thing a support conversation needs.
 */
@Composable
internal fun CodecSupportDialog(report: CodecSupportReport?, onDismiss: () -> Unit) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.Memory,
        title = stringResource(R.string.settings_codec_support),
        message = stringResource(R.string.settings_aptura_plays_video_with_this_devices),
        confirmLabel = stringResource(R.string.settings_copy_report),
        confirmEnabled = report != null,
        onConfirm = {
            report?.let {
                clipboard.setText(AnnotatedString(it.toPlainText()))
                Toast.makeText(context, AppText.get(R.string.settings_codec_report_copied), Toast.LENGTH_SHORT).show()
            }
        },
        dismissLabel = stringResource(R.string.common_close)
    ) {
        Text(
            text = report?.deviceLabel ?: stringResource(R.string.settings_reading_decoder_list),
            style = ApturaTypography.labelMedium,
            color = ApturaColors.TextLowEmphasis,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(14.dp))
        if (report != null) {
            CodecSection(title = stringResource(R.string.common_video), entries = report.video)
            Spacer(modifier = Modifier.height(16.dp))
            CodecSection(title = stringResource(R.string.common_audio), entries = report.audio)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                // The copied report stays in English for the support inbox; what is shown here is translated.
                text = report.ffmpegVersionNumber?.let { stringResource(R.string.settings_ffmpeg_loaded, it) }
                    ?: stringResource(R.string.settings_ffmpeg_not_loaded),
                style = ApturaTypography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = ApturaColors.TextMediumEmphasis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.settings_ffmpeg_note),
                style = ApturaTypography.bodySmall,
                color = ApturaColors.TextLowEmphasis
            )
        }
    }
}

@Composable
private fun CodecSection(title: String, entries: List<CodecSupportEntry>) {
    Text(
        text = title.uppercase(),
        style = ApturaTypography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
        color = ApturaColors.TextLowEmphasis
    )
    Spacer(modifier = Modifier.height(6.dp))
    if (entries.isEmpty()) {
        Text(
            text = stringResource(R.string.settings_none_reported),
            style = ApturaTypography.bodySmall,
            color = ApturaColors.TextLowEmphasis
        )
        return
    }
    entries.forEach { entry ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.label,
                    style = ApturaTypography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = ApturaColors.TextHighEmphasis
                )
                Text(
                    text = entry.decoderName,
                    style = ApturaTypography.labelSmall,
                    color = ApturaColors.TextLowEmphasis,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = if (entry.hardware) {
                    ApturaColors.StatusSuccess.copy(alpha = 0.12f)
                } else {
                    ApturaColors.SurfaceElevated3
                }
            ) {
                Text(
                    text = if (entry.hardware) stringResource(R.string.common_hardware) else stringResource(R.string.common_software),
                    style = ApturaTypography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                    color = if (entry.hardware) ApturaColors.StatusSuccess else ApturaColors.TextMediumEmphasis,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
