package org.aptura.player.ui.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.aptura.player.domain.model.matchesSearch
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography

/** The row a search result leads to: [RowText] scrolls the one with this title into view and tints it. */
internal val LocalSettingsTarget = compositionLocalOf<String?> { null }

/** The sections in the order the Settings list shows them; the keys are the list's item keys. */
internal enum class SettingsSection(val key: String, val label: String) {
    APPEARANCE("appearance", "Appearance"),
    PLAYBACK("playback", "Playback"),
    GESTURES("gestures", "Gestures & controls"),
    LIBRARY("library", "Library & storage"),
    DATA("data", "History & backup"),
    PRIVACY("privacy", "Privacy"),
    ABOUT("about", "Help & about")
}

/** One row a person can look for. [words] are other names for it, never shown. */
internal data class SettingsEntry(val section: SettingsSection, val title: String, val words: String = "")

/** Every row in Settings by its exact title. `SettingsSearchTest` fails when a row is added without its line here. */
internal val SettingsEntries: List<SettingsEntry> = listOf(
    SettingsEntry(SettingsSection.APPEARANCE, "Theme", "dark mode light night system"),
    SettingsEntry(SettingsSection.APPEARANCE, "True black", "amoled oled dark"),
    SettingsEntry(SettingsSection.APPEARANCE, "Accent color", "colour tint"),
    SettingsEntry(SettingsSection.PLAYBACK, "Default speed", "fast slow playback rate"),
    SettingsEntry(SettingsSection.PLAYBACK, "Default aspect ratio", "fit fill zoom stretch crop size"),
    SettingsEntry(SettingsSection.PLAYBACK, "Double-tap skip", "seek seconds forward rewind"),
    SettingsEntry(SettingsSection.PLAYBACK, "Up next countdown", "autoplay auto play next video"),
    SettingsEntry(SettingsSection.PLAYBACK, "Background audio", "screen off keep playing listen"),
    SettingsEntry(SettingsSection.PLAYBACK, "Skip silence", "pauses trim"),
    SettingsEntry(SettingsSection.PLAYBACK, "Reset playback defaults", "restore original"),
    SettingsEntry(SettingsSection.PLAYBACK, "Default decoder", "hardware software codec stutter"),
    SettingsEntry(SettingsSection.PLAYBACK, "Default audio sync", "delay bluetooth lip sync"),
    SettingsEntry(SettingsSection.GESTURES, "Match video orientation", "rotate rotation landscape portrait"),
    SettingsEntry(SettingsSection.GESTURES, "Swap swipe sides", "left right handed volume brightness"),
    SettingsEntry(SettingsSection.GESTURES, "Swipe to seek", "scrub gesture"),
    SettingsEntry(SettingsSection.GESTURES, "Double-tap to seek", "skip gesture"),
    SettingsEntry(SettingsSection.GESTURES, "Volume gesture", "swipe sound"),
    SettingsEntry(SettingsSection.GESTURES, "Brightness gesture", "swipe screen light"),
    SettingsEntry(SettingsSection.GESTURES, "Hold for 2x speed", "long press fast"),
    SettingsEntry(SettingsSection.GESTURES, "Hold to unlock", "child lock kids"),
    SettingsEntry(SettingsSection.LIBRARY, "Video access", "permission allow storage"),
    SettingsEntry(SettingsSection.LIBRARY, "Extra folders", "sd card usb add folder"),
    SettingsEntry(SettingsSection.LIBRARY, "Rescan library", "refresh find new videos"),
    SettingsEntry(SettingsSection.LIBRARY, "Hidden videos", "show unhide private"),
    SettingsEntry(SettingsSection.LIBRARY, "Missing videos", "deleted gone remove"),
    SettingsEntry(SettingsSection.LIBRARY, "Thumbnail cache", "clear storage space"),
    SettingsEntry(SettingsSection.DATA, "Watch history", "clear progress continue watching"),
    SettingsEntry(SettingsSection.DATA, "Back up data", "backup export save new phone"),
    SettingsEntry(SettingsSection.DATA, "Restore data", "backup import"),
    SettingsEntry(SettingsSection.PRIVACY, "Screen security", "screenshots recent apps hide"),
    SettingsEntry(SettingsSection.PRIVACY, "Privacy policy", "data collection offline"),
    SettingsEntry(SettingsSection.PRIVACY, "Share diagnostic report", "log error bug crash export"),
    SettingsEntry(SettingsSection.PRIVACY, "Delete diagnostic data", "log error crash erase"),
    SettingsEntry(SettingsSection.ABOUT, "Welcome guide", "tutorial help onboarding intro"),
    SettingsEntry(SettingsSection.ABOUT, "Help & feedback", "support contact email bug question"),
    SettingsEntry(SettingsSection.ABOUT, "Codec support", "formats hevc av1 dolby"),
    SettingsEntry(SettingsSection.ABOUT, "Network drives, casting and TV", "nas smb chromecast share stream"),
    SettingsEntry(SettingsSection.ABOUT, "Open-source licences", "license ffmpeg notices"),
    SettingsEntry(SettingsSection.ABOUT, "Source code", "github repository")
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
            CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Close search", onClose)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search settings", style = ApturaTypography.bodyLarge) },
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
                    .semantics { contentDescription = "Search settings" }
            )
        }
        if (query.isNotBlank() && results.isEmpty()) {
            Text(
                text = "No setting matches \"${query.trim()}\"",
                style = ApturaTypography.bodyLarge,
                color = ApturaColors.TextMediumEmphasis,
                modifier = Modifier
                    .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
            Text(
                text = "Subtitles, the equalizer and the sleep timer are in the player, while a video is open.",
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
