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
import org.aptura.player.core.media.ApturaMediaFileManager
import org.aptura.player.core.media.MediaRenameResult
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
                        showMainThreadToast(context, "Renamed to \"$title\"", Toast.LENGTH_SHORT)
                    }
                    is MediaRenameResult.PermissionRequired,
                    MediaRenameResult.Failed -> {
                        showMainThreadToast(context, "Android did not allow the rename.", Toast.LENGTH_LONG)
                    }
                }
            }
        } else if (result.resultCode != Activity.RESULT_OK && uri != null) {
            showMainThreadToast(context, "Rename cancelled. The file name was not changed.", Toast.LENGTH_SHORT)
        }
    }

    return remember(engine, consentLauncher) {
        MediaRenameFlow { uri, newName ->
            if (pendingUri != null) {
                showMainThreadToast(context, "A rename is already awaiting confirmation.", Toast.LENGTH_SHORT)
                return@MediaRenameFlow
            }
            coroutineScope.launch {
                when (val outcome = withContext(Dispatchers.IO) { engine.rename(uri, newName) }) {
                    is MediaRenameResult.Renamed -> {
                        currentOnRenamed(uri, newName, outcome.uri.toString(), outcome.displayName)
                        showMainThreadToast(context, "Renamed to \"$newName\"", Toast.LENGTH_SHORT)
                    }
                    is MediaRenameResult.PermissionRequired -> {
                        pendingUri = uri
                        pendingNewName = newName
                        try {
                            consentLauncher.launch(IntentSenderRequest.Builder(outcome.intentSender).build())
                        } catch (_: Exception) {
                            pendingUri = null
                            pendingNewName = null
                            showMainThreadToast(context, "Could not request Android's rename confirmation.", Toast.LENGTH_LONG)
                        }
                    }
                    MediaRenameResult.Failed -> {
                        showMainThreadToast(context, "Could not rename this video file.", Toast.LENGTH_LONG)
                    }
                }
            }
        }
    }
}

private fun showMainThreadToast(context: Context, message: String, duration: Int) {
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
        Toast.makeText(context, "Direct file paths cannot be opened by external apps", Toast.LENGTH_SHORT).show()
        return
    }
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(parsed, mimeType ?: "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.safeStartActivity(
        viewIntent,
        chooserTitle = "Open Video With...",
        errorMessage = "No app available to open this video"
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
            "Selected videos",
            streams.first()
        ).apply {
            streams.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    }
    context.safeStartActivity(
        shareIntent,
        chooserTitle = "Share video${if (streams.size == 1) "" else "s"}",
        errorMessage = "No app can share these videos."
    )
}
