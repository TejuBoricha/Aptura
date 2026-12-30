package org.aptura.player.ui.library

import android.app.Activity
import android.content.IntentSender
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
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.R
import org.aptura.player.core.media.MediaMover
import org.aptura.player.core.media.MoveOutcome
import org.aptura.player.core.platform.AppText

/** Starts user-consented in-place media moving; [onMoved] fires after the file is relocated. */
data class MoveBatchResult(
    val movedUris: List<String>,
    val failedUris: List<String>,
    val destinationFolder: String
) {
    val movedCount: Int get() = movedUris.size
    val failedCount: Int get() = failedUris.size
}

class MediaMoveFlow internal constructor(
    private val start: (List<String>, String, ((MoveBatchResult) -> Unit)?) -> Unit
) {
    fun moveAll(uris: List<String>, destinationFolder: String, onFinished: ((MoveBatchResult) -> Unit)? = null) =
        start(uris, destinationFolder, onFinished)
}

/** What the move flow needs from the platform: [MediaMover] in the app, a fake in tests. */
internal interface InPlaceMoveEngine {
    fun moveInPlace(uriString: String, destinationPath: String): MoveOutcome
    fun requestBatchWriteConsent(uris: List<String>): IntentSender?
}

private class MediaMoverEngine(private val mover: MediaMover) : InPlaceMoveEngine {
    override fun moveInPlace(uriString: String, destinationPath: String): MoveOutcome =
        mover.moveInPlace(uriString, destinationPath)

    override fun requestBatchWriteConsent(uris: List<String>): IntentSender? = mover.requestBatchWriteConsent(uris)
}

/**
 * Manages the in-place move flow for MediaStore items using Scoped Storage metadata updates.
 *
 * For single or batch items, this prompts Android's native write consent ("Allow Aptura to modify [N] video(s)?")
 * via [MediaStore.createWriteRequest] (API 30+) instead of the confusing and alarming "delete" prompt.
 */
@Composable
fun rememberMediaMoveFlow(onMoved: (uri: String) -> Unit): MediaMoveFlow {
    val context = LocalContext.current
    val engine = remember(context) { MediaMoverEngine(MediaMover(context)) }
    return rememberMediaMoveFlow(onMoved, engine)
}

@Composable
internal fun rememberMediaMoveFlow(onMoved: (uri: String) -> Unit, mover: InPlaceMoveEngine): MediaMoveFlow {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentOnMoved by rememberUpdatedState(onMoved)

    var moveQueue by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var currentDestination by rememberSaveable { mutableStateOf("") }
    var awaitingConsentUri by rememberSaveable { mutableStateOf<String?>(null) }
    var awaitingBatchConsent by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var completionCallback by remember { mutableStateOf<((MoveBatchResult) -> Unit)?>(null) }
    var movedUris by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var failedUris by rememberSaveable { mutableStateOf(emptyList<String>()) }

    // One contract object for the life of this composable. The contract is a key of the launcher's registration,
    // so a new object on every recomposition unregistered the launcher and registered it again each time the
    // queue changed; the effect below launches the dialog right after an IO hop, where that could fail.
    val consentContract = remember { ActivityResultContracts.StartIntentSenderForResult() }
    val consentLauncher = rememberLauncherForActivityResult(
        contract = consentContract
    ) { result ->
        val batch = awaitingBatchConsent
        val destination = currentDestination
        if (batch.isNotEmpty()) {
            if (result.resultCode == Activity.RESULT_OK) {
                // [awaitingBatchConsent] stays set until the batch has finished. It is what tells the effect below to
                // leave the queue alone: clearing it here, while the queue still held every video, made the effect
                // start moving the same videos a second time next to this loop (audit DATA-08). It also keeps a second
                // move request out ("already in progress") for as long as the batch runs.
                coroutineScope.launch {
                    try {
                        val newlyMoved = mutableListOf<String>()
                        val newlyFailed = mutableListOf<String>()
                        withContext(Dispatchers.IO) {
                            for (uri in batch) {
                                val outcome = try {
                                    mover.moveInPlace(uri, destination)
                                } catch (e: Exception) {
                                    MoveOutcome.Failed(e.message ?: AppText.get(R.string.library_could_not_move_this_video))
                                }
                                when (outcome) {
                                    MoveOutcome.Moved -> {
                                        newlyMoved += uri
                                        withContext(Dispatchers.Main) { currentOnMoved(uri) }
                                    }
                                    is MoveOutcome.Failed, is MoveOutcome.NeedsConsent -> {
                                        newlyFailed += uri
                                    }
                                }
                            }
                        }
                        movedUris = movedUris + newlyMoved
                        failedUris = failedUris + newlyFailed
                        if (newlyMoved.isEmpty() && newlyFailed.isNotEmpty()) {
                            showMainThreadToast(context, AppText.get(R.string.library_could_not_move_files_to_destination), Toast.LENGTH_SHORT)
                        }
                    } finally {
                        // Keep awaitingBatchConsent set while moveQueue drains, then clear it in finally so even an
                        // unexpected exception never leaves the flow stuck or re-processes the batch via LaunchedEffect.
                        moveQueue = moveQueue.filterNot(batch.toSet()::contains)
                        awaitingBatchConsent = emptyList()
                    }
                }
            } else {
                awaitingBatchConsent = emptyList()
                failedUris = failedUris + batch
                showMainThreadToast(context, AppText.get(R.string.library_move_cancelled_no_files_were_modified), Toast.LENGTH_SHORT)
                moveQueue = moveQueue.filterNot(batch.toSet()::contains)
            }
            return@rememberLauncherForActivityResult
        }

        val uri = awaitingConsentUri
        if (uri == null) return@rememberLauncherForActivityResult
        if (result.resultCode != Activity.RESULT_OK) {
            failedUris = failedUris + uri
            showMainThreadToast(context, AppText.get(R.string.library_move_cancelled_the_file_was_not), Toast.LENGTH_SHORT)
            awaitingConsentUri = null
            moveQueue = moveQueue.dropWhile { it != uri }.drop(1)
        } else {
            coroutineScope.launch {
                when (val retry = withContext(Dispatchers.IO) { mover.moveInPlace(uri, destination) }) {
                    MoveOutcome.Moved -> {
                        movedUris = movedUris + uri
                        currentOnMoved(uri)
                    }
                    is MoveOutcome.Failed -> {
                        failedUris = failedUris + uri
                        showMainThreadToast(context, retry.message, Toast.LENGTH_LONG)
                    }
                    is MoveOutcome.NeedsConsent -> {
                        failedUris = failedUris + uri
                        showMainThreadToast(context, AppText.get(R.string.library_android_did_not_allow_modifying_this), Toast.LENGTH_LONG)
                    }
                }
                awaitingConsentUri = null
                moveQueue = moveQueue.dropWhile { it != uri }.drop(1)
            }
        }
    }

    LaunchedEffect(moveQueue, awaitingConsentUri, awaitingBatchConsent) {
        if (awaitingConsentUri != null || awaitingBatchConsent.isNotEmpty()) return@LaunchedEffect
        if (moveQueue.isEmpty()) {
            val callback = completionCallback
            if (callback != null) {
                completionCallback = null
                callback(MoveBatchResult(movedUris, failedUris, currentDestination))
            }
            return@LaunchedEffect
        }
        val uri = moveQueue.first()
        val destination = currentDestination
        when (val outcome = withContext(Dispatchers.IO) { mover.moveInPlace(uri, destination) }) {
            MoveOutcome.Moved -> {
                movedUris = movedUris + uri
                currentOnMoved(uri)
                moveQueue = moveQueue.drop(1)
            }
            is MoveOutcome.NeedsConsent -> {
                awaitingConsentUri = uri
                try {
                    consentLauncher.launch(IntentSenderRequest.Builder(outcome.intentSender).build())
                } catch (_: Exception) {
                    awaitingConsentUri = null
                    val newFailed = failedUris + uri
                    failedUris = newFailed
                    showMainThreadToast(context, AppText.get(R.string.library_could_not_request_androids_move_confirmation), Toast.LENGTH_LONG)
                    val remaining = moveQueue.dropWhile { it != uri }.drop(1)
                    moveQueue = remaining
                    if (remaining.isEmpty()) {
                        val callback = completionCallback
                        completionCallback = null
                        callback?.invoke(MoveBatchResult(movedUris, newFailed, currentDestination))
                    }
                }
            }
            is MoveOutcome.Failed -> {
                failedUris = failedUris + uri
                showMainThreadToast(context, outcome.message, Toast.LENGTH_LONG)
                moveQueue = moveQueue.drop(1)
            }
        }
    }

    return remember(mover, consentLauncher) {
        MediaMoveFlow { uris, destinationFolder, onFinished ->
            if (moveQueue.isNotEmpty() || awaitingConsentUri != null || awaitingBatchConsent.isNotEmpty()) {
                showMainThreadToast(context, AppText.get(R.string.library_a_move_operation_is_already_in), Toast.LENGTH_SHORT)
                onFinished?.invoke(MoveBatchResult(emptyList(), uris.distinct(), destinationFolder))
            } else {
                val uniqueUris = uris.distinct()
                if (uniqueUris.isEmpty()) {
                    onFinished?.invoke(MoveBatchResult(emptyList(), emptyList(), destinationFolder))
                    return@MediaMoveFlow
                }
                movedUris = emptyList()
                failedUris = emptyList()
                currentDestination = destinationFolder
                completionCallback = onFinished

                if (uniqueUris.size > 1 &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    uniqueUris.all { it.toUri().authority == MediaStore.AUTHORITY }
                ) {
                    val sender = mover.requestBatchWriteConsent(uniqueUris)
                    if (sender != null) {
                        try {
                            awaitingBatchConsent = uniqueUris
                            moveQueue = uniqueUris
                            consentLauncher.launch(IntentSenderRequest.Builder(sender).build())
                            return@MediaMoveFlow
                        } catch (_: Exception) {
                            awaitingBatchConsent = emptyList()
                            moveQueue = emptyList()
                            failedUris = uniqueUris
                            val callback = completionCallback
                            completionCallback = null
                            callback?.invoke(MoveBatchResult(emptyList(), uniqueUris, destinationFolder))
                            showMainThreadToast(context, AppText.get(R.string.library_could_not_request_androids_move_confirmation), Toast.LENGTH_LONG)
                            return@MediaMoveFlow
                        }
                    }
                }
                moveQueue = uniqueUris
            }
        }
    }
}
