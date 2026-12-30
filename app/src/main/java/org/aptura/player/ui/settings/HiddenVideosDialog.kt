package org.aptura.player.ui.settings

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.components.ApturaDialog

/**
 * Asks for the phone's own PIN, pattern, password or fingerprint, then calls [onUnlocked]. Android shows the prompt, so
 * the app needs no permission and never sees the secret. A phone without a screen lock has nothing to ask for.
 */
@Composable
internal fun rememberDeviceUnlock(title: String, onUnlocked: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val unlocked by rememberUpdatedState(onUnlocked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) unlocked()
    }
    return {
        // Its replacement, BiometricPrompt, needs a permission; this one still works on every supported version.
        @Suppress("DEPRECATION")
        val prompt = context.getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent(title, null)
        if (prompt == null) {
            unlocked()
        } else {
            try {
                launcher.launch(prompt)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, AppText.get(R.string.settings_this_phone_cant_show_its_unlock), Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** The hidden videos by name, each with its own way back (launch audit ADD-03). */
@Composable
internal fun HiddenVideosDialog(
    videos: List<DomainMediaItem>,
    onUnhide: (uri: String) -> Unit,
    onUnhideAll: () -> Unit,
    onDismiss: () -> Unit
) {
    ApturaDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Default.VisibilityOff,
        title = stringResource(R.string.settings_hidden_videos),
        message = stringResource(R.string.settings_hidden_only_in_aptura_other_apps),
        confirmLabel = stringResource(R.string.settings_unhide_all),
        onConfirm = {
            onUnhideAll()
            onDismiss()
        },
        dismissLabel = stringResource(R.string.common_close)
    ) {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
            items(videos, key = { it.uri }) { video ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                ) {
                    Text(
                        text = video.title,
                        style = ApturaTypography.bodyMedium,
                        color = ApturaColors.TextHighEmphasis,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    PillButton(
                        text = stringResource(R.string.settings_unhide_2),
                        onClick = { onUnhide(video.uri) },
                        modifier = Modifier.semantics { contentDescription = AppText.get(R.string.settings_unhide, video.title) }
                    )
                }
            }
        }
    }
}
