package org.aptura.player

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Rational
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.VideoSize
import kotlinx.coroutines.launch
import org.aptura.player.core.platform.AppText
import org.aptura.player.core.platform.DeviceCapabilities
import org.aptura.player.core.platform.FirstFrameGate
import org.aptura.player.core.platform.holdFirstFrameUntil
import org.aptura.player.data.playback.PlayerManager
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.ui.player.PipSupport

class MainActivity : ComponentActivity() {

    private val isPipMode = mutableStateOf(false)

    /** The `ACTION_VIEW` URI that has not been handed to the UI yet. Consumed exactly once. */
    private var pendingLaunchUri by mutableStateOf<String?>(null)

    /** The playback notification was tapped and the player has not been shown for it yet. Consumed exactly once. */
    private var pendingShowPlayer by mutableStateOf(false)

    /** The launcher shortcut or the widget asked to go on with the last video. Consumed exactly once. */
    private var pendingContinueWatching by mutableStateOf(false)

    /** Mirrors the "Background Audio Playback" setting so [onStop] can honour it synchronously. */
    internal var backgroundAudioEnabled = false

    /** True only while the active navigation destination is [PlayerKey]. */
    private var isPlayerRouteActive = false

    private var screenOffReceiverRegistered = false
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                applyBackgroundOrScreenLockPolicy(isScreenInteractive = false)
            }
        }
    }

    private var observedPlayer: Player? = null
    private val pipStateListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = updatePictureInPictureParams()
        override fun onVideoSizeChanged(videoSize: VideoSize) = updatePictureInPictureParams()
        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) =
            updatePictureInPictureParams()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Only the *first* creation consumes the launching intent. After a configuration change the system
        // re-delivers the same intent; handling it again stacked a duplicate player entry (audit P1-02).
        val alreadyConsumed = savedInstanceState?.getBoolean(STATE_LAUNCH_CONSUMED, false) == true
        if (!alreadyConsumed) {
            pendingLaunchUri = launchUriFrom(intent)
            pendingShowPlayer = isShowPlayerRequest(intent)
            pendingContinueWatching = isContinueWatchingRequest(intent)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            window.attributes.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        // Protected until the settings below say whether it has to be: they load after the window can already be captured.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)

        // Edge-to-edge with transparent bars. Their icon colour follows the in-app theme, which can differ from the
        // system's own mode, so ApturaWindowChrome sets it on every theme change instead of pinning it here (F-26).
        // This call sets the icons again after every configuration change (the phone is turned). Left to itself it then
        // follows the system's mode, so it is told to keep what ApturaWindowChrome chose last.
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val barStyle = SystemBarStyle.auto(
            android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT
        ) { !bars.isAppearanceLightStatusBars }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        // The first frame waits for the saved theme, so it is never drawn in the wrong one (see FirstFrameGate).
        val firstFrameGate = FirstFrameGate()
        setContent {
            val smallestWidth = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp
            val orientationSupported = DeviceCapabilities.supportsOrientationLock(smallestWidth)
            MainNavigation(
                onThemeApplied = firstFrameGate::themeApplied,
                initialLaunchUri = pendingLaunchUri,
                onLaunchUriConsumed = { pendingLaunchUri = null },
                showPlayerRequested = pendingShowPlayer,
                onShowPlayerHandled = { pendingShowPlayer = false },
                continueWatchingRequested = pendingContinueWatching,
                onContinueWatchingHandled = { pendingContinueWatching = false },
                isPipMode = isPipMode.value,
                pipSupported = supportsPictureInPicture(),
                orientationSupported = orientationSupported,
                onEnterPip = { enterPictureInPicture() },
                onPlayerRouteActiveChanged = { active ->
                    isPlayerRouteActive = active
                    updatePictureInPictureParams()
                }
            )
        }

        findViewById<View>(android.R.id.content).holdFirstFrameUntil(firstFrameGate)

        observePlayerForPictureInPicture()
        registerScreenOffReceiver()

        lifecycleScope.launch {
            ApturaSettingsRepository(this@MainActivity).settingsFlow.collect { settings ->
                backgroundAudioEnabled = settings.backgroundAudioEnabled
                if (settings.isPrivateMode) {
                    window.setFlags(
                        android.view.WindowManager.LayoutParams.FLAG_SECURE,
                        android.view.WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
    }

    /**
     * The system stops the idle playback service while the app is in the background, and the player outlives it.
     * Bring the service back whenever the app returns, so the player has its session and notification again.
     * If video was disabled during background audio, re-enable it on return.
     */
    override fun onStart() {
        super.onStart()
        PlayerManager.ensureServiceRunning(this)
        if (PlayerManager.videoDisabledForBackground) {
            PlayerManager.videoDisabledForBackground = false
            lifecycleScope.launch {
                PlayerManager.activeController?.setVideoEnabled(true)
            }
        }
    }

    /**
     * "Background Audio Playback" was a toggle nothing read. When it is OFF, leaving the app (not merely rotating
     * or going into picture-in-picture) pauses playback. When it is ON and playback is active, video track decoding
     * is disabled while in the background to prevent battery drain and CPU overheating (audit PERF-05).
     */
    override fun onStop() {
        super.onStop()
        applyBackgroundOrScreenLockPolicy(isScreenInteractive = isScreenCurrentlyInteractive())
    }

    private fun applyBackgroundOrScreenLockPolicy(isScreenInteractive: Boolean) {
        val controller = PlayerManager.activeController
        val shouldDisable = handleBackgroundAudioOnStop(
            player = controller?.player,
            backgroundAudioEnabled = backgroundAudioEnabled,
            isChangingConfigurations = isChangingConfigurations,
            isInPictureInPictureMode = isInPictureInPictureMode,
            isScreenInteractive = isScreenInteractive
        )
        if (shouldDisable) {
            PlayerManager.videoDisabledForBackground = true
            lifecycleScope.launch {
                controller?.setVideoEnabled(false)
            }
        }
    }

    internal fun handleBackgroundAudioOnStop(
        player: Player?,
        backgroundAudioEnabled: Boolean,
        isChangingConfigurations: Boolean,
        isInPictureInPictureMode: Boolean,
        isScreenInteractive: Boolean = true
    ): Boolean {
        if (isChangingConfigurations) return false
        // Picture-in-Picture keeps video playing while the user is actively using the screen,
        // but locking/turning off the display must still honour the screen-lock pause policy.
        if (isInPictureInPictureMode && isScreenInteractive) return false

        val isVideoTrackDisabled =
            player?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_VIDEO) == true
        // If the user explicitly switched the player into Audio-only mode (not a background video-disable),
        // keep playing audio even when the screen locks.
        val isExplicitAudioOnly = isVideoTrackDisabled && !PlayerManager.videoDisabledForBackground
        if (isExplicitAudioOnly) {
            return false
        }

        if (!backgroundAudioEnabled) {
            player?.pause()
            return false
        } else if (player?.playWhenReady == true && !isVideoTrackDisabled) {
            return true
        }
        return false
    }

    /** A second "Open with" while the app is already running reuses this instance (launchMode=singleTask). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchUriFrom(intent)?.let { pendingLaunchUri = it }
        if (isShowPlayerRequest(intent)) pendingShowPlayer = true
        if (isContinueWatchingRequest(intent)) pendingContinueWatching = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LAUNCH_CONSUMED, pendingLaunchUri == null && !pendingShowPlayer && !pendingContinueWatching)
    }

    override fun onDestroy() {
        unregisterScreenOffReceiver()
        observedPlayer?.removeListener(pipStateListener)
        observedPlayer = null
        super.onDestroy()
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }
        screenOffReceiverRegistered = true
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: IllegalArgumentException) {
        }
        screenOffReceiverRegistered = false
    }

    private fun isScreenCurrentlyInteractive(): Boolean {
        val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
        val interactive = powerManager?.isInteractive ?: true
        if (!interactive) return false
        val keyguardManager = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        val keyguardLocked = keyguardManager?.isKeyguardLocked ?: false
        return !keyguardLocked
    }

    /**
     * API 26-30 have no auto-enter: enter PiP when the user leaves while playing (not when locking the screen).
     * API 31+ enters automatically from [updatePictureInPictureParams] (so it works on the *first* Home press).
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            isScreenCurrentlyInteractive() &&
            isPlayingVideo() &&
            !isPipMode.value
        ) {
            enterPictureInPicture(showToastOnDisabled = false)
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isPipMode.value = isInPictureInPictureMode
    }

    private fun supportsPictureInPicture(): Boolean =
        DeviceCapabilities.supportsPictureInPicture(packageManager)

    private fun supportsOrientationLock(): Boolean =
        DeviceCapabilities.supportsOrientationLock(resources.configuration.smallestScreenWidthDp)

    /** True only when the user is on the Player screen and actively playing video (not in Audio-Only mode). */
    private fun isPlayingVideo(): Boolean {
        if (!isPlayerRouteActive) return false
        val player = PlayerManager.activeController?.player ?: return false
        if (!player.isPlaying) return false
        return C.TRACK_TYPE_VIDEO !in player.trackSelectionParameters.disabledTrackTypes
    }

    private fun observePlayerForPictureInPicture() {
        if (!supportsPictureInPicture()) return
        val player = PlayerManager.getOrCreate(this).player
        observedPlayer = player
        player.addListener(pipStateListener)
        updatePictureInPictureParams()
    }

    private fun buildPictureInPictureParams(autoEnter: Boolean): PictureInPictureParams {
        val size = PlayerManager.activeController?.player?.videoSize
        val videoWidth = size?.width ?: 0
        val videoHeight = size?.height ?: 0
        val sar = size?.pixelWidthHeightRatio ?: 1f
        val (num, den) = PipSupport.aspectRatioFor(videoWidth, videoHeight, sar)
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(num, den))
        val decor = window?.decorView
        val windowWidth = decor?.width ?: 0
        val windowHeight = decor?.height ?: 0
        val sourceRect = PipSupport.calculateSourceRect(videoWidth, videoHeight, windowWidth, windowHeight, sar)
        if (sourceRect != null) {
            builder.setSourceRectHint(Rect(sourceRect.left, sourceRect.top, sourceRect.right, sourceRect.bottom))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
        }
        return builder.build()
    }

    /** Keeps the system's PiP parameters in sync so Home enters PiP immediately while a video plays. */
    private fun updatePictureInPictureParams() {
        if (!supportsPictureInPicture()) return
        try {
            setPictureInPictureParams(buildPictureInPictureParams(autoEnter = isPlayingVideo()))
        } catch (_: IllegalStateException) {
            // Activity is finishing or PiP is disabled for this window; nothing to update.
        }
    }

    fun enterPictureInPicture(showToastOnDisabled: Boolean = true) {
        if (!supportsPictureInPicture()) {
            if (showToastOnDisabled) {
                Toast.makeText(this, AppText.get(R.string.app_picture_in_picture_is_not_supported), Toast.LENGTH_SHORT).show()
            }
            return
        }
        val appOps = getSystemService(APP_OPS_SERVICE) as? AppOpsManager
        val mode = appOps?.checkOpNoThrow(
            AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
            android.os.Process.myUid(),
            packageName
        )
        if (mode != null && mode != AppOpsManager.MODE_ALLOWED) {
            if (showToastOnDisabled) {
                Toast.makeText(this, AppText.get(R.string.app_picture_in_picture_is_disabled_in), Toast.LENGTH_LONG).show()
            }
            return
        }
        try {
            val entered = enterPictureInPictureMode(buildPictureInPictureParams(autoEnter = isPlayingVideo()))
            if (!entered && showToastOnDisabled) {
                Toast.makeText(this, AppText.get(R.string.app_could_not_enter_picture_in_picture), Toast.LENGTH_SHORT).show()
            }
        } catch (_: IllegalStateException) {
            if (showToastOnDisabled) {
                Toast.makeText(this, AppText.get(R.string.app_picture_in_picture_is_disabled_in), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun launchUriFrom(intent: Intent?): String? {
        val accepted = acceptedViewUri(intent, privateDirectories())
        if (accepted == null && intent?.action == Intent.ACTION_VIEW && intent.data != null) {
            Toast.makeText(this, REFUSED_VIEW_URI_MESSAGE, Toast.LENGTH_LONG).show()
        }
        return accepted
    }

    /** The app's own storage: a video is never opened from here, and a sender has no business pointing at it. */
    private fun privateDirectories(): List<java.io.File> = listOfNotNull(
        dataDir,
        runCatching { createDeviceProtectedStorageContext().dataDir }.getOrNull()
    )

    companion object {
        /** Sent by the playback notification: open the player for the video that is playing (audit FUNC-05). */
        const val ACTION_SHOW_PLAYER = "org.aptura.player.action.SHOW_PLAYER"

        /** The intent the playback notification fires when tapped. */
        fun showPlayerIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).setAction(ACTION_SHOW_PLAYER)

        /** Whether [intent] is the notification's request to show the player. */
        internal fun isShowPlayerRequest(intent: Intent?): Boolean = intent?.action == ACTION_SHOW_PLAYER

        /** Sent by the launcher shortcut (`res/xml/shortcuts.xml`, which repeats this value) and by the widget. */
        const val ACTION_CONTINUE_WATCHING = "org.aptura.player.action.CONTINUE_WATCHING"

        fun continueWatchingIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_CONTINUE_WATCHING)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        internal fun isContinueWatchingRequest(intent: Intent?): Boolean = intent?.action == ACTION_CONTINUE_WATCHING

        /**
         * The video an "Open with" request asks for, or null when there is none or it must not be opened (audit SEC-07).
         *
         * The manifest's intent filter lists `content` and `file`, but a filter only matches implicit intents: another app
         * can address [MainActivity] directly and put anything in `data`, and that reached the player under the app's own
         * identity. Accepted: a `content` URI, and a `file` URI that does not resolve (`..` and symbolic links followed)
         * into [privateDirs], the app's own storage. Everything else is refused, and so is a path that cannot be resolved.
         */
        internal fun acceptedViewUri(intent: Intent?, privateDirs: List<java.io.File>): String? {
            if (intent?.action != Intent.ACTION_VIEW) return null
            val data = intent.data ?: return null
            return when (data.scheme?.lowercase(java.util.Locale.ROOT)) {
                "content" -> data.toString()
                "file" -> {
                    val path = data.path?.takeIf { it.isNotEmpty() } ?: return null
                    val normalizedPath = path.replace('\\', '/')
                    if (listOf("/proc", "/sys", "/dev").any { normalizedPath == it || normalizedPath.startsWith("$it/") }) {
                        return null
                    }
                    val rawFile = java.io.File(path)
                    val resolved = runCatching {
                        runCatching { rawFile.toPath().toRealPath().toFile() }.getOrElse { rawFile.canonicalFile }
                    }.getOrNull() ?: return null
                    val resolvedNorm = resolved.path.replace('\\', '/')
                    if (listOf("/proc", "/sys", "/dev").any { resolvedNorm == it || resolvedNorm.startsWith("$it/") }) {
                        return null
                    }
                    val insidePrivateStorage = privateDirs.any { dir ->
                        val root = runCatching { dir.toPath().toRealPath().toFile() }
                            .getOrElse { runCatching { dir.canonicalFile }.getOrDefault(dir.absoluteFile) }
                        resolved == root || resolved.path.startsWith(root.path + java.io.File.separator)
                    }
                    if (insidePrivateStorage) null else data.toString()
                }
                else -> null
            }
        }

        private const val STATE_LAUNCH_CONSUMED = "aptura.launch_consumed"
        internal val REFUSED_VIEW_URI_MESSAGE: String get() = AppText.get(R.string.app_link_refused)
    }
}
