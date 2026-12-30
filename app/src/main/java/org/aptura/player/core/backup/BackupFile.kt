package org.aptura.player.core.backup

import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.data.database.BookmarkEntity
import org.aptura.player.data.database.MediaItemEntity
import org.aptura.player.data.scanner.SafTreeScanner
import org.aptura.player.data.scanner.hasUserData
import org.aptura.player.data.scanner.pendingRestoreUri
import org.aptura.player.core.settings.ApturaSettings
import org.aptura.player.domain.model.AudioEffectsSettings
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.abs

/** The file cannot be restored. [message] is written for the person who picked it. */
class InvalidBackupException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/** One video of a backup: what file it was, and what the person had saved for it. */
internal class SavedVideo(
    /** The URI as the backup has it; its bookmarks refer to it. */
    val backupUri: String,
    /** The video as a row that waits for its file. */
    val identity: MediaItemEntity,
    private val json: JSONObject
) {
    // Read once here, so a damaged entry throws before anything is changed.
    private val hasSavedState = withSavedState(identity, json).hasUserData()

    /**
     * [row] with everything the person saved for this video. What the backup does not mention stays as it is. A video
     * that is only in the backup because of its bookmarks does not reset the progress made since.
     */
    fun restoreOnto(row: MediaItemEntity): MediaItemEntity = if (hasSavedState) withSavedState(row, json) else row
}

/** A playlist as a backup keeps it: its videos by the URI the backup has for them, in order. */
data class SavedPlaylist(val name: String, val createdAtSec: Long, val uris: List<String>)

/** A backup that has been read and checked from start to end. Nothing has been changed on the phone yet. */
class BackupFile internal constructor(
    val exportedAtMs: Long,
    internal val videos: List<SavedVideo>,
    internal val bookmarks: List<BookmarkEntity>,
    internal val playlists: List<SavedPlaylist>,
    private val settings: JSONObject?
) {
    val videoCount: Int get() = videos.size
    val bookmarkCount: Int get() = bookmarks.size
    val hasSettings: Boolean get() = settings != null

    internal fun settingsOnto(current: ApturaSettings): ApturaSettings? =
        settings?.let { withSavedSettings(current, it) }

    companion object {
        /** Far above a real backup (about 700 bytes per video); stops a wrong file from filling the memory. */
        internal const val MAX_BYTES = 16 * 1024 * 1024

        private val DAMAGED: String get() = AppText.get(R.string.settings_backup_damaged)

        /** Reads and checks the whole of [input]. Throws [InvalidBackupException] if any part cannot be used. */
        fun read(input: InputStream): BackupFile {
            val text = readLimited(input)
            return try {
                parse(JSONObject(text))
            } catch (e: JSONException) {
                throw InvalidBackupException(DAMAGED, e)
            } catch (e: StackOverflowError) {
                // The JSON reader calls itself for every nested bracket.
                throw InvalidBackupException(DAMAGED, e)
            }
        }

        private fun readLimited(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (bytes.size() + count > MAX_BYTES) {
                    throw InvalidBackupException(AppText.get(R.string.settings_this_file_is_too_large_to))
                }
                bytes.write(buffer, 0, count)
            }
            return String(bytes.toByteArray(), Charsets.UTF_8)
        }

        private fun parse(root: JSONObject): BackupFile {
            if (root.optString("format") != ApturaBackupCoordinator.BACKUP_FORMAT) throw InvalidBackupException(DAMAGED)
            val version = root.int("version", 1)
            if (version > ApturaBackupCoordinator.BACKUP_VERSION) {
                throw InvalidBackupException(AppText.get(R.string.settings_this_backup_was_made_by_a))
            }

            val settings = if (root.isNull("settings")) null else root.getJSONObject("settings")
            settings?.let { withSavedSettings(ApturaSettings(), it) } // Throws here, before anything is changed

            return BackupFile(
                exportedAtMs = root.long("exportedAt", 0L),
                videos = root.objects("mediaItems").map(::parseVideo).associateBy { it.identity.uri }.values.toList(),
                bookmarks = root.objects("bookmarks").map(::parseBookmark),
                playlists = root.objects("playlists").map(::parsePlaylist),
                settings = settings
            )
        }

        private fun parseVideo(json: JSONObject): SavedVideo {
            val uri = json.requiredUri("uri")
            val name = json.string("displayName", "")
            val size = json.long("sizeBytes", 0L).coerceAtLeast(0L)
            val duration = json.long("durationMs", 0L).coerceAtLeast(0L)
            val waitingUri = pendingRestoreUri(uri, name, size, duration)
            val identity = MediaItemEntity(
                // Never 0: the column is unique, so rows that share a value replace each other (launch audit LB-01).
                mediaStoreId = SafTreeScanner.computeSyntheticId(waitingUri),
                uri = waitingUri,
                title = json.string("title", ""),
                displayName = name,
                durationMs = duration,
                sizeBytes = size,
                mimeType = "video/*",
                isMissing = true
            )
            return SavedVideo(uri, identity, json)
        }

        private fun parseBookmark(json: JSONObject) = BookmarkEntity(
            mediaUri = json.requiredUri("mediaUri"),
            timestampMs = json.getLong("timestampMs").also { requireValid(it >= 0L) },
            note = json.string("note", ""),
            createdAtSec = json.long("createdAtSec", System.currentTimeMillis() / 1000L)
        )

        private fun parsePlaylist(json: JSONObject): SavedPlaylist {
            val uris = json.getJSONArray("videos")
            return SavedPlaylist(
                name = json.getString("name").also { requireValid(it.isNotBlank()) },
                createdAtSec = json.long("createdAtSec", System.currentTimeMillis() / 1000L),
                uris = List(uris.length()) { uris.getString(it) }
            )
        }

        internal fun requireValid(isValid: Boolean) {
            if (!isValid) throw InvalidBackupException(DAMAGED)
        }
    }
}

private const val MAX_DELAY_MS = 10_000L
private const val MIN_SPEED = 0.25f
private const val MAX_SPEED = 4.0f
private val HexColor = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")

// A missing or null key keeps the given value. A value of the wrong type throws JSONException, unlike opt...(), which
// would quietly restore a default.
private fun JSONObject.int(key: String, default: Int): Int = if (isNull(key)) default else getInt(key)
private fun JSONObject.long(key: String, default: Long): Long = if (isNull(key)) default else getLong(key)
private fun JSONObject.boolean(key: String, default: Boolean): Boolean = if (isNull(key)) default else getBoolean(key)
private fun JSONObject.string(key: String, default: String): String = if (isNull(key)) default else getString(key)

private fun JSONObject.speed(key: String, default: Float): Float {
    if (isNull(key)) return default
    val value = getDouble(key).toFloat()
    BackupFile.requireValid(value.isFinite() && value > 0f)
    return value.coerceIn(MIN_SPEED, MAX_SPEED)
}

/** An unknown name (from another version) keeps [default]. */
private inline fun <reified E : Enum<E>> JSONObject.enumOr(key: String, default: E): E =
    enumValues<E>().firstOrNull { it.name == optString(key) } ?: default

private fun JSONObject.objects(key: String): List<JSONObject> {
    if (isNull(key)) return emptyList()
    val array = getJSONArray(key)
    return List(array.length()) { array.getJSONObject(it) }
}

private fun JSONObject.requiredUri(key: String): String =
    getString(key).also { BackupFile.requireValid(!isNull(key) && it.isNotBlank()) }

private fun withSavedState(row: MediaItemEntity, json: JSONObject): MediaItemEntity {
    val resizeMode = json.string("resizeMode", row.resizeMode)
    val speed = json.speed("playbackSpeed", row.playbackSpeed)
    val decoder = json.int("decoderStrategy", row.decoderStrategy)
    return row.copy(
        playbackPositionMs = json.long("playbackPositionMs", row.playbackPositionMs)
            .also { BackupFile.requireValid(it >= 0L) },
        isCompleted = json.boolean("isCompleted", row.isCompleted),
        lastPlayedTimestamp = json.long("lastPlayedTimestamp", row.lastPlayedTimestamp).coerceAtLeast(0L),
        // The first backups had no "...Overridden" keys: there, a value other than the default was the person's choice.
        resizeMode = resizeMode,
        resizeModeOverridden = json.boolean("resizeModeOverridden", resizeMode != "FIT" || row.resizeModeOverridden),
        playbackSpeed = speed,
        speedOverridden = json.boolean("speedOverridden", abs(speed - 1.0f) > 0.001f || row.speedOverridden),
        decoderStrategy = decoder,
        decoderOverridden = json.boolean("decoderOverridden", decoder != 0 || row.decoderOverridden),
        audioDelayMs = json.long("audioDelayMs", row.audioDelayMs).coerceIn(-MAX_DELAY_MS, MAX_DELAY_MS),
        audioDelayOverridden = json.boolean("audioDelayOverridden", row.audioDelayOverridden),
        subtitleDelayMs = json.long("subtitleDelayMs", row.subtitleDelayMs),
        customTitle = if (json.isNull("customTitle")) row.customTitle else json.getString("customTitle"),
        isHidden = json.boolean("isHidden", row.isHidden),
        isFavorite = json.boolean("isFavorite", row.isFavorite)
    )
}

private fun withSavedSettings(current: ApturaSettings, json: JSONObject): ApturaSettings = current.copy(
    themeMode = json.enumOr("themeMode", current.themeMode),
    accentColor = json.enumOr("accentColor", current.accentColor),
    trueBlack = json.boolean("trueBlack", current.trueBlack),
    defaultPlaybackSpeed = json.speed("defaultPlaybackSpeed", current.defaultPlaybackSpeed),
    defaultResizeMode = json.int("defaultResizeMode", current.defaultResizeMode).coerceAtLeast(0),
    seekDeltaSeconds = json.int("seekDeltaSeconds", current.seekDeltaSeconds).coerceIn(1, 600),
    backgroundAudioEnabled = json.boolean("backgroundAudioEnabled", current.backgroundAudioEnabled),
    autoAdvanceCountdownSeconds = json.int("autoAdvanceCountdownSeconds", current.autoAdvanceCountdownSeconds)
        .coerceIn(-1, 60),
    subtitleFontSizeSp = json.int("subtitleFontSizeSp", current.subtitleFontSizeSp).coerceIn(8, 96),
    subtitleTextColorHex = json.string("subtitleTextColorHex", current.subtitleTextColorHex)
        .also { BackupFile.requireValid(HexColor.matches(it)) },
    subtitleBackgroundEnabled = json.boolean("subtitleBackgroundEnabled", current.subtitleBackgroundEnabled),
    subtitleBackgroundOpacityPercent = json
        .int("subtitleBackgroundOpacityPercent", current.subtitleBackgroundOpacityPercent).coerceIn(25, 100),
    subtitleBottomOffsetPercent = json.int("subtitleBottomOffsetPercent", current.subtitleBottomOffsetPercent)
        .coerceIn(2, 25),
    subtitleUseSystemStyle = json.boolean("subtitleUseSystemStyle", current.subtitleUseSystemStyle),
    subtitleEncoding = if (json.isNull("subtitleEncoding")) {
        current.subtitleEncoding
    } else {
        json.getString("subtitleEncoding").takeIf { it.isNotBlank() }
    },
    defaultDecoderStrategy = json.int("defaultDecoderStrategy", current.defaultDecoderStrategy).coerceIn(0, 2),
    defaultAudioDelayMs = json.long("defaultAudioDelayMs", current.defaultAudioDelayMs)
        .coerceIn(-MAX_DELAY_MS, MAX_DELAY_MS),
    libraryLayout = json.enumOr("libraryLayout", current.libraryLayout),
    libraryDensity = json.enumOr("libraryDensity", current.libraryDensity),
    libraryDetail = json.enumOr("libraryDetail", current.libraryDetail),
    folderLayout = json.enumOr("folderLayout", current.folderLayout),
    librarySortName = if (json.isNull("librarySortName")) {
        current.librarySortName
    } else {
        json.getString("librarySortName")
    },
    isPrivateMode = json.boolean("isPrivateMode", current.isPrivateMode),
    swapSwipeGestures = json.boolean("swapSwipeGestures", current.swapSwipeGestures),
    volumeGestureEnabled = json.boolean("volumeGestureEnabled", current.volumeGestureEnabled),
    brightnessGestureEnabled = json.boolean("brightnessGestureEnabled", current.brightnessGestureEnabled),
    swipeToSeekEnabled = json.boolean("swipeToSeekEnabled", current.swipeToSeekEnabled),
    doubleTapToSeekEnabled = json.boolean("doubleTapToSeekEnabled", current.doubleTapToSeekEnabled),
    holdFor2xSpeedEnabled = json.boolean("holdFor2xSpeedEnabled", current.holdFor2xSpeedEnabled),
    holdToUnlockEnabled = json.boolean("holdToUnlockEnabled", current.holdToUnlockEnabled),
    matchVideoOrientation = json.boolean("matchVideoOrientation", current.matchVideoOrientation),
    skipSilenceEnabled = json.boolean("skipSilenceEnabled", current.skipSilenceEnabled),
    playMode = json.enumOr("playMode", current.playMode),
    audioEffects = if (json.isNull("audioEffects")) {
        current.audioEffects // older backups do not have it
    } else {
        withSavedEffects(current.audioEffects, json.getJSONObject("audioEffects"))
    }
)

private fun withSavedEffects(current: AudioEffectsSettings, json: JSONObject) = current.copy(
    enabled = json.boolean("enabled", current.enabled),
    preset = json.enumOr("preset", current.preset),
    bandLevelsMb = json.optJSONArray("bandLevelsMb")
        ?.let { levels -> List(minOf(levels.length(), MAX_BANDS)) { levels.getInt(it).coerceIn(-MAX_BAND_MB, MAX_BAND_MB) } }
        ?: current.bandLevelsMb,
    bassBoostPercent = json.int("bassBoostPercent", current.bassBoostPercent).coerceIn(0, 100),
    virtualizerPercent = json.int("virtualizerPercent", current.virtualizerPercent).coerceIn(0, 100),
    loudnessBoostPercent = json.int("loudnessBoostPercent", current.loudnessBoostPercent).coerceIn(0, 100)
)

/** Far above any phone's equalizer (5 to 10 bands of 15 dB). */
private const val MAX_BANDS = 64
private const val MAX_BAND_MB = 6_000
