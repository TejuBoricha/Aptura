package org.aptura.player.core.media

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Copies and moves videos into another folder, one job at a time, also while the app is closed. The library screen
 * works with this and never sees how a job is stored or run (launch audit IMP-18).
 */
interface VideoTransfers {

    enum class Start {
        STARTED,

        /** Another job is being copied right now. */
        ALREADY_RUNNING,

        /** An earlier job still waits for an answer; overwriting it would strand its copies. */
        UNFINISHED
    }

    /** What is known about a job each time something about it changes. */
    data class Update(
        /** The job as stored, which can be another one than was asked about; null once it was cleared. */
        val job: MediaTransferJob?,
        val isActive: Boolean,
        /** Nothing runs and nothing failed: Android stopped the work, and [resume] continues it. */
        val wasInterrupted: Boolean,
        val progress: MediaTransferProgress?
    )

    /** The job that was started and not cleared yet, if any. */
    suspend fun current(): MediaTransferJob?

    fun observe(jobId: String): Flow<Update>

    suspend fun start(job: MediaTransferJob): Start

    fun resume(jobId: String)

    fun cancel(jobId: String)

    /** Forgets a job once the person has seen how it ended, with its half-written file and its folder permission. */
    suspend fun clear(jobId: String)

    /** For previews and tests without transfers. Starting one is a wiring mistake, so it fails instead of doing nothing. */
    object None : VideoTransfers {
        override suspend fun current(): MediaTransferJob? = null
        override fun observe(jobId: String): Flow<Update> = emptyFlow()
        override suspend fun start(job: MediaTransferJob): Start = error("No VideoTransfers was given to this screen")
        override fun resume(jobId: String) = Unit
        override fun cancel(jobId: String) = Unit
        override suspend fun clear(jobId: String) = Unit
    }
}
