package org.aptura.player.ui.library

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import org.aptura.player.R
import org.aptura.player.core.media.DeleteOutcome
import org.aptura.player.core.media.MediaDeleter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.core.platform.AppText

/** Starts user-consented deletion; [onDeleted] fires only after Android confirms the operation. */
data class DeleteBatchResult(
    val deletedUris: List<String>,
    val failedUris: List<String>
) {
    val deletedCount: Int get() = deletedUris.size
    val failedCount: Int get() = failedUris.size
}

class MediaDeleteFlow internal constructor(
    private val start: (List<String>, ((DeleteBatchResult) -> Unit)?) -> Unit,
    private val resume: (List<String>, (DeleteBatchResult) -> Unit) -> Boolean
) {
    fun delete(uri: String) = start(listOf(uri), null)

    fun deleteAll(uris: List<String>, onFinished: ((DeleteBatchResult) -> Unit)? = null) = start(uris, onFinished)

    /**
     * Deletes [uris], or picks up the deletion of exactly these files that was under way, or already done, when Android
     * recreated the screen. [onFinished] cannot be saved with the screen, so without this its result was lost.
     */
    fun resumeOrDeleteAll(uris: List<String>, onFinished: (DeleteBatchResult) -> Unit) {
        if (!resume(uris, onFinished)) start(uris, onFinished)
    }
}

/** What the delete flow needs from the platform: [MediaDeleter] and [MediaStore] in the app, a fake in tests. */
internal interface MediaDeleteEngine {
    fun delete(uri: String): DeleteOutcome
    fun requestBatchDeleteConsent(uris: List<String>): android.content.IntentSender?
}

private class DefaultMediaDeleteEngine(
    private val context: android.content.Context,
    private val deleter: MediaDeleter = MediaDeleter(context)
) : MediaDeleteEngine {
    override fun delete(uri: String): DeleteOutcome = deleter.delete(uri)

    override fun requestBatchDeleteConsent(uris: List<String>): android.content.IntentSender? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            uris.size > 1 &&
            uris.all { it.toUri().authority == MediaStore.AUTHORITY }
        ) {
            return MediaStore.createDeleteRequest(
                context.contentResolver,
                uris.map(Uri::parse)
            ).intentSender
        }
        return null
    }
}

internal val LocalMediaDeleteEngine = staticCompositionLocalOf<MediaDeleteEngine?> { null }

/**
 * Remembers the whole delete journey: direct delete when Android allows it, the system consent dialog
 * when it doesn't, and an honest message when neither is possible. Used by every delete entry point so the
 * app can never report a deletion that didn't happen (audit P0-06).
 */
@Composable
fun rememberMediaDeleteFlow(onDeleted: (uri: String) -> Unit): MediaDeleteFlow {
    val context = LocalContext.current
    val localEngine = LocalMediaDeleteEngine.current
    val engine = remember(context, localEngine) { localEngine ?: DefaultMediaDeleteEngine(context) }
    return rememberMediaDeleteFlow(onDeleted, engine)
}

@Composable
internal fun rememberMediaDeleteFlow(
    onDeleted: (uri: String) -> Unit,
    deleter: MediaDeleteEngine
): MediaDeleteFlow {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    var deleteQueue by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var awaitingConsentUri by rememberSaveable { mutableStateOf<String?>(null) }
    var awaitingBatchConsent by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var completionCallback by remember { mutableStateOf<((DeleteBatchResult) -> Unit)?>(null) }
    var deletedUris by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var failedUris by rememberSaveable { mutableStateOf(emptyList<String>()) }

    // One contract object for the life of this composable. The contract is a key of the launcher's registration,
    // so a new object on every recomposition unregistered the launcher and registered it again each time the
    // queue changed. The effect below launches the consent dialog right after a `withContext(Dispatchers.IO)`,
    // and under the Compose test dispatcher it resumes on an IO worker thread, where that launch could land
    // between the unregister and the register on the main thread and fail as an unregistered launcher.
    val consentContract = remember { ActivityResultContracts.StartIntentSenderForResult() }
    val consentLauncher = rememberLauncherForActivityResult(
        contract = consentContract
    ) { result ->
        val batch = awaitingBatchConsent
        if (batch.isNotEmpty()) {
            awaitingBatchConsent = emptyList()
            val newDeleted: List<String>
            val newFailed: List<String>
            if (result.resultCode == Activity.RESULT_OK) {
                newDeleted = deletedUris + batch
                newFailed = failedUris
                deletedUris = newDeleted
                batch.forEach(currentOnDeleted)
            } else {
                newDeleted = deletedUris
                newFailed = failedUris + batch
                failedUris = newFailed
                showMainThreadToast(context, AppText.get(R.string.library_deletion_cancelled_the_files_were_kept), Toast.LENGTH_SHORT)
            }
            deleteQueue = deleteQueue.filterNot(batch.toSet()::contains)
            completionCallback?.invoke(DeleteBatchResult(newDeleted, newFailed))
            completionCallback = null
            return@rememberLauncherForActivityResult
        }
        val uri = awaitingConsentUri
        if (uri == null) return@rememberLauncherForActivityResult
        if (result.resultCode != Activity.RESULT_OK) {
            val newFailed = failedUris + uri
            failedUris = newFailed
            showMainThreadToast(context, AppText.get(R.string.library_deletion_cancelled_the_file_was_kept), Toast.LENGTH_SHORT)
            awaitingConsentUri = null
            val remaining = deleteQueue.dropWhile { it != uri }.drop(1)
            deleteQueue = remaining
            if (remaining.isEmpty()) {
                completionCallback?.invoke(DeleteBatchResult(deletedUris, newFailed))
                completionCallback = null
            }
            return@rememberLauncherForActivityResult
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            // Android 10: the consent only grants access; the app must repeat the delete itself.
            coroutineScope.launch {
                var updatedDeleted = deletedUris
                var updatedFailed = failedUris
                when (val retry = withContext(Dispatchers.IO) { deleter.delete(uri) }) {
                    DeleteOutcome.Deleted -> {
                        updatedDeleted = updatedDeleted + uri
                        deletedUris = updatedDeleted
                        currentOnDeleted(uri)
                    }
                    is DeleteOutcome.Failed -> {
                        updatedFailed = updatedFailed + uri
                        failedUris = updatedFailed
                        showMainThreadToast(context, retry.message, Toast.LENGTH_LONG)
                    }
                    is DeleteOutcome.NeedsConsent -> {
                        updatedFailed = updatedFailed + uri
                        failedUris = updatedFailed
                        showMainThreadToast(context, AppText.get(R.string.library_android_did_not_allow_the_deletion), Toast.LENGTH_LONG)
                    }
                }
                awaitingConsentUri = null
                val remaining = deleteQueue.dropWhile { it != uri }.drop(1)
                deleteQueue = remaining
                if (remaining.isEmpty()) {
                    completionCallback?.invoke(DeleteBatchResult(updatedDeleted, updatedFailed))
                    completionCallback = null
                }
            }
            return@rememberLauncherForActivityResult
        } else {
            val newDeleted = deletedUris + uri
            deletedUris = newDeleted
            currentOnDeleted(uri)
            awaitingConsentUri = null
            val remaining = deleteQueue.dropWhile { it != uri }.drop(1)
            deleteQueue = remaining
            if (remaining.isEmpty()) {
                completionCallback?.invoke(DeleteBatchResult(newDeleted, failedUris))
                completionCallback = null
            }
        }
    }

    LaunchedEffect(deleteQueue, awaitingConsentUri, awaitingBatchConsent) {
        if (awaitingConsentUri != null || awaitingBatchConsent.isNotEmpty()) return@LaunchedEffect
        if (deleteQueue.isEmpty()) {
            completionCallback?.invoke(DeleteBatchResult(deletedUris, failedUris))
            completionCallback = null
            return@LaunchedEffect
        }
        val uri = deleteQueue.first()
        when (val outcome = withContext(Dispatchers.IO) { deleter.delete(uri) }) {
            DeleteOutcome.Deleted -> {
                deletedUris = deletedUris + uri
                currentOnDeleted(uri)
                deleteQueue = deleteQueue.drop(1)
            }
            is DeleteOutcome.NeedsConsent -> {
                awaitingConsentUri = uri
                try {
                    consentLauncher.launch(IntentSenderRequest.Builder(outcome.intentSender).build())
                } catch (_: Exception) {
                    awaitingConsentUri = null
                    val newFailed = failedUris + uri
                    failedUris = newFailed
                    showMainThreadToast(context, AppText.get(R.string.library_could_not_request_androids_delete_confirmation), Toast.LENGTH_LONG)
                    val remaining = deleteQueue.dropWhile { it != uri }.drop(1)
                    deleteQueue = remaining
                    if (remaining.isEmpty()) {
                        completionCallback?.invoke(DeleteBatchResult(deletedUris, newFailed))
                        completionCallback = null
                    }
                }
            }
            is DeleteOutcome.Failed -> {
                failedUris = failedUris + uri
                showMainThreadToast(context, outcome.message, Toast.LENGTH_LONG)
                deleteQueue = deleteQueue.drop(1)
            }
        }
    }

    return remember(deleter, consentLauncher) {
        val resume = { uris: List<String>, onFinished: (DeleteBatchResult) -> Unit ->
            val done = deletedUris + failedUris
            val open = (deleteQueue + awaitingBatchConsent + listOfNotNull(awaitingConsentUri)).distinct()
            when {
                uris.isEmpty() || (done + open).toSet() != uris.toSet() -> false
                open.isEmpty() -> {
                    onFinished(DeleteBatchResult(deletedUris, failedUris))
                    true
                }
                else -> {
                    completionCallback = onFinished
                    true
                }
            }
        }
        val start: (List<String>, ((DeleteBatchResult) -> Unit)?) -> Unit = start@{ uris, onFinished ->
            if (deleteQueue.isNotEmpty() || awaitingConsentUri != null || awaitingBatchConsent.isNotEmpty()) {
                showMainThreadToast(context, AppText.get(R.string.library_a_deletion_is_already_in_progress), Toast.LENGTH_SHORT)
                onFinished?.invoke(DeleteBatchResult(deletedUris = emptyList(), failedUris = uris.distinct()))
            } else {
                val uniqueUris = uris.distinct()
                if (uniqueUris.isEmpty()) {
                    onFinished?.invoke(DeleteBatchResult(emptyList(), emptyList()))
                    return@start
                }
                deletedUris = emptyList()
                failedUris = emptyList()
                completionCallback = onFinished
                val batchSender = deleter.requestBatchDeleteConsent(uniqueUris)
                if (batchSender != null) {
                    try {
                        awaitingBatchConsent = uniqueUris
                        deleteQueue = uniqueUris
                        consentLauncher.launch(IntentSenderRequest.Builder(batchSender).build())
                    } catch (_: Exception) {
                        awaitingBatchConsent = emptyList()
                        deleteQueue = emptyList()
                        failedUris = uniqueUris
                        completionCallback?.invoke(DeleteBatchResult(emptyList(), failedUris))
                        completionCallback = null
                        showMainThreadToast(context, AppText.get(R.string.library_could_not_request_androids_delete_confirmation), Toast.LENGTH_LONG)
                    }
                } else {
                    deleteQueue = uniqueUris
                }
            }
        }
        MediaDeleteFlow(start, resume)
    }
}

/** Android's system trash request; only MediaStore items can use this action. */
class MediaTrashFlow internal constructor(private val start: (List<String>) -> Boolean) {
    fun trash(uris: List<String>): Boolean = start(uris)
}

internal fun canMoveToSystemTrash(uris: List<String>): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        uris.isNotEmpty() &&
        uris.all { it.toUri().authority == MediaStore.AUTHORITY }

@Composable
fun rememberMediaTrashFlow(onTrashed: (List<String>) -> Unit): MediaTrashFlow {
    val context = LocalContext.current
    val currentOnTrashed by rememberUpdatedState(onTrashed)
    var trashUris by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val contract = remember { ActivityResultContracts.StartIntentSenderForResult() }
    val launcher = rememberLauncherForActivityResult(
        contract = contract
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            showMainThreadToast(
                context,
                AppText.get(R.string.library_moved_to_android_trash),
                Toast.LENGTH_SHORT
            )
            currentOnTrashed(trashUris)
        } else {
            showMainThreadToast(context, AppText.get(R.string.library_items_were_not_moved_to_trash), Toast.LENGTH_SHORT)
        }
        trashUris = emptyList()
    }

    return remember(launcher) {
        MediaTrashFlow { uris ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !canMoveToSystemTrash(uris)) {
                false
            } else {
                try {
                    val parsedUris = uris.map(String::toUri)
                    trashUris = uris.distinct()
                    val sender = MediaStore.createTrashRequest(context.contentResolver, parsedUris, true).intentSender
                    launcher.launch(IntentSenderRequest.Builder(sender).build())
                    true
                } catch (_: Exception) {
                    trashUris = emptyList()
                    showMainThreadToast(context, AppText.get(R.string.library_could_not_request_androids_trash_confirmation), Toast.LENGTH_LONG)
                    false
                }
            }
        }
    }
}
