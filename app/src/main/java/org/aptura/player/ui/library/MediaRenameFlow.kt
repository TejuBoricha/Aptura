package org.aptura.player.ui.library

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.R
import org.aptura.player.core.media.ApturaMediaFileManager
import org.aptura.player.core.media.MediaRenameResult
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.safeStartActivity

/**
 * Coordinates physical file rename requests across MediaStore and SAF documents, handling Android 10+
 * [MediaRenameResult.PermissionRequired] consent prompts and retrying automatically upon user approval.
 */
class MediaRenameFlow internal constructor(
    private val start: (uri: String, newName: String) -> Unit
) {
    fun rename(uri: String, newName: String) = start(uri, newName)
}

internal interface MediaRenameEngine {
    fun rename(uri: String, newNameWithExt: String): MediaRenameResult
}

private class DefaultMediaRenameEngine(
    private val context: Context
) : MediaRenameEngine {
    override fun rename(uri: String, newNameWithExt: String): MediaRenameResult =
        ApturaMediaFileManager.renameMediaFile(
            context = context,
            uri = uri.toUri(),
            newNameWithExt = newNameWithExt
        )
}

@Composable
fun rememberMediaRenameFlow(
    onRenamed: (oldUri: String, newName: String, newUri: String, newDisplayName: String) -> Unit
): MediaRenameFlow {
    val context = LocalContextCompat()
    val engine = remember(context) { DefaultMediaRenameEngine(context) }
    return rememberMediaRenameFlow(onRenamed = onRenamed, engine = engine)
}

@Composable
private fun LocalContextCompat(): Context = androidx.compose.ui.platform.LocalContext.current

@Composable
internal fun rememberMediaRenameFlow(
    onRenamed: (oldUri: String, newName: String, newUri: String, newDisplayName: String) -> Unit,
    engine: MediaRenameEngine
): MediaRenameFlow {
    val context = LocalContextCompat()
    val coroutineScope = rememberCoroutineScope()
    val currentOnRenamed by rememberUpdatedState(onRenamed)
    var pendingUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingNewName by rememberSaveable { mutableStateOf<String?>(null) }

    // Remembered contract so recompositions never unregister/re-register the launcher while the IO rename suspends.
    val consentContract = remember { ActivityResultContracts.StartIntentSenderForResult() }
    val consentLauncher = rememberLauncherForActivityResult(contract = consentContract) { result ->
        val uri = pendingUri
        val title = pendingNewName
        pendingUri = null
        pendingNewName = null
        if (result.resultCode == Activity.RESULT_OK && uri != null && title != null) {
            coroutineScope.launch {
                val outcome = withContext(Dispatchers.IO) { engine.rename(uri, title) }
                when (outcome) {
                    is MediaRenameResult.Renamed -> {
                        currentOnRenamed(uri, title, outcome.uri.toString(), outcome.displayName)
                        showMainThreadToast(context, AppText.get(R.string.library_renamed_to, title), Toast.LENGTH_SHORT)
                    }
                    is MediaRenameResult.PermissionRequired,
                    MediaRenameResult.Failed -> {
                        showMainThreadToast(context, AppText.get(R.string.library_android_did_not_allow_the_rename), Toast.LENGTH_LONG)
                    }
                }
            }
        } else if (result.resultCode != Activity.RESULT_OK && uri != null) {
            showMainThreadToast(context, AppText.get(R.string.library_rename_cancelled_the_file_name_was), Toast.LENGTH_SHORT)
        }
    }

    return remember(engine, consentLauncher) {
        MediaRenameFlow { uri, newName ->
            if (pendingUri != null) {
                showMainThreadToast(context, AppText.get(R.string.library_a_rename_is_already_awaiting_confirmation), Toast.LENGTH_SHORT)
                return@MediaRenameFlow
            }
            coroutineScope.launch {
                when (val outcome = withContext(Dispatchers.IO) { engine.rename(uri, newName) }) {
                    is MediaRenameResult.Renamed -> {
                        currentOnRenamed(uri, newName, outcome.uri.toString(), outcome.displayName)
                        showMainThreadToast(context, AppText.get(R.string.library_renamed_to, newName), Toast.LENGTH_SHORT)
                    }
                    is MediaRenameResult.PermissionRequired -> {
                        pendingUri = uri
                        pendingNewName = newName
                        try {
                            consentLauncher.launch(IntentSenderRequest.Builder(outcome.intentSender).build())
                        } catch (_: Exception) {
                            pendingUri = null
                            pendingNewName = null
                            showMainThreadToast(context, AppText.get(R.string.library_could_not_request_androids_rename_confirmation), Toast.LENGTH_LONG)
                        }
                    }
                    MediaRenameResult.Failed -> {
                        showMainThreadToast(context, AppText.get(R.string.library_could_not_rename_this_video_file), Toast.LENGTH_LONG)
                    }
                }
            }
        }
    }
}

internal fun showMainThreadToast(context: Context, message: String, duration: Int) {
    val mainLooper = Looper.getMainLooper()
    if (Looper.myLooper() == mainLooper) {
        Toast.makeText(context, message, duration).show()
    } else {
        Handler(mainLooper).post {
            Toast.makeText(context, message, duration).show()
        }
    }
}

internal fun openVideoInExternalApp(context: Context, uriString: String, mimeType: String?) {
    val parsed = uriString.toUri()
    if (parsed.scheme.equals("file", ignoreCase = true)) {
        showMainThreadToast(context, AppText.get(R.string.common_direct_file_paths_cannot_be_opened), Toast.LENGTH_SHORT)
        return
    }
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(parsed, mimeType ?: "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.safeStartActivity(
        viewIntent,
        chooserTitle = AppText.get(R.string.library_open_video_with),
        errorMessage = AppText.get(R.string.library_no_app_available_to_open_this)
    )
}

internal fun shareVideos(
    context: Context,
    uris: List<String>,
    singleMimeTypeHint: String? = null
) {
    if (uris.isEmpty()) return
    val streams = ArrayList(uris.distinct().map(Uri::parse))
    val shareIntent = if (streams.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = singleMimeTypeHint ?: context.contentResolver.getType(streams.first()) ?: "video/*"
            putExtra(Intent.EXTRA_STREAM, streams.first())
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "video/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams)
        }
    }.apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newUri(
            context.contentResolver,
            AppText.get(R.string.library_selected_videos),
            streams.first()
        ).apply {
            streams.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    }
    context.safeStartActivity(
        shareIntent,
        chooserTitle = AppText.count(R.plurals.library_share_videos, streams.size),
        errorMessage = AppText.get(R.string.library_no_app_can_share_these_videos)
    )
}
