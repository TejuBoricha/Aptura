package org.aptura.player.data.settings

import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import org.aptura.player.domain.model.PictureAdjustmentState
import android.content.Context
import android.provider.DocumentsContract
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import org.aptura.player.domain.model.TrackLanguages
import org.aptura.player.domain.model.PlayMode
import org.aptura.player.domain.model.AudioEffectsSettings
import org.aptura.player.domain.model.EqualizerPreset
import org.aptura.player.domain.model.FolderLayout
import org.aptura.player.domain.model.LibraryDensity
import org.aptura.player.domain.model.LibraryDetail
import org.aptura.player.domain.model.LibraryLayout
import org.aptura.player.domain.repository.AudioEffectsStore
import org.aptura.player.theme.AccentColor
import org.aptura.player.theme.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

internal object PreferencesKeys {
    val SETTINGS_RESET_BY_CORRUPTION = booleanPreferencesKey("settings_reset_by_corruption")
    val DEFAULT_PLAYBACK_SPEED = floatPreferencesKey("default_playback_speed")
    val DEFAULT_RESIZE_MODE = intPreferencesKey("default_resize_mode")
    val SEEK_DELTA_SECONDS = intPreferencesKey("seek_delta_seconds")
    val BACKGROUND_AUDIO_ENABLED = booleanPreferencesKey("background_audio_enabled")
    val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    val LAST_SEEN_GUIDE_VERSION = intPreferencesKey("last_seen_guide_version")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val ACCENT_COLOR = stringPreferencesKey("accent_color")
    val TRUE_BLACK = booleanPreferencesKey("true_black")
    val AUTO_ADVANCE_COUNTDOWN = intPreferencesKey("auto_advance_countdown")
    val SUBTITLE_FONT_SIZE_SP = intPreferencesKey("subtitle_font_size_sp")
    val SUBTITLE_TEXT_COLOR_HEX = stringPreferencesKey("subtitle_text_color_hex")
    val SUBTITLE_BACKGROUND_ENABLED = booleanPreferencesKey("subtitle_background_enabled")
    val SUBTITLE_USE_SYSTEM_STYLE = booleanPreferencesKey("subtitle_use_system_style")
    val SUBTITLE_ENCODING = stringPreferencesKey("subtitle_encoding")
    val DEFAULT_DECODER_STRATEGY = intPreferencesKey("default_decoder_strategy")
    val DEFAULT_AUDIO_DELAY_MS = longPreferencesKey("default_audio_delay_ms")
    val PERSISTED_SAF_FOLDERS = stringSetPreferencesKey("persisted_saf_folders")
    val FX_ENABLED = booleanPreferencesKey("fx_enabled")
    val FX_PRESET = stringPreferencesKey("fx_preset")
    val FX_BAND_LEVELS = stringPreferencesKey("fx_band_levels")
    val FX_BASS = intPreferencesKey("fx_bass_percent")
    val FX_VIRTUALIZER = intPreferencesKey("fx_virtualizer_percent")
    val FX_LOUDNESS = intPreferencesKey("fx_loudness_percent")
    val IS_SUPPORTER = booleanPreferencesKey("is_supporter")
    val LIBRARY_LAYOUT = stringPreferencesKey("library_layout")
    val LIBRARY_DENSITY = stringPreferencesKey("library_density")
    val LIBRARY_DETAIL = stringPreferencesKey("library_detail")
    val FOLDER_LAYOUT = stringPreferencesKey("folder_layout")
    val LIBRARY_SORT = stringPreferencesKey("library_sort")
    val PRIVATE_MODE_ENABLED = booleanPreferencesKey("private_mode_enabled")
    val SWAP_SWIPE_GESTURES = booleanPreferencesKey("swap_swipe_gestures")
    val VOLUME_GESTURE_ENABLED = booleanPreferencesKey("volume_gesture_enabled")
    val BRIGHTNESS_GESTURE_ENABLED = booleanPreferencesKey("brightness_gesture_enabled")
    val SWIPE_TO_SEEK_ENABLED = booleanPreferencesKey("swipe_to_seek_enabled")
    val DOUBLE_TAP_TO_SEEK_ENABLED = booleanPreferencesKey("double_tap_to_seek_enabled")
    val HOLD_FOR_2X_SPEED_ENABLED = booleanPreferencesKey("hold_for_2x_speed_enabled")
    val HOLD_TO_UNLOCK_ENABLED = booleanPreferencesKey("hold_to_unlock_enabled")
    val MATCH_VIDEO_ORIENTATION = booleanPreferencesKey("match_video_orientation")
    val SKIP_SILENCE_ENABLED = booleanPreferencesKey("skip_silence_enabled")
    val PLAY_MODE = stringPreferencesKey("play_mode")
    val FOLDER_LANGUAGES = stringPreferencesKey("folder_languages")
    val VIDEO_PICTURES = stringPreferencesKey("video_pictures")
    val SUBTITLE_BOTTOM_OFFSET_PERCENT = intPreferencesKey("subtitle_bottom_offset_percent")
    val SUBTITLE_BACKGROUND_OPACITY_PERCENT = intPreferencesKey("subtitle_background_opacity_percent")
}

/**
 * What to do with a settings file that cannot be read (a torn write, a full disk, a bad restore).
 *
 * Without a handler every read and every write fails with a CorruptionException for good: the file is never replaced,
 * so a person could not change a single setting again until they cleared the app's data. With it, the unreadable file
 * is replaced by an empty one marked with [PreferencesKeys.SETTINGS_RESET_BY_CORRUPTION], the app starts from its
 * defaults, and the next change is saved normally.
 */
internal val settingsCorruptionHandler: ReplaceFileCorruptionHandler<Preferences> =
    ReplaceFileCorruptionHandler {
        mutablePreferencesOf(PreferencesKeys.SETTINGS_RESET_BY_CORRUPTION to true)
    }

/** Folders whose chosen languages are kept; the oldest choice goes first. */
internal const val MAX_FOLDER_LANGUAGES = 200

/** Videos whose picture adjustments are kept; the oldest choice goes first. */
internal const val MAX_VIDEO_PICTURES = 200

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "aptura_settings",
    corruptionHandler = settingsCorruptionHandler
)

/** A stored enum by name; a missing or unknown name (a downgrade, a hand-edited file) falls back to [default]. */
private inline fun <reified E : Enum<E>> Preferences.enumOr(key: Preferences.Key<String>, default: E): E =
    this[key]?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

/** Recovers read-granted tree URIs persisted by Android's ContentResolver across app restarts/resets. */
internal fun recoverPersistedSafFolders(context: Context): Set<String> {
    return try {
        context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
            .map { it.uri.toString() }
            .toSet()
    } catch (_: Exception) {
        emptySet()
    }
}

/**
 * Fallback preferences emitted on transient DataStore [IOException]: preserves OS-persisted SAF tree URIs
 * so a transient read failure never looks like the user removed all custom SAF folders (audit DAT-21).
 */
internal fun fallbackPreferencesOnIoError(context: Context): Preferences {
    val recovered = recoverPersistedSafFolders(context)
    return if (recovered.isNotEmpty()) {
        mutablePreferencesOf(PreferencesKeys.PERSISTED_SAF_FOLDERS to recovered)
    } else {
        emptyPreferences()
    }
}

@Immutable
data class ApturaSettings(
    val defaultPlaybackSpeed: Float = 1.0f,
    val defaultResizeMode: Int = 0,
    val seekDeltaSeconds: Int = DEFAULT_SEEK_DELTA_SECONDS,
    val backgroundAudioEnabled: Boolean = false,
    val onboardingCompleted: Boolean = false,
    /** The app version whose welcome guide was last completed. A mismatch means the guide is shown again. */
    val lastSeenGuideVersion: Int = 0,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentColor: AccentColor = AccentColor.CYAN,
    /** A pure black page behind the library and settings while the theme is dark (launch audit ADD-08). */
    val trueBlack: Boolean = false,
    val autoAdvanceCountdownSeconds: Int = 10,
    val subtitleFontSizeSp: Int = 18,
    val subtitleTextColorHex: String = "#FFFFFF",
    val subtitleBackgroundEnabled: Boolean = false,
    /** Opacity of the subtitle backdrop box when [subtitleBackgroundEnabled] is true (25..100%) (FEAT-08). */
    val subtitleBackgroundOpacityPercent: Int = DEFAULT_SUBTITLE_BACKGROUND_OPACITY_PERCENT,
    /** Vertical offset of subtitles from the bottom edge of the video frame (2..25%) (FEAT-08). */
    val subtitleBottomOffsetPercent: Int = DEFAULT_SUBTITLE_BOTTOM_OFFSET_PERCENT,
    /** When enabled, follows system caption styles and font scale set in Android accessibility settings (audit A11Y-05). */
    val subtitleUseSystemStyle: Boolean = true,
    /** Override character encoding for subtitle files, or null for auto-detect (PROD-G12). */
    val subtitleEncoding: String? = null,
    val defaultDecoderStrategy: Int = 0, // 0: Auto, 1: Hardware, 2: Software
    /** Global audio sync offset applied to videos without a per-video override (ISSUE-012). */
    val defaultAudioDelayMs: Long = 0L,
    val persistedSafFolders: Set<String> = emptySet(),
    /** Set to true when settings were recovered to defaults from a corrupted file (DATA-07). */
    val wasResetByCorruption: Boolean = false,
    val audioEffects: AudioEffectsSettings = AudioEffectsSettings(),
    val isSupporter: Boolean = false,
    val libraryLayout: LibraryLayout = LibraryLayout.GRID,
    val libraryDensity: LibraryDensity = LibraryDensity.COMFORTABLE,
    val libraryDetail: LibraryDetail = LibraryDetail.STANDARD,
    val folderLayout: FolderLayout = FolderLayout.LIST,
    /** The name of the sort the user picked in the library, or null to let the library choose by folder. */
    val librarySortName: String? = null,
    /** When enabled, sets FLAG_SECURE on the window to block screenshots and mask recents previews (audit SEC-11). */
    val isPrivateMode: Boolean = false,
    /** Swaps the vertical edge drag controls: volume on left and brightness on right (FEAT-06, FR-CTRL-005). */
    val swapSwipeGestures: Boolean = false,
    /** Enables vertical edge swipe on the volume side to adjust media stream volume (FR-CTRL-005). */
    val volumeGestureEnabled: Boolean = true,
    /** Enables vertical edge swipe on the brightness side to adjust screen brightness (FR-CTRL-005). */
    val brightnessGestureEnabled: Boolean = true,
    /** Enables full-screen horizontal drag to scrub through media position (FR-CTRL-005). */
    val swipeToSeekEnabled: Boolean = true,
    /** Enables double-tap on screen edges to skip backward or forward (FR-CTRL-005, FR-CTRL-002). */
    val doubleTapToSeekEnabled: Boolean = true,
    /** Enables press-and-hold during playback to temporarily accelerate to 2x speed (FR-CTRL-005). */
    val holdFor2xSpeedEnabled: Boolean = true,
    /** Requires pressing and holding the Unlock pill to exit Lock Mode, preventing accidental toddler/palm unlocks (FEAT-11). */
    val holdToUnlockEnabled: Boolean = true,
    /** When true, automatically orients the player window to match the video aspect ratio (FEAT-06, FR-CTRL-008). */
    val matchVideoOrientation: Boolean = true,
    /** When true, trims silent pauses and dead air during playback (FEAT-14). */
    val skipSilenceEnabled: Boolean = false,
    /** The order the player starts with: the last one chosen, except "repeat this video" (launch audit ADD-05). */
    val playMode: PlayMode = PlayMode.NORMAL
) {
    companion object {
        const val DEFAULT_SEEK_DELTA_SECONDS = 10
        const val DEFAULT_SUBTITLE_BOTTOM_OFFSET_PERCENT = 9
        const val DEFAULT_SUBTITLE_BACKGROUND_OPACITY_PERCENT = 70
    }
}

/**
 * Asynchronous, DataStore-backed repository for player and library settings (SCR-013, FR-SET-001).
 * Safe against process death and thread concurrency.
 */
class ApturaSettingsRepository(private val context: Context) : AudioEffectsStore {

    val settingsFlow: Flow<ApturaSettings> = context.dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(fallbackPreferencesOnIoError(context))
            } else {
                throw exception
            }
        }
        .map { preferences ->
            val wasReset = preferences[PreferencesKeys.SETTINGS_RESET_BY_CORRUPTION] ?: false
            val storedSaf = preferences[PreferencesKeys.PERSISTED_SAF_FOLDERS]
            val effectiveSaf = if (wasReset && storedSaf.isNullOrEmpty()) {
                recoverPersistedSafFolders(context)
            } else {
                storedSaf ?: emptySet()
            }
            ApturaSettings(
                defaultPlaybackSpeed = preferences[PreferencesKeys.DEFAULT_PLAYBACK_SPEED] ?: 1.0f,
                defaultResizeMode = preferences[PreferencesKeys.DEFAULT_RESIZE_MODE] ?: 0,
                seekDeltaSeconds = preferences[PreferencesKeys.SEEK_DELTA_SECONDS] ?: ApturaSettings.DEFAULT_SEEK_DELTA_SECONDS,
                backgroundAudioEnabled = preferences[PreferencesKeys.BACKGROUND_AUDIO_ENABLED] ?: false,
                onboardingCompleted = preferences[PreferencesKeys.ONBOARDING_COMPLETED] ?: false,
                lastSeenGuideVersion = preferences[PreferencesKeys.LAST_SEEN_GUIDE_VERSION] ?: 0,
                themeMode = preferences[PreferencesKeys.THEME_MODE]
                    ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
                    ?: ThemeMode.SYSTEM,
                accentColor = preferences[PreferencesKeys.ACCENT_COLOR]
                    ?.let { name -> AccentColor.entries.firstOrNull { it.name == name } }
                    ?: AccentColor.CYAN,
                trueBlack = preferences[PreferencesKeys.TRUE_BLACK] ?: false,
                autoAdvanceCountdownSeconds = preferences[PreferencesKeys.AUTO_ADVANCE_COUNTDOWN] ?: 10,
                subtitleFontSizeSp = preferences[PreferencesKeys.SUBTITLE_FONT_SIZE_SP] ?: 18,
                subtitleTextColorHex = preferences[PreferencesKeys.SUBTITLE_TEXT_COLOR_HEX] ?: "#FFFFFF",
                subtitleBackgroundEnabled = preferences[PreferencesKeys.SUBTITLE_BACKGROUND_ENABLED] ?: false,
                subtitleBackgroundOpacityPercent = (preferences[PreferencesKeys.SUBTITLE_BACKGROUND_OPACITY_PERCENT]
                    ?: ApturaSettings.DEFAULT_SUBTITLE_BACKGROUND_OPACITY_PERCENT).coerceIn(25, 100),
                subtitleBottomOffsetPercent = (preferences[PreferencesKeys.SUBTITLE_BOTTOM_OFFSET_PERCENT]
                    ?: ApturaSettings.DEFAULT_SUBTITLE_BOTTOM_OFFSET_PERCENT).coerceIn(2, 25),
                subtitleUseSystemStyle = preferences[PreferencesKeys.SUBTITLE_USE_SYSTEM_STYLE] ?: true,
                subtitleEncoding = preferences[PreferencesKeys.SUBTITLE_ENCODING],
                defaultDecoderStrategy = preferences[PreferencesKeys.DEFAULT_DECODER_STRATEGY] ?: 0,
                defaultAudioDelayMs = preferences[PreferencesKeys.DEFAULT_AUDIO_DELAY_MS] ?: 0L,
                persistedSafFolders = effectiveSaf,
                wasResetByCorruption = wasReset,
                audioEffects = AudioEffectsSettings(
                    enabled = preferences[PreferencesKeys.FX_ENABLED] ?: false,
                    preset = preferences[PreferencesKeys.FX_PRESET]
                        ?.let { name -> EqualizerPreset.entries.firstOrNull { it.name == name } }
                        ?: EqualizerPreset.FLAT,
                    bandLevelsMb = preferences[PreferencesKeys.FX_BAND_LEVELS]
                        ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty(),
                    bassBoostPercent = preferences[PreferencesKeys.FX_BASS] ?: 0,
                    virtualizerPercent = preferences[PreferencesKeys.FX_VIRTUALIZER] ?: 0,
                    loudnessBoostPercent = preferences[PreferencesKeys.FX_LOUDNESS] ?: 0
                ),
                isSupporter = preferences[PreferencesKeys.IS_SUPPORTER] ?: false,
                libraryLayout = preferences.enumOr(PreferencesKeys.LIBRARY_LAYOUT, LibraryLayout.GRID),
                libraryDensity = preferences.enumOr(PreferencesKeys.LIBRARY_DENSITY, LibraryDensity.COMFORTABLE),
                libraryDetail = preferences.enumOr(PreferencesKeys.LIBRARY_DETAIL, LibraryDetail.STANDARD),
                folderLayout = preferences.enumOr(PreferencesKeys.FOLDER_LAYOUT, FolderLayout.LIST),
                librarySortName = preferences[PreferencesKeys.LIBRARY_SORT],
                isPrivateMode = preferences[PreferencesKeys.PRIVATE_MODE_ENABLED] ?: false,
                swapSwipeGestures = preferences[PreferencesKeys.SWAP_SWIPE_GESTURES] ?: false,
                volumeGestureEnabled = preferences[PreferencesKeys.VOLUME_GESTURE_ENABLED] ?: true,
                brightnessGestureEnabled = preferences[PreferencesKeys.BRIGHTNESS_GESTURE_ENABLED] ?: true,
                swipeToSeekEnabled = preferences[PreferencesKeys.SWIPE_TO_SEEK_ENABLED] ?: true,
                doubleTapToSeekEnabled = preferences[PreferencesKeys.DOUBLE_TAP_TO_SEEK_ENABLED] ?: true,
                holdFor2xSpeedEnabled = preferences[PreferencesKeys.HOLD_FOR_2X_SPEED_ENABLED] ?: true,
                holdToUnlockEnabled = preferences[PreferencesKeys.HOLD_TO_UNLOCK_ENABLED] ?: true,
                matchVideoOrientation = preferences[PreferencesKeys.MATCH_VIDEO_ORIENTATION] ?: true,
                skipSilenceEnabled = preferences[PreferencesKeys.SKIP_SILENCE_ENABLED] ?: false,
                playMode = preferences.enumOr(PreferencesKeys.PLAY_MODE, PlayMode.NORMAL)
            )
        }

    suspend fun updateLibraryLayout(layout: LibraryLayout) {
        context.dataStore.edit { it[PreferencesKeys.LIBRARY_LAYOUT] = layout.name }
    }

    suspend fun updateLibraryDensity(density: LibraryDensity) {
        context.dataStore.edit { it[PreferencesKeys.LIBRARY_DENSITY] = density.name }
    }

    suspend fun updateLibraryDetail(detail: LibraryDetail) {
        context.dataStore.edit { it[PreferencesKeys.LIBRARY_DETAIL] = detail.name }
    }

    suspend fun updateFolderLayout(layout: FolderLayout) {
        context.dataStore.edit { it[PreferencesKeys.FOLDER_LAYOUT] = layout.name }
    }

    /** Pass null to go back to the library's own choice of sort. */
    suspend fun updateLibrarySortName(name: String?) {
        context.dataStore.edit { preferences ->
            if (name == null) preferences.remove(PreferencesKeys.LIBRARY_SORT) else preferences[PreferencesKeys.LIBRARY_SORT] = name
        }
    }

    suspend fun updateDefaultPlaybackSpeed(speed: Float) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_PLAYBACK_SPEED] = speed
        }
    }

    suspend fun updateDefaultResizeMode(mode: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_RESIZE_MODE] = mode
        }
    }

    suspend fun updateSeekDeltaSeconds(deltaSeconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SEEK_DELTA_SECONDS] = deltaSeconds
        }
    }

    suspend fun updateBackgroundAudioEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.BACKGROUND_AUDIO_ENABLED] = enabled
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun setLastSeenGuideVersion(versionCode: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_SEEN_GUIDE_VERSION] = versionCode
        }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.THEME_MODE] = mode.name
        }
    }

    suspend fun updateTrueBlack(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.TRUE_BLACK] = enabled
        }
    }

    suspend fun updateAccentColor(accent: AccentColor) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.ACCENT_COLOR] = accent.name
        }
    }

    suspend fun updateSupporter(isSupporter: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IS_SUPPORTER] = isSupporter
        }
    }

    suspend fun updateAutoAdvanceCountdown(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_ADVANCE_COUNTDOWN] = seconds
        }
    }

    suspend fun resetPlaybackDefaults() {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_PLAYBACK_SPEED] = 1.0f
            preferences[PreferencesKeys.DEFAULT_RESIZE_MODE] = 0
            preferences[PreferencesKeys.SEEK_DELTA_SECONDS] = 10
            preferences[PreferencesKeys.BACKGROUND_AUDIO_ENABLED] = false
            preferences[PreferencesKeys.AUTO_ADVANCE_COUNTDOWN] = 10
            preferences[PreferencesKeys.DEFAULT_DECODER_STRATEGY] = 0
            preferences[PreferencesKeys.DEFAULT_AUDIO_DELAY_MS] = 0L
            preferences[PreferencesKeys.SWAP_SWIPE_GESTURES] = false
            preferences[PreferencesKeys.VOLUME_GESTURE_ENABLED] = true
            preferences[PreferencesKeys.BRIGHTNESS_GESTURE_ENABLED] = true
            preferences[PreferencesKeys.SWIPE_TO_SEEK_ENABLED] = true
            preferences[PreferencesKeys.DOUBLE_TAP_TO_SEEK_ENABLED] = true
            preferences[PreferencesKeys.HOLD_FOR_2X_SPEED_ENABLED] = true
            preferences[PreferencesKeys.HOLD_TO_UNLOCK_ENABLED] = true
            preferences[PreferencesKeys.MATCH_VIDEO_ORIENTATION] = true
            preferences[PreferencesKeys.SKIP_SILENCE_ENABLED] = false
            preferences.remove(PreferencesKeys.FOLDER_LANGUAGES)
        }
    }

    /** The audio and subtitle languages last chosen by hand in this folder (launch audit ADD-01). */
    suspend fun trackLanguages(folderPath: String): TrackLanguages {
        val saved = savedObject(
            PreferencesKeys.FOLDER_LANGUAGES,
            // Not being able to read this must not cost the video its resume position, which is loaded with it.
            context.dataStore.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }.first()
        ).optJSONObject(folderPath) ?: return TrackLanguages()
        return TrackLanguages(
            audio = saved.optString("audio").ifEmpty { null },
            subtitles = saved.optString("subtitles").ifEmpty { null }
        )
    }

    suspend fun rememberTrackLanguages(folderPath: String, languages: TrackLanguages) {
        context.dataStore.edit { preferences ->
            val folders = savedObject(PreferencesKeys.FOLDER_LANGUAGES, preferences)
            folders.remove(folderPath) // added again at the end, so the first one is always the oldest choice
            if (languages != TrackLanguages()) {
                folders.put(
                    folderPath,
                    JSONObject().apply {
                        languages.audio?.let { put("audio", it) }
                        languages.subtitles?.let { put("subtitles", it) }
                    }
                )
            }
            while (folders.length() > MAX_FOLDER_LANGUAGES) folders.remove(folders.keys().next())
            preferences[PreferencesKeys.FOLDER_LANGUAGES] = folders.toString()
        }
    }

    /** The contrast, color, rotation and mirror flip last set for this video; never night mode (launch audit ADD-05). */
    suspend fun pictureAdjustment(uri: String): PictureAdjustmentState {
        val saved = savedObject(
            PreferencesKeys.VIDEO_PICTURES,
            context.dataStore.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }.first()
        ).optJSONObject(pictureKey(uri)) ?: return PictureAdjustmentState()
        return PictureAdjustmentState(
            contrast = saved.optDouble("contrast", 1.0).toFloat(),
            saturation = saved.optDouble("saturation", 1.0).toFloat(),
            rotationDegrees = saved.optInt("rotation"),
            isMirrored = saved.optBoolean("mirrored")
        )
    }

    suspend fun rememberPictureAdjustment(uri: String, picture: PictureAdjustmentState) {
        val key = pictureKey(uri)
        context.dataStore.edit { preferences ->
            val videos = savedObject(PreferencesKeys.VIDEO_PICTURES, preferences)
            videos.remove(key) // added again at the end, so the first one is always the oldest choice
            if (picture.copy(isNightModeEnabled = false).isModified) {
                videos.put(
                    key,
                    JSONObject()
                        .put("contrast", picture.contrast.toDouble())
                        .put("saturation", picture.saturation.toDouble())
                        .put("rotation", picture.rotationDegrees)
                        .put("mirrored", picture.isMirrored)
                )
            }
            while (videos.length() > MAX_VIDEO_PICTURES) videos.remove(videos.keys().next())
            preferences[PreferencesKeys.VIDEO_PICTURES] = videos.toString()
        }
    }

    /** Not the address itself: this outlives a video that is removed from the library, and must not say what it was. */
    private fun pictureKey(uri: String): String = UUID.nameUUIDFromBytes(uri.toByteArray()).toString()

    private fun savedObject(key: Preferences.Key<String>, preferences: Preferences): JSONObject = try {
        JSONObject(preferences[key] ?: "{}")
    } catch (_: JSONException) {
        JSONObject()
    }

    /**
     * Remembers the play order for the next time the player starts. "Repeat this video" is about the video on screen,
     * so it is not kept: weeks later it would look as if the player were stuck on one video.
     */
    suspend fun updatePlayMode(mode: PlayMode) {
        if (mode == PlayMode.REPEAT_ONE) return
        context.dataStore.edit { it[PreferencesKeys.PLAY_MODE] = mode.name }
    }

    suspend fun updateSkipSilenceEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SKIP_SILENCE_ENABLED] = enabled
        }
    }

    suspend fun updateSwapSwipeGestures(swap: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SWAP_SWIPE_GESTURES] = swap
        }
    }

    suspend fun updateVolumeGestureEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.VOLUME_GESTURE_ENABLED] = enabled
        }
    }

    suspend fun updateBrightnessGestureEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.BRIGHTNESS_GESTURE_ENABLED] = enabled
        }
    }

    suspend fun updateSwipeToSeekEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SWIPE_TO_SEEK_ENABLED] = enabled
        }
    }

    suspend fun updateDoubleTapToSeekEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DOUBLE_TAP_TO_SEEK_ENABLED] = enabled
        }
    }

    suspend fun updateHoldFor2xSpeedEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.HOLD_FOR_2X_SPEED_ENABLED] = enabled
        }
    }

    suspend fun updateHoldToUnlockEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.HOLD_TO_UNLOCK_ENABLED] = enabled
        }
    }

    suspend fun updateMatchVideoOrientation(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MATCH_VIDEO_ORIENTATION] = enabled
        }
    }

    suspend fun updateSubtitleFontSize(sizeSp: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_FONT_SIZE_SP] = sizeSp
        }
    }

    suspend fun updateSubtitleTextColor(colorHex: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_TEXT_COLOR_HEX] = colorHex
        }
    }

    suspend fun updateSubtitleBackground(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_BACKGROUND_ENABLED] = enabled
        }
    }

    suspend fun updateSubtitleBackgroundOpacityPercent(percent: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_BACKGROUND_OPACITY_PERCENT] = percent.coerceIn(25, 100)
        }
    }

    suspend fun updateSubtitleBottomOffsetPercent(percent: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_BOTTOM_OFFSET_PERCENT] = percent.coerceIn(2, 25)
        }
    }

    suspend fun updateSubtitleUseSystemStyle(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_USE_SYSTEM_STYLE] = enabled
        }
    }

    suspend fun updateSubtitleEncoding(encoding: String?) {
        context.dataStore.edit { preferences ->
            if (encoding == null) {
                preferences.remove(PreferencesKeys.SUBTITLE_ENCODING)
            } else {
                preferences[PreferencesKeys.SUBTITLE_ENCODING] = encoding
            }
        }
    }

    suspend fun updateDefaultDecoderStrategy(strategy: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_DECODER_STRATEGY] = strategy
        }
    }

    suspend fun updateDefaultAudioDelayMs(delayMs: Long) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_AUDIO_DELAY_MS] = delayMs
        }
    }

    override suspend fun load(): AudioEffectsSettings = settingsFlow.first().audioEffects

    override suspend fun save(settings: AudioEffectsSettings) = updateAudioEffects(settings)

    suspend fun updateAudioEffects(effects: AudioEffectsSettings) {
        context.dataStore.edit { preferences ->
            preferences.putAudioEffects(effects)
        }
    }

    private fun MutablePreferences.putAudioEffects(effects: AudioEffectsSettings) {
        this[PreferencesKeys.FX_ENABLED] = effects.enabled
        this[PreferencesKeys.FX_PRESET] = effects.preset.name
        this[PreferencesKeys.FX_BAND_LEVELS] = effects.bandLevelsMb.joinToString(",")
        this[PreferencesKeys.FX_BASS] = effects.bassBoostPercent
        this[PreferencesKeys.FX_VIRTUALIZER] = effects.virtualizerPercent
        this[PreferencesKeys.FX_LOUDNESS] = effects.loudnessBoostPercent
    }

    suspend fun addSafFolder(treeUri: String) {
        val clean = treeUri.trim()
        if (clean.isBlank()) return
        context.dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.PERSISTED_SAF_FOLDERS] ?: emptySet()
            preferences[PreferencesKeys.PERSISTED_SAF_FOLDERS] = current + clean
        }
    }

    suspend fun removeSafFolder(treeUri: String) {
        context.dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.PERSISTED_SAF_FOLDERS] ?: emptySet()
            preferences[PreferencesKeys.PERSISTED_SAF_FOLDERS] = current - treeUri
        }
    }

    suspend fun updatePrivateMode(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PRIVATE_MODE_ENABLED] = enabled
        }
    }

    /**
     * Writes every setting a backup carries in one step, so a failure leaves all of them as they were. Folder access,
     * the welcome guide and supporter status are not part of a restore.
     */
    suspend fun restoreFromBackup(settings: ApturaSettings) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_PLAYBACK_SPEED] = settings.defaultPlaybackSpeed
            preferences[PreferencesKeys.DEFAULT_RESIZE_MODE] = settings.defaultResizeMode
            preferences[PreferencesKeys.SEEK_DELTA_SECONDS] = settings.seekDeltaSeconds
            preferences[PreferencesKeys.BACKGROUND_AUDIO_ENABLED] = settings.backgroundAudioEnabled
            preferences[PreferencesKeys.THEME_MODE] = settings.themeMode.name
            preferences[PreferencesKeys.ACCENT_COLOR] = settings.accentColor.name
            preferences[PreferencesKeys.TRUE_BLACK] = settings.trueBlack
            preferences[PreferencesKeys.AUTO_ADVANCE_COUNTDOWN] = settings.autoAdvanceCountdownSeconds
            preferences[PreferencesKeys.SUBTITLE_FONT_SIZE_SP] = settings.subtitleFontSizeSp
            preferences[PreferencesKeys.SUBTITLE_TEXT_COLOR_HEX] = settings.subtitleTextColorHex
            preferences[PreferencesKeys.SUBTITLE_BACKGROUND_ENABLED] = settings.subtitleBackgroundEnabled
            preferences[PreferencesKeys.SUBTITLE_BACKGROUND_OPACITY_PERCENT] = settings.subtitleBackgroundOpacityPercent
            preferences[PreferencesKeys.SUBTITLE_BOTTOM_OFFSET_PERCENT] = settings.subtitleBottomOffsetPercent
            preferences[PreferencesKeys.SUBTITLE_USE_SYSTEM_STYLE] = settings.subtitleUseSystemStyle
            preferences[PreferencesKeys.DEFAULT_DECODER_STRATEGY] = settings.defaultDecoderStrategy
            preferences[PreferencesKeys.DEFAULT_AUDIO_DELAY_MS] = settings.defaultAudioDelayMs
            preferences[PreferencesKeys.LIBRARY_LAYOUT] = settings.libraryLayout.name
            preferences[PreferencesKeys.LIBRARY_DENSITY] = settings.libraryDensity.name
            preferences[PreferencesKeys.LIBRARY_DETAIL] = settings.libraryDetail.name
            preferences[PreferencesKeys.FOLDER_LAYOUT] = settings.folderLayout.name
            preferences[PreferencesKeys.PRIVATE_MODE_ENABLED] = settings.isPrivateMode
            preferences[PreferencesKeys.SWAP_SWIPE_GESTURES] = settings.swapSwipeGestures
            preferences[PreferencesKeys.VOLUME_GESTURE_ENABLED] = settings.volumeGestureEnabled
            preferences[PreferencesKeys.BRIGHTNESS_GESTURE_ENABLED] = settings.brightnessGestureEnabled
            preferences[PreferencesKeys.SWIPE_TO_SEEK_ENABLED] = settings.swipeToSeekEnabled
            preferences[PreferencesKeys.DOUBLE_TAP_TO_SEEK_ENABLED] = settings.doubleTapToSeekEnabled
            preferences[PreferencesKeys.HOLD_FOR_2X_SPEED_ENABLED] = settings.holdFor2xSpeedEnabled
            preferences[PreferencesKeys.HOLD_TO_UNLOCK_ENABLED] = settings.holdToUnlockEnabled
            preferences[PreferencesKeys.MATCH_VIDEO_ORIENTATION] = settings.matchVideoOrientation
            preferences[PreferencesKeys.SKIP_SILENCE_ENABLED] = settings.skipSilenceEnabled
            preferences[PreferencesKeys.PLAY_MODE] = settings.playMode.name
            preferences.putAudioEffects(settings.audioEffects)
            settings.subtitleEncoding
                ?.let { preferences[PreferencesKeys.SUBTITLE_ENCODING] = it }
                ?: preferences.remove(PreferencesKeys.SUBTITLE_ENCODING)
            settings.librarySortName
                ?.let { preferences[PreferencesKeys.LIBRARY_SORT] = it }
                ?: preferences.remove(PreferencesKeys.LIBRARY_SORT)
        }
    }

    /**
     * Clears the corruption reset notice flag and ensures any recovered SAF folder permissions
     * are permanently saved to preferences (DATA-07).
     */
    suspend fun acknowledgeSettingsReset(recoveredFolders: Set<String>? = null) {
        val foldersToPersist = recoveredFolders ?: recoverPersistedSafFolders(context)
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.SETTINGS_RESET_BY_CORRUPTION)
            if (foldersToPersist.isNotEmpty() && preferences[PreferencesKeys.PERSISTED_SAF_FOLDERS].isNullOrEmpty()) {
                preferences[PreferencesKeys.PERSISTED_SAF_FOLDERS] = foldersToPersist
            }
        }
    }

    /** Stores [value] under a raw string [key], as an older or newer build might have. */
    @androidx.annotation.VisibleForTesting
    suspend fun writeRawForTesting(key: String, value: String) {
        context.dataStore.edit { preferences -> preferences[stringPreferencesKey(key)] = value }
    }

    @androidx.annotation.VisibleForTesting
    suspend fun setResetByCorruptionForTesting(reset: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SETTINGS_RESET_BY_CORRUPTION] = reset
        }
    }

    @androidx.annotation.VisibleForTesting
    suspend fun resetForTesting() {
        context.dataStore.edit { preferences ->
            preferences.clear()
        }
    }
}
