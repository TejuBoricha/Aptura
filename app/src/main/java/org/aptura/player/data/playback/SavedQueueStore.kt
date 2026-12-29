package org.aptura.player.data.playback

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.aptura.player.domain.model.DomainPlaybackQueue
import org.aptura.player.domain.model.SavedQueue
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Keeps the last queue in one small file of its own (launch audit ADD-02). It is not a setting: it changes with every
 * video, and writing it must not make everything that follows the settings run again. Losing it only loses the queue.
 */
class SavedQueueStore(
    private val file: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val mutex = Mutex()

    /** Writes the queue whenever it has rested for a moment. An emptied queue is not written: that is the player closing. */
    fun follow(queue: StateFlow<DomainPlaybackQueue>, scope: CoroutineScope): Job = scope.launch {
        queue.mapNotNull { SavedQueue.of(it) }.distinctUntilChanged().collectLatest {
            delay(SAVE_DELAY_MS)
            save(it)
        }
    }

    suspend fun save(queue: SavedQueue): Unit = locked<Unit> {
        val json = JSONObject().put("index", queue.currentIndex).put("uris", JSONArray(queue.uris))
        val fresh = File(file.path + ".new")
        try {
            fresh.writeText(json.toString())
            if (!fresh.renameTo(file)) fresh.delete()
        } catch (_: IOException) {
            // A full disk: the queue saved before stays.
            fresh.delete()
        }
    }

    /** Null when there is none, or the file cannot be read. */
    suspend fun load(): SavedQueue? = locked {
        try {
            val json = JSONObject(file.readText())
            val uris = json.getJSONArray("uris")
            SavedQueue(List(uris.length()) { uris.getString(it) }, json.getInt("index"))
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    suspend fun clear() {
        locked { file.delete() }
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(ioDispatcher) { mutex.withLock { block() } }

    companion object {
        const val SAVE_DELAY_MS = 1_000L
        const val FILE_NAME = "last_queue.json"
    }
}
