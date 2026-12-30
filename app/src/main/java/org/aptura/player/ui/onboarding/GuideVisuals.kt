package org.aptura.player.ui.onboarding

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import org.aptura.player.R
import org.aptura.player.core.platform.AppText
import org.aptura.player.theme.ApturaColors
import org.aptura.player.theme.ApturaTypography
import org.aptura.player.ui.library.ApturaMark

/*
 * The guide's pages. Each page says one thing: a headline, a picture of how it works that is built from the app's own
 * parts (see GuideDemos.kt), and a short list. Pictures are described once for TalkBack and their parts are hidden from
 * it, so a screen reader hears one clear sentence instead of fragments.
 */

private val Hairline: Color @Composable get() = ApturaColors.BorderSubtle

@Composable
internal fun GuidePanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ApturaColors.SurfaceElevated1)
            .border(1.dp, Hairline, shape),
        content = content
    )
}

/** A heading block shared by the pages: a small label, then the title, then one sentence. Each part arrives in turn. */
@Composable
internal fun PageHeading(label: String, title: String, body: String) {
    Column(horizontalAlignment = Alignment.Start, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label.uppercase(),
            style = ApturaTypography.labelSmall.copy(letterSpacing = 1.8.sp),
            color = ApturaColors.AccentPrimary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.reveal(1)
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = ApturaTypography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp),
            color = ApturaColors.TextHighEmphasis,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Start,
            modifier = Modifier.reveal(2).semantics { heading() }
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = body,
            style = ApturaTypography.bodyLarge,
            color = ApturaColors.TextMediumEmphasis,
            textAlign = TextAlign.Start,
            modifier = Modifier.reveal(3)
        )
    }
}

/** A short list of what a page's picture cannot show, each with a plain-language outcome. */
@Composable
internal fun FeatureList(items: List<Pair<String, String>>, firstReveal: Int = 5) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.forEachIndexed { index, (title, detail) ->
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.reveal(firstReveal + index)) {
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(ApturaColors.AccentPrimary)
                )
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(title, style = ApturaTypography.titleMedium, color = ApturaColors.TextHighEmphasis)
                    Text(detail, style = ApturaTypography.bodyMedium, color = ApturaColors.TextMediumEmphasis)
                }
            }
        }
    }
}

// ---- page 1: welcome and privacy ----------------------------------------------------------------------------------

/**
 * The Aptura mark inside rings that spread outward and fade, with a lock on it: the page's one idea (this stays here)
 * before a word is read. The rings move only when the guide's motion is on.
 */
@Composable
internal fun WelcomeHero(modifier: Modifier = Modifier) {
    val accent = ApturaColors.AccentPrimary
    // Only while the page is the one in front: pages are kept built behind it, and rings that went on spreading out of
    // sight would keep redrawing the pager's whole layer.
    val phase: State<Float> = if (LocalGuideMotion.current && rememberGuidePageActive()) {
        rememberInfiniteTransition(label = "welcome-rings").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Restart),
            label = "ring-phase"
        )
    } else {
        remember { mutableFloatStateOf(0.3f) }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(132.dp)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val inner = 34.dp.toPx()
            val outer = 66.dp.toPx()
            drawCircle(
                brush = Brush.radialGradient(listOf(accent.copy(alpha = 0.24f), Color.Transparent), center = center, radius = outer),
                radius = outer,
                center = center
            )
            for (ring in 0 until 3) {
                val p = (phase.value + ring / 3f) % 1f
                drawCircle(
                    color = accent.copy(alpha = (1f - p) * 0.34f),
                    radius = lerp(inner, outer, p),
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
        }
        Box {
            ApturaMark(size = 64.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 8.dp, y = 8.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(ApturaColors.SurfaceBase)
                    .border(1.5.dp, accent, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** The offline promise as facts a person can check, not adjectives. */
@Composable
internal fun PrivacyFacts() {
    GuidePanel {
        val facts = listOf(
            stringResource(R.string.guide_no_internet_permission) to stringResource(R.string.guide_android_would_block_aptura_from_going),
            stringResource(R.string.guide_no_accounts_ads_or_analytics) to stringResource(R.string.guide_there_is_nothing_to_sign_in),
            stringResource(R.string.guide_your_files_are_only_read) to stringResource(R.string.guide_nothing_is_renamed_moved_or_deleted),
            stringResource(R.string.guide_diagnostics_stay_on_this_device) to stringResource(R.string.guide_error_logs_are_kept_locally_and),
            stringResource(R.string.guide_subtitle_search_is_yours_to_start) to stringResource(R.string.guide_it_opens_your_browser_with_a)
        )
        facts.forEachIndexed { index, (title, detail) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .reveal(4 + index)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = ApturaColors.StatusSuccess,
                    modifier = Modifier.padding(top = 2.dp).size(20.dp)
                )
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(title, style = ApturaTypography.titleMedium, color = ApturaColors.TextHighEmphasis)
                    Text(detail, style = ApturaTypography.bodyMedium, color = ApturaColors.TextMediumEmphasis)
                }
            }
            if (index < facts.lastIndex) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
            }
        }
    }
}

// ---- page 2: the library ------------------------------------------------------------------------------------------

/**
 * The actions the ⋮ menu on a video offers, spelled as the menu spells them. A test opens the real menu and checks that
 * each one is there, so the guide cannot name an action the menu does not have.
 */
internal val GuideMenuActions: List<String>
    get() = listOf(
    AppText.get(R.string.library_play_next), AppText.get(R.string.library_add_to_queue), AppText.get(R.string.library_select), AppText.get(R.string.library_move_to_folder), AppText.get(R.string.common_share), AppText.get(R.string.library_hide_from_library), AppText.get(R.string.library_delete_video)
)

/** What the library does beyond what its picture shows. Every line describes a control the library really has. */
internal val LibraryFeatures: List<Pair<String, String>>
    get() = listOf(
    AppText.get(R.string.guide_search_filter_and_sort) to AppText.get(R.string.guide_search_by_title_filter_by_folder),
    AppText.get(R.string.guide_grid_or_list_your_size) to AppText.get(R.string.guide_the_sliders_button_beside_search_sets),
    AppText.get(R.string.guide_swipe_between_folders) to AppText.get(R.string.guide_swipe_the_videos_left_or_right),
    AppText.get(R.string.continue_watching) to AppText.get(R.string.guide_videos_you_stopped_partway_sit_at),
    AppText.get(R.string.guide_the_menu_on_any_video) to AppText.get(R.string.guide_video_details_adds_rename_and_open, GuideMenuActions.joinToString(" · ")),
    AppText.get(R.string.guide_more_places) to AppText.get(R.string.guide_add_a_folder_or_an_sd)
)

// ---- page 3: the player -------------------------------------------------------------------------------------------

/** The gestures that are not obvious from the picture. */
internal val ExtraGestures: List<Pair<String, String>>
    get() = listOf(
    AppText.get(R.string.guide_hold_anywhere) to AppText.get(R.string.guide_plays_at_2_while_you_keep),
    AppText.get(R.string.guide_swipe_left_or_right) to AppText.get(R.string.guide_scrubs_through_the_video_lift_to),
    AppText.get(R.string.guide_tap_with_two_fingers) to AppText.get(R.string.guide_plays_or_pauses),
    AppText.get(R.string.guide_lock_button) to AppText.get(R.string.guide_ignores_every_touch_until_you_unlock)
)

// ---- page 4: tools ------------------------------------------------------------------------------------------------

internal data class GuideTool(val icon: ImageVector, val title: String, val detail: String)

/** Everything here exists in the player today; if a tool is removed or added, this list is the one place to update. */
internal val GuideTools: List<GuideTool>
    get() = listOf(
    GuideTool(Icons.Default.Subtitles, AppText.get(R.string.common_subtitles), AppText.get(R.string.guide_import_srt_vtt_ass_or_a)),
    GuideTool(Icons.Default.GraphicEq, AppText.get(R.string.guide_sound_studio), AppText.get(R.string.guide_equalizer_bass_boost_surround_and_dialogue)),
    GuideTool(Icons.Default.Repeat, AppText.get(R.string.guide_a_b_repeat), AppText.get(R.string.guide_loop_any_passage_between_two_points)),
    GuideTool(Icons.Default.Bookmark, AppText.get(R.string.player_bookmarks), AppText.get(R.string.guide_save_a_moment_and_jump_back)),
    GuideTool(Icons.Default.Bedtime, AppText.get(R.string.player_sleep_timer), AppText.get(R.string.guide_stops_playback_after_the_time_you)),
    GuideTool(Icons.Default.Tune, AppText.get(R.string.player_picture), AppText.get(R.string.guide_brightness_contrast_and_saturation_plus)),
    GuideTool(Icons.Default.SkipNext, AppText.get(R.string.guide_frame_step), AppText.get(R.string.guide_move_one_frame_at_a_time)),
    GuideTool(Icons.Default.Speed, AppText.get(R.string.guide_speed_decoder), AppText.get(R.string.guide_0_25_to_2_and_hardware)),
    GuideTool(Icons.AutoMirrored.Filled.QueueMusic, AppText.get(R.string.common_queue), AppText.get(R.string.guide_play_next_add_to_queue_and)),
    GuideTool(Icons.Default.PictureInPictureAlt, AppText.get(R.string.guide_window_background), AppText.get(R.string.guide_float_the_video_or_keep_just)),
    GuideTool(Icons.Default.QueryStats, AppText.get(R.string.player_playback_stats), AppText.get(R.string.guide_live_decoder_resolution_frame_rate_bitrate)),
    GuideTool(Icons.Default.Lock, AppText.get(R.string.player_lock), AppText.get(R.string.guide_freeze_the_touch_controls_until_you))
)

@Composable
internal fun ToolGrid() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GuideTools.chunked(2).forEachIndexed { row, pair ->
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max).reveal(6 + row),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { tool -> ToolTile(tool, Modifier.weight(1f).fillMaxHeight()) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ToolTile(tool: GuideTool, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(ApturaColors.SurfaceElevated1)
            .border(1.dp, Hairline, shape)
            .padding(14.dp)
    ) {
        Icon(tool.icon, contentDescription = null, tint = ApturaColors.AccentPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(10.dp))
        Text(tool.title, style = ApturaTypography.titleMedium, color = ApturaColors.TextHighEmphasis)
        Spacer(Modifier.height(2.dp))
        Text(tool.detail, style = ApturaTypography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 17.sp), color = ApturaColors.TextMediumEmphasis)
    }
}

// ---- page 5: access -----------------------------------------------------------------------------------------------

/** A ring around the library icon, with a tick once access is granted. */
@Composable
internal fun AccessHero(hasAccess: Boolean, modifier: Modifier = Modifier) {
    val accent = ApturaColors.AccentPrimary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(104.dp)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.12f))
                .border(1.dp, accent.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = accent, modifier = Modifier.size(38.dp))
        }
        if (hasAccess) {
            Box(
                modifier = Modifier
                    .offset(x = 34.dp, y = 30.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(ApturaColors.StatusSuccess),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Check, contentDescription = null, tint = Color(0xFF101418), modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** What access is for, and what happens without it. */
@Composable
internal fun AccessExplainer(hasAccess: Boolean) {
    GuidePanel {
        val rows = if (hasAccess) {
            listOf(
                stringResource(R.string.guide_your_library_is_ready) to stringResource(R.string.guide_aptura_already_has_permission_to_read),
                stringResource(R.string.guide_change_this_any_time) to stringResource(R.string.guide_revoke_access_in_android_settings_or),
                stringResource(R.string.guide_see_this_guide_again) to stringResource(R.string.guide_open_settings_from_the_library_and)
            )
        } else {
            listOf(
                stringResource(R.string.guide_why_it_asks) to stringResource(R.string.guide_android_requires_permission_before_an_app),
                stringResource(R.string.guide_what_it_can_do) to stringResource(R.string.guide_read_your_videos_so_they_can),
                stringResource(R.string.guide_prefer_not_to) to stringResource(R.string.guide_open_single_videos_from_your_file)
            )
        }
        rows.forEachIndexed { index, (title, detail) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .reveal(4 + index)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(title, style = ApturaTypography.titleMedium, color = ApturaColors.TextHighEmphasis)
                Text(detail, style = ApturaTypography.bodyMedium, color = ApturaColors.TextMediumEmphasis)
            }
            if (index < rows.lastIndex) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
            }
        }
    }
}
