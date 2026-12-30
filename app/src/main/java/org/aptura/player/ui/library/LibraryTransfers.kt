package org.aptura.player.ui.library

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aptura.player.R
import org.aptura.player.core.media.MediaMover
import org.aptura.player.core.media.MediaTransferFailure
import org.aptura.player.core.media.MediaTransferJob
import org.aptura.player.core.media.MediaTransferProgress
import org.aptura.player.core.media.VideoTransfers
import org.aptura.player.core.platform.AppText
import org.aptura.player.ui.components.ApturaDialog

/** What the transfers need from the screen, read when it is used, so that it is never out of date. */
internal class TransferHost(
    val videos: List<VideoCardUiModel>,
    val moveFlow: MediaMoveFlow,
    /** Removes the originals of a move, and keeps what is known about the videos. */
    val removeOriginals: MediaDeleteFlow,
    val onRefresh: () -> Unit
)

/**
 * The one copy or move of the library, from choosing a folder to saying how it ended. The copy itself outlives this:
 * [transfers] keeps the job, and a recreated screen finds it again and goes on from there.
 */
@Stable
internal class LibraryTransfers(
    private val transfers: VideoTransfers,
    private val selection: LibrarySelection,
    private val context: Context,
    private val scope: CoroutineScope,
    hostState: State<TransferHost>,
    savedResult: MutableState<TransferResultMessage?>,
    savedDeletingOriginalsOf: MutableState<String?>
) {
    private val host by hostState
    private val mover = MediaMover(context)

    /** How the last transfer ended, until the person has read it. */
    var result by savedResult

    /** The move whose originals the person agreed to remove. Saved: they must not be asked twice. */
    private var deletingOriginalsOf by savedDeletingOriginalsOf

    var job by mutableStateOf<MediaTransferJob?>(null)
        private set
    private var liveProgress by mutableStateOf<MediaTransferProgress?>(null)
    private var isCancelling by mutableStateOf(false)

    /** A finished copy that waits for the answer whether its originals may be removed. */
    var askAboutOriginalsOf by mutableStateOf<MediaTransferJob?>(null)
        private set

    // Not saved on purpose. The journal keeps a transfer until the person has answered, so a recreated screen has to look
    // at it again. When this was saved, the question never came back and every later transfer was refused (BUG-02).
    private var handledId: String? = null

    /** What the dock and the details show, or null when nothing is being copied. */
    val underWay: TransferStatus?
        get() = job?.takeUnless { it.copyFinished }?.let { job ->
            val progress = liveProgress ?: MediaTransferProgress(
                completedFiles = job.copiedUris.size,
                totalFiles = job.totalFiles,
                copiedBytes = job.inProgressBytes,
                totalBytes = if (job.totalFiles == 1) job.inProgressSourceSize else 0L,
                currentName = job.inProgressSource?.substringAfterLast('/').orEmpty()
            )
            TransferStatus(progress, isMove = job.isMove, isCancelling = isCancelling)
        }

    /** Puts the videos into a folder of the library: moved in place where Android can do that, copied otherwise. */
    fun sendTo(folder: String, folderLabel: String, uris: List<String>, isMove: Boolean, fromClipboard: Boolean) {
        scope.launch {
            val inPlace = isMove && withContext(Dispatchers.IO) { mover.canMoveAllInPlace(uris, folder) }
            if (!inPlace) {
                start(uris, folder, isMove, fromClipboard)
                return@launch
            }
            host.moveFlow.moveAll(uris, folder) { batch ->
                selection.clearIfAnyOf(uris)
                if (fromClipboard) selection.forget(batch.movedUris)
                host.onRefresh()
                movedInPlaceMessage(batch, folderLabel)?.let { result = it }
            }
        }
    }

    /** Copies the videos to [destination], a library folder or one picked with Android's folder picker. */
    fun start(uris: List<String>, destination: String, isMove: Boolean, fromClipboard: Boolean) {
        if (uris.isEmpty()) return
        val next = MediaTransferJob(
            id = UUID.randomUUID().toString(),
            sources = uris,
            destination = destination,
            isMove = isMove,
            fromClipboard = fromClipboard
        )
        isCancelling = false
        scope.launch {
            when (transfers.start(next)) {
                VideoTransfers.Start.STARTED -> job = next
                VideoTransfers.Start.ALREADY_RUNNING ->
                    refuse(AppText.get(R.string.library_another_transfer_is_already_running_wait), Toast.LENGTH_SHORT)
                VideoTransfers.Start.UNFINISHED ->
                    refuse(AppText.get(R.string.library_finish_or_cancel_the_previous_transfer), Toast.LENGTH_LONG)
            }
        }
    }

    private suspend fun refuse(reason: String, length: Int) {
        job = transfers.current()
        Toast.makeText(context, reason, length).show()
    }

    fun cancel() {
        isCancelling = true
        job?.let { transfers.cancel(it.id) }
    }

    suspend fun findUnfinished() {
        job = transfers.current()
    }

    suspend fun follow(jobId: String) {
        transfers.observe(jobId).collect { update ->
            liveProgress = update.progress
            val latest = update.job
            if (latest == null) {
                if (job?.id == jobId) job = null
                return@collect
            }
            job = latest
            if (latest.id != jobId || handledId == latest.id) return@collect
            when {
                latest.cancelled -> if (!update.isActive) handle(latest, ::finishCancelled)
                latest.copyFinished -> handle(latest, ::finishCopied)
                update.isActive -> Unit
                latest.failure != null -> handle(latest, ::finishFailed)
                // Continue from the journal instead of starting over.
                update.wasInterrupted -> transfers.resume(jobId)
                // It ended without saying how. Never claim a transfer the journal cannot name.
                else -> handle(latest.copy(failure = MediaTransferFailure.UNKNOWN), ::finishFailed)
            }
        }
    }

    private fun handle(job: MediaTransferJob, finish: (MediaTransferJob) -> Unit) {
        handledId = job.id
        finish(job)
    }

    private fun finishCancelled(job: MediaTransferJob) = finish(job, cancelledMessage(job))

    private fun finishFailed(job: MediaTransferJob) = finish(job, failedMessage(job))

    private fun finishCopied(job: MediaTransferJob) {
        when {
            job.failure != null -> finishFailed(job)
            job.isMove && job.copiedUris.isNotEmpty() ->
                // A question first, so that the person understands why Android asks about deleting next.
                if (deletingOriginalsOf == job.id) removeOriginals(job) else askAboutOriginalsOf = job
            else -> {
                if (job.fromClipboard) selection.forget(job.copiedUris)
                finish(job, copiedMessage(job, titles()))
            }
        }
    }

    /** The answer to [askAboutOriginalsOf]: yes, the move may be completed. */
    fun removeOriginals(job: MediaTransferJob) {
        askAboutOriginalsOf = null
        val wasUnderWay = deletingOriginalsOf == job.id
        deletingOriginalsOf = job.id
        val titles = titles()
        val onFinished: (DeleteBatchResult) -> Unit = { deletion ->
            deletingOriginalsOf = null
            if (job.fromClipboard) selection.forget(deletion.deletedUris)
            finish(job, moveResultMessage(job, deletion.deletedUris, deletion.failedUris, titles))
        }
        if (wasUnderWay) {
            host.removeOriginals.resumeOrDeleteAll(job.copiedUris, onFinished)
        } else {
            host.removeOriginals.deleteAll(job.copiedUris, onFinished)
        }
    }

    /** The answer to [askAboutOriginalsOf]: no, it stays a copy. */
    fun keepOriginals(job: MediaTransferJob) {
        askAboutOriginalsOf = null
        if (job.fromClipboard) selection.forget(job.copiedUris)
        finish(job, originalsKeptMessage(job))
    }

    private fun titles(): Map<String, String> = host.videos.associate { it.uri to it.title }

    private fun finish(ended: MediaTransferJob, message: TransferResultMessage) {
        selection.clearIfAnyOf(ended.sources)
        if (ended.copiedUris.isNotEmpty()) host.onRefresh()
        result = message
        scope.launch { transfers.clear(ended.id) }
        if (job?.id == ended.id) {
            job = null
            liveProgress = null
            isCancelling = false
        }
    }
}

@Composable
internal fun rememberLibraryTransfers(
    transfers: VideoTransfers,
    selection: LibrarySelection,
    host: TransferHost
): LibraryTransfers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentHost = rememberUpdatedState(host)
    val result = rememberSaveable(stateSaver = TransferResultMessage.Saver) { mutableStateOf<TransferResultMessage?>(null) }
    val deletingOriginalsOf = rememberSaveable { mutableStateOf<String?>(null) }
    val state = remember(transfers, selection, context, scope) {
        LibraryTransfers(transfers, selection, context, scope, currentHost, result, deletingOriginalsOf)
    }
    LaunchedEffect(state) { state.findUnfinished() }
    LaunchedEffect(state, state.job?.id) { state.job?.id?.let { state.follow(it) } }
    return state
}

/** Asks for a folder with Android's picker, then copies or moves the videos there. */
@Composable
internal fun rememberFolderPickerForTransfer(
    transfers: LibraryTransfers
): (uris: List<String>, isMove: Boolean, fromClipboard: Boolean) -> Unit {
    val context = LocalContext.current
    // Saved: the picker is another app, and Android may close this one meanwhile.
    var waitingUris by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var waitingIsMove by rememberSaveable { mutableStateOf(false) }
    var waitingFromClipboard by rememberSaveable { mutableStateOf(false) }
    val contract = remember { ActivityResultContracts.OpenDocumentTree() }
    val picker = rememberLauncherForActivityResult(contract) { destination ->
        val uris = waitingUris.distinct()
        waitingUris = emptyList()
        if (destination == null) {
            Toast.makeText(context, AppText.get(R.string.library_folder_selection_cancelled_source_files), Toast.LENGTH_SHORT).show()
        } else {
            transfers.start(uris, destination.toString(), waitingIsMove, waitingFromClipboard)
        }
    }
    return { uris, isMove, fromClipboard ->
        waitingUris = uris
        waitingIsMove = isMove
        waitingFromClipboard = fromClipboard
        picker.launch(null)
    }
}

/** Everything a transfer shows on top of the library: its details, the question about the originals and the result. */
@Composable
internal fun LibraryTransferDialogs(transfers: LibraryTransfers, detailsOpen: Boolean, onHideDetails: () -> Unit) {
    val underWay = transfers.underWay
    if (underWay != null && detailsOpen) {
        TransferProgressDialog(
            progress = underWay.progress,
            isMove = underWay.isMove,
            isCancelling = underWay.isCancelling,
            onCancel = transfers::cancel,
            onHide = onHideDetails
        )
    }
    transfers.result?.let { result ->
        ApturaDialog(
            onDismissRequest = { transfers.result = null },
            title = result.title,
            message = result.message,
            confirmLabel = stringResource(R.string.library_ok),
            onConfirm = { transfers.result = null },
            dismissLabel = null
        )
    }
    transfers.askAboutOriginalsOf?.let { job ->
        ApturaDialog(
            onDismissRequest = { transfers.keepOriginals(job) },
            title = stringResource(R.string.library_remove_original_from_device),
            message = pluralStringResource(R.plurals.library_remove_originals_message, job.copiedUris.size),
            confirmLabel = stringResource(R.string.common_continue),
            onConfirm = { transfers.removeOriginals(job) },
            dismissLabel = stringResource(R.string.library_keep_original),
            onDismiss = { transfers.keepOriginals(job) }
        )
    }
}
