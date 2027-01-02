@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.aptura.player.data.playback

import org.aptura.player.core.playback.AudioEnhancementController
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.util.Size
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.TsExtractor
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import org.aptura.player.domain.model.DecoderStrategy
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.repository.AndroidSidecarSubtitleResolver
import org.aptura.player.data.repository.MediaRepositoryImpl
import org.aptura.player.domain.usecase.ItemStartSettings
import org.aptura.player.domain.usecase.PlaybackDefaults
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Thread-safe provider for the active Media3 player session and domain PlaybackController bridge.
 * Configures movie audio attributes, automatic audio focus, audio-becoming-noisy handling, the real audio-delay
 * processor, and the codec selector that implements the Auto / Hardware / Software decoder strategies.
 */
object PlayerManager {

    @Volatile
    private var controllerInstance: Media3PlaybackController? = null

    /** Work that must live exactly as long as the player does, with or without a screen (audit FUNC-05). */
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Saves how far the person got in each video. */
    private var progressRecorder: PlaybackProgressRecorder? = null
    private var progressRecorderJob: Job? = null

    private var privateModeJob: Job? = null

    @Volatile
    private var isPrivateModeActive: Boolean = false

    /**
     * The equalizer, bass boost, virtualizer and loudness effects, bound to the player's audio session. They live here,
     * beside the player, so the sound keeps them when the screen is swiped away. Screens borrow this controller.
     */
    private var audioEnhancementInstance: AudioEnhancementController? = null
    private var effectsFollowerJob: Job? = null

    private var savedQueueStore: SavedQueueStore? = null
    private var savedQueueJob: Job? = null

    /** The last queue, on disk. One for the process, so a write and a read never cross. */
    @Synchronized
    fun savedQueue(context: Context): SavedQueueStore = savedQueueStore
        ?: SavedQueueStore(File(context.applicationContext.noBackupFilesDir, SavedQueueStore.FILE_NAME))
            .also { savedQueueStore = it }

    val activeController: Media3PlaybackController?
        get() = controllerInstance

    @Volatile
    var videoDisabledForBackground: Boolean = false

    @Synchronized
    fun getOrCreate(context: Context): Media3PlaybackController {
        val existing = controllerInstance
        if (existing != null) {
            return existing
        }

        val appContext = context.applicationContext
        val codecSelector = ApturaMediaCodecSelector {
            controllerInstance?.currentDecoderStrategy ?: DecoderStrategy.AUTO
        }
        var textRendererRef: ApturaTextRenderer? = null
        val subtitleParserFactory = ApturaSubtitleParserFactory()
        val subtitleDecoderFactory = ApturaSubtitleParserFactory.asDecoderFactory(subtitleParserFactory)
        val audioDelayProcessor = AudioDelayProcessor()
        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            override fun buildTextRenderers(
                context: Context,
                output: androidx.media3.exoplayer.text.TextOutput,
                outputLooper: android.os.Looper,
                extensionRendererMode: Int,
                out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
            ) {
                val renderer = ApturaTextRenderer(output, outputLooper, subtitleDecoderFactory)
                textRendererRef = renderer
                out.add(renderer)
            }

            // Routes decoded PCM through AudioDelayProcessor so the lip-sync control really shifts the audio.
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = buildAudioSink(
                context = context,
                processor = audioDelayProcessor,
                enableFloatOutput = enableFloatOutput,
                enableAudioTrackPlaybackParams = enableAudioTrackPlaybackParams
            )
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(codecSelector)

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
            .setTsExtractorTimestampSearchBytes(1500 * TsExtractor.TS_PACKET_SIZE)
            .setSubtitleParserFactory(subtitleParserFactory)

        // Offline-only DataSource boundary (DEC-012, SEC-09): network playback throws IOException immediately.
        val offlineBaseDataSourceFactory = DataSource.Factory {
            object : DataSource {
                override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {}
                override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                    throw java.io.IOException("Network playback is forbidden. Aptura is strictly offline-only (DEC-012).")
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
                override fun getUri(): android.net.Uri? = null
                override fun close() {}
            }
        }
        val localDataSourceFactory = DefaultDataSource.Factory(appContext, offlineBaseDataSourceFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(localDataSourceFactory, extractorsFactory)
            .setSubtitleParserFactory(subtitleParserFactory)

        val player = ExoPlayer.Builder(appContext, renderersFactory)
            .setLooper(android.os.Looper.getMainLooper())
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        val settingsRepo = org.aptura.player.data.settings.ApturaSettingsRepository(appContext)
        privateModeJob?.cancel()
        privateModeJob = settingsRepo.settingsFlow
            .onEach { settings ->
                val changed = isPrivateModeActive != settings.isPrivateMode
                isPrivateModeActive = settings.isPrivateMode
                // The player may only be touched on the main thread; this scope runs elsewhere.
                if (changed) withContext(Dispatchers.Main) { controllerInstance?.refreshPrivacy() }
            }
            .launchIn(processScope)

        val database = ApturaDatabase.getInstance(appContext)
        val repository = MediaRepositoryImpl(database.mediaItemDao(), database.bookmarkDao(), appContext, database = database)
        val controller = Media3PlaybackController(
            player = player,
            apturaTextRenderer = textRendererRef,
            sidecarResolver = AndroidSidecarSubtitleResolver(appContext),
            artworkProvider = { uri -> loadArtwork(appContext, uri) },
            audioDelayProcessor = audioDelayProcessor,
            isPrivateMode = { isPrivateModeActive },
            // From the row as it is now: the queue's copy of a video dates from when the queue was built.
            itemSettings = { item ->
                val settings = settingsRepo.settingsFlow.first()
                ItemStartSettings.of(
                    repository.getVideoByUri(item.uri) ?: item,
                    PlaybackDefaults(
                        speed = settings.defaultPlaybackSpeed,
                        decoderStrategy = settings.defaultDecoderStrategy,
                        audioDelayMs = settings.defaultAudioDelayMs
                    ),
                    settingsRepo.trackLanguages(item.folderPath)
                )
            },
            // A video opened from another app has no folder of its own to remember them for.
            saveLanguages = { item, languages ->
                if (item.folderPath != MediaRepositoryImpl.EXTERNAL_FOLDER_PATH) {
                    settingsRepo.rememberTrackLanguages(item.folderPath, languages)
                }
            }
        )
        controllerInstance = controller

        processScope.launch {
            val savedMode = settingsRepo.settingsFlow.first().playMode
            // On the main thread, like every call to the player, and only while this player is still the current one.
            withContext(Dispatchers.Main) {
                if (savedMode != PlayMode.NORMAL && controllerInstance === controller) controller.setPlayMode(savedMode)
            }
        }

        // It lives with the player, not with a screen, so the sound that goes on after the task is swiped away still has
        // its position kept. On the player's thread, which reports a new video before that video's position.
        val recorder = PlaybackProgressRecorder(
            playbackState = controller.playbackState,
            playbackQueue = controller.playbackQueue,
            save = repository::saveProgressOf
        )
        progressRecorder = recorder
        progressRecorderJob = recorder.start(processScope + Dispatchers.Main)

        savedQueueJob = savedQueue(appContext).follow(controller.playbackQueue, processScope)

        // The effects follow the player's audio session from here on, whoever is looking at the screen.
        val enhancement = AudioEnhancementController()
        audioEnhancementInstance = enhancement
        effectsFollowerJob = AudioEffectsSessionFollower(controller.audioSessionIds, enhancement).start(processScope)

        ensureServiceRunning(appContext)

        return controller
    }

    /**
     * The effects controller that belongs to the player, created together with it. The screen's view model borrows it
     * and must not release it (`PlayerViewModel` is built with `ownsAudioEnhancement = false` for it).
     */
    @Synchronized
    fun getOrCreateAudioEnhancement(context: Context): AudioEnhancementController {
        getOrCreate(context)
        return checkNotNull(audioEnhancementInstance) { "the player was created without its effects" }
    }

    /**
     * Starts [ApturaPlaybackService] when the process has a player, so the player has its media session and
     * notification. Android stops that service after playback has been paused in the background for a while, but the
     * player outlives it (audit STAB-01), so the activity calls this on every start to bring the service back.
     * Starting a service that is already running does nothing.
     */
    fun ensureServiceRunning(context: Context) {
        if (controllerInstance == null) return
        val appContext = context.applicationContext
        try {
            appContext.startService(Intent(appContext, ApturaPlaybackService::class.java))
        } catch (_: IllegalStateException) {
            // The app is in the background, where Android refuses to start a service. The next start retries.
        } catch (_: SecurityException) {
            // Same: the system declined, and the player keeps working without a notification until the next start.
        }
    }

    /** Puts the position of the current video on disk now: the app is going to the background, or the screen closes. */
    @Synchronized
    fun saveProgress() {
        progressRecorder?.saveNow()
    }

    /** Lock-screen / notification artwork: a real video frame thumbnail (Android 10+). Omitted in private mode (SEC-9). */
    private fun loadArtwork(context: Context, mediaUri: String): ByteArray? {
        if (isPrivateModeActive || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val bitmap = context.contentResolver.loadThumbnail(mediaUri.toUri(), Size(512, 288), null)
            try {
                ByteArrayOutputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    out.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun release() {
        videoDisabledForBackground = false
        progressRecorderJob?.cancel()
        progressRecorderJob = null
        progressRecorder = null
        savedQueueJob?.cancel()
        savedQueueJob = null
        privateModeJob?.cancel()
        privateModeJob = null
        isPrivateModeActive = false
        effectsFollowerJob?.cancel()
        effectsFollowerJob = null
        // Effects are a limited system resource and belong to the player being released.
        audioEnhancementInstance?.releaseEffects()
        audioEnhancementInstance = null
        controllerInstance?.let { controller ->
            controller.releaseNow()
            controllerInstance = null
        }
    }
}
