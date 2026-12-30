package org.aptura.player.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.domain.model.matchesSearch
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

/** The row a search result leads to: [RowText] scrolls the one with this title into view and tints it. */
internal val LocalSettingsTarget = compositionLocalOf<String?> { null }

/** The sections in the order the Settings list shows them; the keys are the list's item keys. */
internal enum class SettingsSection(val key: String, @param:StringRes private val labelRes: Int) {
    APPEARANCE("appearance", R.string.settings_appearance),
    PLAYBACK("playback", R.string.common_playback),
    GESTURES("gestures", R.string.settings_gestures_controls),
    LIBRARY("library", R.string.settings_library_storage),
    DATA("data", R.string.settings_history_backup),
    PRIVACY("privacy", R.string.settings_privacy),
    ABOUT("about", R.string.settings_help_about);

    val label: String get() = AppText.get(labelRes)
}

/** One row a person can look for. [words] are other names for it, never shown. */
internal data class SettingsEntry(
    val section: SettingsSection,
    @param:StringRes private val titleRes: Int,
    @param:StringRes private val wordsRes: Int
) {
    val title: String get() = AppText.get(titleRes)
    val words: String get() = AppText.get(wordsRes)

    fun isAbout(@StringRes title: Int) = titleRes == title
}

/** Every row in Settings by its exact title. `SettingsSearchTest` fails when a row is added without its line here. */
internal val SettingsEntries: List<SettingsEntry> = listOf(
    SettingsEntry(SettingsSection.APPEARANCE, R.string.settings_theme, R.string.settings_words_dark_mode_light_night_system),
    SettingsEntry(SettingsSection.APPEARANCE, R.string.settings_true_black, R.string.settings_words_amoled_oled_dark),
    SettingsEntry(SettingsSection.APPEARANCE, R.string.settings_accent_color, R.string.settings_words_colour_tint),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_default_speed, R.string.settings_words_fast_slow_playback_rate),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_default_aspect_ratio, R.string.settings_words_fit_fill_zoom_stretch_crop_size),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_double_tap_skip, R.string.settings_words_seek_seconds_forward_rewind),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_up_next_countdown, R.string.settings_words_autoplay_auto_play_next_video),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_background_audio, R.string.settings_words_screen_off_keep_playing_listen),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.common_skip_silence, R.string.settings_words_pauses_trim),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_reset_playback_defaults_2, R.string.settings_words_restore_original),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_default_decoder, R.string.settings_words_hardware_software_codec_stutter),
    SettingsEntry(SettingsSection.PLAYBACK, R.string.settings_default_audio_sync, R.string.settings_words_delay_bluetooth_lip_sync),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_match_video_orientation, R.string.settings_words_rotate_rotation_landscape_portrait),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_swap_swipe_sides, R.string.settings_words_left_right_handed_volume_brightness),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_swipe_to_seek, R.string.settings_words_scrub_gesture),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_double_tap_to_seek, R.string.settings_words_skip_gesture),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_volume_gesture, R.string.settings_words_swipe_sound),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_brightness_gesture, R.string.settings_words_swipe_screen_light),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_hold_for_2x_speed, R.string.settings_words_long_press_fast),
    SettingsEntry(SettingsSection.GESTURES, R.string.settings_hold_to_unlock, R.string.settings_words_child_lock_kids),
    SettingsEntry(SettingsSection.LIBRARY, R.string.settings_video_access, R.string.settings_words_permission_allow_storage),
    SettingsEntry(SettingsSection.LIBRARY, R.string.settings_extra_folders, R.string.settings_words_sd_card_usb_add_folder),
    SettingsEntry(SettingsSection.LIBRARY, R.string.common_rescan_library, R.string.settings_words_refresh_find_new_videos),
    SettingsEntry(SettingsSection.LIBRARY, R.string.settings_hidden_videos, R.string.settings_words_show_unhide_private),
    SettingsEntry(SettingsSection.LIBRARY, R.string.settings_missing_videos, R.string.settings_words_deleted_gone_remove),
    SettingsEntry(SettingsSection.LIBRARY, R.string.settings_thumbnail_cache, R.string.settings_words_clear_storage_space),
    SettingsEntry(SettingsSection.DATA, R.string.settings_watch_history, R.string.settings_words_clear_progress_continue_watching),
    SettingsEntry(SettingsSection.DATA, R.string.settings_back_up_data, R.string.settings_words_backup_export_save_new_phone),
    SettingsEntry(SettingsSection.DATA, R.string.settings_restore_data, R.string.settings_words_backup_import),
    SettingsEntry(SettingsSection.PRIVACY, R.string.settings_screen_security, R.string.settings_words_screenshots_recent_apps_hide),
    SettingsEntry(SettingsSection.PRIVACY, R.string.settings_privacy_policy, R.string.settings_words_data_collection_offline),
    SettingsEntry(SettingsSection.PRIVACY, R.string.settings_share_diagnostic_report, R.string.settings_words_log_error_bug_crash_export),
    SettingsEntry(SettingsSection.PRIVACY, R.string.settings_delete_diagnostic_data, R.string.settings_words_log_error_crash_erase),
    SettingsEntry(SettingsSection.ABOUT, R.string.settings_welcome_guide, R.string.settings_words_tutorial_help_onboarding_intro),
    SettingsEntry(SettingsSection.ABOUT, R.string.settings_help_feedback, R.string.settings_words_support_contact_email_bug_question),
    SettingsEntry(SettingsSection.ABOUT, R.string.settings_codec_support, R.string.settings_words_formats_hevc_av1_dolby),
    SettingsEntry(SettingsSection.ABOUT, R.string.settings_network_drives_casting_and_tv, R.string.settings_words_nas_smb_chromecast_share_stream),
    SettingsEntry(SettingsSection.ABOUT, R.string.settings_open_source_licences, R.string.settings_words_license_ffmpeg_notices),
    SettingsEntry(SettingsSection.ABOUT, R.string.settings_source_code, R.string.settings_words_github_repository)
)

/** Rows whose title matches come first, then those found by another name; the order on the screen breaks ties. */
internal fun searchSettings(query: String, entries: List<SettingsEntry>): List<SettingsEntry> {
    if (query.isBlank()) return emptyList()
    val (byTitle, rest) = entries.partition { matchesSearch(it.title, query) }
    return byTitle + rest.filter { matchesSearch("${it.title} ${it.words} ${it.section.label}", query) }
}

/** Covers Settings while the person types; a result leads back to its row. */
@Composable
internal fun SettingsSearchPane(
    entries: List<SettingsEntry>,
    contentPadding: PaddingValues,
    onPick: (SettingsEntry) -> Unit,
    onClose: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query, entries) { searchSettings(query, entries) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = onClose)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ApturaColors.SurfaceBase)
            .padding(contentPadding)
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_close_search), onClose)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.settings_search_settings), style = ApturaTypography.bodyLarge) },
                singleLine = true,
                textStyle = ApturaTypography.bodyLarge,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = ApturaColors.TextHighEmphasis,
                    unfocusedTextColor = ApturaColors.TextHighEmphasis,
                    focusedPlaceholderColor = ApturaColors.TextMediumEmphasis,
                    unfocusedPlaceholderColor = ApturaColors.TextMediumEmphasis,
                    focusedBorderColor = ApturaColors.AccentPrimary,
                    unfocusedBorderColor = ApturaColors.BorderSubtle,
                    cursorColor = ApturaColors.AccentPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .semantics { contentDescription = AppText.get(R.string.settings_search_settings) }
            )
        }
        if (query.isNotBlank() && results.isEmpty()) {
            Text(
                text = stringResource(R.string.settings_no_setting_matches, query.trim()),
                style = ApturaTypography.bodyLarge,
                color = ApturaColors.TextMediumEmphasis,
                modifier = Modifier
                    .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
            Text(
                text = stringResource(R.string.settings_subtitles_the_equalizer_and_the_sleep),
                style = ApturaTypography.bodyMedium,
                color = ApturaColors.TextMediumEmphasis,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 600.dp).padding(horizontal = 24.dp)
            )
        }
        LazyColumn(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
            items(results, key = { it.title }) { entry ->
                ActionRow(
                    icon = Icons.Default.Search,
                    title = entry.title,
                    subtitle = entry.section.label,
                    onClick = { onPick(entry) },
                    trailing = { NavigationChevron() }
                )
            }
        }
    }
}
